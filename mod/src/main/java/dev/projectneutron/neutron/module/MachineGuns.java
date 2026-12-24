package dev.projectneutron.neutron.module;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import dev.projectneutron.neutron.module.MachineMoves.Mark;
import dev.projectneutron.neutron.module.MachineMoves.Sequence;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * The guns of a machine, from `data/<namespace>/machine_guns/<name>.json`: which mark of a sequence loads each and which one fires it. Only the
 * server reads this. The sequence file, which films read too, knows nothing of guns; it only has marks.
 *
 * <pre>{"port": {"make": 1, "shell": 1, "breech": "breech port", "muzzle": "muzzle port", "loaded": "shells are in", "fired": "port fires"}}</pre>
 *
 * <p>`make` and `shell` are numbers of `munitions.toml`. The bore runs from one point of the part file to the other.
 */
public record MachineGuns(List<Gun> guns) {
    public static final MachineGuns NONE = new MachineGuns(List.of());

    /** @param loaded the server mark at which its shell is in, `fired`: the one at which it goes off */
    public record Gun(String name, int make, int shell, Machine.Point breech, Machine.Point muzzle, String loaded, String fired) {
        /** So far before the mouth a round starts, outside every box of the machine. */
        private static final float CLEAR = 0.25f;

        /** Where a round starts and where to, one block long. `places` are those of all parts, and it counts from where they do. */
        public Bore bore(Matrix4f[] places) {
            Vector3f mouth = places[muzzle.part()].transformPosition(new Vector3f(muzzle.at())), way = new Vector3f(mouth).sub(places[breech.part()].transformPosition(new Vector3f(breech.at()))).normalize();
            return new Bore(mouth.add(new Vector3f(way).mul(CLEAR)), way);
        }
    }

    public record Bore(Vector3f start, Vector3f way) {}

    /** Refuses, by name, what could never be loaded or fired. */
    static MachineGuns read(Machine machine, @Nullable MachineMoves moves, JsonObject json) {
        MachineGuns guns = new MachineGuns(json.entrySet().stream().map(e -> gun(machine, moves, e.getKey(), e.getValue().getAsJsonObject())).toList());
        for (Sequence s : moves == null ? List.<Sequence>of() : moves.sequences().values()) {
            guns.once(machine, moves, s);
        }
        return guns;
    }

    /** While a sequence runs, one that waits for it included, a gun is loaded or fired, and that once. Otherwise a shell could go into a full gun, or into one whose shot is still to come. */
    private void once(Machine machine, MachineMoves moves, Sequence s) {
        for (Gun gun : guns) {
            int count = 0;
            for (Sequence run = s; run != null; run = moves.host(run.name())) {
                count += (has(run, gun.loaded) ? 1 : 0) + (has(run, gun.fired) ? 1 : 0);
            }
            check(count <= 1, machine, gun.name + " would be loaded or fired more than once while " + s.name() + " runs");
        }
    }

    private static final Set<String> FIELDS = Set.of("make", "shell", "breech", "muzzle", "loaded", "fired");

    private static Gun gun(Machine machine, @Nullable MachineMoves moves, String name, JsonObject row) {
        check(row.keySet().equals(FIELDS), machine, name + " needs " + new TreeSet<>(FIELDS) + " and has " + new TreeSet<>(row.keySet()));
        Gun gun = new Gun(name, number(machine, name, row.get("make")), number(machine, name, row.get("shell")), point(machine, row.get("breech")), point(machine, row.get("muzzle")), mark(machine, moves, row.get("loaded")), mark(machine, moves, row.get("fired")));
        check(!gun.loaded.equals(gun.fired), machine, name + " is loaded and fired by one mark");
        check(gun.breech.part() == gun.muzzle.part() && gun.breech.at().distance(gun.muzzle.at()) > 1e-2, machine, name + " needs a breech and a muzzle apart from each other on one part");
        return gun;
    }

    /** The simulation takes both numbers in one byte each. */
    private static int number(Machine machine, String gun, JsonElement e) {
        boolean whole = e instanceof JsonPrimitive p && p.isNumber() && p.getAsBigDecimal().stripTrailingZeros().scale() <= 0;      // before it is rounded to anything
        check(whole && e.getAsBigDecimal().compareTo(BigDecimal.ONE) >= 0 && e.getAsBigDecimal().compareTo(BigDecimal.valueOf(255)) <= 0, machine, gun + " has " + e + ", which is no number of munitions.toml: they are whole and go from 1 to 255");
        return e.getAsInt();
    }

    private static Machine.Point point(Machine machine, JsonElement name) {
        Machine.Point point = machine.points().get(name.getAsString());
        check(point != null, machine, "there is no point " + name);
        return point;
    }

    private static String mark(Machine machine, @Nullable MachineMoves moves, JsonElement name) {
        check(moves != null && moves.sequences().values().stream().anyMatch(s -> has(s, name.getAsString())), machine, "no sequence has a mark for the server called " + name);
        return name.getAsString();
    }

    private static void check(boolean right, Machine machine, String wrong) {
        if (!right) {
            throw new JsonParseException("the guns of " + machine.id() + ": " + wrong);
        }
    }

    private static boolean has(Sequence s, String mark) {
        return s.marks().stream().filter(Mark::server).anyMatch(m -> m.name().equals(mark));
    }

    /** Why this sequence may not start as the guns are, for a log or a player; null if it may. `loaded`: the names of those that are. */
    public @Nullable String hinders(@Nullable Sequence s, Set<String> loaded) {
        if (s == null) {
            return null;
        }
        List<Gun> fires = guns.stream().filter(gun -> has(s, gun.fired)).toList();
        if (!fires.isEmpty() && fires.stream().noneMatch(gun -> loaded.contains(gun.name))) {
            return "no gun is loaded";
        }
        return guns.stream().filter(gun -> has(s, gun.loaded) && loaded.contains(gun.name)).findFirst().map(gun -> gun.name + " is loaded already").orElse(null);
    }

    boolean fires(@Nullable Sequence s) {
        return s != null && guns.stream().anyMatch(gun -> has(s, gun.fired));
    }

    static final ServerFiles<MachineGuns> FILES = new ServerFiles<>("machine_guns", MachineGuns::read, NONE);

    /** For tests, see {@link ServerFiles#learn}. */
    public static void learn(ResourceLocation id, String json) {
        FILES.learn(id, json);
    }
}
