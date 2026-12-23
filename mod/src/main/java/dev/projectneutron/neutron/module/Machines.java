package dev.projectneutron.neutron.module;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import dev.projectneutron.neutron.net.NeutronMachinesPayload;
import dev.projectneutron.neutron.net.NeutronMachinesPayload.Files;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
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
 * joints and boxes, whatever resource packs a player has. What a machine does by itself, `machine_moves/<name>.json`, goes with it. In a world of one's own both sides live in one program and still keep to theirs.
 */
public final class Machines extends SimplePreparableReloadListener<Map<ResourceLocation, Files>> {
    private static final Logger LOG = LogUtils.getLogger();
    private static final FileToIdConverter FILES = FileToIdConverter.json("machines");
    private static final NeutronMachinesPayload.Arriving ARRIVING = new NeutronMachinesPayload.Arriving();

    private static final FileToIdConverter MOVES = FileToIdConverter.json("machine_moves");

    /** What one side knows. A machine whose moves cannot be read is here without them. */
    private record Known(Map<ResourceLocation, Machine> machines, Map<ResourceLocation, MachineMoves> moves) {
        private static final Known NOTHING = new Known(Map.of(), Map.of());
    }

    private static volatile Map<ResourceLocation, Files> files = Map.of();
    private static volatile Known server = Known.NOTHING, client = Known.NOTHING;

    /** Asked anew each time, never kept: after a reload it is another one. */
    public static @Nullable Machine get(Level level, @Nullable ResourceLocation id) {
        return id == null ? null : (level.isClientSide ? client : server).machines.get(id);
    }

    /** What this machine does by itself; null if it has nothing of that kind. Asked anew each time as well. */
    public static @Nullable MachineMoves moves(Level level, @Nullable ResourceLocation id) {
        return id == null ? null : (level.isClientSide ? client : server).moves.get(id);
    }

    /** What the server has told this client. */
    public static Map<ResourceLocation, Machine> ofClient() {
        return client.machines;
    }

    @Override
    protected Map<ResourceLocation, Files> prepare(ResourceManager from, ProfilerFiller profiler) {
        Map<ResourceLocation, String> machines = texts(from, FILES, NeutronMachinesPayload.MOST_LETTERS), moves = texts(from, MOVES, NeutronMachinesPayload.MOST_LETTERS_OF_MOVES);
        Map<ResourceLocation, Files> read = new TreeMap<>();
        machines.forEach((id, text) -> {
            if (read.size() >= NeutronMachinesPayload.MOST) {
                LOG.error("machine {} cannot be used: there are more than {}", id, NeutronMachinesPayload.MOST);
                return;
            }
            Machine machine = machine(id, text);
            if (machine != null) {
                String own = moves.get(id);
                read.put(id, new Files(text, own == null || moves(machine, own) == null ? "" : own));
            }
        });
        moves.keySet().stream().filter(id -> !machines.containsKey(id)).forEach(id -> LOG.error("the moves of {} belong to no machine", id));
        return read;
    }

    private static Map<ResourceLocation, String> texts(ResourceManager from, FileToIdConverter files, int most) {
        Map<ResourceLocation, String> out = new TreeMap<>();
        for (var file : files.listMatchingResources(from).entrySet()) {
            ResourceLocation id = files.fileToId(file.getKey());
            try (var in = file.getValue().open()) {
                String text = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).toString();
                if (text.length() > most) {
                    throw new JsonParseException("it has " + text.length() + " letters, more than " + most);
                }
                out.put(id, text);
            } catch (IOException | JsonParseException | IllegalStateException e) {
                LOG.error("{} cannot be used: {}", file.getKey(), e.getMessage());
            }
        }
        return out;
    }

    @Override
    protected void apply(Map<ResourceLocation, Files> read, ResourceManager from, ProfilerFiller profiler) {
        server = known(read);
        files = read;
    }

    /** Server only: one more until the next reload, for tests. `moves` may be empty. Players who are here already do not hear of it. */
    public static void learn(ResourceLocation id, String machine, String moves) {
        Map<ResourceLocation, Files> all = new TreeMap<>(files);
        all.put(id, new Files(machine, moves));
        server = known(all);
        files = all;
    }

    public static void onDatapackSync(OnDatapackSyncEvent event) {
        var all = NeutronMachinesPayload.all(files);
        event.getRelevantPlayers().forEach(player -> all.forEach(one -> PacketDistributor.sendToPlayer(player, one)));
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
    }

    private static Known known(Map<ResourceLocation, Files> texts) {
        Map<ResourceLocation, Machine> machines = new HashMap<>();
        Map<ResourceLocation, MachineMoves> moves = new HashMap<>();
        texts.forEach((id, text) -> {
            Machine machine = machine(id, text.machine());
            MachineMoves own = machine == null || text.moves().isEmpty() ? null : moves(machine, text.moves());
            if (machine != null) {
                machines.put(id, machine);
            }
            if (own != null) {
                moves.put(id, own);
            }
        });
        return new Known(Map.copyOf(machines), Map.copyOf(moves));
    }

    private static @Nullable Machine machine(ResourceLocation id, String text) {
        try {
            return Machine.read(id.toString(), JsonParser.parseString(text).getAsJsonObject());
        } catch (JsonParseException | IllegalStateException e) {
            LOG.error("machine {} cannot be used: {}", id, e.getMessage());
            return null;
        }
    }

    private static @Nullable MachineMoves moves(Machine machine, String text) {
        try {
            return MachineMoves.read(machine, JsonParser.parseString(text).getAsJsonObject());
        } catch (JsonParseException | IllegalStateException e) {
            LOG.error("the moves of a machine cannot be used, it only follows goals: {}", e.getMessage());
            return null;
        }
    }
}
