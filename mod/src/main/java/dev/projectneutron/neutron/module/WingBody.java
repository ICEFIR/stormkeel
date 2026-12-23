package dev.projectneutron.neutron.module;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * What a wing wants of the spaces around it. What it has, only the spaces themselves say: {@link #work} makes them match, a few at a
 * time, and it counts as done only once every one has been looked at and found right.
 *
 * <p>A space turns solid only when nobody is inside, and stops being solid only when nobody stands on it. The others do not wait for it.
 */
final class WingBody {
    /** One part in one space. */
    record Space(BlockPos at, int part) {}

    private static final int BITS = 6, HALF = 1 << BITS - 1, MASK = (1 << BITS) - 1;
    private static final double UNDER = 0.1;   // so far below somebody a surface still carries them

    private final BlockPos foot;
    private final Set<Part> wing;   // the drum and the blades meet at the hinges
    private Map<Space, Fill> wants = Map.of();
    private final Map<Space, Boolean> leaving = new HashMap<>();   // no longer wanted, and not yet seen empty; true: broken, it goes whoever stands on it
    private Deque<Space> todo = new ArrayDeque<>();
    private final Set<Space> missing = new LinkedHashSet<>();   // could not be done yet
    private boolean proven;
    private boolean again;   // what is to be done was in the way before
    private @Nullable BlockPos blocked;

    WingBody(BlockPos foot) {
        this.foot = foot;
        this.wing = Set.of(new Part(foot, WingShape.DRUM), new Part(foot, WingShape.UPPER), new Part(foot, WingShape.LOWER));
    }

    private Part part(Space space) {
        return new Part(foot, space.part());
    }

    boolean wants(BlockPos at, int part) {
        return wants.containsKey(new Space(at, part));
    }

    /** Whether it has a use for a space: it wants it, or will leave it in good order. */
    boolean owns(BlockPos at, int part) {
        return wants(at, part) || leaving.containsKey(new Space(at, part));
    }

    /** All spaces it may have something in. */
    Stream<BlockPos> everywhere() {
        return Stream.concat(wants.keySet().stream(), leaving.keySet().stream()).map(Space::at).distinct();
    }

    /** Sets what should stand from now on; if something was `broken` off, that does not wait for anybody. */
    void want(Map<Space, Fill> next, boolean broken) {
        wants.keySet().forEach(space -> leaving.put(space, broken));
        leaving.keySet().removeAll(next.keySet());
        wants = next;
        todo = new ArrayDeque<>(Stream.concat(leaving.keySet().stream(), next.keySet().stream()).sorted(Comparator.comparingDouble((Space s) -> s.at().distSqr(foot)).thenComparing(Space::at).thenComparingInt(Space::part)).toList());
        missing.clear();
        blocked = null;
        proven = false;
        again = false;
    }

    /** Leaves out what already is as it should be, so that only changes wait for their turn. */
    void look(Site site) {
        todo.removeIf(space -> right(site, space));
    }

    private boolean right(Site site, Space space) {
        Fill want = wants.get(space);
        if (want != null) {
            return stands(site, space, want);
        }
        return site.loaded(space.at()) && there(site, space) == null && (leaving.remove(space) != null || true);
    }

    /** How many spaces are still to be done. */
    int open() {
        return todo.size();
    }

    /** Whether changes are still to be done that were not tried before. */
    boolean changing() {
        return !todo.isEmpty() && !again;
    }

    /** Whether everything stands as it should: found so, not assumed. */
    boolean done() {
        return todo.isEmpty() && missing.isEmpty() && proven;
    }

    /** What keeps a space from being filled or given up: the space, or the one who is there. */
    @Nullable BlockPos blocked() {
        return blocked;
    }

    /** Something took one of its spaces: look again. */
    void lost() {
        proven = false;
    }

    /** `down`: which way people fall, as seen from the ship. */
    void work(Site site, int spaces, List<AABB> creatures, Vec3 down) {
        for (int i = 0; i < spaces && !todo.isEmpty(); i++) {
            step(site, todo.poll(), creatures, down);
        }
        if (todo.isEmpty() && !proven) {
            Stream.concat(wants.keySet().stream(), List.copyOf(leaving.keySet()).stream()).filter(space -> !missing.contains(space) && !right(site, space)).forEach(todo::add);
            proven = todo.isEmpty();
        }
    }

    /** Tries again what could not be done. */
    void retry() {
        if (todo.isEmpty() && !missing.isEmpty()) {
            todo.addAll(missing);
            again = true;
            missing.clear();
            blocked = null;
            proven = false;
        }
    }

    private @Nullable Fill there(Site site, Space space) {
        Fills body = site.at(foot, space.at());
        return body == null ? null : body.of(part(space));
    }

    /** Whether a space holds the best that can be had there. */
    private boolean stands(Site site, Space space, Fill want) {
        Fill now = there(site, space);
        if (want.equals(now)) {
            return true;
        }
        if (!site.loaded(space.at()) || site.free(space.at(), part(space), want, wing)) {
            return false;
        }
        for (Fill less : want.lesser()) {
            if (less == null ? now == null : less.equals(now)) {
                return true;
            }
            if (less != null && site.free(space.at(), part(space), less, wing)) {
                return false;
            }
        }
        return false;
    }

    private void step(Site site, Space space, List<AABB> creatures, Vec3 down) {
        Fill want = wants.get(space);
        if (!site.loaded(space.at())) {
            miss(space, space.at());
        } else if (want == null) {
            if (change(site, space, null, leaving.get(space) ? List.of() : creatures, down)) {
                leaving.remove(space);
            }
        } else if (site.free(space.at(), part(space), want, wing)) {
            change(site, space, want, creatures, down);
        } else {
            for (Fill less : want.lesser()) {
                if (less == null || site.free(space.at(), part(space), less, wing)) {
                    change(site, space, less, creatures, down);
                    return;
                }
            }
            miss(space, space.at());
        }
    }

    /** Gives a space other cells, or none, unless somebody would fall or be caught. */
    private boolean change(Site site, Space space, @Nullable Fill to, List<AABB> creatures, Vec3 down) {
        Fill now = there(site, space);
        long before = now == null ? 0 : now.solid(), after = to == null ? 0 : to.solid();
        BlockPos someone = someone(space.at(), before & ~after, creatures, down);
        if (someone == null) {
            someone = someone(space.at(), after & ~before, creatures, null);
        }
        if (someone != null) {
            miss(space, someone);
            return false;
        }
        if (to == null) {
            site.take(space.at(), part(space));
        } else {
            site.put(space.at(), part(space), to, wing);
        }
        return true;
    }

    private void miss(Space space, BlockPos why) {
        missing.add(space);
        if (blocked == null) {
            blocked = why;
        }
    }

    /** Who stands on these cells, or, without `down`, is inside them. */
    private static @Nullable BlockPos someone(BlockPos at, long cells, List<AABB> creatures, @Nullable Vec3 down) {
        if (cells == 0 || creatures.isEmpty()) {
            return null;
        }
        for (AABB creature : creatures) {
            AABB felt = down == null ? creature.deflate(1e-3) : creature.expandTowards(down.scale(UNDER));
            if (felt.intersects(new AABB(at)) && Fill.shape(cells).toAabbs().stream().anyMatch(box -> box.move(at).intersects(felt))) {
                return BlockPos.containing(creature.getCenter());
            }
        }
        return null;
    }

    /** Who stands on what would have to go for the wing to have only this. */
    @Nullable BlockPos rider(Site site, Map<Space, Fill> next, List<AABB> creatures, Vec3 down) {
        for (Space space : creatures.isEmpty() ? Set.<Space>of() : wants.keySet()) {
            Fill now = there(site, space), then = next.get(space);
            BlockPos someone = now == null ? null : someone(space.at(), now.solid() & ~(then == null ? 0 : then.solid()), creatures, down);
            if (someone != null) {
                return someone;
            }
        }
        return null;
    }

    /** The first space that the wing would need for this and cannot have. */
    @Nullable BlockPos taken(Site site, Map<Space, Fill> next) {
        return next.entrySet().stream().filter(e -> e.getValue().needed() && !site.free(e.getKey().at(), part(e.getKey()), e.getValue(), wing)).map(e -> e.getKey().at()).min(Comparator.naturalOrder()).orElse(null);
    }

    /** Keeps these spaces free at once, so that nobody else can be promised them. */
    void claimNow(Site site, Set<Space> spaces) {
        for (Space space : spaces) {
            Fill now = there(site, space), want = wants.get(space);
            site.put(space.at(), part(space), now == null ? want.claim() : now.claiming(want), wing);
        }
        site.work().charge(spaces.size());
    }

    // As seen from the foot. Only what it leaves has to be saved: what it wants follows from how it stands.
    void save(CompoundTag tag) {
        tag.putIntArray("leaving", leaving.entrySet().stream().mapToInt(e -> {
            Space space = e.getKey();
            BlockPos at = space.at().subtract(foot);
            return at.getX() + HALF | at.getY() + HALF << BITS | at.getZ() + HALF << 2 * BITS | space.part() << 3 * BITS | (e.getValue() ? 1 << 3 * BITS + 2 : 0);
        }).sorted().toArray());
    }

    void load(CompoundTag tag, Lie before, Lie now) {
        wants = Map.of();
        leaving.clear();
        for (int s : tag.getIntArray("leaving")) {
            leaving.put(new Space(foot.offset(now.from(before, new BlockPos((s & MASK) - HALF, (s >> BITS & MASK) - HALF, (s >> 2 * BITS & MASK) - HALF))), s >>> 3 * BITS & 3), (s >>> 3 * BITS + 2 & 1) != 0);
        }
    }
}
