package dev.projectneutron.neutron.module;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import dev.projectneutron.neutron.module.MachineMoves.Hold;
import dev.projectneutron.neutron.module.MachineMoves.Load;
import dev.projectneutron.neutron.module.MachineMoves.Sequence;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * The racks of a machine, from `data/<namespace>/machine_racks/<name>.json`: which mark of a sequence fills each and which one empties it. A rack is
 * full or empty, nothing in between. Only the server reads this.
 *
 * <pre>{"deck": {"filled": "shells are set down", "emptied": "shells are taken"}}</pre>
 *
 * <p>In a full rack lies what the sequence that empties it carries from its first tick on, where it picks it up.
 */
public record MachineRacks(List<Rack> racks) {
    static final MachineRacks NONE = new MachineRacks(List.of());
    static final ServerFiles<MachineRacks> FILES = new ServerFiles<>("machine_racks", MachineRacks::read, NONE);

    /**
     * @param filled  the server mark from which on it is full, `emptied`: the one from which on it is empty
     * @param filler  the sequence that has the first one, `emptier`: that with the second
     */
    public record Rack(String name, String filled, String emptied, String filler, String emptier) {}

    /** Refuses, by name, what could never be filled or emptied, or would lose, double or move what lies there. */
    static MachineRacks read(Machine machine, @Nullable MachineMoves moves, JsonObject json) {
        if (moves == null) {
            throw new JsonParseException("racks need a machine that has sequences");
        }
        List<Rack> racks = json.entrySet().stream().map(e -> rack(machine, moves, e.getKey(), e.getValue().getAsJsonObject())).toList();
        Set<String> taken = new HashSet<>();
        List<Hold> places = new ArrayList<>();
        for (Rack rack : racks) {      // otherwise one shell could lie in two racks
            check(taken.add(rack.filler) && taken.add(rack.emptier), rack.name + " shares a sequence with another rack");
            for (Load load : lying(moves, rack.emptier)) {
                Hold lies = load.holds().getFirst();
                check(places.stream().noneMatch(other -> same(other, lies)), rack.name + " shares a place with another rack");
                places.add(lies);
            }
        }
        return new MachineRacks(racks);
    }

    private static Rack rack(Machine machine, MachineMoves moves, String name, JsonObject row) {
        check(row.keySet().equals(Set.of("filled", "emptied")), name + " says when it is \"filled\" and \"emptied\" and nothing else, not " + row.keySet());
        Sequence fills = with(moves, name, row.get("filled")), empties = with(moves, name, row.get("emptied"));
        Rack rack = new Rack(name, row.get("filled").getAsString(), row.get("emptied").getAsString(), fills.name(), empties.name());
        for (Sequence s : moves.sequences().values()) {
            int count = 0;
            for (Sequence run = s; run != null; run = moves.host(run.name())) {
                count += (run.tells(rack.filled) ? 1 : 0) + (run.tells(rack.emptied) ? 1 : 0);
            }
            check(count <= 1, name + " would be filled or emptied more than once while " + s.name() + " runs");
        }
        List<Load> there = lying(moves, empties.name()), brought = moves.loads().getOrDefault(fills.name(), List.of());
        check(!there.isEmpty(), empties.name() + " empties " + name + ", but carries nothing from its first tick on");
        int filled = at(fills, rack.filled), emptied = at(empties, rack.emptied);
        List<Load> left = new ArrayList<>(brought.stream().filter(b -> b.holds().getLast().by() >= 0).toList());
        for (Load load : there) {
            String thing = machine.things().get(load.thing()).name();
            Hold lies = load.holds().getFirst();
            check(there.stream().filter(other -> same(other.holds().getFirst(), lies)).count() == 1, "two things lie in one place of " + name);
            check(load.holds().size() > 1 && load.holds().get(1).by() >= 0 && load.holds().get(1).by() != lies.by() && load.holds().get(1).at() <= emptied, thing + " still lies in " + name + " when that is empty");
            check(load.holds().stream().allMatch(hold -> hold.by() >= 0 || hold.at() >= emptied), thing + " is gone before " + name + " is empty");
            check(moves.loads().entrySet().stream().allMatch(e -> e.getKey().equals(empties.name()) || e.getValue().stream().noneMatch(l -> l.thing() == load.thing())), thing + " lies in " + name + ", so only " + empties.name() + " may carry it");
            Load bringing = left.stream().filter(b -> b.holds().getLast().at() <= filled && same(b.holds().getLast(), lies) && machine.things().get(b.thing()).mesh().equals(machine.things().get(load.thing()).mesh())).findFirst().orElse(null);
            check(left.remove(bringing),
                fills.name() + " fills " + name + ", but has set down nothing that looks like " + thing + " and lies in its place by then");
        }
        check(left.isEmpty(), fills.name() + " leaves more behind than lies in " + name);
        return rack;
    }

    /** The one sequence with this server mark. */
    private static Sequence with(MachineMoves moves, String rack, JsonElement mark) {
        List<Sequence> all = moves.sequences().values().stream().filter(s -> s.tells(mark.getAsString())).toList();
        check(all.size() == 1, rack + " needs one sequence with a mark for the server called " + mark + ", and there are " + all.size());
        return all.getFirst();
    }

    private static int at(Sequence s, String mark) {
        return s.marks().stream().filter(m -> m.server() && m.name().equals(mark)).findFirst().orElseThrow().at();
    }

    private static void check(boolean right, String wrong) {
        if (!right) {
            throw new JsonParseException(wrong);
        }
    }

    /** What lies in the rack that this sequence empties, first of all its holders the one that has it there. Nothing if there is no such sequence. */
    static List<Load> lying(MachineMoves moves, String emptier) {
        return moves.loads().getOrDefault(emptier, List.of()).stream().filter(load -> load.holds().getFirst().at() == 0).toList();
    }

    /** Whether two things are held at the same place. */
    static boolean same(Hold a, Hold b) {
        return a.by() == b.by() && a.way().equals(b.way(), MachineMoves.STILL);
    }

    /** Why this sequence may not start as the racks are, for a log or a player; null if it may. `full`: the names of those that are. */
    @Nullable String hinders(@Nullable Sequence s, Set<String> full) {
        for (Rack rack : s == null ? List.<Rack>of() : racks) {
            if (s.tells(rack.emptied) && !full.contains(rack.name)) {
                return rack.name + " is empty";
            }
            if (s.tells(rack.filled) && full.contains(rack.name)) {
                return rack.name + " is full already";
            }
        }
        return null;
    }

    /** What the mark does to them. True if anything. */
    boolean passed(String mark, Set<String> full) {
        boolean changed = false;
        for (Rack rack : racks) {
            changed |= rack.filled.equals(mark) ? full.add(rack.name) : rack.emptied.equals(mark) && full.remove(rack.name);
        }
        return changed;
    }

    /** The sequences that empty those that are full. That is all a player needs in order to see what lies there. */
    List<String> emptiers(Set<String> full) {
        return racks.stream().filter(rack -> full.contains(rack.name)).map(Rack::emptier).toList();
    }

    /** For tests, see {@link ServerFiles#learn}. */
    public static void learn(ResourceLocation id, String json) {
        FILES.learn(id, json);
    }
}
