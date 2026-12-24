package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.life.Alone;
import dev.projectneutron.neutron.module.WingBody.Space;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * Three wings side by side in a world of maps, to which anything may happen at any time. After every tick the rules must hold that
 * nobody may break; when nothing happens any more, everything must come to rest with just the cells it should have.
 *
 * <p>To try other seeds: {@code gradlew test --tests "*WingsAtRandom*" -PwingSeeds=1000:2000}. A failure names its seed and what was done.
 */
class WingsAtRandomTest {
    private static final int STEPS = 120, QUIET = 3000;

    @Test
    void theRulesHoldWhateverHappens() {
        String[] seeds = System.getProperty("neutron.wing.seeds").split(":");
        List<String> failed = LongStream.range(Long.parseLong(seeds[0]), Long.parseLong(seeds[1])).parallel().mapToObj(seed -> {
            World world = new World(seed);
            try {
                world.run();
                return null;
            } catch (Throwable e) {
                String where = Arrays.stream(e.getStackTrace()).filter(at -> at.getClassName().contains(".module.")).limit(6).map(at -> at.getFileName() + ":" + at.getLineNumber()).toList().toString();
                return "seed " + seed + ": " + e + " at " + where + " after " + world.done.subList(Math.max(0, world.done.size() - 14), world.done.size());
            }
        }).filter(Objects::nonNull).toList();
        assertTrue(failed.isEmpty(), () -> failed.size() + " seeds failed\n" + String.join("\n", failed));
    }

    private static final BlockState ROW = NeutronBlocks.FIORWING_ROW.get().defaultBlockState(), TIP = NeutronBlocks.FIORWING_TIP.get().defaultBlockState();

    /** Two rows may have a corner each in a space, and together so much that the blade cannot do without it. */
    @Test
    void cornersThatAddUpAreRefusedAtTheEdge() {
        for (int gap = 3; gap <= 6; gap++) {
            for (int roll = 0; roll <= 45; roll += 15) {
                for (int stand = 0; stand < 3; stand++) {
                    World world = new World(0);
                    List.copyOf(world.feet.keySet()).forEach(world::remove);
                    BlockPos at = new BlockPos(4 + gap, 64, 2);
                    world.rest();
                    world.foot(at, Direction.SOUTH, roll);
                    Wing wing = world.feet.get(at);
                    if (wing == null) {
                        continue;   // the drum itself has no room
                    }
                    world.rest();
                    for (int i = 0; i < stand; i++) {
                        int shut = wing.pose().shut();
                        wing.turnBy(Direction.UP, wing.turned(Direction.UP, false).shut() < shut);
                        world.rest();
                        assertTrue(wing.pose().shut() == shut + 15, "it must stand up, from " + shut + " to " + wing.pose().shut());
                    }
                    for (int row = 0; row < Wing.MOST_ROWS; row++) {
                        wing.grow(ROW, false);
                        wing.grow(ROW, true);
                    }
                    world.rest();   // finds what is lacking
                }
            }
        }
    }

    /**
     * Turned back at any moment, also in the very one it sets out: client and server always say the same of it. A wing that is to go back to
     * where it still is has not left, and so it is at rest.
     */
    @Test
    void whoTurnsBackIsSeenAsItIs() {
        for (boolean opening : new boolean[] {true, false}) {
            int back = 0;
            for (int ticks = 1; ticks < 60; ticks++) {
                World world = new World(1);
                BlockPos at = new BlockPos(14, 64, 2);
                List.copyOf(world.feet.keySet()).stream().filter(other -> !other.equals(at)).forEach(world::remove);
                Wing wing = world.feet.get(at);
                for (int i = 0; i < 4; i++) {
                    wing.grow(ROW, false);
                }
                wing.grow(TIP, false);
                if (!opening) {
                    world.powered.add(at);
                    wing.signalChanged();
                }
                world.rest();
                assertEquals(opening ? 0 : 1, wing.opened(0));
                for (int turn = 0; turn < 2; turn++) {
                    if (opening == (turn == 0)) {
                        world.powered.add(at);
                    } else {
                        world.powered.remove(at);
                    }
                    wing.signalChanged();
                    for (int i = 0; i < (turn == 0 ? ticks : 120); i++) {
                        world.tick();
                        assertEquals(wing.moving(), world.seen.get(at).moving(), (opening ? "opening" : "shutting") + ", turned back after " + ticks + " ticks");
                    }
                }
                world.compare(at, 0);
                back += wing.opened(0) == (opening ? 0 : 1) && !wing.moving() ? 1 : 0;
            }
            assertEquals(59, back, "every one must be back where it was");
        }
    }

    /** One wing on its way is out of sight, whatever its phase, and another grows where it wanted to go or come back to. */
    @Test
    void whatIsKeptFreeEndsWithTheSightOfTheFoot() {
        int grew = 0, campers = 0, taken = 0;
        for (int ticks = 1; ticks < 60; ticks += 3) {
            World world = new World(1);
            BlockPos at = new BlockPos(14, 64, 2), over = new BlockPos(14, 64, -11);
            Wing wing = world.feet.get(at);
            for (int i = 0; i < 4; i++) {
                wing.grow(ROW, false);
            }
            wing.grow(TIP, false);
            world.powered.add(at);
            wing.signalChanged();
            world.rest();
            world.powered.remove(at);
            wing.signalChanged();
            for (int i = 0; i < ticks; i++) {
                world.tick();
            }
            boolean camper = ticks % 2 == 0;
            for (int i = 0; camper && i < 200 && world.people.isEmpty(); i++) {   // somebody camps where it lands, so that a claim grows old
                world.tick();
                world.bodies.entrySet().stream().filter(e -> !wing.moving() && e.getValue().parts().size() == 1 && e.getValue().solid(null) == 0 && Long.bitCount(e.getValue().of(new Part(at, WingShape.UPPER)) == null ? 0 : e.getValue().of(new Part(at, WingShape.UPPER)).claimed()) > 30)
                    .map(Map.Entry::getKey).max(Comparator.comparingDouble(p -> p.distSqr(at))).ifPresent(p -> {
                        AABB person = new AABB(p).deflate(0.2, 0, 0.2).setMaxY(p.getY() + 1.8);
                        if (!world.inside(person)) {
                            world.people.add(person);
                        }
                    });
            }
            campers += world.people.size();
            for (int i = 0; camper && i < 60; i++) {
                world.tick();
            }
            world.unload(new ChunkPos(at));
            List<BlockPos> given = new ArrayList<>();
            for (AABB person : world.people) {   // somebody else takes just that space, and the first may not have it back
                BlockPos space = BlockPos.containing(person.getMinPosition());
                if (world.loaded(space)) {
                    long cells = world.bodies.get(space).of(new Part(at, WingShape.UPPER)).claimed();
                    assertTrue(world.put(space, new Part(over, WingShape.UPPER), Fill.of(cells), Set.of()), "nobody keeps it free any more");
                    given.add(space);
                }
            }
            world.people.clear();
            if (!given.isEmpty()) {
                world.loadAll();
                world.rules();
                given.forEach(space -> world.take(space, new Part(over, WingShape.UPPER)));
                world.unload(new ChunkPos(at));
                taken += given.size();
            }
            for (int i = 0; !camper && i < 50; i++) {
                world.tick();
            }
            Wing other = world.feet.get(over);
            for (int i = 0; i < Wing.MOST_ROWS; i++) {
                other.grow(ROW, false);
            }
            grew = Math.max(grew, other.rows(false));
            for (int i = 0; i < 5; i++) {
                world.tick();
            }
            world.loadAll();
            world.rest();
        }
        assertTrue(grew == Wing.MOST_ROWS, "the other must have used the room, grew " + grew);
        assertTrue(campers > 5 && taken > 5, "somebody must have camped, " + campers + " did, and " + taken + " spaces were taken");
    }

    /** On its way a wing keeps its landing free, though nobody can feel that yet. A ghost beside it must know whose it is, in every tick. */
    @Test
    void aGhostSeesWhatOthersKeepFree() {
        BlockPos south = new BlockPos(14, 64, 2), north = new BlockPos(14, 64, -11);
        for (BlockPos moving : List.of(south, north)) {
            BlockPos asking = moving == south ? north : south;
            int kept = 0;
            Set<String> met = new HashSet<>();
            for (int rows = 0; rows < Wing.MOST_ROWS; rows++) {
                World world = new World(0);
                Wing wing = world.feet.get(moving);
                for (int i = 0; i < Wing.MOST_ROWS; i++) {
                    wing.grow(ROW, false);
                }
                wing.grow(TIP, false);
                world.powered.add(moving);
                wing.signalChanged();
                world.rest();
                for (int i = 0; i < rows; i++) {
                    world.click(asking, ROW, false);
                }
                world.rest();
                world.powered.remove(moving);
                wing.signalChanged();
                for (int tick = 0; tick < 120; tick++) {
                    world.tick();
                    for (int question = 0; question < 10; question++) {
                        world.compare(asking, question);
                    }
                    Wing.Refusal why = world.feet.get(asking).refuses(ROW, false);
                    Fills there = why == null || why.where() == null ? null : world.bodies.get(asking.offset(why.where()));
                    kept += there != null && there.solid(asking) == 0 && there.parts().keySet().stream().anyMatch(part -> part.owner().equals(moving)) ? 1 : 0;
                    met.add(rows + " rows: " + (why == null ? "room" : why.why().getString() + " " + why.where()));
                }
            }
            assertTrue(kept > 10, "the wing at " + asking + " must have met what is only kept free, " + kept + " times, but met " + met);
        }
    }

    /** In its breath a wing has let go of where it lay, but may have to stay there after all. Until it is off, nobody gets that room. */
    @Test
    void itCanComeBackFromTheBreath() {
        int back = 0;
        for (int ticks = 1; ticks < 40; ticks++) {
            World world = new World(0);
            BlockPos at = new BlockPos(14, 64, 2);
            Wing wing = world.feet.get(at), other = world.feet.get(new BlockPos(14, 64, -11));
            for (int i = 0; i < Wing.MOST_ROWS; i++) {
                wing.grow(ROW, false);
            }
            wing.grow(TIP, false);
            world.rest();
            world.powered.add(at);
            wing.signalChanged();
            for (int i = 0; i < ticks; i++) {
                world.tick();
            }
            BlockPos stone = at.offset(0, 6, -3);   // close above the blade
            if (world.at(stone, stone) == Fills.NONE) {
                world.stones.add(stone);
            }
            for (int i = 0; i < Wing.MOST_ROWS; i++) {
                other.grow(ROW, false);
            }
            world.rest();   // finds what is lacking
            back += wing.opened(0) == 0 ? 1 : 0;
        }
        assertTrue(back > 5, "it must have come back, " + back + " times");
    }

    /** Somebody builds without a pause. Wings must still move, and what a broken one left must still go. */
    @Test
    void buildingWithoutAPauseStopsNobody() {
        World world = new World(0);
        world.ship = new AABB(4, 40, -40, 24, 90, 4000);
        BlockPos moving = new BlockPos(14, 64, 2), broken = new BlockPos(14, 64, 40);
        world.foot(broken, Direction.SOUTH, 0);
        for (BlockPos at : List.of(moving, broken)) {
            for (int i = 0; i < Wing.MOST_ROWS; i++) {
                world.feet.get(at).grow(ROW, false);
            }
            world.feet.get(at).grow(TIP, false);
        }
        world.rest();
        BlockPos stone = BlockPos.containing(WingShape.part(new BlockPos(14, 64, -11), Direction.NORTH, world.feet.get(new BlockPos(14, 64, -11)).pose(), new BlockPos(0, 1, 0), 0).around().getCenter());
        assertTrue(world.at(stone, stone) == Fills.NONE, "there must be room for the stone");
        world.stones.add(stone);
        int drums = 0, gone = 0, open = 0, refused = 0;
        for (int tick = 1; tick <= 400; tick++) {
            BlockPos next = new BlockPos(14, 64, 80 + 8 * drums);
            if (!world.work.busy()) {
                world.foot(next, Direction.SOUTH, 0);
                drums++;
            }
            if (world.work.busy() && tick < 50) {
                BlockPos struck = new BlockPos(20, 64, 2);
                assertTrue(world.ghost(struck).refuses(ROW, false) == null, "its ghost must show that there is room");
                assertTrue(world.click(struck, ROW, false) == Wing.BUSY, "and just this click must wait");
                // What can never go there is not called a matter of time, whether the blade or a block is why.
                Wing.Refusal early = world.click(struck, TIP, false), blocked = world.click(new BlockPos(14, 64, -11), ROW, false);
                assertTrue(early != null && early != Wing.BUSY && early.where() == null, "a tip without rows gets " + early);
                assertTrue(blocked != null && blocked != Wing.BUSY && blocked.where() != null, "a row into a stone gets " + blocked);
                refused++;
            }
            if (tick == 50) {
                assertTrue(world.work.busy() || drums > 45, "it must be a load, " + drums + " drums");
                world.remove(broken);
                world.powered.add(moving);
                world.feet.get(moving).signalChanged();
            }
            world.tick();
            gone = gone == 0 && tick > 50 && world.bodies.values().stream().noneMatch(f -> f.parts().keySet().stream().anyMatch(p -> p.owner().equals(broken))) ? tick : gone;
            open = open == 0 && world.feet.get(moving).settled() && world.feet.get(moving).opened(0) == 1 ? tick : open;
        }
        assertTrue(refused > 0, "some click must have come at a bad time");
        assertTrue(gone > 0 && gone < 50 + 60 && open > 0 && open < 50 + 150, "what was broken went at tick " + gone + ", the wing was open at " + open + ", beside " + drums + " new drums");
    }

    /** Whatever takes a space, the wing notices: at rest it fills it again, on its way it stands still until it has it back. */
    @Test
    void lostSpacesAreNoticed() {
        World world = new World(0);
        BlockPos at = new BlockPos(14, 64, 2);
        Wing wing = world.feet.get(at);
        for (int i = 0; i < Wing.MOST_ROWS; i++) {
            wing.grow(ROW, false);
        }
        wing.grow(TIP, false);
        world.rest();
        BlockPos space = world.bodies.keySet().stream().filter(p -> world.bodies.get(p).of(new Part(at, WingShape.UPPER)) instanceof Fill fill && fill.weight() == 4).max(Comparator.comparingDouble(p -> p.distSqr(at))).orElseThrow();
        Fills whole = world.bodies.get(space);
        world.lose(space);
        assertTrue(!wing.settled(), "it must notice the hole");
        world.rest();
        assertTrue(whole.equals(world.bodies.get(space)), "and fill it");

        world.powered.add(at);
        wing.signalChanged();
        for (int i = 0; i < 200 && wing.opened(0) < 0.2; i++) {
            world.tick();
        }
        assertTrue(World.travels(wing), "it must be on its way");
        BlockPos claim = world.bodies.keySet().stream().filter(p -> world.bodies.get(p).solid(null) == 0).max(Comparator.comparingDouble(p -> p.distSqr(at))).orElseThrow();
        double here = wing.opened(0);
        world.lose(claim);
        int waited = 0;
        while (!world.bodies.containsKey(claim) && waited < 50) {
            world.tick();
            waited++;
            assertTrue(wing.opened(0) == here, "without its landing it must stand still, but went to " + wing.opened(0));
        }
        assertTrue(waited > 0 && waited < 50, "it must get it back, waited " + waited);
        world.rest();
        assertTrue(wing.opened(0) == 1, "and go on");
    }

    /** A body without parts, as a command places it or damaged data leaves it, does not stay in the way. */
    @Test
    void hollowBodyGoesByItself() {
        World world = new World(0);
        BlockPos at = new BlockPos(14, 80, 2);
        world.put(at, NeutronBlocks.MODULE_BODY.get().defaultBlockState(), new CompoundTag());
        for (int i = 0; i < BodyWork.LATER + 5; i++) {
            world.tick();
        }
        assertTrue(!world.states.containsKey(at), "it must be gone");
    }

    /** A copy names an owner that is not there to be asked. It stays until the answer is known, however long that takes. */
    @Test
    void copiesGoOnceTheirOwnerCanBeAsked() {
        World world = new World(1);
        BlockPos at = new BlockPos(14, 64, 2), copy = new BlockPos(14, 75, -3);
        world.rest();
        world.unload(new ChunkPos(at));
        world.write(copy, new Fills(Map.of(new Part(at, WingShape.UPPER), Fill.of(-1))));
        for (int i = 0; i < 300; i++) {
            world.tick();
        }
        assertTrue(world.bodies.containsKey(copy), "nobody can tell yet");
        world.loadAll();
        world.rest();
        assertTrue(!world.bodies.containsKey(copy), "the owner has no use for it");
    }

    private static final class World extends Site {
        final List<String> done = new ArrayList<>();
        private final Random random, asks;
        private final BodyWork work = new BodyWork(Alone.life());
        private final Map<BlockPos, Fills> bodies = new HashMap<>();
        private final Map<BlockPos, BlockState> states = new HashMap<>();   // of bodies and feet
        private final Map<BlockPos, Wing> feet = new LinkedHashMap<>();
        private final Map<BlockPos, CompoundTag> away = new HashMap<>();    // bodies and feet that are not loaded
        private final Set<ChunkPos> unloaded = new HashSet<>();
        private final Set<BlockPos> stones = new HashSet<>(), powered = new HashSet<>();
        private final List<AABB> people = new ArrayList<>();
        private AABB ship = new AABB(4, 40, -40, 24, 90, 40);   // its area ends close beside the wings
        private final Set<BlockPos> told = new HashSet<>();                 // whose clients have something to hear
        private final Map<BlockPos, Wing> seen = new HashMap<>();           // as a client has them
        private final Set<BlockPos> shaken = new HashSet<>();               // feet that lost something since the last rest: who stood on that may have lost the floor
        private long now;
        private int writes, owed, grown, dropped;

        private final boolean peaceful;   // nothing takes parts of a body or hides an owner
        private boolean excused, counted;

        World(long seed) {
            random = new Random(seed);
            asks = new Random(~seed);
            peaceful = seed % 2 == 0;
            foot(new BlockPos(14, 64, 2), Direction.SOUTH, 0);
            foot(new BlockPos(14, 64, -11), Direction.NORTH, 0);
            foot(new BlockPos(20, 64, 2), Direction.SOUTH, 0);
        }

        // --- the world, as wings see it ---

        /** What a ship takes along goes this far up, into an area of its own. */
        private static final int ELSEWHERE = 200;

        /** 1 and 2 for the two areas, 0 outside. */
        private int area(BlockPos at) {
            Vec3 middle = Vec3.atCenterOf(at);
            return ship.contains(middle) ? 1 : ship.contains(middle.subtract(0, ELSEWHERE, 0)) ? 2 : 0;
        }

        @Override
        boolean loaded(BlockPos at) {
            return !unloaded.contains(new ChunkPos(at));
        }

        @Override
        @Nullable Fills at(BlockPos from, BlockPos space) {
            return !loaded(space) || area(space) == 0 || area(space) != area(from) || stones.contains(space) || feet.containsKey(space) ? null : bodies.getOrDefault(space, Fills.NONE);
        }

        @Override
        void write(BlockPos space, Fills fills) {
            writes++;
            space = space.immutable();
            if (fills.parts().isEmpty()) {
                bodies.remove(space);
                states.remove(space);
            } else {
                if (bodies.put(space, fills) == null) {
                    states.put(space, NeutronBlocks.MODULE_BODY.get().defaultBlockState());
                    work.lookLater(space, now);
                }
            }
        }

        @Override
        boolean owned(BlockPos space, Part part) {
            Wing wing = feet.get(part.owner());
            return wing != null && area(space) == area(part.owner()) && wing.owns(space, part.number());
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
            return area(at) == 0 || area(at) != area(from) ? Blocks.VOID_AIR.defaultBlockState() : stones.contains(at) ? Blocks.STONE.defaultBlockState() : states.getOrDefault(at, Blocks.AIR.defaultBlockState());
        }

        @Override
        VoxelShape shape(BlockPos from, BlockPos at) {
            return stones.contains(at) || feet.containsKey(at) ? Shapes.block() : Shapes.empty();
        }

        @Override
        VoxelShape wall(BlockPos from, BlockPos at) {
            return shape(from, at);
        }

        @Override
        @Nullable PlateKeeper keeper(BlockPos from, BlockPos at) {
            return null;   // no plates here
        }

        @Override
        void lookAtPlates(BlockPos keeper, int ticks) {}

        @Override
        void dropPlates(BlockPos at, int count) {}

        @Override
        boolean signal(BlockPos from, BlockPos at) {
            return powered.contains(from);
        }

        @Override
        List<AABB> creatures(BlockPos from, AABB area) {
            return people.stream().filter(area::intersects).toList();
        }

        @Override
        Vec3 down(BlockPos from) {
            return new Vec3(0, -1, 0);
        }

        private Wing wing(BlockPos at, BlockState state) {
            Wing wing = new Wing(at, state.getValue(ModuleFootBlock.FACING), Lie.of(state), new Wing.Keeper() {
                @Override
                public void changed() {}

                @Override
                public void tell() {
                    told.add(at);
                }

                @Override
                public void drop(BlockState part) {
                    dropped++;
                }
            });
            wing.enter(this);
            feet.put(at, wing);
            told.add(at);
            states.put(at, state);
            return wing;
        }

        private void foot(BlockPos at, Direction out, int roll) {
            Wing.Refusal shown = Wing.refusesFoot(client, at, out, roll), given = Wing.refusesFoot(this, at, out, roll);
            assertEquals(given, shown, "what a ghost shows of a new drum at " + at);
            if (at(at, at) == Fills.NONE && given == null) {
                wing(at, NeutronBlocks.FAE_FOOT.get().defaultBlockState().setValue(ModuleFootBlock.FACING, out)).placed(roll);
            }
        }

        /** The same world as a client sees it: it believes every owner that it sees. */
        private final Site client = new Site() {
            @Override
            boolean loaded(BlockPos at) {
                return World.this.loaded(at);
            }

            @Override
            @Nullable Fills at(BlockPos from, BlockPos space) {
                return World.this.at(from, space);
            }

            @Override
            void write(BlockPos space, Fills fills) {
                throw new AssertionError("a client only looks");
            }

            @Override
            void dropPlates(BlockPos space, int count) {
                throw new AssertionError("a client only looks");
            }

            @Override
            @Nullable PlateKeeper keeper(BlockPos from, BlockPos at) {
                return World.this.keeper(from, at);
            }

            @Override
            VoxelShape wall(BlockPos from, BlockPos at) {
                return World.this.wall(from, at);
            }

            @Override
            void lookAtPlates(BlockPos keeper, int ticks) {
                throw new AssertionError("only the server looks after plates");
            }

            @Override
            boolean owned(BlockPos space, Part part) {
                return feet.containsKey(part.owner()) && area(space) == area(part.owner());
            }

            @Override
            BodyWork work() {
                throw new AssertionError("a client knows nothing of the server's work");
            }

            @Override
            long time() {
                return now;
            }

            @Override
            boolean looksOnly() {
                return true;
            }

            @Override
            BlockState state(BlockPos from, BlockPos at) {
                return World.this.state(from, at);
            }

            @Override
            VoxelShape shape(BlockPos from, BlockPos at) {
                return World.this.shape(from, at);
            }

            @Override
            boolean signal(BlockPos from, BlockPos at) {
                throw new AssertionError("only the server moves a wing");
            }

            @Override
            List<AABB> creatures(BlockPos from, AABB area) {
                return World.this.creatures(from, area);
            }

            @Override
            Vec3 down(BlockPos from) {
                return World.this.down(from);
            }
        };

        // --- what happens ---

        void run() {
            counted = true;
            for (int i = 0; i < STEPS; i++) {
                happen();
                for (int k = random.nextInt(random.nextInt(5) == 0 ? 60 : 8); k > 0; k--) {
                    tick();
                }
                if (i % 40 == 39) {
                    rest();
                }
            }
        }

        private <T> @Nullable T any(List<T> of) {
            return of.isEmpty() ? null : of.get(random.nextInt(of.size()));
        }

        private @Nullable BlockPos anyBody() {
            return any(bodies.keySet().stream().sorted().toList());
        }

        private void happen() {
            BlockPos at = any(List.copyOf(feet.keySet())), body = anyBody();
            Wing wing = at == null ? null : feet.get(at);
            int what = random.nextInt(20);
            if (wing == null || what == 0) {
                done.add("a new foot");
                foot(new BlockPos(14, 64, 2).offset(random.nextInt(8) - 4, random.nextInt(8) - 4, random.nextInt(20) - 14), Direction.values()[random.nextInt(6)], 15 * random.nextInt(24) - 180);
            } else if (what < 6) {
                boolean lower = random.nextBoolean();
                int rows = random.nextInt(10);
                done.add("grow " + at + " by " + rows + (lower ? " below" : ""));
                for (int i = 0; i < rows; i++) {
                    grown += click(at, ROW, lower) == null ? 1 : 0;
                }
                if (random.nextInt(4) != 0) {
                    grown += click(at, TIP, lower) == null ? 1 : 0;
                }
            } else if (what < 9) {
                done.add((powered.remove(at) || !powered.add(at) ? "shut " : "open ") + at);
                wing.signalChanged();
            } else if (what == 9) {
                Direction side = Direction.values()[random.nextInt(6)];
                done.add("wrench " + at + " " + side);
                wing.turnBy(side, random.nextBoolean());
            } else if (what == 10 && body != null) {
                done.add("blast " + body);
                shake(body);
                for (Map.Entry<Part, Fill> e : List.copyOf(bodies.get(body).parts().entrySet())) {
                    Wing owner = feet.get(e.getKey().owner());
                    if (e.getValue().solid() != 0 && owner != null && owner.owns(body, e.getKey().number()) && owner.broken(body, true)) {
                        remove(e.getKey().owner());
                    }
                }
            } else if (what == 11 && body != null && !peaceful) {
                excused = true;
                done.add("command takes " + body);
                lose(body);
                if (random.nextInt(3) == 0 && people.stream().noneMatch(new AABB(body)::intersects)) {
                    stones.add(body);
                }
            } else if (what == 12) {
                done.add("stones");
                if (!stones.isEmpty() && random.nextBoolean()) {
                    stones.clear();
                } else {
                    BlockPos stone = at.offset(random.nextInt(13) - 6, random.nextInt(25) - 12, random.nextInt(25) - 12);
                    if (at(stone, stone) == Fills.NONE && people.stream().noneMatch(new AABB(stone)::intersects)) {
                        stones.add(stone);
                    }
                }
            } else if (what == 13) {
                done.add("break the foot " + at);
                remove(at);
            } else if (what == 14) {
                done.add("save and load " + at);
                CompoundTag tag = new CompoundTag();
                wing.save(tag);
                wing(at, states.get(at)).load(tag);
                if (random.nextInt(4) == 0) {
                    done.add("crash: all is loaded, but the feet were saved at another time than the bodies");
                    states.keySet().stream().map(ChunkPos::new).distinct().toList().forEach(this::unload);
                    away.values().forEach(t -> t.remove("leaving"));
                    loadAll();
                }
            } else if (what == 15 && !peaceful) {
                ChunkPos chunk = new ChunkPos(any(List.of(at, body == null ? at : body)));
                done.add("unload " + chunk);
                unload(chunk);
            } else if (what == 16) {
                done.add("load all");
                loadAll();
            } else if (what == 17) {
                if (random.nextInt(3) == 0 && !peaceful) {
                    takeAlong();
                } else {
                    turnAll();
                }
            } else if (body != null) {
                people.clear();
                Vec3 feetAt = Vec3.atBottomCenterOf(body).add(random.nextDouble() - 0.5, random.nextInt(5) / 4.0, random.nextDouble() - 0.5);
                AABB person = new AABB(feetAt.x - 0.3, feetAt.y, feetAt.z - 0.3, feetAt.x + 0.3, feetAt.y + 1.8, feetAt.z + 0.3);
                if (random.nextInt(4) != 0 && !inside(person) && !unloaded.contains(new ChunkPos(BlockPos.containing(person.getMinPosition()))) && !unloaded.contains(new ChunkPos(BlockPos.containing(person.getMaxPosition())))) {
                    done.add("somebody at " + feetAt);
                    people.add(person);
                } else {
                    done.add("nobody");
                }
            }
            rules();
        }

        /**
         * A click with a part in hand, and why it was refused. The answer must be what a ghost says in the same moment, the reason and the
         * place included. Only a ghost that shows room may be wrong, for want of time. A refused click must change nothing anywhere.
         */
        private Wing.@Nullable Refusal click(BlockPos at, BlockState part, boolean lower) {
            boolean busy = work.busy();
            Wing.Refusal shown = ghost(at).refuses(part, lower);
            Object before = all();
            Wing.Refusal answer = feet.get(at).grow(part, lower);
            assertEquals(shown == null && busy ? Wing.BUSY : shown, answer, "what a click at " + at + " gets, and its ghost showed" + (busy ? " under load" : ""));
            assertTrue(answer == null || before.equals(all()), "a refused click must change nothing");
            return answer;
        }

        /** Everything there is, to be compared. */
        private Object all() {
            return List.of(feet.keySet().stream().collect(Collectors.toMap(p -> p, this::save)), Map.copyOf(bodies), Map.copyOf(states), Set.copyOf(told), writes, dropped);
        }

        /** A wing as a client has it that has just heard of it. */
        private Wing ghost(BlockPos at) {
            CompoundTag tag = new CompoundTag();
            feet.get(at).saveForClients(tag);
            BlockState state = states.get(at);
            Wing wing = new Wing(at, state.getValue(ModuleFootBlock.FACING), Lie.of(state), null);
            wing.load(tag);
            wing.enter(client);
            return wing;
        }

        private void remove(BlockPos at) {
            shaken.add(at);
            Wing gone = feet.remove(at);
            states.remove(at);
            powered.remove(at);
            gone.takeDown(true);
        }

        private void shake(BlockPos body) {
            bodies.get(body).parts().keySet().forEach(part -> shaken.add(part.owner()));
        }

        private void lose(BlockPos body) {
            shake(body);
            Fills fills = bodies.remove(body);
            states.remove(body);
            fills.parts().keySet().stream().map(Part::owner).distinct().map(feet::get).filter(w -> w != null).forEach(Wing::bodyLost);
        }

        private void unload(ChunkPos chunk) {
            excused |= !peaceful;
            for (BlockPos p : List.copyOf(states.keySet())) {
                if (new ChunkPos(p).equals(chunk) && !away.containsKey(p)) {
                    CompoundTag tag = new CompoundTag();
                    if (feet.containsKey(p)) {
                        feet.remove(p).save(tag);
                    } else {
                        bodies.remove(p).save(tag, p, Lie.of(states.get(p)));
                    }
                    away.put(p, tag);
                }
            }
            unloaded.add(chunk);
            people.removeIf(person -> new AABB(chunk.getMinBlockX(), 0, chunk.getMinBlockZ(), chunk.getMaxBlockX() + 1, 200, chunk.getMaxBlockZ() + 1).intersects(person));
        }

        private void loadAll() {
            unloaded.clear();
            away.forEach((p, tag) -> put(p, states.get(p), tag));
            away.clear();
        }

        private void put(BlockPos at, BlockState state, CompoundTag tag) {
            if (state.is(NeutronBlocks.FAE_FOOT.get())) {
                wing(at, state).load(tag);
            } else {
                states.put(at, state);
                bodies.put(at, Fills.load(tag, at, Lie.of(state)));
                work.lookLater(at, now);
            }
        }

        /** A ship takes only some of the blocks along. Nothing drops, and what is left on either side must sort itself out. */
        private void takeAlong() {
            loadAll();
            if (states.keySet().stream().anyMatch(p -> area(p) == 2)) {
                return;
            }
            int most = random.nextInt(100);
            List<BlockPos> some = states.keySet().stream().sorted().filter(p -> random.nextInt(100) < most).toList();
            done.add("take along " + some.size() + " of " + states.size());
            excused = true;
            Map<BlockPos, CompoundTag> tags = new LinkedHashMap<>();
            Map<BlockPos, BlockState> looks = new HashMap<>();
            for (BlockPos p : some) {
                if (bodies.containsKey(p)) {
                    bodies.get(p).parts().keySet().forEach(part -> shaken.add(part.owner().above(ELSEWHERE)));   // perhaps it stays here
                }
                tags.put(p, save(p));
                looks.put(p, states.get(p));
            }
            for (BlockPos p : some) {
                put(p.above(ELSEWHERE), looks.get(p), tags.get(p));
                if (feet.containsKey(p)) {
                    shaken.add(p);
                    feet.remove(p).leave();
                    states.remove(p);
                    powered.remove(p);
                } else {
                    lose(p);
                }
            }
        }

        private CompoundTag save(BlockPos p) {
            CompoundTag tag = new CompoundTag();
            if (feet.containsKey(p)) {
                feet.get(p).save(tag);
            } else {
                bodies.get(p).save(tag, p, Lie.of(states.get(p)));
            }
            return tag;
        }

        /** The whole ship lands turned, or is copied mirrored. */
        private void turnAll() {
            loadAll();
            Rotation by = Rotation.values()[random.nextInt(4)];
            Mirror mirror = Mirror.values()[random.nextInt(4) == 0 ? 1 + random.nextInt(2) : 0];
            done.add("land " + by + " " + mirror);
            UnaryOperator<BlockPos> place = p -> new BlockPos(mirror == Mirror.FRONT_BACK ? -p.getX() : p.getX(), p.getY(), mirror == Mirror.LEFT_RIGHT ? -p.getZ() : p.getZ()).rotate(by);
            UnaryOperator<AABB> box = b -> {
                BlockPos none = BlockPos.ZERO;
                Vec3 min = b.getMinPosition().subtract(0.5, 0, 0.5), max = b.getMaxPosition().subtract(0.5, 0, 0.5);
                BlockPos x = place.apply(none.east()), z = place.apply(none.south());
                return new AABB(min.x * x.getX() + min.z * z.getX(), min.y, min.x * x.getZ() + min.z * z.getZ(), max.x * x.getX() + max.z * z.getX(), max.y, max.x * x.getZ() + max.z * z.getZ()).move(0.5, 0, 0.5);
            };
            Map<BlockPos, CompoundTag> all = new LinkedHashMap<>();
            Map<BlockPos, BlockState> looks = new HashMap<>();
            for (BlockPos p : List.copyOf(states.keySet())) {
                all.put(place.apply(p), save(p));
                looks.put(place.apply(p), states.get(p).mirror(mirror).rotate(by));
            }
            feet.clear();
            bodies.clear();
            states.clear();
            for (Set<BlockPos> places : List.of(stones, powered, shaken)) {
                List<BlockPos> next = places.stream().map(place).toList();
                places.clear();
                places.addAll(next);
            }
            List<AABB> next = people.stream().map(box).toList();
            people.clear();
            people.addAll(next);
            ship = box.apply(ship);
            all.forEach((p, tag) -> put(p, looks.get(p), tag));
        }

        // --- the rules ---

        private boolean inside(AABB person) {
            AABB in = person.deflate(1e-3);
            return bodies.entrySet().stream().anyMatch(e -> in.intersects(new AABB(e.getKey())) && Fill.shape(e.getValue().solid(null)).toAabbs().stream().anyMatch(b -> b.move(e.getKey()).intersects(in)))
                || stones.stream().anyMatch(p -> in.intersects(new AABB(p)));
        }

        private void tick() {
            Map<BlockPos, Fills> before = new HashMap<>(bodies);
            now++;
            owed = Math.max(0, owed + writes);   // what clicks did at once
            assertTrue(owed <= BodyWork.MOST_OWED + 128, "clicks owe " + owed);
            writes = 0;
            for (Map.Entry<BlockPos, Wing> e : List.copyOf(feet.entrySet())) {
                Wing wing = e.getValue();
                double opened = wing.opened(0);
                boolean travelled = travels(wing);
                wing.serverTick();
                if (peaceful && travelled && travels(wing) && wing.opened(0) != opened) {
                    wing.fills(wing.pose(), powered.contains(e.getKey()) ? 1 : 0).forEach((space, fill) -> {
                        Fills there = at(e.getKey(), space.at());
                        assertTrue(!fill.needed() || there != null && there.of(new Part(e.getKey(), space.part())) != null, e.getKey() + " is on its way and may not land at " + space);
                    });
                }
            }
            work.look(this);
            assertTrue(writes <= BodyWork.A_TICK, writes + " spaces changed in one tick");
            owed = Math.max(0, owed + writes - BodyWork.A_TICK);
            writes = 0;
            watch();
            for (AABB person : people) {
                assertTrue(!inside(person), "a space closed around somebody at " + person);
                AABB under = person.expandTowards(0, -0.05, 0).deflate(1e-3, 0, 1e-3);
                Set<BlockPos> floor = floor(before, under);
                assertTrue(floor.isEmpty() || !floor(bodies, under).isEmpty() || shaken.containsAll(floor), "somebody lost the floor at " + person);
            }
            rules();
        }

        private static boolean travels(Wing wing) {
            CompoundTag tag = new CompoundTag();
            wing.save(tag);
            return tag.getString("phase").equals("travel");
        }

        /** Whose solid cells carry somebody. */
        private static Set<BlockPos> floor(Map<BlockPos, Fills> bodies, AABB under) {
            Set<BlockPos> owners = new HashSet<>();
            bodies.entrySet().stream().filter(e -> under.intersects(new AABB(e.getKey()))).forEach(e -> e.getValue().parts().forEach((part, fill) -> {
                if (Fill.shape(fill.solid()).toAabbs().stream().anyMatch(b -> b.move(e.getKey()).intersects(under))) {
                    owners.add(part.owner());
                }
            }));
            return owners;
        }

        /** A client hears only what it is told, plays on, and must never be further than the next tick of the server. */
        private void watch() {
            seen.keySet().retainAll(feet.keySet());
            seen.forEach((at, wing) -> {
                if (!told.contains(at)) {
                    wing.clientTick();
                }
            });
            told.retainAll(feet.keySet());
            for (BlockPos at : told) {
                seen.put(at, ghost(at));
            }
            told.clear();
            feet.forEach((at, wing) -> {
                double shown = seen.get(at).opened(0);
                assertTrue(Math.abs(shown - wing.opened(0)) < 1e-9, "a client shows " + at + " at " + shown + ", the server has it at " + wing.opened(0));
            });
            if (!feet.isEmpty() && asks.nextInt(4) == 0) {
                BlockPos at = List.copyOf(feet.keySet()).get(asks.nextInt(feet.size()));
                compare(at, asks.nextInt(10));
            }
        }

        /** What a ghost would show and what a click would get: the same function, asked by a client and by the server. */
        private void compare(BlockPos at, int question) {
            Wing server = feet.get(at), ghost = seen.get(at);
            Wing.Refusal shown, given;
            if (question < 4) {
                shown = ghost.refuses(question % 2 == 0 ? ROW : TIP, question < 2);
                given = server.refuses(question % 2 == 0 ? ROW : TIP, question < 2);
            } else {
                Direction side = Direction.values()[question - 4];
                shown = ghost.refuses(ghost.turned(side, false));
                given = server.refuses(server.turned(side, false));
            }
            assertEquals(given, shown, "what a ghost at " + at + " shows of question " + question);
        }

        /** No cell has two owners. What an owner keeps free that is away or has no use for it does not count. */
        private void rules() {
            bodies.forEach((p, fills) -> {
                Map<BlockPos, Long> has = new HashMap<>();
                fills.parts().forEach((part, fill) -> has.merge(part.owner(), fill.solid() | (fill.claimed() != 0 && owned(p, part) ? fill.claimed() : 0), (a, b) -> a | b));
                long all = 0;
                for (long cells : has.values()) {
                    assertTrue((all & cells) == 0, "two wings have the same cells at " + p + ": " + fills);
                    all |= cells;
                }
                BlockPos nobody = p;   // a body, so certainly no foot
                assertTrue(inTheWay(nobody, p).toAabbs().equals(Fill.shape(all).toAabbs()), "what is in the way at " + p + " must be " + Long.toHexString(all));
                assertTrue(all == -1 || free(p, new Part(nobody, 9), Fill.of(~all), Set.of()), "nobody has the rest of " + p);
            });
        }

        private void rest() {
            done.add("rest");
            loadAll();
            people.clear();
            int left = feet.values().stream().mapToInt(w -> w.rows(false) + w.rows(true) + (w.tip(false) ? 1 : 0) + (w.tip(true) ? 1 : 0)).sum();
            assertTrue(!counted || grown == left + dropped, grown + " parts were built, " + left + " are left and " + dropped + " dropped");
            String wrong = "";
            for (int i = 0; i < QUIET; i++) {
                tick();
                if (feet.values().stream().allMatch(Wing::calm)) {
                    wrong = wrong();
                    if (wrong.isEmpty()) {
                        feet.keySet().forEach(at -> compare(at, asks.nextInt(10)));
                        shaken.clear();
                        return;
                    }
                }
            }
            throw new AssertionError("no rest: " + wrong + feet.values().stream().map(w -> " " + w.moving() + " " + w.opened(0) + " stuck " + w.stuck()).toList());
        }

        /** What is not as it should be when all is quiet, worked out from the shape of the wings alone. */
        private String wrong() {
            Map<Part, Map<BlockPos, Fill>> should = new HashMap<>();
            for (Map.Entry<BlockPos, Wing> e : feet.entrySet()) {
                for (Map.Entry<Space, Fill> f : e.getValue().shape().entrySet()) {
                    should.computeIfAbsent(new Part(e.getKey(), f.getKey().part()), k -> new HashMap<>()).put(f.getKey().at(), f.getValue());
                }
            }
            for (Map.Entry<BlockPos, Fills> e : bodies.entrySet()) {
                for (Map.Entry<Part, Fill> f : e.getValue().parts().entrySet()) {
                    Fill right = should.getOrDefault(f.getKey(), Map.of()).get(e.getKey());
                    if (!f.getValue().equals(right)) {
                        return f + " at " + e.getKey() + " should be " + right;
                    }
                }
            }
            for (Map.Entry<Part, Map<BlockPos, Fill>> e : should.entrySet()) {
                for (Map.Entry<BlockPos, Fill> f : e.getValue().entrySet()) {
                    Fills there = at(f.getKey(), f.getKey());
                    boolean has = there != null && there.of(e.getKey()) != null, taken = there == null || (there.solid(e.getKey().owner()) & f.getValue().solid()) != 0;
                    double opened = feet.get(e.getKey().owner()).opened(0);
                    boolean claimed = !excused && (opened == 0 || opened == 1);   // it had these for sure before it came here
                    if (f.getValue().needed() && !has && (!taken || claimed || area(f.getKey()) != area(e.getKey().owner()))) {
                        return e.getKey() + " lacks " + f.getKey();
                    }
                }
            }
            return "";
        }
    }
}
