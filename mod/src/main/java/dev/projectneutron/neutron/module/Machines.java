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
import java.util.ArrayList;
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
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * All machines, from `data/<namespace>/machines/<name>.json`. The server reads them and tells every player, so both know the same parts,
 * joints and boxes, whatever resource packs a player has. What a machine does by itself, `machine_moves/<name>.json`, and its crane, `machine_cranes/<name>.json`, go with it.
 * In a world of one's own both sides live in one game and are kept apart here.
 *
 * <p>All files of all machines, also those of their guns and drives, are one set. A new one is read and checked by itself, always in the same way
 * ({@link #check}), and then takes the place of the old one in one step. While a server runs it does so only if nothing at all is wrong with it. Else
 * nothing happens but a line in the log: no machine stops, and nobody is told anything. When a world is opened there is no old set; then whatever is good is used.
 */
public final class Machines extends SimplePreparableReloadListener<Machines.Whole> {
    private static final int MOST_BYTES = 1 << 20, DEEPEST = 16;
    private static final Logger LOG = LogUtils.getLogger();
    private static final NeutronMachinesPayload.Arriving ARRIVING = new NeutronMachinesPayload.Arriving();
    /** Stands for a crane's file that cannot be used. That is not the same as having no crane: the guns that it feeds must stand still too. */
    private static final String REFUSED = "refused";

    /** What one side knows, and the files it is from. A machine whose moves or whose crane cannot be read is here without them. */
    private record Known(Map<ResourceLocation, Files> files, Map<ResourceLocation, Machine> machines, Map<ResourceLocation, MachineMoves> moves, Map<ResourceLocation, MachineCrane> cranes) {
        private static final Known NOTHING = new Known(Map.of(), Map.of(), Map.of(), Map.of());
    }

    /** All that a server knows of machines, and what is wrong with the files, each by its name. */
    record Whole(Known known, ServerFiles.Checked<MachineGuns> guns, ServerFiles.Checked<MachineDrive> drives, List<String> faults) {
        boolean good() {
            return faults.isEmpty();
        }

        Map<ResourceLocation, Files> files() {
            return known.files;
        }
    }

    /** The files of one folder, by the name of their machine. One that cannot even be read is among the `bad`. */
    record Texts(Map<ResourceLocation, String> good, Map<ResourceLocation, String> bad) {}

    private static volatile Known server = Known.NOTHING, client = Known.NOTHING;
    /** The last reload has changed nothing. */
    private static volatile boolean kept;

    public static List<PreparableReloadListener> listeners() {
        return List.of(new Machines());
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
        return id != null && server.files.containsKey(id) && server.files.get(id).crane().equals(REFUSED);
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
    protected Whole prepare(ResourceManager from, ProfilerFiller profiler) {
        return check(folder -> FileToIdConverter.json(folder).listMatchingResources(from));
    }

    /** What the server goes by now. */
    static Whole inForce() {
        return new Whole(server, MachineGuns.FILES.now(), MachineDrive.FILES.now(), List.of());
    }

    /** The files of a folder, by their whole paths. */
    interface Folders {
        Map<ResourceLocation, Resource> of(String folder);
    }

    /** Reads and checks all files, and changes nothing. What is no good is left out and named among the faults. */
    static Whole check(Folders from) {
        return check(texts(from, "machines", NeutronMachinesPayload.MOST_LETTERS), texts(from, "machine_moves", NeutronMachinesPayload.MOST_LETTERS_OF_MOVES),
            texts(from, "machine_cranes", NeutronMachinesPayload.MOST_LETTERS_OF_CRANE), texts(from, MachineGuns.FILES.folder(), MOST_BYTES), texts(from, MachineDrive.FILES.folder(), MOST_BYTES));
    }

    private static Whole check(Texts machines, Texts moves, Texts cranes, Texts guns, Texts drives) {
        List<String> faults = new ArrayList<>();
        List.of(machines, moves, cranes).forEach(texts -> texts.bad.forEach((id, wrong) -> faults.add(wrong)));
        Map<ResourceLocation, Files> files = new TreeMap<>();
        Map<ResourceLocation, Machine> all = new HashMap<>();
        Map<ResourceLocation, MachineMoves> does = new HashMap<>();
        Map<ResourceLocation, MachineCrane> lifts = new HashMap<>();
        for (Map.Entry<ResourceLocation, String> one : machines.good.entrySet()) {
            ResourceLocation id = one.getKey();
            if (files.size() >= NeutronMachinesPayload.MOST) {
                faults.add("machine " + id + ": there are more than " + NeutronMachinesPayload.MOST);
                continue;
            }
            boolean lifted = cranes.good.containsKey(id) || cranes.bad.containsKey(id);
            Files now = new Files(one.getValue(), moves.good.getOrDefault(id, ""), !lifted ? "" : cranes.good.getOrDefault(id, REFUSED));
            if (now.equals(server.files.get(id)) && server.machines.containsKey(id)) {      // the same as before: what stands on it need not even notice
                files.put(id, now);
                all.put(id, server.machines.get(id));
                put(does, id, server.moves.get(id));
                put(lifts, id, server.cranes.get(id));
                if (now.crane().equals(REFUSED)) {
                    faults.add("the crane of " + id + " still cannot be used");
                }
                continue;
            }
            Machine machine = part(faults, "machine " + id, () -> machine(id, now.machine()));
            if (machine == null) {
                continue;
            }
            MachineMoves own = now.moves().isEmpty() ? null : part(faults, "the moves of " + id, () -> moves(machine, now.moves()));
            MachineCrane crane = now.crane().isEmpty() || now.crane().equals(REFUSED) ? null : part(faults, "the crane of " + id, () -> crane(machine, own, now.crane()));
            files.put(id, new Files(now.machine(), own == null ? "" : now.moves(), lifted && crane == null ? REFUSED : now.crane()));
            all.put(id, machine);
            put(does, id, own);
            put(lifts, id, crane);
        }
        for (Map.Entry<String, Texts> own : Map.of("the moves of ", moves, "the crane of ", cranes).entrySet()) {
            own.getValue().good.keySet().stream().filter(id -> !machines.good.containsKey(id)).forEach(id -> faults.add(own.getKey() + id + " belongs to no machine"));
        }
        ServerFiles.Checked<MachineGuns> shoots = MachineGuns.FILES.check(guns, all, does);
        ServerFiles.Checked<MachineDrive> turns = MachineDrive.FILES.check(drives, all, does);
        faults.addAll(shoots.faults());
        faults.addAll(turns.faults());
        return new Whole(new Known(Map.copyOf(files), Map.copyOf(all), Map.copyOf(does), Map.copyOf(lifts)), shoots, turns, List.copyOf(faults));
    }

    private static <T> void put(Map<ResourceLocation, T> to, ResourceLocation id, @Nullable T one) {
        if (one != null) {
            to.put(id, one);
        }
    }

    private interface Reads<T> {
        T read();
    }

    /** Null if it is no good, and then its fault is noted. */
    private static <T> @Nullable T part(List<String> faults, String name, Reads<T> read) {
        try {
            return read.read();
        } catch (JsonParseException | IllegalStateException e) {
            faults.add(name + " cannot be used: " + e.getMessage());
            return null;
        }
    }

    private static Texts texts(Folders from, String folder, int most) {
        FileToIdConverter files = FileToIdConverter.json(folder);
        Map<ResourceLocation, String> good = new TreeMap<>(), bad = new TreeMap<>();
        for (var file : from.of(folder).entrySet()) {
            ResourceLocation id = files.fileToId(file.getKey());
            try (var in = file.getValue().open()) {
                byte[] raw = in.readNBytes(MOST_BYTES + 1);
                if (raw.length > MOST_BYTES) {
                    throw new JsonParseException("it is longer than " + MOST_BYTES + " bytes");
                }
                String text = json(new String(raw, StandardCharsets.UTF_8)).toString();
                if (text.length() > most) {
                    throw new JsonParseException("it has " + text.length() + " letters, more than " + most);
                }
                good.put(id, text);
            } catch (IOException | JsonParseException | IllegalStateException e) {
                bad.put(id, file.getKey() + " cannot be used: " + e.getMessage());
            }
        }
        return new Texts(good, bad);
    }

    @Override
    protected void apply(Whole next, ResourceManager from, ProfilerFiller profiler) {
        exchange(next, ServerLifecycleHooks.getCurrentServer() != null);
    }

    /** Takes over the new set, all of it at once. False if it stays as it is, because a server runs and something is wrong with the new one. */
    static boolean exchange(Whole next, boolean running) {
        kept = running && !next.good();
        if (kept) {
            LOG.error("all machines stay as they are, for something is wrong with the new files: {}", String.join("; ", next.faults));
            return false;
        }
        next.faults.forEach(LOG::error);
        server = next.known;
        MachineGuns.FILES.take(next.guns);
        MachineDrive.FILES.take(next.drives);
        return true;
    }

    /** Server only: one more until the next reload, for tests. `moves` may be empty. Players who are here already do not hear of it. */
    public static void learn(ResourceLocation id, String machine, String moves) {
        learn(id, machine, moves, "", true);
    }

    /** The same for a machine with a crane, whose file may be empty. As a reload does it while a server is `running`, or as when a world is opened. Returns whether it is used. */
    public static boolean learn(ResourceLocation id, String machine, String moves, String crane, boolean running) {
        Map<ResourceLocation, String> machines = new TreeMap<>(), does = new TreeMap<>(), lifts = new TreeMap<>(), bad = new TreeMap<>();
        server.files.forEach((other, files) -> {
            machines.put(other, files.machine());
            if (!files.moves().isEmpty()) {
                does.put(other, files.moves());
            }
            if (!files.crane().isEmpty()) {
                (files.crane().equals(REFUSED) ? bad : lifts).put(other, files.crane());
            }
        });
        machines.put(id, machine);
        does.remove(id);
        lifts.remove(id);
        bad.remove(id);
        if (!moves.isEmpty()) {
            does.put(id, moves);
        }
        if (!crane.isEmpty()) {
            lifts.put(id, crane);
        }
        Texts none = new Texts(Map.of(), Map.of());
        Whole next = check(new Texts(machines, Map.of()), new Texts(does, Map.of()), new Texts(lifts, bad), none, none);
        List<String> own = next.faults.stream().filter(fault -> fault.contains(id.toString())).toList();       // what was wrong with others before is no reason
        return exchange(new Whole(next.known, MachineGuns.FILES.now(), MachineDrive.FILES.now(), own), running);
    }

    public static void onDatapackSync(OnDatapackSyncEvent event) {
        if (event.getPlayer() == null && kept) {
            return;     // everybody knows it already
        }
        var all = NeutronMachinesPayload.all(server.files);
        event.getRelevantPlayers().forEach(player -> all.forEach(one -> PacketDistributor.sendToPlayer(player, one)));
        if (event.getPlayer() == null) {     // a reload: those who are here already have seen the feet, and hear of them anew behind the files
            event.getPlayerList().getServer().getAllLevels().forEach(level -> MachineFeet.of(level).forEach(MachineFootEntity::tellAgain));
        }
    }

    /** On a client. Returns whether the machines are others now. */
    public static boolean accept(NeutronMachinesPayload one) {
        Map<ResourceLocation, Files> all = ARRIVING.take(one);
        if (all != null) {
            client = known(all, client);
        }
        return all != null;
    }

    /** The server has stopped, and its last save is done. The next world brings files of its own. */
    public static void forgetServer() {
        exchange(new Whole(Known.NOTHING, ServerFiles.Checked.nothing(), ServerFiles.Checked.nothing(), List.of()), false);
    }

    /** The player leaves the server. */
    public static void forget() {
        client = Known.NOTHING;
        ARRIVING.clear();
    }

    /** What a server has sent has been checked there. A machine whose files are the same as before stays the same object. */
    private static Known known(Map<ResourceLocation, Files> texts, Known before) {
        Map<ResourceLocation, Machine> machines = new HashMap<>();
        Map<ResourceLocation, MachineMoves> moves = new HashMap<>();
        Map<ResourceLocation, MachineCrane> cranes = new HashMap<>();
        List<String> faults = new ArrayList<>();
        texts.forEach((id, text) -> {
            boolean same = text.equals(before.files.get(id));
            Machine machine = same ? before.machines.get(id) : part(faults, "machine " + id, () -> machine(id, text.machine()));
            if (machine != null) {
                MachineMoves own = same ? before.moves.get(id) : text.moves().isEmpty() ? null : part(faults, "the moves of " + id, () -> moves(machine, text.moves()));
                machines.put(id, machine);
                put(moves, id, own);
                put(cranes, id, same ? before.cranes.get(id) : text.crane().isEmpty() || text.crane().equals(REFUSED) ? null : part(faults, "the crane of " + id, () -> crane(machine, own, text.crane())));
            }
        });
        faults.forEach(LOG::error);
        return new Known(texts, Map.copyOf(machines), Map.copyOf(moves), Map.copyOf(cranes));
    }

    private static Machine machine(ResourceLocation id, String text) {
        return Machine.read(id.toString(), json(text).getAsJsonObject());
    }

    private static MachineMoves moves(Machine machine, String text) {
        return MachineMoves.read(machine, json(text).getAsJsonObject());
    }

    private static MachineCrane crane(Machine machine, @Nullable MachineMoves moves, String text) {
        return MachineCrane.read(machine, moves, json(text).getAsJsonObject());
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
