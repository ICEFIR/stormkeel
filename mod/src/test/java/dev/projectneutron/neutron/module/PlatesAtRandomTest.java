package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.life.Alone;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.stream.LongStream;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/**
 * Plates on a scaffold of stones where four chunks meet, to which anything may happen: they are built, thickened, broken and blown up, stones
 * go, chunks come and go in between. No item may ever be lost or made. When everything is loaded and quiet, exactly those plates stand that a
 * plain reading of the rules says, each with just its cells.
 *
 * <p>To try other seeds: {@code gradlew test --tests "*AtRandom*" -PwingSeeds=1000:2000}. A failure names its seed and what was done.
 */
class PlatesAtRandomTest {
    private static final int STEPS = 150;

    @Test
    void theRulesHoldWhateverHappens() {
        String[] seeds = System.getProperty("neutron.wing.seeds").split(":");
        AtomicIntegerArray seen = new AtomicIntegerArray(4);
        List<String> failed = LongStream.range(Long.parseLong(seeds[0]), Long.parseLong(seeds[1])).parallel().mapToObj(seed -> {
            World world = new World(seed);
            try {
                world.run();
                seen.addAndGet(0, world.built);
                seen.addAndGet(1, world.grown);
                seen.addAndGet(2, world.fell);
                seen.addAndGet(3, world.most);
                return "";
            } catch (AssertionError | RuntimeException e) {
                return "seed " + seed + ": " + e + " at " + e.getStackTrace()[0] + "\n  after " + String.join("; ", world.done.subList(Math.max(0, world.done.size() - 12), world.done.size()));
            }
        }).filter(s -> !s.isEmpty()).toList();
        assertTrue(failed.isEmpty(), failed.size() + " seeds failed, the first:\n" + String.join("\n", failed.subList(0, Math.min(3, failed.size()))));
        long worlds = Long.parseLong(seeds[1]) - Long.parseLong(seeds[0]);
        assertTrue(seen.get(0) > 15 * worlds && seen.get(1) > worlds && seen.get(2) > worlds && seen.get(3) > 5 * worlds, "too little happened in " + worlds + " worlds: built, grown, fallen, most at once " + seen);
    }

    private static final class World extends Site {
        final List<String> done = new ArrayList<>();
        int built, grown, fell, most;
        private final Random random;
        private final BodyWork work = new BodyWork(Alone.life());
        private final Map<BlockPos, Fills> bodies = new HashMap<>();
        private final Map<BlockPos, PlateKeeper> keepers = new HashMap<>();
        private final Map<BlockPos, CompoundTag> away = new HashMap<>();
        private final Map<BlockPos, Long> looks = new TreeMap<>();
        private final Set<BlockPos> stones = new TreeSet<>();
        private final Set<ChunkPos> unloaded = new HashSet<>();
        private int paid, dropped, lastId = Integer.MIN_VALUE;
        private long now;

        World(long seed) {
            random = new Random(seed);
            for (int i = 0; i < 90; i++) {
                stones.add(BlockPos.containing(edge(), 61 + 3 * random.nextInt(3) + random.nextInt(2), edge()));
            }
        }

        /** On either side of a line of the scaffold. */
        private double edge() {
            return 4 + 4 * random.nextInt(6) - random.nextInt(2);
        }

        // --- the world, as plates see it ---

        @Override
        boolean loaded(BlockPos at) {
            return !unloaded.contains(new ChunkPos(at));
        }

        @Override
        @Nullable Fills at(BlockPos from, BlockPos space) {
            return !loaded(space) || stones.contains(space) ? null : bodies.getOrDefault(space, Fills.NONE);
        }

        /** As the game does it: with a body its keeper goes, and with that its plates; owners that still have a use for the space hear of it. */
        @Override
        void write(BlockPos space, Fills fills) {
            assertTrue(loaded(space), "wrote to a space that is not loaded");
            space = space.immutable();
            if (!fills.parts().isEmpty()) {
                if (bodies.put(space, fills) == null) {
                    keepers.put(space, new PlateKeeper(() -> {}));
                    work.lookLater(space, now);
                }
                return;
            }
            Fills was = bodies.get(space);
            for (Part part : was == null ? Set.<Part>of() : was.parts().keySet()) {
                if (owned(space, part)) {
                    lookAtPlates(part.owner(), 2);
                }
            }
            bodies.remove(space);
            if (keepers.remove(space) instanceof PlateKeeper keeper) {
                dropped += keeper.all().stream().mapToInt(Plate::items).sum();   // gone for good, but accounted for
                keeper.spaces(space).forEach(work::lookSoon);
            }
        }

        private void broken(BlockPos space, BlockPos at, PlateKeeper keeper) {
            for (Plate plate : keeper.all()) {
                if (keeper.fills(plate.id, space.subtract(at))) {
                    Plates.takeAway(this, at, keeper, plate.id, true);
                }
            }
        }

        @Override
        boolean owned(BlockPos space, Part part) {
            return loaded(part.owner()) && keepers.get(part.owner()) instanceof PlateKeeper keeper && keeper.fills(part.number(), space.subtract(part.owner()));
        }

        @Override
        BodyWork work() {
            return work;
        }

        @Override
        long time() {
            return now;
        }

        @Override
        boolean looksOnly() {
            return false;
        }

        @Override
        BlockState state(BlockPos from, BlockPos at) {
            return stones.contains(at) ? Blocks.STONE.defaultBlockState() : bodies.containsKey(at) ? NeutronBlocks.MODULE_BODY.get().defaultBlockState() : Blocks.AIR.defaultBlockState();
        }

        @Override
        VoxelShape shape(BlockPos from, BlockPos at) {
            return wall(from, at);
        }

        @Override
        VoxelShape wall(BlockPos from, BlockPos at) {
            return loaded(at) && stones.contains(at) ? Shapes.block() : Shapes.empty();
        }

        @Override
        @Nullable PlateKeeper keeper(BlockPos from, BlockPos at) {
            return keepers.get(at);
        }

        @Override
        void lookAtPlates(BlockPos keeper, int ticks) {
            looks.putIfAbsent(keeper.immutable(), now + ticks);
        }

        @Override
        void dropPlates(BlockPos at, int count) {
            dropped += count;
        }

        @Override
        boolean signal(BlockPos from, BlockPos at) {
            return false;
        }

        @Override
        List<AABB> creatures(BlockPos from, AABB area) {
            return List.of();
        }

        @Override
        Vec3 down(BlockPos from) {
            return new Vec3(0, -1, 0);
        }

        // --- what happens ---

        void run() {
            for (int i = 0; i < STEPS; i++) {
                happen();
                for (int k = random.nextInt(random.nextInt(4) == 0 ? 150 : 6); k > 0; k--) {
                    tick();
                }
                balance();
                if (i % 30 == 29) {
                    rest();
                }
            }
        }

        private void tick() {
            now++;
            for (Map.Entry<BlockPos, Long> e : new TreeMap<>(looks).entrySet()) {   // a copy: removing moves entries about
                if (e.getValue() <= now && loaded(e.getKey())) {
                    looks.remove(e.getKey());
                    if (keepers.get(e.getKey()) instanceof PlateKeeper keeper) {
                        fell += Plates.look(this, e.getKey(), keeper);
                    }
                }
            }
            work.look(this);
        }

        private <T> @Nullable T any(List<T> of) {
            return of.isEmpty() ? null : of.get(random.nextInt(of.size()));
        }

        private List<Plates.Kept> standing() {
            return keepers.entrySet().stream().sorted(Map.Entry.comparingByKey()).flatMap(e -> e.getValue().all().stream().sorted((a, b) -> Integer.compare(a.id, b.id)).map(p -> new Plates.Kept(e.getKey(), p.moved(e.getKey(), BlockPos.ZERO)))).toList();
        }

        private void happen() {
            int what = random.nextInt(24);
            Plates.Kept plate = any(standing());
            BlockPos body = any(bodies.keySet().stream().sorted().toList());
            if (what < 14 || plate == null || body == null) {
                for (int i = 0; i < 6; i++) {
                    build();
                }
            } else if (what < 16) {
                done.add("thicken " + plate.plate().id);
                if (plate.plate().step() + 1 < Plate.STEPS.length) {
                    Plate thicker = plate.plate().thicker(plate.plate().step() + 1);
                    if (Plates.refusal(this, plate.keeper(), thicker, plate) == null) {
                        assertTrue(Plates.set(this, plate.keeper(), thicker, plate) == null, "it was not refused, but it did not grow");
                        paid += thicker.items() - plate.plate().items();
                        grown++;
                    }
                }
            } else if (what < 17) {
                done.add("break " + plate.plate().id);
                PlateKeeper keeper = keepers.get(plate.keeper());
                assertTrue(Plates.takeAway(this, plate.keeper(), keeper, plate.plate().id, true) && !Plates.takeAway(this, plate.keeper(), keeper, plate.plate().id, true), "it goes once");
            } else if (what < 20) {
                BlockPos stone = any(stones.stream().filter(this::loaded).toList());
                if (stone != null) {
                    done.add("a stone goes at " + stone);
                    stones.remove(stone);
                    Plates.changed(this, stone);
                }
            } else if (what < 21) {
                done.add("a command clears " + body);
                write(body, Fills.NONE);
            } else if (what < 22) {
                done.add("a blast at " + body);
                BlockPos.betweenClosed(body.offset(-1, -1, -1), body.offset(1, 1, 1)).forEach(at -> {
                    Fills fills = bodies.get(at);
                    for (Part part : fills == null ? List.<Part>of() : List.copyOf(fills.parts().keySet())) {
                        if (owned(at, part)) {
                            broken(at.immutable(), part.owner(), keepers.get(part.owner()));
                        }
                    }
                });
            } else if (what < 23) {
                BlockPos to = BlockPos.containing(4 + random.nextInt(24), 75, 4 + random.nextInt(24));
                if (loaded(to) && !bodies.containsKey(to)) {
                    done.add("a loose copy of " + body);
                    write(to, bodies.get(body));
                }
            } else {
                ChunkPos chunk = new ChunkPos(random.nextInt(2), random.nextInt(2));
                done.add((unloaded.contains(chunk) ? "load " : "unload ") + chunk);
                if (unloaded.contains(chunk)) {
                    load(chunk);
                } else {
                    unload(chunk);
                }
            }
            most = Math.max(most, standing().size());
        }

        /** Between two lines of the scaffold, four wide; sometimes a triangle, sometimes not quite straight. */
        private void build() {
            int x = 4 + 4 * random.nextInt(5), z = 8 + 4 * random.nextInt(5), y0 = 62 + 3 * random.nextInt(3), y1 = Math.max(62, y0 + 3 * (random.nextInt(3) - 1));
            Vector3d[] c = {new Vector3d(x, y0, z), new Vector3d(x + 4, y0, z), new Vector3d(x + 4, y1, z - 4), new Vector3d(x, y1, z - 4)};
            if (random.nextInt(8) == 0) {
                c[random.nextInt(4)].add(random.nextDouble() - 0.5, 0, random.nextDouble() - 0.5);
            }
            if (random.nextInt(5) == 0) {
                c = new Vector3d[] {c[0], c[1], c[2]};
            }
            if (random.nextBoolean()) {   // across; turned about, not mirrored
                for (Vector3d p : c) {
                    p.set(p.z, p.y, 32 - p.x);
                }
            }
            Plate plate = new Plate(lastId++, c, Plate.STEPS[random.nextInt(3)], NeutronBlocks.MODULE_BODY.get().defaultBlockState());
            BlockPos from = BlockPos.containing(c[2].x, c[2].y, c[2].z);
            if (Plates.refusal(this, from, plate, null) == null) {
                done.add("build " + plate.id + " at " + from);
                assertTrue(Plates.set(this, from, plate, null) == null, "it was not refused, but it does not stand");
                paid += plate.items();
                built++;
            }
        }

        private void unload(ChunkPos chunk) {
            unloaded.add(chunk);
            for (BlockPos at : bodies.keySet().stream().filter(p -> !loaded(p)).toList()) {
                CompoundTag tag = new CompoundTag();
                bodies.remove(at).save(tag, at, Lie.of(NeutronBlocks.MODULE_BODY.get().defaultBlockState()));
                keepers.remove(at).save(tag);
                away.put(at, tag);
            }
        }

        private void load(ChunkPos chunk) {
            unloaded.remove(chunk);
            for (BlockPos at : away.keySet().stream().filter(this::loaded).sorted().toList()) {
                CompoundTag tag = away.remove(at);
                Lie lie = Lie.of(NeutronBlocks.MODULE_BODY.get().defaultBlockState());
                PlateKeeper keeper = new PlateKeeper(() -> {});
                keeper.load(tag, lie);
                bodies.put(at, Fills.load(tag, at, lie));
                keepers.put(at, keeper);
                work.lookLater(at, now);
                if (!keeper.isEmpty()) {
                    lookAtPlates(at, 20);
                }
            }
        }

        // --- what must be so ---

        /** Whatever was paid either lies on the ground or stands, also where nothing is loaded. */
        private void balance() {
            int there = keepers.values().stream().flatMap(k -> k.all().stream()).mapToInt(Plate::items).sum();
            for (CompoundTag tag : away.values()) {
                PlateKeeper keeper = new PlateKeeper(() -> {});
                keeper.load(tag, Lie.of(NeutronBlocks.MODULE_BODY.get().defaultBlockState()));
                there += keeper.all().stream().mapToInt(Plate::items).sum();
            }
            assertTrue(paid == dropped + there, "paid " + paid + ", dropped " + dropped + ", standing " + there);
        }

        private void rest() {
            done.add("rest");
            List.copyOf(unloaded).forEach(this::load);
            for (int i = 0; i < 400; i++) {
                tick();
            }
            List<Plates.Kept> plates = standing();
            Map<BlockPos, Map<Part, Fill>> wanted = new HashMap<>();
            for (Plates.Kept kept : plates) {
                kept.plate().fills().forEach((at, fill) -> {
                    if (fill.needed() && !stones.contains(at)) {
                        wanted.computeIfAbsent(at, k -> new HashMap<>()).put(new Part(kept.keeper(), kept.plate().id), fill);
                    }
                });
            }
            wanted.forEach((at, parts) -> parts.forEach((part, fill) -> assertTrue(bodies.get(at) instanceof Fills there && fill.equals(there.of(part)), "plate " + part + " has not its cells " + fill + " at " + at + " among " + bodies.get(at))));
            bodies.forEach((at, fills) -> fills.parts().forEach((part, fill) -> assertTrue(owned(at, part), "nobody has a use for what is at " + at)));
            Set<Integer> held = held(plates);
            assertTrue(plates.stream().allMatch(k -> held.contains(k.plate().id)), "one stands without a hold");
        }

        /** The rule in plain words, for all plates at once: begin with none held, and add whoever is held by a stone or by those that are. */
        private Set<Integer> held(List<Plates.Kept> plates) {
            boolean[][] ends = new boolean[plates.size()][2];
            for (boolean more = true; more;) {
                more = false;
                for (int i = 0; i < ends.length; i++) {
                    for (int end = 0; end < 2; end++) {
                        for (int k = 0; k <= 32 && !ends[i][end]; k++) {
                            Vector3d[] c = plates.get(i).plate().inner;
                            Vector3d p = end == 0 ? new Vector3d(c[0]).lerp(c[1], k / 32.0) : new Vector3d(c[2]).lerp(c[c.length - 1], k / 32.0);
                            ends[i][end] = stones.stream().anyMatch(s -> new AABB(s).inflate(0.0701).contains(p.x, p.y, p.z)) || leansOnHeld(plates, ends, i, p);
                            more |= ends[i][end];
                        }
                    }
                }
            }
            Set<Integer> out = new HashSet<>();
            for (int i = 0; i < ends.length; i++) {
                if (ends[i][0] && ends[i][1]) {
                    out.add(plates.get(i).plate().id);
                }
            }
            return out;
        }

        private static boolean leansOnHeld(List<Plates.Kept> plates, boolean[][] ends, int self, Vector3d p) {
            for (int k = 0; k < ends.length; k++) {
                Plate other = plates.get(k).plate();
                if (k == self || !ends[k][0] && !ends[k][1] || other.solids().stream().noneMatch(s -> s.holds(p.x, p.y, p.z, 0.0701))) {
                    continue;
                }
                Vector3d[] c = other.inner;
                if (ends[k][0] && ends[k][1] || ends[k][0] && off(p, c[0], c[1]) < 0.0701 || ends[k][1] && off(p, c[2], c[c.length - 1]) < 0.0701) {
                    return true;
                }
            }
            return false;
        }

        private static double off(Vector3d p, Vector3d a, Vector3d b) {
            double best = p.distance(a), length = a.distance(b);
            for (int i = 1; i <= 64 * length; i++) {
                best = Math.min(best, p.distance(new Vector3d(a).lerp(b, i / (64 * length))));
            }
            return best;
        }
    }
}
