package dev.projectneutron.neutron.module;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.mojang.logging.LogUtils;
import dev.projectneutron.neutron.net.NeutronMachinesPayload;
import dev.projectneutron.neutron.net.NeutronMachinesPayload.Files;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * All machines, from `data/<namespace>/machines/<name>.json`. The server reads them and tells every player, so both know the same parts,
 * joints and boxes, whatever resource packs a player has. What a machine does by itself, `machine_moves/<name>.json`, and its crane, `machine_cranes/<name>.json`, go with it. In a world of one's own both sides live in one program and still keep to theirs.
 */
public final class Machines extends SimplePreparableReloadListener<Map<ResourceLocation, Files>> {
    private static final int MOST_BYTES = 1 << 20, DEEPEST = 16;
    private static final Logger LOG = LogUtils.getLogger();
    private static final FileToIdConverter FILES = FileToIdConverter.json("machines");
    private static final NeutronMachinesPayload.Arriving ARRIVING = new NeutronMachinesPayload.Arriving();

    private static final FileToIdConverter MOVES = FileToIdConverter.json("machine_moves"), CRANES = FileToIdConverter.json("machine_cranes");

    /** Stands for a crane's file that cannot be used. That is not the same as having no crane: the guns that it feeds must stand still too. */
    private static final String REFUSED = "refused";

    /** What one side knows. A machine whose moves or whose crane cannot be read is here without them. */
    private record Known(Map<ResourceLocation, Machine> machines, Map<ResourceLocation, MachineMoves> moves, Map<ResourceLocation, MachineCrane> cranes) {
        private static final Known NOTHING = new Known(Map.of(), Map.of(), Map.of());
    }

    private static volatile Map<ResourceLocation, Files> files = Map.of();
    private static volatile Known server = Known.NOTHING, client = Known.NOTHING;

    /** All that read files of machines, in the order in which they must be added: the others ask this one. */
    public static List<PreparableReloadListener> listeners() {
        return List.of(new Machines(), MachineGuns.FILES, MachineDrive.FILES);
    }

    /** Asked anew each time, never kept: after a reload it is another one. */
    public static @Nullable Machine get(Level level, @Nullable ResourceLocation id) {
        return id == null ? null : (level.isClientSide ? client : server).machines.get(id);
    }

    /** What this machine does by itself; null if it has nothing of that kind. Asked anew each time as well. */
    public static @Nullable MachineMoves moves(Level level, @Nullable ResourceLocation id) {
        return id == null ? null : (level.isClientSide ? client : server).moves.get(id);
    }

    /** Which of its joints are a crane; null if none are. Asked anew each time as well. */
    public static @Nullable MachineCrane crane(Level level, @Nullable ResourceLocation id) {
        return id == null ? null : (level.isClientSide ? client : server).cranes.get(id);
    }

    /** Server only: whether this machine has a crane, but one whose file cannot be used. */
    static boolean refusesCrane(@Nullable ResourceLocation id) {
        return id != null && files.containsKey(id) && files.get(id).crane().equals(REFUSED);
    }

    /** What the server has told this client. */
    public static Map<ResourceLocation, Machine> ofClient() {
        return client.machines;
    }

    static @Nullable Machine ofServer(ResourceLocation id) {
        return server.machines.get(id);
    }

    static @Nullable MachineMoves movesOfServer(ResourceLocation id) {
        return server.moves.get(id);
    }

    static @Nullable MachineCrane craneOfServer(ResourceLocation id) {
        return server.cranes.get(id);
    }

    /** What the server has told this client that they do by themselves. */
    public static Map<ResourceLocation, MachineMoves> movesOfClient() {
        return client.moves;
    }

    @Override
    protected Map<ResourceLocation, Files> prepare(ResourceManager from, ProfilerFiller profiler) {
        return read(FILES.listMatchingResources(from), MOVES.listMatchingResources(from), CRANES.listMatchingResources(from));
    }

    /** One file that is no good is left out, by name, and the others are read. A machine whose moves or whose crane are no good is here without them. */
    static Map<ResourceLocation, Files> read(Map<ResourceLocation, Resource> machines, Map<ResourceLocation, Resource> moves, Map<ResourceLocation, Resource> cranes) {
        Map<ResourceLocation, String> texts = texts(FILES, machines, NeutronMachinesPayload.MOST_LETTERS), own = texts(MOVES, moves, NeutronMachinesPayload.MOST_LETTERS_OF_MOVES);
        Map<ResourceLocation, String> lifts = texts(CRANES, cranes, NeutronMachinesPayload.MOST_LETTERS_OF_CRANE);
        Map<ResourceLocation, Files> read = new TreeMap<>();
        texts.forEach((id, text) -> {
            if (read.size() >= NeutronMachinesPayload.MOST) {
                LOG.error("machine {} cannot be used: there are more than {}", id, NeutronMachinesPayload.MOST);
                return;
            }
            Machine machine = machine(id, text);
            if (machine != null) {
                MachineMoves does = own.containsKey(id) ? moves(machine, own.get(id)) : null;
                read.put(id, new Files(text, does != null ? own.get(id) : "", !lifts.containsKey(id) ? "" : crane(machine, does, lifts.get(id)) != null ? lifts.get(id) : REFUSED));
            }
        });
        own.keySet().stream().filter(id -> !texts.containsKey(id)).forEach(id -> LOG.error("the moves of {} belong to no machine", id));
        lifts.keySet().stream().filter(id -> !texts.containsKey(id)).forEach(id -> LOG.error("the crane of {} belongs to no machine", id));
        return read;
    }

    private static Map<ResourceLocation, String> texts(FileToIdConverter files, Map<ResourceLocation, Resource> from, int most) {
        Map<ResourceLocation, String> out = new TreeMap<>();
        for (var file : from.entrySet()) {
            try (var in = file.getValue().open()) {
                byte[] raw = in.readNBytes(MOST_BYTES + 1);
                if (raw.length > MOST_BYTES) {
                    throw new JsonParseException("it is longer than " + MOST_BYTES + " bytes");
                }
                String text = json(new String(raw, StandardCharsets.UTF_8)).toString();
                if (text.length() > most) {
                    throw new JsonParseException("it has " + text.length() + " letters, more than " + most);
                }
                out.put(files.fileToId(file.getKey()), text);
            } catch (IOException | JsonParseException | IllegalStateException e) {
                LOG.error("{} cannot be used: {}", file.getKey(), e.getMessage());
            }
        }
        return out;
    }

    @Override
    protected void apply(Map<ResourceLocation, Files> read, ResourceManager from, ProfilerFiller profiler) {
        take(read);
    }

    /**
     * A machine with a crane is one set: machine, moves and crane. If a reload brings one whose crane cannot be used, all of the old set stays, for
     * the server and for the players. So a crane never loses its file in the middle of its work.
     */
    private static void take(Map<ResourceLocation, Files> read) {
        Map<ResourceLocation, Files> all = new TreeMap<>(read);
        files.forEach((id, old) -> {
            boolean had = !old.crane().isEmpty() && !old.crane().equals(REFUSED);
            if (had && (!all.containsKey(id) || all.get(id).crane().equals(REFUSED))) {
                LOG.error("machine {} has a crane and keeps its old files: the new ones cannot be used", id);
                all.put(id, old);
            }
        });
        server = known(all);
        files = all;
    }

    /** Server only: one more until the next reload, for tests. `moves` may be empty. Players who are here already do not hear of it. */
    public static void learn(ResourceLocation id, String machine, String moves) {
        learn(id, machine, moves, "");
    }

    /** The same for a machine with a crane. */
    public static void learn(ResourceLocation id, String machine, String moves, String crane) {
        Map<ResourceLocation, Files> all = new TreeMap<>(files);
        Machine is = machine(id, machine);
        boolean good = crane.isEmpty() || is != null && crane(is, moves.isEmpty() ? null : moves(is, moves), crane) != null;
        all.put(id, new Files(machine, moves, good ? crane : REFUSED));
        take(all);
    }

    public static void onDatapackSync(OnDatapackSyncEvent event) {
        var all = NeutronMachinesPayload.all(files);
        event.getRelevantPlayers().forEach(player -> all.forEach(one -> PacketDistributor.sendToPlayer(player, one)));
        if (event.getPlayer() == null) {     // a reload: those who are here already have seen the feet, and hear of them anew behind the files
            event.getPlayerList().getServer().getAllLevels().forEach(level -> MachineFeet.of(level).forEach(MachineFootEntity::tellAgain));
        }
    }

    /** On a client. Returns whether the machines are others now. */
    public static boolean accept(NeutronMachinesPayload one) {
        Map<ResourceLocation, Files> all = ARRIVING.take(one);
        if (all != null) {
            client = known(all);
        }
        return all != null;
    }

    /** The player leaves the server. */
    public static void forget() {
        client = Known.NOTHING;
        ARRIVING.clear();
    }

    private static Known known(Map<ResourceLocation, Files> texts) {
        Map<ResourceLocation, Machine> machines = new HashMap<>();
        Map<ResourceLocation, MachineMoves> moves = new HashMap<>();
        Map<ResourceLocation, MachineCrane> cranes = new HashMap<>();
        texts.forEach((id, text) -> {
            Machine machine = machine(id, text.machine());
            MachineMoves own = machine == null || text.moves().isEmpty() ? null : moves(machine, text.moves());
            if (machine != null) {
                machines.put(id, machine);
            }
            if (own != null) {
                moves.put(id, own);
            }
            MachineCrane crane = machine == null || text.crane().isEmpty() || text.crane().equals(REFUSED) ? null : crane(machine, own, text.crane());
            if (crane != null) {
                cranes.put(id, crane);
            }
        });
        return new Known(Map.copyOf(machines), Map.copyOf(moves), Map.copyOf(cranes));
    }

    private static @Nullable Machine machine(ResourceLocation id, String text) {
        try {
            return Machine.read(id.toString(), json(text).getAsJsonObject());
        } catch (JsonParseException | IllegalStateException e) {
            LOG.error("machine {} cannot be used: {}", id, e.getMessage());
            return null;
        }
    }

    private static @Nullable MachineMoves moves(Machine machine, String text) {
        try {
            return MachineMoves.read(machine, json(text).getAsJsonObject());
        } catch (JsonParseException | IllegalStateException e) {
            LOG.error("the moves of a machine cannot be used, it only follows goals: {}", e.getMessage());
            return null;
        }
    }

    private static @Nullable MachineCrane crane(Machine machine, @Nullable MachineMoves moves, String text) {
        try {
            return MachineCrane.read(machine, moves, json(text).getAsJsonObject());
        } catch (JsonParseException | IllegalStateException e) {
            LOG.error("the crane of a machine cannot be used, it stands still: {}", e.getMessage());
            return null;
        }
    }

    /** Looks how deep it goes before it is parsed: the parser calls itself for every level, and too many end the whole reload. */
    private static JsonElement json(String text) {
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            reader.setLenient(true);   // as the parser is
            int depth = 0;
            for (JsonToken next = reader.peek(); next != JsonToken.END_DOCUMENT; next = reader.peek()) {
                switch (next) {
                    case BEGIN_ARRAY -> reader.beginArray();
                    case BEGIN_OBJECT -> reader.beginObject();
                    case END_ARRAY -> reader.endArray();
                    case END_OBJECT -> reader.endObject();
                    case NAME -> reader.nextName();
                    default -> reader.skipValue();
                }
                depth += next == JsonToken.BEGIN_ARRAY || next == JsonToken.BEGIN_OBJECT ? 1 : next == JsonToken.END_ARRAY || next == JsonToken.END_OBJECT ? -1 : 0;
                if (depth > DEEPEST) {
                    throw new JsonParseException("it goes more than " + DEEPEST + " levels deep");
                }
            }
        } catch (IOException | NumberFormatException e) {   // the second for a broken letter code in a text
            throw new JsonParseException(e.getMessage(), e);
        }
        return JsonParser.parseString(text);
    }
}
