package dev.projectneutron.neutron.gametest;

import com.mojang.authlib.GameProfile;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.CombatBlocks;
import dev.projectneutron.neutron.block.MissileNestBlockEntity;
import dev.projectneutron.neutron.block.ShieldProjectorBlockEntity;
import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/**
 * Ground missile nest in the running game (step 1): crouch-aiming, launch, flight, and edge-case tests with zero
 * Minecraft entities.
 */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class MissileNestGameTests {
    private static final BlockState GLASS = Blocks.GLASS.defaultBlockState();
    private static final BlockState STONE = Blocks.STONE.defaultBlockState();

    private MissileNestGameTests() {}

    /** Good shot: cold climb, motor fire, turn, armed burst on target block, zero entities spawned. */
    @GameTest(template = "empty", batch = "missile_good_shot", timeoutTicks = 1200)
    public static void aMissileHitsItsTargetBlock(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos nest = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos target = nest.east(60);
        BlockPos mid = nest.east(30);
        List<NeutronFlightsPayload.Round> rounds = new ArrayList<>();
        List<NeutronFlightsPayload.End> ends = new ArrayList<>();
        recordNews(helper, mid, rounds, ends);
        AABB corridor = new AABB(Vec3.atCenterOf(nest), Vec3.atCenterOf(target)).inflate(16.0, 48.0, 16.0);

        ShieldGameTests.ticking(helper, mid, 64).thenExecute(() -> {
            level.setBlockAndUpdate(nest, CombatBlocks.MISSILE_NEST.get().defaultBlockState());
            level.setBlockAndUpdate(target, GLASS);
            MissileNestBlockEntity launcher = nestEntity(level, nest);
            launcher.setTarget(target);
            helper.assertTrue(launcher.fire(null), "ground nest must accept a valid shot");
        }).thenExecuteAfter(1, () -> {
            helper.assertTrue(inTheAir() == 1, "one missile must be in the air, found " + inTheAir());
            helper.assertTrue(level.getEntities((Entity) null, corridor, e -> true).isEmpty(), "missiles must spawn zero entities");
        }).thenWaitUntil(() -> landed(helper)).thenExecuteAfter(1, () -> {
            helper.assertTrue(
                rounds.stream().anyMatch(r -> r.isMissile() && r.reason() == NeutronFlightsPayload.LAUNCHED && !r.isBurning()),
                "must report cold launch first: " + rounds
            );
            helper.assertTrue(
                rounds.stream().anyMatch(r -> r.isMissile() && r.isBurning()),
                "must report motor ignition: " + rounds
            );
            helper.assertTrue(
                ends.size() == 1 && ends.getFirst().why() == NeutronFlightsPayload.BURST
                    && ends.getFirst().at().closerThan(Vec3.atCenterOf(target), 3.0),
                "must burst at the target block, got: " + ends
            );
            helper.assertTrue(level.getBlockState(target).isAir(), "target light-hull block must break");
            helper.assertTrue(level.getBlockState(nest).is(CombatBlocks.MISSILE_NEST.get()), "launcher block must stay intact");
            helper.assertTrue(level.getEntities((Entity) null, corridor, e -> true).isEmpty(), "missiles must leave zero entities");
            clear(level, List.of(nest, target));
        }).thenSucceed();
    }

    /** Real interaction on flat ground: crouch-click nest, look at 60-block target, stand up to lock, obstructed ray & range checks, then fire. */
    @GameTest(template = "empty", batch = "missile_aim_60", timeoutTicks = 1200)
    public static void aPlayerCrouchAimsAndLocksAtSixtyBlocks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos nest = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos target = nest.east(60).above(1);
        BlockPos wallBottom = nest.east(3);
        BlockPos wallTop = wallBottom.above(1);
        List<BlockPos> floor = BlockPos.betweenClosedStream(nest.offset(-2, -1, -1), nest.offset(61, -1, 1))
            .map(BlockPos::immutable).toList();
        TestPlayer player = new TestPlayer(level, "aimer");

        ShieldGameTests.ticking(helper, nest.east(30), 64).thenExecute(() -> {
            floor.forEach(p -> level.setBlockAndUpdate(p, STONE));
            level.setBlockAndUpdate(nest, CombatBlocks.MISSILE_NEST.get().defaultBlockState());
            level.setBlockAndUpdate(target, GLASS);
            player.setPos(nest.getX() - 1.5, nest.getY(), nest.getZ() + 0.5);
            player.setShiftKeyDown(true);
            use(level, nest, player);
            helper.assertTrue(nestEntity(level, nest).aimer() == player, "crouch-click must begin aiming");
            // Keep crouching, look straight east at the target 60 blocks away on flat ground, then stand up.
            player.setShiftKeyDown(false);
            player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(target));
        }).thenExecuteAfter(2, () -> {
            MissileNestBlockEntity launcher = nestEntity(level, nest);
            helper.assertTrue(launcher.aimer() == null, "standing up must finish aiming");
            helper.assertTrue(target.equals(launcher.target()), "must lock target 60 blocks away on flat ground, got " + launcher.target());

            // Obstructed ray inside 6-block exclusion zone: must stop at the wall, reject as too close, and keep the old target.
            level.setBlockAndUpdate(wallBottom, STONE);
            level.setBlockAndUpdate(wallTop, STONE);
            player.setShiftKeyDown(true);
            use(level, nest, player);
            player.setShiftKeyDown(false);
            player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(target));
        }).thenExecuteAfter(2, () -> {
            MissileNestBlockEntity launcher = nestEntity(level, nest);
            helper.assertTrue(launcher.aimer() == null, "obstructed lock must end aiming");
            helper.assertTrue(target.equals(launcher.target()), "obstructed ray must keep previous target, got " + launcher.target());

            // Out-of-range stored target (> 192 blocks) must be refused when firing.
            launcher.setTarget(nest.east(220));
            helper.assertTrue(!launcher.fire(player), "out-of-range stored target must be refused");
            launcher.setTarget(target);

            // Clear wall and fire with normal right-click.
            clear(level, List.of(wallBottom, wallTop));
            use(level, nest, player);
        }).thenExecuteAfter(1, () -> {
            helper.assertTrue(inTheAir() == 1, "normal click on locked nest must fire");
        }).thenWaitUntil(() -> landed(helper)).thenExecuteAfter(1, () -> {
            helper.assertTrue(level.getBlockState(target).isAir(), "locked 60-block target must be destroyed");
            clear(level, List.of(nest, target));
            clear(level, floor);
        }).thenSucceed();
    }

    /** Walking more than 8 blocks away or breaking the nest while aiming cancels without locking. */
    @GameTest(template = "empty", batch = "missile_aim_cancel", timeoutTicks = 1200)
    public static void walkingAwayOrBreakingNestCancelsAiming(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos nest = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos target = nest.east(30).above(1);
        TestPlayer player = new TestPlayer(level, "walker");

        ShieldGameTests.ticking(helper, nest.east(15), 48).thenExecute(() -> {
            level.setBlockAndUpdate(nest, CombatBlocks.MISSILE_NEST.get().defaultBlockState());
            level.setBlockAndUpdate(target, GLASS);
            player.setPos(nest.getX() - 1.5, nest.getY(), nest.getZ() + 0.5);
            player.setShiftKeyDown(true);
            use(level, nest, player);
            helper.assertTrue(nestEntity(level, nest).aimer() == player, "must start aiming");
            // Walk 10 blocks away (> 8 block reach).
            player.setPos(nest.getX() - 10.5, nest.getY(), nest.getZ() + 0.5);
        }).thenExecuteAfter(2, () -> {
            MissileNestBlockEntity launcher = nestEntity(level, nest);
            helper.assertTrue(launcher.aimer() == null, "walking > 8 blocks away must cancel aiming");
            player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(target));
            player.setShiftKeyDown(false);
        }).thenExecuteAfter(2, () -> {
            helper.assertTrue(nestEntity(level, nest).target() == null, "standing up after walking away must not lock");

            // Now start aiming again and break the nest before standing up.
            player.setPos(nest.getX() - 1.5, nest.getY(), nest.getZ() + 0.5);
            player.setShiftKeyDown(true);
            use(level, nest, player);
            helper.assertTrue(nestEntity(level, nest).aimer() == player, "must start aiming again");
            level.setBlockAndUpdate(nest, Blocks.AIR.defaultBlockState());
            player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(target));
            player.setShiftKeyDown(false);
        }).thenExecuteAfter(2, () -> {
            helper.assertTrue(level.getBlockEntity(nest) == null, "broken nest must stay gone");
            clear(level, List.of(target));
        }).thenSucceed();
    }

    /** Two players: a nest takes one aimer at a time, and one player aims only one nest at a time. */
    @GameTest(template = "empty", batch = "missile_aim_two_players", timeoutTicks = 1200)
    public static void twoPlayersAimingRules(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos nest1 = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos nest2 = nest1.south(3);
        BlockPos target1 = nest1.east(40).above(1);
        BlockPos target2 = nest2.east(40).above(1);
        TestPlayer alice = new TestPlayer(level, "alice");
        TestPlayer bob = new TestPlayer(level, "bob");

        ShieldGameTests.ticking(helper, nest1.east(20), 48).thenExecute(() -> {
            level.setBlockAndUpdate(nest1, CombatBlocks.MISSILE_NEST.get().defaultBlockState());
            level.setBlockAndUpdate(nest2, CombatBlocks.MISSILE_NEST.get().defaultBlockState());
            level.setBlockAndUpdate(target1, GLASS);
            level.setBlockAndUpdate(target2, GLASS);

            alice.setPos(nest1.getX() - 1.5, nest1.getY(), nest1.getZ() + 0.5);
            bob.setPos(nest1.getX() - 1.5, nest1.getY(), nest1.getZ() + 1.5);
            alice.setShiftKeyDown(true);
            bob.setShiftKeyDown(true);

            use(level, nest1, alice);
            helper.assertTrue(nestEntity(level, nest1).aimer() == alice, "alice must claim nest1");

            // Bob cannot steal nest1 while alice is actively aiming it.
            use(level, nest1, bob);
            helper.assertTrue(nestEntity(level, nest1).aimer() == alice, "bob must not steal nest1 from alice");

            // Alice claims nest2 -> releases nest1 automatically (one nest per player).
            use(level, nest2, alice);
            helper.assertTrue(nestEntity(level, nest1).aimer() == null, "claiming nest2 must release nest1");
            helper.assertTrue(nestEntity(level, nest2).aimer() == alice, "alice must now aim nest2");

            // Now bob can claim the free nest1.
            use(level, nest1, bob);
            helper.assertTrue(nestEntity(level, nest1).aimer() == bob, "bob must claim free nest1");

            bob.setShiftKeyDown(false);
            alice.setShiftKeyDown(false);
            bob.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(target1));
            alice.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(target2));
        }).thenExecuteAfter(2, () -> {
            helper.assertTrue(target1.equals(nestEntity(level, nest1).target()), "bob must lock target1 on nest1, got " + nestEntity(level, nest1).target());
            helper.assertTrue(target2.equals(nestEntity(level, nest2).target()), "alice must lock target2 on nest2, got " + nestEntity(level, nest2).target());
            clear(level, List.of(nest1, nest2, target1, target2));
        }).thenSucceed();
    }

    /** A cruising missile sends periodic server refreshes so late joiners and re-entering viewers catch up within 0.5 s. */
    @GameTest(template = "empty", batch = "missile_refresh", timeoutTicks = 1200)
    public static void flyingMissileRefreshesPeriodicallyForLateJoiners(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos nest = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos target = nest.east(120);
        BlockPos mid = nest.east(60);
        List<Long> updateTicks = new ArrayList<>();
        helper.onEachTick(() -> {
            NeutronFlightsPayload news = NeutronSimManager.getInstance().flightNews(level.dimension(), Vec3.atCenterOf(mid));
            if (news.rounds().stream().anyMatch(NeutronFlightsPayload.Round::isMissile)) {
                updateTicks.add(level.getGameTime());
            }
        });

        ShieldGameTests.ticking(helper, mid, 80).thenExecute(() -> {
            level.setBlockAndUpdate(nest, CombatBlocks.MISSILE_NEST.get().defaultBlockState());
            level.setBlockAndUpdate(target, GLASS);
            MissileNestBlockEntity launcher = nestEntity(level, nest);
            launcher.setTarget(target);
            helper.assertTrue(launcher.fire(null), "nest must fire long-range shot");
        }).thenExecuteAfter(1, () -> {
            helper.assertTrue(inTheAir() == 1, "missile must launch");
        }).thenWaitUntil(() -> landed(helper)).thenExecuteAfter(1, () -> {
            helper.assertTrue(updateTicks.size() >= 4, "missile must emit multiple periodic updates, got " + updateTicks.size());
            long maxGap = 0;
            for (int i = 1; i < updateTicks.size(); i++) {
                maxGap = Math.max(maxGap, updateTicks.get(i) - updateTicks.get(i - 1));
            }
            helper.assertTrue(
                maxGap <= NeutronFlightsPayload.MISSILE_REFRESH_TICKS,
                "max gap between missile updates must be <= " + NeutronFlightsPayload.MISSILE_REFRESH_TICKS + " ticks, got " + maxGap
            );
            clear(level, List.of(nest, target));
        }).thenSucceed();
    }

    /** Target block gone mid-flight: sight drops out, missile goes blind and never bursts on empty air. */
    @GameTest(template = "empty", batch = "missile_target_gone", timeoutTicks = 1200)
    public static void targetGoneMidFlightBlindsTheMissile(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos nest = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos target = nest.east(100);
        BlockPos mid = nest.east(50);
        List<NeutronFlightsPayload.Round> rounds = new ArrayList<>();
        List<NeutronFlightsPayload.End> ends = new ArrayList<>();
        recordNews(helper, mid, rounds, ends);

        ShieldGameTests.ticking(helper, mid, 80).thenExecute(() -> {
            level.setBlockAndUpdate(nest, CombatBlocks.MISSILE_NEST.get().defaultBlockState());
            level.setBlockAndUpdate(target, GLASS);
            MissileNestBlockEntity launcher = nestEntity(level, nest);
            launcher.setTarget(target);
            helper.assertTrue(launcher.fire(null), "nest must queue shot while target stands");
        }).thenExecuteAfter(1, () -> {
            helper.assertTrue(inTheAir() == 1, "missile must launch before target is removed");
            level.setBlockAndUpdate(target, Blocks.AIR.defaultBlockState());
        }).thenWaitUntil(() -> landed(helper)).thenExecuteAfter(1, () -> {
            helper.assertTrue(ends.size() == 1, "missile must end once, got: " + ends);
            helper.assertTrue(
                ends.getFirst().why() != NeutronFlightsPayload.BURST,
                "blinded missile must not burst on the gone target: " + ends
            );
            clear(level, List.of(nest));
        }).thenSucceed();
    }

    /** Launcher broken (or replaced) between queueing and the tick's launch: nothing fires and target stands. */
    @GameTest(template = "empty", batch = "missile_launcher_broken", timeoutTicks = 1200)
    public static void brokenLauncherBeforeShotDoesNotFire(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos nest = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos target = nest.east(40);

        ShieldGameTests.ticking(helper, nest.east(20), 48).thenExecute(() -> {
            level.setBlockAndUpdate(nest, CombatBlocks.MISSILE_NEST.get().defaultBlockState());
            level.setBlockAndUpdate(target, GLASS);
            MissileNestBlockEntity launcher = nestEntity(level, nest);
            launcher.setTarget(target);
            helper.assertTrue(launcher.fire(null), "nest must queue shot before breaking");
            level.setBlockAndUpdate(nest, Blocks.AIR.defaultBlockState());
        }).thenExecuteAfter(2, () -> {
            helper.assertTrue(inTheAir() == 0, "broken nest must not launch a missile");
            helper.assertTrue(level.getBlockState(target).is(Blocks.GLASS), "target must stand");
            // Same if the block entity is unloaded/replaced before the tick runs.
            level.setBlockAndUpdate(nest, CombatBlocks.MISSILE_NEST.get().defaultBlockState());
            MissileNestBlockEntity launcher = nestEntity(level, nest);
            launcher.setTarget(target);
            helper.assertTrue(launcher.fire(null), "rebuilt nest must queue shot");
            CompoundTag saved = launcher.saveWithFullMetadata(level.registryAccess());
            level.removeBlockEntity(nest);
            level.setBlockEntity(BlockEntity.loadStatic(nest, level.getBlockState(nest), saved, level.registryAccess()));
        }).thenExecuteAfter(2, () -> {
            helper.assertTrue(inTheAir() == 0, "replaced nest entity must not fire stale queued shot");
            helper.assertTrue(level.getBlockState(target).is(Blocks.GLASS), "target must still stand");
            clear(level, List.of(nest, target));
        }).thenSucceed();
    }

    /** A shield covering the target stops the missile, drains shield strength, and spares the target block. */
    @GameTest(template = "empty", batch = "missile_shield", timeoutTicks = 1200)
    public static void aShieldInBetweenStopsTheMissile(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos nest = helper.absolutePos(new BlockPos(0, 60, 0));
        BlockPos target = nest.east(60);
        BlockPos mid = nest.east(30);
        BlockPos motor = target.west(3).below(1);
        List<NeutronFlightsPayload.Round> rounds = new ArrayList<>();
        List<NeutronFlightsPayload.End> ends = new ArrayList<>();
        recordNews(helper, mid, rounds, ends);
        float[] before = new float[1];

        ShieldGameTests.ticking(helper, mid, 64).thenExecute(() -> {
            ShieldGameTests.powered(level, motor, 0, 0.8f, 1);
            level.setBlockAndUpdate(nest, CombatBlocks.MISSILE_NEST.get().defaultBlockState());
            level.setBlockAndUpdate(target, GLASS);
        }).thenExecuteAfter(3, () -> {
            before[0] = shieldStrength(level, motor);
            MissileNestBlockEntity launcher = nestEntity(level, nest);
            launcher.setTarget(target);
            helper.assertTrue(launcher.fire(null), "nest must fire toward shielded target");
        }).thenExecuteAfter(1, () -> {
            helper.assertTrue(inTheAir() == 1, "missile must be flying toward the shield");
        }).thenWaitUntil(() -> landed(helper)).thenExecuteAfter(1, () -> {
            helper.assertTrue(
                ends.size() == 1 && ends.getFirst().why() == NeutronFlightsPayload.AT_SHIELD,
                "missile must end at shield (AT_SHIELD=2), got: " + ends
            );
            helper.assertTrue(
                shieldStrength(level, motor) < before[0] - 0.05f,
                "missile must drain shield strength from " + before[0] + ", still " + shieldStrength(level, motor)
            );
            helper.assertTrue(level.getBlockState(target).is(Blocks.GLASS), "target behind shield must remain intact");
            clear(level, List.of(nest, target, motor.above(), motor));
        }).thenSucceed();
    }

    /** Unloaded target chunk: never force-loaded at launch or mid-flight, and no missile locks onto unloaded chunks. */
    @GameTest(template = "empty", batch = "missile_unloaded_target", timeoutTicks = 1200)
    public static void unloadedTargetChunkIsNeverLoaded(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos nest = helper.absolutePos(new BlockPos(0, 60, 0)).north(3000);
        BlockPos farTarget = nest.west(160);
        BlockPos midTarget = nest.east(184);
        int farChunkX = farTarget.getX() >> 4;
        int farChunkZ = farTarget.getZ() >> 4;
        int midChunkX = midTarget.getX() >> 4;
        int midChunkZ = midTarget.getZ() >> 4;
        Supplier<List<Integer>> gapLoaded = () -> IntStream.rangeClosed(6, 8)
            .filter(away -> level.getChunkSource().getChunkNow((nest.getX() >> 4) + away, nest.getZ() >> 4) != null)
            .boxed().toList();
        List<NeutronFlightsPayload.Round> rounds = new ArrayList<>();
        List<NeutronFlightsPayload.End> ends = new ArrayList<>();
        recordNews(helper, nest, rounds, ends);

        ShieldGameTests.ticking(helper, nest, 32).thenExecute(() -> {
            helper.assertTrue(level.getChunkSource().getChunkNow(farChunkX, farChunkZ) == null, "far target chunk must start unloaded");
            helper.assertTrue(gapLoaded.get().isEmpty(), "gap chunks must start unloaded: " + gapLoaded.get());
            level.setBlockAndUpdate(nest, CombatBlocks.MISSILE_NEST.get().defaultBlockState());
            MissileNestBlockEntity launcher = nestEntity(level, nest);
            launcher.setTarget(farTarget);
            helper.assertTrue(launcher.fire(null), "fire queues wish for server check");
        }).thenExecuteAfter(3, () -> {
            helper.assertTrue(inTheAir() == 0, "missile must not launch against an unloaded target chunk");
            helper.assertTrue(level.getChunkSource().getChunkNow(farChunkX, farChunkZ) == null, "targeting must never load the far chunk");
            // Part B: load a distant target chunk briefly to launch, then unforce it mid-flight while gap chunks stay unloaded.
            level.setChunkForced(midChunkX, midChunkZ, true);
        }).thenWaitUntil(() -> {
            helper.assertTrue(level.getChunkSource().getChunkNow(midChunkX, midChunkZ) != null, "mid target chunk must load when forced");
        }).thenExecute(() -> {
            level.setBlockAndUpdate(midTarget, GLASS);
            MissileNestBlockEntity launcher = nestEntity(level, nest);
            launcher.setTarget(midTarget);
            helper.assertTrue(launcher.fire(null), "nest must fire once mid target chunk is loaded");
        }).thenExecuteAfter(1, () -> {
            helper.assertTrue(inTheAir() == 1, "missile must be airborne before target chunk unloads");
            level.setChunkForced(midChunkX, midChunkZ, false);
        }).thenWaitUntil(() -> landed(helper)).thenExecuteAfter(1, () -> {
            helper.assertTrue(gapLoaded.get().isEmpty(), "flying missile must never load intermediate unloaded chunks: " + gapLoaded.get());
            helper.assertTrue(level.getChunkSource().getChunkNow(farChunkX, farChunkZ) == null, "far target chunk must stay unloaded");
            helper.assertTrue(
                ends.size() == 1 && ends.getFirst().why() == NeutronFlightsPayload.LOST,
                "missile reaching unloaded world edge must end cleanly with LOST, got: " + ends
            );
            clear(level, List.of(nest));
        }).thenSucceed();
    }

    private static final class TestPlayer extends Player {
        TestPlayer(ServerLevel level, String name) {
            super(level, BlockPos.ZERO, 0.0f, new GameProfile(UUID.randomUUID(), name));
        }

        @Override
        public boolean isSpectator() {
            return false;
        }

        @Override
        public boolean isCreative() {
            return false;
        }
    }

    private static void use(ServerLevel level, BlockPos at, Player player) {
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false);
        level.getBlockState(at).useWithoutItem(level, player, hit);
    }

    private static void recordNews(
        GameTestHelper helper, BlockPos eye, List<NeutronFlightsPayload.Round> rounds, List<NeutronFlightsPayload.End> ends
    ) {
        helper.onEachTick(() -> {
            NeutronFlightsPayload news = NeutronSimManager.getInstance().flightNews(helper.getLevel().dimension(), Vec3.atCenterOf(eye));
            rounds.addAll(news.rounds());
            ends.addAll(news.ends());
        });
    }

    private static MissileNestBlockEntity nestEntity(ServerLevel level, BlockPos at) {
        return (MissileNestBlockEntity) level.getBlockEntity(at);
    }

    private static float shieldStrength(ServerLevel level, BlockPos motor) {
        return ((ShieldProjectorBlockEntity) level.getBlockEntity(motor.above())).strength();
    }

    private static int inTheAir() {
        return NeutronSimManager.getInstance().roundsInTheAir();
    }

    private static void landed(GameTestHelper helper) {
        helper.assertTrue(inTheAir() == 0, inTheAir() + " round(s) still in the air");
    }

    private static void clear(ServerLevel level, List<BlockPos> blocks) {
        blocks.forEach(at -> level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState()));
    }
}
