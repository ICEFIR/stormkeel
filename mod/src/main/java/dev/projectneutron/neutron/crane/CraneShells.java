package dev.projectneutron.neutron.crane;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

/**
 * Which shells lie in the field of a crane, and where. They are entries and no bodies: a shell moves only when somebody takes it from the list
 * and puts it back elsewhere. No two of them lie in one place. The order is that of their numbers, the same on every computer.
 */
public final class CraneShells {
    /** More would be a magazine, and that only counts. */
    public static final int MOST = 256;

    /**
     * @param id   its number, never given twice
     * @param kind what sort of shell, by name
     */
    public record Shell(int id, String kind, double x, double y, double z) {}

    private final double longHalf, roundHalf;
    private final Map<Integer, Shell> all = new TreeMap<>();
    private int next = 1;

    /** @param longHalf half the length of a shell, `roundHalf`: half its thickness */
    public CraneShells(double longHalf, double roundHalf) {
        if (!(longHalf > 0 && roundHalf > 0 && longHalf <= 100 && roundHalf <= 100)) {
            throw new IllegalArgumentException("a shell of " + longHalf + " by " + roundHalf);
        }
        this.longHalf = longHalf;
        this.roundHalf = roundHalf;
    }

    double roundHalf() {
        return roundHalf;
    }

    /** What a shell with its middle there covers: from and to along the rails, and across. */
    double[] under(double x, double y) {
        return new double[] {x - longHalf, x + longHalf, y - roundHalf, y + roundHalf};
    }

    /** The same deck once more, to try something on it. */
    CraneShells copy() {
        CraneShells out = new CraneShells(longHalf, roundHalf);
        out.all.putAll(all);
        out.next = next;
        return out;
    }

    public Collection<Shell> all() {
        return Collections.unmodifiableCollection(all.values());
    }

    /** The one with this number; null if none lies there. */
    public Shell get(int id) {
        return all.get(id);
    }

    /** Lies there from now on. Returns its number, or 0 if there is no room for it or all numbers are given. What stands on the deck is not asked here. */
    public int put(String kind, double x, double y, double z) {
        return next < Integer.MAX_VALUE && add(new Shell(next, kind, x, y, z)) ? next++ : 0;
    }

    /** Lays one down that was taken from here before. It keeps its number. False if there is no room for it, and then it is still in the grab. */
    public boolean lay(Shell shell) {
        return shell.id < next && !all.containsKey(shell.id) && add(shell);
    }

    /** A number for a shell that does not lie here; 0 if all are given. */
    int number() {
        return next < Integer.MAX_VALUE ? next++ : 0;
    }

    /** Takes it away. Null if it is not there, for example because somebody else was quicker. */
    public Shell take(int id) {
        return all.remove(id);
    }

    private boolean add(Shell shell) {
        if (all.size() >= MOST || !sane(shell) || all.values().stream().anyMatch(other -> touch(shell, other))) {
            return false;
        }
        all.put(shell.id, shell);
        return true;
    }

    private boolean touch(Shell a, Shell b) {
        return Math.abs(a.x - b.x) < 2 * longHalf - CraneShape.TOUCH && Math.abs(a.y - b.y) < 2 * roundHalf - CraneShape.TOUCH && Math.abs(a.z - b.z) < 2 * roundHalf - CraneShape.TOUCH;
    }

    /** The highest of all shells in this rectangle but these. */
    double top(double x0, double x1, double y0, double y1, Collection<Integer> without) {
        double most = Double.NEGATIVE_INFINITY;
        for (Shell shell : all.values()) {
            if (shell.z + roundHalf > most && shell.x + longHalf > x0 + CraneShape.TOUCH && shell.x - longHalf < x1 - CraneShape.TOUCH && shell.y + roundHalf > y0 + CraneShape.TOUCH
                && shell.y - roundHalf < y1 - CraneShape.TOUCH && !without.contains(shell.id)) {
                most = shell.z + roundHalf;
            }
        }
        return most;
    }

    /** These numbers are given already, to shells that hang in a grab or lie in a tray. */
    void given(Collection<Integer> ids) {
        ids.forEach(id -> next = Math.max(next, id == Integer.MAX_VALUE ? id : id + 1));
    }

    public CompoundTag save() {
        ListTag list = new ListTag();
        for (Shell shell : all.values()) {
            list.add(write(shell));
        }
        CompoundTag out = new CompoundTag();
        out.put("shells", list);
        out.putInt("next", next);
        return out;
    }

    /**
     * Takes what makes sense; of two with one number the first. Returns the good ones that find no room, for example because shells of this kind
     * are longer now than when they were laid down. They are not lost: whoever calls this keeps them.
     */
    public List<Shell> load(CompoundTag from) {
        all.clear();
        next = Math.max(1, from.getInt("next"));
        List<Shell> homeless = new ArrayList<>();
        Set<Integer> known = new HashSet<>();
        for (Tag one : from.getList("shells", Tag.TAG_COMPOUND)) {
            Shell shell = read((CompoundTag) one);
            if (shell != null && known.add(shell.id)) {
                if (!add(shell)) {
                    homeless.add(shell);
                }
                given(List.of(shell.id));
            }
        }
        return homeless;
    }

    static CompoundTag write(Shell shell) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("id", shell.id);
        tag.putString("kind", shell.kind);
        tag.putDouble("x", shell.x);
        tag.putDouble("y", shell.y);
        tag.putDouble("z", shell.z);
        return tag;
    }

    /** Null if it is damaged. A missing place, read as 0, would take that of a real one. */
    static @Nullable Shell read(CompoundTag tag) {
        Shell shell = new Shell(tag.getInt("id"), tag.getString("kind"), tag.getDouble("x"), tag.getDouble("y"), tag.getDouble("z"));
        return Stream.of("id", "x", "y", "z").allMatch(key -> tag.contains(key, Tag.TAG_ANY_NUMERIC)) && shell.id > 0 && shell.id < Integer.MAX_VALUE && sane(shell) ? shell : null;
    }

    private static boolean sane(Shell shell) {
        return !shell.kind.isEmpty() && Math.abs(shell.x) <= 1000 && Math.abs(shell.y) <= 1000 && Math.abs(shell.z) <= 1000;
    }
}
