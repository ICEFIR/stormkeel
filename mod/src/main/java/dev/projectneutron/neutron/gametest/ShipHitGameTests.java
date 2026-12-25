package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.compat.ShipPose;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import dev.projectneutron.neutron.net.ShellFlight;
import dev.projectneutron.neutron.sim.Launch;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import java.util.function.Supplier;

/** Shells against the blocks of ships in the air. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipHitGameTests {
    /** So many steps the slow search takes along one tick of a way. What it sees for fewer steps than {@link #GRAZED} it may have seen or not. */
    private static final int STEPS = 2000;
    private static final int GRAZED = 8;

    private ShipHitGameTests() {}

    /** A box of one kind of block in the air that is held at its height, and what is still there of it. */
    private static final class Target {
        final ServerLevel level;
        final ServerSubLevel ship;
        final long id;
        final BlockPos home;
        final Vec3 local;
        final double mass;
        final Set<BlockPos> stands = new HashSet<>();
        final double startX;
        double wantsX;
        /** Where she was when the shells of this tick flew: later in the same tick she has moved on. */
        ShipPose before;
        ShipPose after;

        Target(GameTestHelper helper, BlockPos dock, int x, int y, int z) {
            this(helper, dock, x, y, z, Blocks.OAK_PLANKS);
        }

        Target(GameTestHelper helper, BlockPos dock, int x, int y, int z, Block of) {
            level = helper.getLevel();
            BlockPos low = dock.offset(-x, -y, -z), high = dock.offset(x, y, z);
            List<BlockPos> all = BlockPos.betweenClosedStream(low, high).map(BlockPos::immutable).toList();
            all.forEach(at -> level.setBlock(at, of.defaultBlockState(), Block.UPDATE_CLIENTS));
            ship = ModuleGameTests.ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, dock, all, new BoundingBox3i(low.getX(), low.getY(), low.getZ(), high.getX(), high.getY(), high.getZ())));
            home = ship.getPlot().getCenterBlock();
            all.forEach(at -> stands.add(home.offset(at.subtract(dock))));
            id = SubLevelAdapter.anchorOf(level, home).subLevelId();
            Vector3d middle = new Vector3d(ship.getMassTracker().getCenterOfMass());
            local = new Vec3(middle.x, middle.y, middle.z).subtract(Vec3.atLowerCornerOf(home));
            mass = ship.getMassTracker().getMass();
            startX = dock.getX();
            Consumer<ServerTickEvent.Pre> look = event -> {
                if (now() instanceof Ships.Ship seen) {
                    before = seen.before();
                    after = seen.now();
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, look);
            ModuleGameTests.whenOver(helper, () -> NeoForge.EVENT_BUS.unregister(look));
        }

        Ships.Ship now() {
            return Ships.get().byId(level, id);
        }

        /** In blocks for a tick. */
        Vec3 way() {
            Vec3 middle = Vec3.atCenterOf(home);
            return now().now().toWorld(middle).subtract(now().before().toWorld(middle));
        }

        void push(Vec3 at, Vec3 perMass) {
            SubLevelAdapter.applyImpulse(level, id, local.add(at), perMass.scale(mass));
        }

        /** Against its weight, and on at an even pace. It turns back before it leaves what is loaded. */
        void hold() {
            double x = now().now().position().x - startX;
            wantsX = x > 20.0 ? -Math.abs(wantsX) : x < -20.0 ? Math.abs(wantsX) : wantsX;
            Vec3 speed = way().scale(20.0);
            push(Vec3.ZERO, new Vec3(wantsX - speed.x, -speed.y, -speed.z));
        }

        /** What has gone since the last look. */
        Set<BlockPos> gone() {
            Set<BlockPos> gone = new HashSet<>();
            stands.removeIf(at -> level.getBlockState(at).isAir() && gone.add(at));
            return gone;
        }
    }

    /**
     * Slow and plain: which blocks of the ship something meets that flies straight from one point to the other in this tick, in their order,
     * and for how many steps it is in each.
     */
    private static Map<BlockPos, Integer> meets(Target target, Vec3 from, Vec3 to) {
        Map<BlockPos, Integer> met = new LinkedHashMap<>();
        for (int i = 0; i <= STEPS; i++) {
            double time = (double) i / STEPS;
            BlockPos at = BlockPos.containing(ShipPose.lerp(target.before, target.after, time).toHost(from.lerp(to, time)));
            if (target.stands.contains(at)) {
                met.merge(at, 1, Integer::sum);
            }
        }
        return met;
    }

    /** One shell at a time, from anywhere, at a ship that moves. Each tick it is compared with the slow search. */
    private static final class Range {
        final Target target;
        final Random random;
        int shots;
        int hits;
        int bounced;
        @Nullable String fault;
        private @Nullable Vec3 from;
        private Vec3 speed = Vec3.ZERO;
        private boolean waits;

        Range(Target target, long seed) {
            this.target = target;
            random = new Random(seed);
        }

        void tick() {
            NeutronSimManager manager = NeutronSimManager.getInstance();
            target.hold();
            Vec3 middle = target.now().now().toWorld(Vec3.atCenterOf(target.home));
            NeutronFlightsPayload news = manager.flightNews(target.level.dimension(), middle);
            if (from != null) {
                compare(news);
            } else if (waits && !news.rounds().isEmpty()) {
                from = news.rounds().getFirst().at();
                speed = news.rounds().getFirst().speed();
                waits = false;
            } else if (!waits && manager.roundsInTheAir() == 0 && !manager.isBreakingBlocks()) {
                target.gone();
                double turn = random.nextDouble(2.0 * Math.PI);
                Vec3 out = new Vec3(Math.cos(turn), random.nextDouble(-0.4, 0.4), Math.sin(turn)).normalize();
                Vec3 aim = middle.add(target.way().scale(4.0)).add(random.nextDouble(-2.0, 2.0), random.nextDouble(-1.5, 1.5), random.nextDouble(-2.0, 2.0));
                manager.launch(new Launch(target.level, aim.add(out.scale(17.0)), out.scale(-1.0), 1, 1, at -> false, null, () -> true, result -> {}));
                shots++;
                waits = true;
            }
        }

        private void compare(NeutronFlightsPayload news) {
            Vec3 to = from.add(ShellFlight.way(speed));
            Map<BlockPos, Integer> met = meets(target, from, to);
            List<BlockPos> sure = met.entrySet().stream().filter(e -> e.getValue() >= GRAZED).map(Map.Entry::getKey).toList();
            Set<BlockPos> gone = target.gone();
            List<BlockPos> other = gone.stream().filter(at -> !met.containsKey(at)).toList();
            List<BlockPos> clear = sure.stream().filter(gone::contains).toList();
            boolean stopped = news.hits().stream().anyMatch(hit -> hit.how() != NeutronFlightsPayload.BROKE);
            String seen = "shot " + shots + " from " + from + " to " + to + " meets " + met + ", gone are " + gone + ", told is " + news.hits();
            if (!other.isEmpty() || !clear.equals(sure.subList(0, clear.size())) || clear.isEmpty() && !sure.isEmpty() && gone.isEmpty() && !stopped) {
                fault = seen;
            }
            for (NeutronFlightsPayload.Hit hit : news.hits()) {
                if (hit.ship() != target.id || met.keySet().stream().noneMatch(at -> Vec3.atCenterOf(Ships.get().spotOf(target.now().host(), at).block()).distanceTo(hit.aboard()) < 0.9)) {
                    fault = "told of a wrong place: " + seen;
                }
            }
            for (BlockPos at : gone) {
                Vec3 middleAboard = Vec3.atCenterOf(Ships.get().spotOf(target.now().host(), at).block());
                if (news.hits().stream().noneMatch(hit -> hit.how() == NeutronFlightsPayload.BROKE && middleAboard.distanceTo(hit.aboard()) < 0.9)) {
                    fault = "nobody was told of " + at + ": " + seen;
                }
            }
            from = to;
            speed = ShellFlight.after(speed);
            if (!met.isEmpty()) {
                hits += gone.isEmpty() ? 0 : 1;
                bounced += gone.isEmpty() && stopped ? 1 : 0;
                from = null; // from here on it is another way; the next shot begins when this one is over
            } else if (NeutronSimManager.getInstance().roundsInTheAir() == 0) {
                from = null;
            }
        }
    }

    private static void shootAt(GameTestHelper helper, String what, Consumer<Target> begin) {
        BlockPos dock = helper.absolutePos(new BlockPos(0, 160, 0));
        Range[] range = new Range[1];
        ShieldGameTests.ticking(helper, dock, 64).thenExecute(() -> range[0] = new Range(new Target(helper, dock, 3, 2, 3), 11)).thenExecuteAfter(3, () -> begin.accept(range[0].target)).thenIdle(2).thenWaitUntil(() -> {
            if (range[0].fault == null && range[0].shots <= 30) {
                range[0].tick();
            }
            helper.assertTrue(range[0].fault != null || range[0].shots > 30, "still shooting");
        }).thenExecute(() -> {
            Neutron.LOGGER.info("30 shells at a ship that {}: {} broke blocks, {} were stopped or bounced; {} blocks a tick", what, range[0].hits, range[0].bounced, range[0].target.way().length());
            helper.assertTrue(range[0].fault == null, "a ship that " + what + ": " + range[0].fault);
            helper.assertTrue(range[0].hits >= 15, "most must hit a ship that " + what + ", not " + range[0].hits);
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "ship_hit_rest", timeoutTicks = 1200)
    public static void aShellBreaksWhatItMeetsOfAShipThatHangsStill(GameTestHelper helper) {
        shootAt(helper, "hangs still", target -> {});
    }

    @GameTest(template = "empty", batch = "ship_hit_passing", timeoutTicks = 1200)
    public static void aShellBreaksWhatItMeetsOfAShipThatPasses(GameTestHelper helper) {
        shootAt(helper, "passes", target -> target.wantsX = 12.0);
    }

    @GameTest(template = "empty", batch = "ship_hit_turning", timeoutTicks = 1200)
    public static void aShellBreaksWhatItMeetsOfAShipThatTurns(GameTestHelper helper) {
        shootAt(helper, "turns", target -> {
            target.wantsX = 6.0;
            target.push(new Vec3(3.0, 0.0, 0.0), new Vec3(0.0, 0.0, 4.0));
            target.push(new Vec3(-3.0, 0.0, 0.0), new Vec3(0.0, 0.0, -4.0));
            target.push(new Vec3(0.0, 0.0, 3.0), new Vec3(0.0, 1.5, 0.0));
            target.push(new Vec3(0.0, 0.0, -3.0), new Vec3(0.0, -1.5, 0.0));
        });
    }

    /** What is taken from a ship in the air is gone at once, and only that. Everything that shoots at ships stands on this. */
    @GameTest(template = "empty", batch = "ship_hit_taken", timeoutTicks = 400)
    public static void whatIsShotAwayFromAShipIsGone(GameTestHelper helper) {
        BlockPos dock = helper.absolutePos(new BlockPos(0, 160, 0));
        Target[] target = new Target[1];
        ShieldGameTests.ticking(helper, dock, 32).thenExecute(() -> target[0] = new Target(helper, dock, 3, 2, 3)).thenExecuteAfter(5, () -> {
            Ships.Ship ship = target[0].now();
            List<BlockPos> some = List.of(target[0].home.offset(3, 0, 0), target[0].home.offset(0, 2, -1));
            String is = "ship " + ship.id() + ", " + ship.getClass().getSimpleName() + ", host " + ship.host().dimension().location() + ", has them " + some.stream().map(ship::contains).toList() + ", blocks " + some.stream().map(ship.host()::getBlockState).toList();
            ship.shootAway(some, at -> true);
            Set<BlockPos> gone = target[0].gone();
            helper.assertTrue(gone.equals(Set.copyOf(some)), is + "; after shootAway gone are " + gone);
        }).thenExecuteAfter(5, () -> {
            Set<BlockPos> gone = target[0].gone();
            helper.assertTrue(gone.isEmpty() && target[0].now() != null, "nothing else may go later: " + gone);
            // A chest aboard: it drops nothing of its own, and what was in it falls out where the ship is.
            BlockPos chest = target[0].home.offset(3, 0, 0);
            target[0].level.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
            ((ChestBlockEntity) target[0].level.getBlockEntity(chest)).setItem(5, new ItemStack(Items.DIAMOND, 7));
            Vec3 place = target[0].now().now().toWorld(Vec3.atCenterOf(chest));
            target[0].now().shootAway(List.of(chest), at -> true);
            List<ItemEntity> fallen = target[0].level.getEntitiesOfClass(ItemEntity.class, new AABB(place, place).inflate(6.0));
            int diamonds = fallen.stream().filter(item -> item.getItem().is(Items.DIAMOND)).mapToInt(item -> item.getItem().getCount()).sum();
            boolean other = fallen.stream().anyMatch(item -> !item.getItem().is(Items.DIAMOND));
            fallen.forEach(ItemEntity::discard);
            helper.assertTrue(target[0].level.getBlockState(chest).isAir() && diamonds == 7 && !other, "seven diamonds must lie at " + place + ", but there is " + fallen);
        }).thenSucceed();
    }

    /**
     * More blocks than may go in a tick, so some are asked about once more in the next. Whoever is asked about one of those puts a full chest
     * where another one was that has been asked about already and goes in the same tick: nobody has hit the chest, so it stays with all that is in it.
     * It is put in the second layer, as the third holds it: the ship parts with what hangs on nothing.
     */
    @GameTest(template = "empty", batch = "ship_hit_replaced", timeoutTicks = 600)
    public static void whatIsPutAboardWhileOthersGoStays(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        NeutronSimManager manager = NeutronSimManager.getInstance();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 160, 0));
        Target[] target = new Target[1];
        Set<BlockPos> once = new HashSet<>();
        BlockPos[] chest = new BlockPos[2];
        Consumer<BlockEvent.BreakEvent> swap = event -> {
            BlockPos at = event.getPos().immutable();
            if (once.add(at) || chest[1] != null) {
                return;
            }
            if (chest[0] == null) {
                chest[0] = at.getZ() == target[0].home.getZ() + 1 ? at : null;
            } else if (!at.equals(chest[0])) {
                chest[1] = at;
                level.setBlockAndUpdate(chest[0], Blocks.CHEST.defaultBlockState());
                ((ChestBlockEntity) level.getBlockEntity(chest[0])).setItem(3, new ItemStack(Items.DIAMOND, 5));
            }
        };
        ShieldGameTests.ticking(helper, dock, 48).thenExecute(() -> target[0] = new Target(helper, dock, 13, 13, 2)).thenExecuteAfter(3, () -> {
            NeoForge.EVENT_BUS.addListener(swap);
            Awake.whenOver(helper, () -> NeoForge.EVENT_BUS.unregister(swap));
            Vec3 middle = target[0].now().now().toWorld(Vec3.atCenterOf(target[0].home));
            for (int i = 0; i < 576; i++) {
                manager.launch(new Launch(level, middle.add(i % 24 - 12.0, i / 24 - 12.0, 16.0), new Vec3(0.0, 0.0, -1.0), 1, 1, at -> false, null, () -> true, result -> {}));
            }
        }).thenExecuteFor(30, () -> target[0].hold()).thenExecute(() -> {
            NeoForge.EVENT_BUS.unregister(swap);
            helper.assertTrue(chest[1] != null, "some must have been asked about twice");
            helper.assertTrue(level.getBlockEntity(chest[0]) instanceof ChestBlockEntity box && box.getItem(3).getCount() == 5, "the chest must stand there and be full, but there is " + level.getBlockState(chest[0]));
        }).thenSucceed();
    }

    /** A plate aboard whose keeper lies in land that is not loaded is a light hull, and no shell loads that land. */
    @GameTest(template = "empty", batch = "ship_hit_keeper", timeoutTicks = 600)
    public static void aShellAtAShipLoadsNoKeeper(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        NeutronSimManager manager = NeutronSimManager.getInstance();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 160, 0));
        BlockPos keeper = dock.north(7000);
        Supplier<Boolean> loaded = () -> level.getChunkSource().getChunkNow(keeper.getX() >> 4, keeper.getZ() >> 4) != null;
        Target[] target = new Target[1];
        BlockPos[] space = new BlockPos[1];
        ShieldGameTests.ticking(helper, dock, 32).thenExecute(() -> target[0] = new Target(helper, dock, 2, 2, 2, BuildingBlocks.RIVETED_IRON.get())).thenExecuteAfter(3, () -> {
            helper.assertTrue(!loaded.get(), "the keeper's land may not be loaded yet");
            space[0] = target[0].home.offset(0, 0, 2);
            level.setBlock(space[0], NeutronBlocks.MODULE_BODY.get().defaultBlockState(), Block.UPDATE_CLIENTS);
            BlockEntity body = level.getBlockEntity(space[0]);
            CompoundTag tag = body.saveWithoutMetadata(level.registryAccess());
            tag.putLongArray("owners", new long[] {keeper.subtract(space[0]).asLong()});
            tag.putIntArray("numbers", new int[] {-1});
            tag.putLongArray("solid", new long[] {-1L});
            tag.putIntArray("weights", new int[] {4});
            tag.putLongArray("claimed", new long[] {0L});
            body.loadWithComponents(tag, level.registryAccess());
            Vec3 aim = target[0].now().now().toWorld(Vec3.atCenterOf(target[0].home)).add(target[0].way());
            manager.launch(new Launch(level, aim.add(0.0, 0.0, 8.0), new Vec3(0.0, 0.0, -1.0), 1, 1, at -> false, null, () -> true, result -> {}));
        }).thenExecuteFor(10, () -> target[0].hold()).thenExecute(() -> {
            helper.assertTrue(!loaded.get(), "the shell has loaded the keeper's land");
            helper.assertTrue(target[0].gone().equals(Set.of(space[0])), "the light plate must go, and the iron behind it stand");
        }).thenSucceed();
    }

    /** Armour counts in the air as on the ground: riveted iron stops a shell, worked stone lets it through one block. */
    @GameTest(template = "empty", batch = "ship_hit_armour", timeoutTicks = 400)
    public static void theHullOfAShipHoldsAsItsMaterial(GameTestHelper helper) {
        NeutronSimManager manager = NeutronSimManager.getInstance();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 160, 0));
        Target[] target = new Target[1];
        GameTestSequence steps = ShieldGameTests.ticking(helper, dock, 32);
        for (Map.Entry<Block, Integer> hull : Map.<Block, Integer>of(BuildingBlocks.RIVETED_IRON.get(), 0, BuildingBlocks.HOLDSTONE_BRICKS.get(), 1).entrySet()) {
            steps.thenExecute(() -> target[0] = new Target(helper, dock, 3, 2, 3, hull.getKey())).thenExecuteAfter(3, () -> {
                Vec3 aim = target[0].now().now().toWorld(Vec3.atCenterOf(target[0].home)).add(target[0].way());
                manager.launch(new Launch(target[0].level, aim.add(0.0, 0.0, 8.0), new Vec3(0.0, 0.0, -1.0), 1, 1, at -> false, null, () -> true, result -> {}));
            }).thenExecuteFor(10, () -> target[0].hold()).thenExecute(() -> {
                Set<BlockPos> gone = target[0].gone();
                SubLevelContainer.getContainer(target[0].level).removeSubLevel(target[0].ship, SubLevelRemovalReason.REMOVED);
                helper.assertTrue(manager.roundsInTheAir() == 0 && gone.size() == hull.getValue(), hull + ", but gone are " + gone);
            });
        }
        steps.thenSucceed();
    }

    /**
     * A great gun tears the same hole into a ship that passes and turns as into the same box on the ground: wide along its way, a ball where it
     * gets stuck, more in every tick, and less in iron.
     */
    @GameTest(template = "empty", batch = "ship_hit_great", timeoutTicks = 1200)
    public static void aGreatShellTearsTheSameHoleAboard(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        NeutronSimManager manager = NeutronSimManager.getInstance();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 160, 0));
        BlockPos below = dock.below(50);
        List<BlockPos> ground = BlockPos.betweenClosedStream(below.offset(-6, -6, -8), below.offset(6, 6, 8)).map(BlockPos::immutable).toList();
        Target[] target = new Target[1];
        List<Integer> aboard = new ArrayList<>();
        Set<BlockPos> hole = new HashSet<>();
        int[] inLight = new int[1];
        GameTestSequence steps = ShieldGameTests.ticking(helper, dock, 48);
        for (Block of : List.of(Blocks.GLASS, Blocks.IRON_BLOCK)) {
            steps.thenExecute(() -> {
                aboard.clear();
                hole.clear();
                ground.forEach(at -> level.setBlock(at, of.defaultBlockState(), Block.UPDATE_CLIENTS));
                target[0] = new Target(helper, dock, 6, 6, 8, of);
            }).thenExecuteAfter(3, () -> {
                target[0].wantsX = 6.0;
                target[0].push(new Vec3(0.0, 0.0, 3.0), new Vec3(0.5, 0.0, 0.0));
                target[0].push(new Vec3(0.0, 0.0, -3.0), new Vec3(-0.5, 0.0, 0.0));
            }).thenExecuteFor(5, () -> target[0].hold()).thenExecute(() -> {
                Vec3 middle = target[0].now().now().toWorld(Vec3.atCenterOf(target[0].home)).add(target[0].way().scale(4.0));
                for (Vec3 at : List.of(middle, Vec3.atCenterOf(below))) {
                    manager.launch(new Launch(level, at.add(0.0, 0.0, 24.0), new Vec3(0.0, 0.0, -1.0), 2, 1, own -> false, null, () -> true, result -> {}));
                }
            }).thenExecuteFor(30, () -> {
                target[0].hold();
                Set<BlockPos> gone = target[0].gone();
                aboard.add(gone.size());
                hole.addAll(gone);
            }).thenExecute(() -> {
                int stood = (int) ground.stream().filter(at -> level.getBlockState(at).isAir()).count();
                BlockPos home = target[0].home;
                int[] layers = IntStream.rangeClosed(-8, 8).map(z -> (int) hole.stream().filter(at -> at.getZ() == home.getZ() - z).count()).toArray();
                List<Integer> byTick = aboard.stream().filter(n -> n > 0).toList();
                String told = of + ": " + hole.size() + " blocks aboard, by tick " + byTick + ", by layer " + Arrays.toString(layers) + ", and " + stood + " on the ground";
                Neutron.LOGGER.info("a great shell in {}", told);
                SubLevelContainer.getContainer(level).removeSubLevel(target[0].ship, SubLevelRemovalReason.REMOVED);
                ground.forEach(at -> level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
                helper.assertTrue(manager.roundsInTheAir() == 0 && !manager.isBreakingBlocks(), "all must be over");
                helper.assertTrue(hole.size() > 0.7 * stood && hole.size() < 1.4 * stood, "as large as on the ground: " + told);
                helper.assertTrue(byTick.stream().allMatch(n -> n <= NeutronSimManager.MOST_OF_A_SHIP), told);
                helper.assertTrue(hole.stream().noneMatch(at -> Math.abs(at.getX() - home.getX()) == 6 || Math.abs(at.getY() - home.getY()) == 6), "the rim stands: " + told);
                if (of == Blocks.GLASS) {
                    inLight[0] = hole.size();
                    helper.assertTrue(layers[0] >= 4 && layers[0] <= 10 && Arrays.stream(layers).max().orElse(0) >= 20 && byTick.size() >= 3, "a wide way in, then a ball that grows: " + told);
                } else {
                    helper.assertTrue(!hole.isEmpty() && 2 * hole.size() < inLight[0], "iron holds better: " + told);
                }
            });
        }
        steps.thenSucceed();
    }

    /** A ship of one block, and three shells at it: the first takes all of her, and the others find nothing. */
    @GameTest(template = "empty", batch = "ship_hit_last", timeoutTicks = 400)
    public static void aShellTakesTheLastBlockOfAShip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        NeutronSimManager manager = NeutronSimManager.getInstance();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 160, 0));
        Target[] target = new Target[1];
        ShieldGameTests.ticking(helper, dock, 32).thenExecute(() -> target[0] = new Target(helper, dock, 0, 0, 0)).thenExecuteAfter(3, () -> {
            Vec3 aim = target[0].now().now().toWorld(Vec3.atCenterOf(target[0].home)).add(target[0].way());
            for (int i = 0; i < 3; i++) {
                manager.launch(new Launch(level, aim.add(0.0, 0.0, 4.0 + i), new Vec3(0.0, 0.0, -1.0), 1, 1, at -> false, null, () -> true, result -> {}));
            }
        }).thenExecuteAfter(10, () -> {
            helper.assertTrue(level.getBlockState(target[0].home).isAir(), "her last block must be gone");
            helper.assertTrue(target[0].now() == null && !manager.isBreakingBlocks(), "and she with it");
        }).thenSucceed();
    }

    /** Where nobody may break anything a ship stays whole. A volley breaks only so many blocks of one in a tick, and all of it goes. */
    @GameTest(template = "empty", batch = "ship_hit_volley", timeoutTicks = 1200)
    public static void aShipIsProtectedAndAVolleyEatsItsWayIn(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        NeutronSimManager manager = NeutronSimManager.getInstance();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 160, 0));
        Target[] target = new Target[1];
        List<Integer> goneByTick = new ArrayList<>();
        int[] asked = new int[1];
        Consumer<BlockEvent.BreakEvent> protection = event -> {
            asked[0]++;
            event.setCanceled(true);
        };
        Runnable volley = () -> {
            Vec3 middle = target[0].now().now().toWorld(Vec3.atCenterOf(target[0].home));
            for (int y = -12; y < 12; y++) {
                for (int x = -12; x < 12; x++) {
                    manager.launch(new Launch(level, middle.add(x + 0.5, y + 0.5, 16.0), new Vec3(0.0, 0.0, -1.0), 1, 1, at -> false, null, () -> true, result -> {}));
                }
            }
        };
        ShieldGameTests.ticking(helper, dock, 48).thenExecute(() -> target[0] = new Target(helper, dock, 13, 13, 2)).thenExecuteAfter(3, () -> {
            NeoForge.EVENT_BUS.addListener(protection);
            Awake.whenOver(helper, () -> NeoForge.EVENT_BUS.unregister(protection));
            volley.run();
        }).thenExecuteFor(20, () -> target[0].hold()).thenExecute(() -> {
            NeoForge.EVENT_BUS.unregister(protection);
            int gone = target[0].gone().size();
            helper.assertTrue(manager.roundsInTheAir() == 0 && asked[0] >= 500 && gone == 0, "a protected ship must stop them all: " + manager.roundsInTheAir() + " fly, " + asked[0] + " asked, " + gone + " gone");
            volley.run();
        }).thenExecuteFor(30, () -> {
            target[0].hold();
            goneByTick.add(target[0].gone().size());
        }).thenExecute(() -> {
            int all = goneByTick.stream().mapToInt(n -> n).sum();
            Neutron.LOGGER.info("576 shells at a ship broke {} blocks, by tick {}", all, goneByTick.stream().filter(n -> n > 0).toList());
            helper.assertTrue(manager.roundsInTheAir() == 0 && !manager.isBreakingBlocks(), "all must be over");
            helper.assertTrue(all >= 1000 && goneByTick.contains(NeutronSimManager.MOST_OF_A_SHIP) && goneByTick.stream().allMatch(n -> n <= NeutronSimManager.MOST_OF_A_SHIP), "each breaks two blocks, and as many as may go of a ship in a tick but never more: " + goneByTick);
        }).thenSucceed();
    }

    /** What waits for its turn aboard is asked for again: when somebody forbids it after the first tick, the rest stays. */
    @GameTest(template = "empty", batch = "ship_hit_forbidden", timeoutTicks = 600)
    public static void whatIsForbiddenWhileItWaitsStaysAboard(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        NeutronSimManager manager = NeutronSimManager.getInstance();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 160, 0));
        Target[] target = new Target[1];
        int[] gone = new int[1];
        Consumer<BlockEvent.BreakEvent> protection = event -> event.setCanceled(gone[0] > 0);
        ShieldGameTests.ticking(helper, dock, 48).thenExecute(() -> target[0] = new Target(helper, dock, 13, 13, 2)).thenExecuteAfter(3, () -> {
            NeoForge.EVENT_BUS.addListener(protection);
            Awake.whenOver(helper, () -> NeoForge.EVENT_BUS.unregister(protection));
            Vec3 middle = target[0].now().now().toWorld(Vec3.atCenterOf(target[0].home));
            for (int i = 0; i < 576; i++) {
                manager.launch(new Launch(level, middle.add(i % 24 - 12.0, i / 24 - 12.0, 16.0), new Vec3(0.0, 0.0, -1.0), 1, 1, at -> false, null, () -> true, result -> {}));
            }
        }).thenExecuteFor(30, () -> {
            target[0].hold();
            gone[0] += target[0].gone().size();
        }).thenExecute(() -> helper.assertTrue(manager.roundsInTheAir() == 0 && !manager.isBreakingBlocks() && gone[0] == NeutronSimManager.MOST_OF_A_SHIP,
            "only what went in the first tick is gone, not " + gone[0])).thenSucceed();
    }
}
