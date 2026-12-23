package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

/**
 * The rules for plates between two edges: where one may stand, what holds it, and how it is set down and taken away. `from` is always a
 * place of the ship or the ground that the plate belongs to; what lies on another one is never read as part of it.
 */
public final class Plates {
    public static final double LONGEST = 16, WIDEST = 8, DIAGONAL = Math.sqrt(LONGEST * LONGEST + WIDEST * WIDEST);
    /** In degrees, about the diagonal of a twisted plate. */
    static final double SHARPEST = 75;
    private static final double PLAY = 0.03, TOUCH = 0.07;
    /** For people hardly any: whoever stands in a block, however little, falls through it. */
    private static final double GRAZE = 1e-5;
    /** So many plates are asked at most when a hold is looked for. */
    public static final int ASKED = 64;
    /** So many parts of modules may lie in a space with a plate in it. */
    static final int MEET = 12;
    /** Points at which an end is tried. */
    private static final int TRIED = 32;
    /** How far a player reaches to set or break one. */
    public static final double REACH = 24;
    /** So far from a block the nearest space of a plate may be that it holds: the end itself may lie in blocks altogether. */
    private static final int BESIDE = 2;
    /** Ticks until a plate is looked at again of which a part, or something that may hold it, is not loaded. */
    static final int AGAIN = 100;

    /** A plate in the places of its level, and the space that keeps it. */
    public record Kept(BlockPos keeper, Plate plate) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Kept kept && kept.plate.id == plate.id && kept.keeper.equals(keeper);
        }

        @Override
        public int hashCode() {
            return plate.id;
        }

        private Part part() {
            return new Part(keeper, plate.id);
        }
    }

    /** Why a plate cannot be there, and the space in the way if there is one. */
    public record Refusal(Component why, @Nullable BlockPos at) {
        static Refusal of(String key, Object... values) {
            return new Refusal(Component.translatable("neutron.plate." + key, values), null);
        }

        static Refusal blocked(Component by, BlockPos at) {
            return new Refusal(Component.translatable("neutron.plate.in_the_way", by), at.immutable());
        }
    }

    private Plates() {}

    // --- Finding -------------------------------------------------------------------------------------

    /** The plates that have a part in these spaces, in an order that does not change. Without `from` each space is read as part of what it belongs to. */
    private static Set<Kept> in(Site site, @Nullable BlockPos from, Set<BlockPos> spaces) {
        Set<Part> known = new HashSet<>();
        Set<Kept> out = new LinkedHashSet<>();
        for (BlockPos space : spaces.stream().sorted().toList()) {
            BlockPos own = from == null ? space : from;
            Fills fills = site.at(own, space);
            for (Part part : fills == null ? Set.<Part>of() : fills.parts().keySet()) {
                if (part.number() < 0 && known.add(part) && site.keeper(own, part.owner()) instanceof PlateKeeper keeper && keeper.get(part.number()) instanceof Plate plate) {
                    out.add(new Kept(part.owner(), plate.moved(part.owner(), BlockPos.ZERO)));
                }
            }
        }
        return out;
    }

    /** The plate that a space keeps under a number, or null. */
    static @Nullable Kept kept(Site site, BlockPos from, BlockPos keeper, int number) {
        return site.keeper(from, keeper) instanceof PlateKeeper home && home.get(number) instanceof Plate plate ? new Kept(keeper, plate.moved(keeper, BlockPos.ZERO)) : null;
    }

    /** Whether an end of a plate lies on a block, or on another plate. */
    static boolean holdsAnEnd(Site site, BlockPos from, Plate plate, BlockPos block) {
        List<AABB> walls = site.wall(from, block).toAabbs().stream().map(box -> box.move(block).inflate(TOUCH)).toList();
        return IntStream.rangeClosed(1, 2).boxed().flatMap(end -> along(plate, end)).anyMatch(p -> walls.stream().anyMatch(box -> box.contains(p.x, p.y, p.z)));
    }

    static boolean holdsAnEnd(Plate plate, Plate other) {
        return leans(plate, 1, other) > 0 || leans(plate, 2, other) > 0;
    }

    private static Set<BlockPos> spaces(AABB box) {
        return BlockPos.betweenClosedStream(BlockPos.containing(box.getMinPosition()), BlockPos.containing(box.getMaxPosition())).map(BlockPos::immutable).collect(Collectors.toSet());
    }

    /** The plates with a part in or beside a box. */
    static Set<Kept> near(Site site, @Nullable BlockPos from, AABB box) {
        return in(site, from, spaces(box.inflate(1)));
    }

    public static Set<Kept> near(Level level, AABB box) {
        return near(new LevelSite(level), null, box);
    }

    /** The first plate on a line, and where it is met; both in the places of its level. */
    public record Seen(Kept kept, PlateSolid.Hit hit) {}

    public static @Nullable Seen seen(Level level, BlockPos ship, Vec3 from, Vec3 to) {
        Set<BlockPos> spaces = new HashSet<>();
        BlockGetter.traverseBlocks(from, to, spaces, (all, at) -> {
            all.add(at.immutable());
            return null;
        }, all -> all);
        Seen first = null;
        for (Kept kept : in(new LevelSite(level), ship, spaces)) {
            for (PlateSolid solid : kept.plate.solids()) {
                PlateSolid.Hit hit = solid.shot(from, to);
                if (hit != null && (first == null || hit.along() < first.hit.along())) {
                    first = new Seen(kept, hit);
                }
            }
        }
        return first;
    }

    /** The part that a player looks at in a space; null if it is not clear which, or the look meets nothing here and several are. */
    public static @Nullable Part hit(Player player, BlockPos space) {
        return hit(player, space, null);
    }

    /**
     * The one answer to whom a click in a space reaches, for ghosts, use, the wrench, picking and breaking alike: the part alone there, or the
     * one that has the small cell at the clicked point. Where several plates have that cell, it is the one whose true side is seen; if there
     * is none, nobody can tell: null. `click`: the point and side that were clicked, or null to look for them from the player's eye.
     */
    public static @Nullable Part hit(Player player, BlockPos space, @Nullable BlockHitResult click) {
        Level level = player.level();
        Fills fills = new LevelSite(level).at(space, space);
        List<Part> here = fills == null ? List.of() : fills.parts().entrySet().stream().filter(e -> e.getValue().solid() != 0).map(Map.Entry::getKey).toList();
        if (here.isEmpty() || one(here)) {
            return here.isEmpty() ? null : here.getFirst();
        }
        Vec3 eye = player.getEyePosition(), from = SubLevelAdapter.asSeenFrom(level, space, eye), to = SubLevelAdapter.asSeenFrom(level, space, eye.add(player.getLookAngle().scale(REACH)));
        BlockHitResult point = click != null ? click : Fill.shape(fills.solid(null)).clip(from, to, space);
        if (point == null) {
            return null;
        }
        long cell = Fill.cell(point.getLocation().subtract(Vec3.atLowerCornerOf(space)), point.getDirection(), fills.solid(null));
        List<Part> met = here.stream().filter(part -> (fills.of(part).solid() & cell) != 0).toList();
        if (met.isEmpty() || one(met)) {
            return met.isEmpty() ? null : met.getFirst();
        }
        Seen seen = seen(level, space, from, to);
        return seen != null && met.contains(seen.kept.part()) ? seen.kept.part() : null;
    }

    /** Whether these are one part, or all of one wing, which knows its parts itself. */
    private static boolean one(List<Part> parts) {
        return parts.size() == 1 || parts.stream().allMatch(part -> part.number() >= 0 && part.owner().equals(parts.getFirst().owner()));
    }

    // --- Room and hold -------------------------------------------------------------------------------

    /** Whether a block of the hull has this space for itself: a plate runs into it and has no cells there. */
    private static boolean hull(Site site, BlockPos from, BlockPos at) {
        return !site.wall(from, at).isEmpty();
    }

    /** Why a plate cannot be there, or nothing. `old` is the one that it takes the place of. Only reads. */
    static @Nullable Refusal refusal(Site site, BlockPos from, Plate plate, @Nullable Kept old) {
        if (plate.wrong() instanceof Refusal wrong) {
            return wrong;
        }
        AABB around = plate.around();
        for (int x = SectionPos.blockToSectionCoord(around.minX - 1); x <= SectionPos.blockToSectionCoord(around.maxX + 1); x++) {
            for (int z = SectionPos.blockToSectionCoord(around.minZ - 1); z <= SectionPos.blockToSectionCoord(around.maxZ + 1); z++) {
                if (!site.loaded(new BlockPos(16 * x, from.getY(), 16 * z))) {
                    return Refusal.of("too_far");
                }
            }
        }
        for (BlockPos at : plate.fills().keySet()) {
            if (site.state(from, at).is(Blocks.VOID_AIR)) {
                return Refusal.of("outside");
            }
        }
        Set<Kept> near = near(site, from, around);
        near.remove(old);
        if (!rests(site, from, plate, 1, near) || !rests(site, from, plate, 2, near)) {
            return Refusal.of("no_hold");
        }
        if (!sharesFace(site, from, plate, near)) {
            return Refusal.of("only_an_edge");
        }
        for (PlateSolid solid : plate.solids()) {
            for (BlockPos at : spaces(solid.around()).stream().sorted().toList()) {
                if (!end(plate, at) && site.wall(from, at).toAabbs().stream().anyMatch(box -> solid.cuts(box.move(at), PLAY))) {
                    return Refusal.blocked(site.state(from, at).getBlock().getName(), at);
                }
            }
        }
        if (near.stream().anyMatch(other -> plate.cuts(other.plate, 2 * PLAY))) {
            return Refusal.of("another_plate");
        }
        Part part = new Part(old == null ? from : old.keeper, plate.id);
        Set<Part> plates = near.stream().map(Kept::part).collect(Collectors.toSet());
        List<AABB> creatures = site.creatures(from, around.inflate(1));
        boolean room = false;
        for (Map.Entry<BlockPos, Fill> e : plate.fills().entrySet()) {   // nothing may be left out in silence
            BlockPos at = e.getKey();
            Fills there = site.at(from, at);
            if (there == null) {
                if (!hull(site, from, at) || !site.state(from, at).getFluidState().isEmpty()) {
                    return Refusal.blocked(site.state(from, at).getBlock().getName(), at);
                }
                continue;
            }
            if (!site.free(at, part, e.getValue(), plates)) {
                return Refusal.of("another_module");
            }
            if (there.parts().size() >= MEET && there.of(part) == null) {
                return Refusal.of("crowded");
            }
            if (somebody(creatures, at, e.getValue().solid() & ~there.solid(null))) {   // the cells stand out over the true side, and those are what people meet
                return Refusal.of("somebody");
            }
            room |= e.getValue().needed();
        }
        return room ? null : Refusal.of("no_room");
    }

    /** Whether a block touches one of the two ends, into which the thickness of a plate may cut. */
    private static boolean end(Plate plate, BlockPos at) {
        AABB block = new AABB(at).inflate(TOUCH);
        return along(plate, 1).anyMatch(p -> block.contains(p.x, p.y, p.z)) || along(plate, 2).anyMatch(p -> block.contains(p.x, p.y, p.z));
    }

    /** Points on one of the two ends. */
    private static Stream<Vector3d> along(Plate plate, int end) {
        Vector3d a = plate.inner[end == 1 ? 0 : 2], b = plate.inner[end == 1 ? 1 : plate.inner.length - 1];
        return IntStream.rangeClosed(0, TRIED).mapToObj(k -> new Vector3d(a).lerp(b, (double) k / TRIED));
    }

    private static boolean rests(Site site, BlockPos from, Plate plate, int end, Set<Kept> near) {
        return along(plate, end).anyMatch(p -> firm(site, from, p)) || near.stream().map(k -> k.plate.solids()).anyMatch(solids -> along(plate, end).anyMatch(p -> solids.stream().anyMatch(s -> s.holds(p.x, p.y, p.z, TOUCH))));
    }

    /** Whether a block touches this point. */
    private static boolean firm(Site site, BlockPos from, Vector3d at) {
        AABB point = new AABB(at.x, at.y, at.z, at.x, at.y, at.z).inflate(TOUCH);
        return BlockPos.betweenClosedStream(BlockPos.containing(point.getMinPosition()), BlockPos.containing(point.getMaxPosition()))
            .anyMatch(cell -> site.wall(from, cell).toAabbs().stream().anyMatch(box -> box.move(cell).intersects(point)));
    }

    /**
     * Whether one of the whole cubes that stand for a plate in a ship engine lies face to face with a block of the hull or with a cube of
     * another plate. An engine takes what hangs together by faces only; a plate that touches by an edge would come off when it next looks.
     */
    private static boolean sharesFace(Site site, BlockPos from, Plate plate, Set<Kept> near) {
        Set<BlockPos> others = new HashSet<>();
        near.stream().filter(k -> k.plate.around().inflate(1).intersects(plate.around())).forEach(k -> others.addAll(standIns(k.plate)));
        return standIns(plate).stream().filter(at -> !hull(site, from, at)).anyMatch(at -> others.contains(at) || Arrays.stream(Direction.values()).map(at::relative).anyMatch(p -> others.contains(p) || hull(site, from, p)));
    }

    /** The whole cubes that stand for a plate in a ship engine: those its middle passes through, all of them touching by their faces. */
    public static Set<BlockPos> standIns(Plate plate) {
        Set<BlockPos> out = new LinkedHashSet<>();
        for (int[] face : plate.faces()) {
            Vector3d[] in = Plate.pick(plate.inner, face), up = Plate.pick(plate.outer, face), mid = new Vector3d[in.length];
            for (int i = 0; i < in.length; i++) {
                mid[i] = new Vector3d(in[i]).lerp(up[i], 0.5);
            }
            Vector3d far = mid[mid.length - 1];
            int u = (int) Math.ceil(Math.max(mid[0].distance(mid[1]), mid[2].distance(far)) * 8), v = (int) Math.ceil(Math.max(mid[0].distance(far), mid[1].distance(mid[2])) * 8);
            BlockPos[] below = new BlockPos[u + 1];
            for (int j = 0; j <= v; j++) {
                BlockPos last = null;
                for (int i = 0; i <= u; i++) {
                    Vector3d p = new Vector3d(mid[0]).lerp(mid[1], (double) i / u).lerp(new Vector3d(far).lerp(mid[2], (double) i / u), (double) j / v);
                    BlockPos at = BlockPos.containing(p.x, p.y, p.z);
                    out.add(at);
                    walk(last, at, out);
                    walk(below[i], at, out);
                    last = below[i] = at;
                }
            }
        }
        return out;
    }

    /** Adds the spaces between two that touch only by an edge or a corner, so that the way from one to the other goes by faces. */
    private static void walk(@Nullable BlockPos from, BlockPos to, Set<BlockPos> out) {
        while (from != null && from.distManhattan(to) > 1) {
            BlockPos at = from;
            from = Arrays.stream(Direction.values()).map(at::relative).filter(next -> next.distManhattan(to) < at.distManhattan(to)).findFirst().orElseThrow();
            out.add(from);
        }
    }

    private static final class Node {
        final Kept kept;
        final boolean[] holds = new boolean[2];
        /** For each end the plates that it touches, and which of their ends it touches: bits 1 and 2. */
        final List<Map<Node, Integer>> leans = List.of(new LinkedHashMap<>(), new LinkedHashMap<>());

        Node(Kept kept) {
            this.kept = kept;
        }
    }

    /** What is known of a plate's holds. `MAYBE`: it is held if what is not loaded holds it, so it stays, and is looked at again. */
    enum Hold { SURE, MAYBE, NONE }

    /**
     * Whether both ends of a plate have a hold: a block, an end of another plate that has one itself, or a plate that has one at both its
     * ends. It begins at the blocks and goes from plate to plate, so a ring or a row that leads to no block holds nothing. A chain that
     * goes on beyond the plates that are asked counts as held there: a large hull must not cost a tick, and must never fall because a
     * search ran out.
     */
    static Hold holds(Site site, Kept kept) {
        BlockPos from = kept.keeper;
        Map<Kept, Node> nodes = new LinkedHashMap<>();
        Deque<Node> todo = new ArrayDeque<>();
        Node start = new Node(kept);
        nodes.put(kept, start);
        todo.add(start);
        boolean unsure = false;
        while (!todo.isEmpty() && !(start.holds[0] && start.holds[1])) {
            Node node = todo.poll();
            for (int end = 1; end <= 2; end++) {
                Plate plate = node.kept.plate;
                if (along(plate, end).anyMatch(p -> firm(site, from, p))) {
                    node.holds[end - 1] = true;
                    continue;
                }
                Set<BlockPos> spaces = new HashSet<>();
                along(plate, end).forEach(p -> spaces.addAll(spaces(new AABB(p.x, p.y, p.z, p.x, p.y, p.z).inflate(0.5))));
                if (spaces.stream().anyMatch(at -> hidden(site, from, at))) {
                    node.holds[end - 1] = unsure = true;
                    continue;
                }
                for (Kept other : in(site, from, spaces)) {
                    int ends = other.equals(node.kept) ? 0 : leans(plate, end, other.plate);
                    if (ends > 0 && !nodes.containsKey(other) && nodes.size() >= ASKED) {
                        node.holds[end - 1] = true;
                    } else if (ends > 0) {
                        node.leans.get(end - 1).put(nodes.computeIfAbsent(other, o -> {
                            Node made = new Node(o);
                            todo.add(made);
                            return made;
                        }), ends);
                    }
                }
            }
        }
        for (boolean more = true; more;) {
            more = false;
            for (Node node : nodes.values()) {
                for (int end = 0; end < 2; end++) {
                    if (!node.holds[end] && node.leans.get(end).entrySet().stream().anyMatch(l -> (l.getValue() & 1) != 0 && l.getKey().holds[0] || (l.getValue() & 2) != 0 && l.getKey().holds[1] || l.getKey().holds[0] && l.getKey().holds[1])) {
                        node.holds[end] = true;
                        more = true;
                    }
                }
            }
        }
        return !(start.holds[0] && start.holds[1]) ? Hold.NONE : unsure ? Hold.MAYBE : Hold.SURE;
    }

    /** Whether something may be here that cannot be asked now: the space is not loaded, or the keeper of a plate in it. */
    private static boolean hidden(Site site, BlockPos from, BlockPos at) {
        return !site.loaded(at) || site.at(from, at) instanceof Fills fills && fills.parts().entrySet().stream().anyMatch(e -> e.getKey().number() < 0 && e.getValue().solid() != 0 && !site.loaded(e.getKey().owner()));
    }

    /** Whether an end touches another plate, and there one of its ends: 0 for not at all, else 4 and the bits of its ends. */
    private static int leans(Plate plate, int end, Plate other) {
        List<PlateSolid> solids = other.solids();
        return along(plate, end).filter(p -> solids.stream().anyMatch(s -> s.holds(p.x, p.y, p.z, TOUCH))).mapToInt(p -> 4 | (off(p, other, 1) < TOUCH ? 1 : 0) | (off(p, other, 2) < TOUCH ? 2 : 0)).reduce(0, (a, b) -> a | b);
    }

    private static double off(Vector3d at, Plate plate, int end) {
        Vector3d a = plate.inner[end == 1 ? 0 : 2], way = new Vector3d(plate.inner[end == 1 ? 1 : plate.inner.length - 1]).sub(a);
        double t = way.lengthSquared() < 1e-9 ? 0 : Math.clamp(new Vector3d(at).sub(a).dot(way) / way.lengthSquared(), 0, 1);
        return way.mul(t).add(a).distance(at);
    }

    // --- Setting down and taking away ----------------------------------------------------------------

    /** Sets a plate down, or says why not. Its corners are in the places of the level. */
    public static @Nullable Refusal place(Level level, BlockPos from, Vector3d[] corners, double thick, BlockState look) {
        LevelSite site = new LevelSite(level);
        Plate plate = new Plate(level.random.nextInt() | Integer.MIN_VALUE, corners, thick, look);
        Refusal refusal = refusal(site, from, plate, null);
        return refusal != null ? refusal : set(site, from, plate, null);
    }

    /** Makes a plate that stands thicker, outward. */
    public static @Nullable Refusal thicken(Level level, Kept kept, int step) {
        LevelSite site = new LevelSite(level);
        Plate plate = kept.plate.thicker(step);
        Refusal refusal = refusal(site, kept.keeper, plate, kept);
        return refusal != null ? refusal : set(site, kept.keeper, plate, kept);
    }

    /**
     * Fills every space first and puts the plate down only when it has all of them; else everything is as before. Asks nothing that
     * {@link #refusal} has asked. In place of `old` it is also how a plate grows, and how it gets back to what it was.
     */
    static @Nullable Refusal set(Site site, BlockPos from, Plate plate, @Nullable Kept old) {
        Vec3 middle = plate.around().getCenter();
        Map<BlockPos, Fill> fills = new LinkedHashMap<>(plate.fills());
        fills.keySet().removeIf(at -> hull(site, from, at));
        BlockPos keeper = old != null ? old.keeper : fills.entrySet().stream().filter(e -> e.getValue().needed()).map(Map.Entry::getKey).min(Comparator.comparingDouble((BlockPos p) -> p.getCenter().distanceToSqr(middle)).thenComparing(Comparator.naturalOrder())).orElse(null);
        if (keeper == null) {
            return Refusal.of("no_room");
        }
        Kept kept = new Kept(keeper, plate);
        Set<Kept> near = near(site, from, plate.around());
        near.remove(kept);
        Set<Part> plates = near.stream().map(Kept::part).collect(Collectors.toSet());
        Set<BlockPos> done = new LinkedHashSet<>();
        for (Map.Entry<BlockPos, Fill> e : fills.entrySet()) {
            if (site.put(e.getKey(), kept.part(), e.getValue(), plates)) {
                done.add(e.getKey());
            } else if (e.getValue().needed()) {
                done.forEach(at -> {
                    Fill was = old == null ? null : old.plate.fills().get(at);
                    if (was == null) {
                        site.take(at, kept.part());
                    } else {
                        site.put(at, kept.part(), was, plates);
                    }
                });
                return Refusal.of("another_module");
            }
        }
        plate.spaces = (int) fills.values().stream().filter(Fill::needed).count();
        plate.meet(touching(plate, near));
        site.keeper(from, keeper).put(plate.moved(BlockPos.ZERO, keeper));   // from now on it owns its spaces, and no longer those that only the old one had
        if (old != null) {
            old.plate.fills().keySet().stream().filter(at -> !done.contains(at)).forEach(at -> site.take(at, kept.part()));
        }
        site.work().charge(done.size());
        near.forEach(other -> close(site, other, plate));
        return null;
    }

    private static List<Plate> touching(Plate plate, Set<Kept> near) {
        return near.stream().map(Kept::plate).filter(other -> other.id != plate.id && other.touches(plate)).toList();
    }

    /** Works out anew how a plate meets its neighbours, if the one that came or went has a corner in common with it. */
    private static void close(Site site, Kept kept, Plate changed) {
        if (kept.plate.touches(changed) && site.keeper(kept.keeper, kept.keeper) instanceof PlateKeeper home && home.get(kept.plate.id) != null) {
            Plate plate = kept.plate.alone();
            plate.meet(touching(plate, near(site, kept.keeper, plate.around())));
            if (!Arrays.equals(plate.outer, kept.plate.outer)) {
                home.put(plate.moved(BlockPos.ZERO, kept.keeper));
            }
        }
    }

    /** Takes a plate away, once: false if it is not kept there any more. */
    static boolean takeAway(Site site, BlockPos keeper, PlateKeeper home, int number, boolean drop) {
        Plate own = home.remove(number);
        if (own == null) {
            return false;
        }
        Plate plate = own.moved(keeper, BlockPos.ZERO);
        plate.fills().keySet().forEach(at -> site.take(at, new Part(keeper, number)));   // what is not loaded finds no owner later, and goes then
        if (drop) {
            site.dropPlates(BlockPos.containing(plate.around().getCenter()), plate.items());
        }
        near(site, keeper, plate.around()).forEach(other -> {
            close(site, other, plate);
            site.lookAtPlates(other.keeper, 2);
        });
        return true;
    }

    public static boolean takeAway(Level level, Kept kept, boolean drop) {
        LevelSite site = new LevelSite(level);
        return site.keeper(kept.keeper, kept.keeper) instanceof PlateKeeper home && takeAway(site, kept.keeper, home, kept.plate.id, drop);
    }

    /** A player breaks a plate, which they must be allowed to do in all of its spaces. */
    static void breakOne(Player player, Part part) {
        Kept kept = kept(new LevelSite(player.level()), part.owner(), part.owner(), part.number());
        if (kept == null) {
            return;
        }
        if (kept.plate.fills().keySet().stream().allMatch(at -> player.level().mayInteract(player, at))) {
            takeAway(player.level(), kept, !player.isCreative());
        } else {
            player.displayClientMessage(Refusal.of("protected").why(), true);
        }
    }

    /** Looks at the plates that a space keeps: one that has lost a space, or the hold of an end, falls. */
    static int look(Site site, BlockPos keeper, PlateKeeper home) {
        int fallen = 0;
        boolean again = false;
        for (Plate each : home.all()) {
            Kept kept = new Kept(keeper, each.moved(keeper, BlockPos.ZERO));
            Set<BlockPos> spaces = kept.plate.fills().keySet();
            if (!spaces.stream().allMatch(site::loaded)) {
                again = true;
                continue;
            }
            long there = spaces.stream().filter(at -> site.at(keeper, at) instanceof Fills fills && fills.of(kept.part()) instanceof Fill fill && fill.needed()).count();
            Hold hold = there < each.spaces ? Hold.NONE : holds(site, kept);
            again |= hold == Hold.MAYBE;
            if (hold != Hold.NONE) {
                again |= !fill(site, home, each, kept);
            } else if (takeAway(site, keeper, home, each.id, true)) {
                fallen++;
            }
        }
        if (again) {
            site.lookAtPlates(keeper, AGAIN);
        }
        return fallen;
    }

    /** Where a block went that it ran into, a plate gets its cells after all; not yet if somebody stands there, then false. */
    private static boolean fill(Site site, PlateKeeper home, Plate own, Kept kept) {
        boolean all = true, more = false;
        for (Map.Entry<BlockPos, Fill> e : kept.plate.fills().entrySet()) {
            BlockPos at = e.getKey();
            if (!(site.at(kept.keeper, at) instanceof Fills there) || there.of(kept.part()) != null || there.parts().size() >= MEET) {
                continue;
            }
            Set<Part> plates = in(site, kept.keeper, Set.of(at)).stream().map(Kept::part).collect(Collectors.toSet());
            if (somebody(site.creatures(kept.keeper, new AABB(at)), at, e.getValue().solid() & ~there.solid(null))) {
                all = false;
            } else if (site.put(at, kept.part(), e.getValue(), plates) && e.getValue().needed()) {
                own.spaces++;
                more = true;
            } else if (hidden(site, kept.keeper, at)) {
                all = false;
            }
        }
        if (more) {
            home.put(own);
        }
        return all;
    }

    /** Whether anyone would stand in these cells. */
    private static boolean somebody(List<AABB> creatures, BlockPos at, long cells) {
        return !creatures.isEmpty() && Fill.shape(cells).toAabbs().stream().anyMatch(box -> creatures.stream().anyMatch(body -> body.deflate(GRAZE).intersects(box.move(at))));
    }

    static void look(LevelSite site, BlockPos keeper, PlateKeeper home, Level level) {
        if (look((Site) site, keeper, home) > 0) {
            level.playSound(null, keeper, SoundEvents.ANVIL_LAND, SoundSource.BLOCKS, 0.7f, 0.6f);
        }
    }

    /**
     * A block has changed: if it can no longer carry like a whole one, the plates at it look at their holds. An end may touch it only by a
     * corner, so its neighbours are not enough. This is asked for every change in the world, so sections without modules cost next to nothing.
     */
    public static void changed(ServerLevel level, BlockPos pos, BlockState now) {
        if (now.is(NeutronBlocks.MODULE_BODY.get()) || !near(level, pos) || now.isCollisionShapeFullBlock(level, pos)) {
            return;
        }
        changed(new LevelSite(level), pos);
    }

    static void changed(Site site, BlockPos pos) {
        in(site, pos, spaces(new AABB(pos).deflate(0.5).inflate(BESIDE))).forEach(kept -> site.lookAtPlates(kept.keeper, 2));
    }

    /** Whether a section that this place lies in or borders on has a module in it. */
    private static boolean near(ServerLevel level, BlockPos pos) {
        for (int x = pos.getX() - BESIDE >> 4; x <= pos.getX() + BESIDE >> 4; x++) {
            for (int z = pos.getZ() - BESIDE >> 4; z <= pos.getZ() + BESIDE >> 4; z++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
                for (int y = pos.getY() - BESIDE >> 4; chunk != null && y <= pos.getY() + BESIDE >> 4; y++) {
                    int section = chunk.getSectionIndexFromSectionY(y);
                    if (section >= 0 && section < chunk.getSectionsCount() && chunk.getSection(section).maybeHas(state -> state.is(NeutronBlocks.MODULE_BODY.get()))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
