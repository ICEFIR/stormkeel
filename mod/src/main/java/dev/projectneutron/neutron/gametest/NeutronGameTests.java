package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.block.BuildingParts;
import dev.projectneutron.neutron.block.Turbines;
import dev.projectneutron.neutron.NeutronConfig;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.CombatBlocks;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.block.ShieldProjectorBlockEntity;
import dev.projectneutron.neutron.item.NeutronItems;
import dev.projectneutron.neutron.lab.NeutronLabService;
import dev.projectneutron.neutron.lab.PremadeShipBlueprints;
import dev.projectneutron.neutron.net.NeutronBattleSnapshotPayload;
import dev.projectneutron.neutron.net.NeutronLabActionPayload;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.projectneutron.neutron.sim.NeutronWorldSavedData;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

/**
 * Live headless Minecraft 1.21.1 NeoForge `GameTest` suite (`just mod-gametest`).
 *
 * Verifies real block placement, diegetic right-click interactions, live Rust SIMD JNI
 * inside a running Minecraft server, `/neutron` commands, and Overworld `SavedData` snapshots.
 */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class NeutronGameTests {
    private NeutronGameTests() {}

    public static void registerGameTests(RegisterGameTestsEvent event) {
        event.register(NeutronGameTests.class);
        event.register(SubLevelGameTests.class);
        event.register(DriveGameTests.class);
        event.register(BuildingBlockGameTests.class);
        event.register(StillWaterGameTests.class);
        event.register(DeepLavaGameTests.class);
        event.register(ModuleGameTests.class);
        event.register(MachineMovesGameTests.class);
        event.register(CraneGameTests.class);
        event.register(MachineLeverGameTests.class);
        event.register(PlateGameTests.class);
        event.register(MachineGameTests.class);
        event.register(ShipSaveGameTests.class);
        event.register(ShipWatchGameTests.class);
    }

    /** The game would put all tests anywhere within 15 million blocks. Far out, ships may fall through the ground, by chance from run to run. */
    @GameTest(template = "empty")
    public static void testsStandNearTheMiddleOfTheWorld(GameTestHelper helper) {
        BlockPos at = helper.absolutePos(BlockPos.ZERO);
        helper.assertTrue(Math.max(Math.abs(at.getX()), Math.abs(at.getZ())) < 10_000, "tests must stand near the middle of the world, not at " + at);
        helper.succeed();
    }

    /** Where a test happens to stand must not decide what it finds. */
    @GameTest(template = "empty", batch = "land_around")
    public static void theLandRoundEveryTestRuns(GameTestHelper helper) {
        Awake.mustRunAround(helper);
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void rustSimLiveAndAllBlocksPlaceable(GameTestHelper helper) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        helper.assertTrue(mgr.isRunning(), "Rust SIMD NativeSimBridge must be live inside GameTest server");

        helper.setBlock(new BlockPos(0, 1, 0), CombatBlocks.SHIELD_PROJECTOR.get());
        helper.setBlock(new BlockPos(1, 1, 0), NeutronBlocks.KINETIC_FLUX_GENERATOR.get());
        helper.setBlock(new BlockPos(2, 1, 0), NeutronBlocks.VISCOUS_TURBINE.get());
        helper.setBlock(new BlockPos(3, 1, 0), NeutronBlocks.EMP_TURRET_BASE.get());
        helper.setBlock(new BlockPos(0, 1, 2), NeutronBlocks.ACCELERATOR_BREECH.get());
        helper.setBlock(new BlockPos(1, 1, 2), NeutronBlocks.ACCELERATOR_COIL.get());
        helper.setBlock(new BlockPos(2, 1, 2), BuildingParts.NEUTRON_CRYSTAL_BLOCK.get());

        helper.assertBlockPresent(CombatBlocks.SHIELD_PROJECTOR.get(), new BlockPos(0, 1, 0));
        helper.assertBlockPresent(NeutronBlocks.KINETIC_FLUX_GENERATOR.get(), new BlockPos(1, 1, 0));
        helper.assertBlockPresent(NeutronBlocks.VISCOUS_TURBINE.get(), new BlockPos(2, 1, 0));
        helper.assertBlockPresent(NeutronBlocks.EMP_TURRET_BASE.get(), new BlockPos(3, 1, 0));
        helper.assertBlockPresent(NeutronBlocks.ACCELERATOR_BREECH.get(), new BlockPos(0, 1, 2));
        helper.assertBlockPresent(NeutronBlocks.ACCELERATOR_COIL.get(), new BlockPos(1, 1, 2));
        helper.assertBlockPresent(BuildingParts.NEUTRON_CRYSTAL_BLOCK.get(), new BlockPos(2, 1, 2));

        // Guard against X-ray neighbor face culling on all 6 non-full-cube machinery models.
        helper.assertTrue(!CombatBlocks.SHIELD_PROJECTOR.get().defaultBlockState().canOcclude(), "shield_projector must set noOcclusion()");
        helper.assertTrue(!NeutronBlocks.KINETIC_FLUX_GENERATOR.get().defaultBlockState().canOcclude(), "kinetic_flux_generator must set noOcclusion()");
        helper.assertTrue(!NeutronBlocks.VISCOUS_TURBINE.get().defaultBlockState().canOcclude(), "viscous_turbine must set noOcclusion()");
        helper.assertTrue(!NeutronBlocks.EMP_TURRET_BASE.get().defaultBlockState().canOcclude(), "emp_turret_base must set noOcclusion()");
        helper.assertTrue(!NeutronBlocks.ACCELERATOR_BREECH.get().defaultBlockState().canOcclude(), "accelerator_breech must set noOcclusion()");
        helper.assertTrue(!NeutronBlocks.ACCELERATOR_COIL.get().defaultBlockState().canOcclude(), "accelerator_coil must set noOcclusion()");
        helper.assertTrue(BuildingParts.NEUTRON_CRYSTAL_BLOCK.get().defaultBlockState().canOcclude(), "neutron_crystal_block is a full cube");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void diegeticBlockAndItemInteractionsRunRustSimWithoutAdvancingClock(GameTestHelper helper) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        helper.assertTrue(mgr.isRunning(), "Rust SIMD NativeSimBridge must be live");

        BlockPos shieldPos = new BlockPos(0, 1, 0);
        BlockPos breechPos = new BlockPos(1, 1, 0);
        BlockPos coil1Pos = new BlockPos(2, 1, 0);
        BlockPos coil2Pos = new BlockPos(3, 1, 0);
        BlockPos valvePos = new BlockPos(0, 1, 2);
        BlockPos empPos = new BlockPos(1, 1, 2);

        helper.setBlock(shieldPos, CombatBlocks.SHIELD_PROJECTOR.get());
        helper.setBlock(breechPos, NeutronBlocks.ACCELERATOR_BREECH.get());
        helper.setBlock(coil1Pos, NeutronBlocks.ACCELERATOR_COIL.get());
        helper.setBlock(coil2Pos, NeutronBlocks.ACCELERATOR_COIL.get());
        helper.setBlock(valvePos, NeutronBlocks.VISCOUS_TURBINE.get());
        helper.setBlock(empPos, NeutronBlocks.EMP_TURRET_BASE.get());

        long serverTickBefore = mgr.currentTick();
        long stepsBefore = mgr.totalSimSteps();
        // Use distinct mock players so each block click passes server-side per-player cooldown cleanly.
        helper.useBlock(shieldPos, helper.makeMockPlayer(GameType.SURVIVAL));
        helper.useBlock(breechPos, helper.makeMockPlayer(GameType.SURVIVAL));
        helper.useBlock(valvePos, helper.makeMockPlayer(GameType.SURVIVAL));
        helper.useBlock(empPos, helper.makeMockPlayer(GameType.SURVIVAL));

        // Verify handheld D-016 items (`EmpLauncherItem` & `NeutronBlueprintItem`) execute live Rust commands.
        var itemPlayer = helper.makeMockPlayer(GameType.SURVIVAL);
        itemPlayer.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(NeutronItems.EMP_LAUNCHER.get()));
        NeutronItems.EMP_LAUNCHER.get().use(helper.getLevel(), itemPlayer, InteractionHand.MAIN_HAND);
        itemPlayer.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(NeutronItems.NEUTRON_BLUEPRINT.get()));
        NeutronItems.NEUTRON_BLUEPRINT.get().use(helper.getLevel(), itemPlayer, InteractionHand.MAIN_HAND);

        helper.assertTrue(
            mgr.totalSimSteps() == stepsBefore + 6,
            "all 4 block clicks + 2 item uses must execute 6 Rust command batches (got "
                + (mgr.totalSimSteps() - stepsBefore) + ")"
        );
        helper.assertTrue(
            mgr.currentTick() == serverTickBefore,
            "interactive command batches must NOT accelerate the authoritative 20Hz server tick clock"
        );
        NativeSimBridge.StepSummary summary = mgr.lastSummary();
        helper.assertTrue(
            summary.abiVersion() == NativeSimBridge.ABI_VERSION,
            "ABI version mismatch: expected " + NativeSimBridge.ABI_VERSION + " got " + summary.abiVersion()
        );
        helper.assertTrue(
            summary.statusCode() == NativeSimBridge.STATUS_OK,
            "Rust sim step status must be STATUS_OK (got " + summary.statusCode() + ")"
        );
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void neutronCommandsAndOverworldSavedDataWorkLive(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        CommandSourceStack source = server.createCommandSourceStack().withPermission(4).withSuppressedOutput();

        try {
            int rStatus = server.getCommands().getDispatcher().execute("neutron status", source);
            int rFire = server.getCommands().getDispatcher().execute("neutron fire-control 240 15 160 false", source);
            int rAa = server.getCommands().getDispatcher().execute("neutron aa-test 2 6 7 150 0.1", source);
            int rCarrier = server.getCommands().getDispatcher().execute("neutron carrier 2 6 180", source);
            int rArmor = server.getCommands().getDispatcher().execute("neutron armor-test 2 0 65 180 60 200 1 true", source);

            helper.assertTrue(rStatus == 1, "/neutron status must succeed");
            helper.assertTrue(rFire == 1, "/neutron fire-control must solve intercept");
            helper.assertTrue(rAa == 1, "/neutron aa-test (Honey-Web Flak) must succeed");
            helper.assertTrue(rCarrier == 1, "/neutron carrier launch must succeed");
            helper.assertTrue(rArmor == 1, "/neutron armor-test (Half-Plate + ERA) must succeed");
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            helper.fail("Command syntax error: " + e.getMessage());
            return;
        }

        NeutronWorldSavedData savedData = NeutronWorldSavedData.getOrCreate(server.overworld());
        helper.assertTrue(savedData != null, "Overworld SavedData must be accessible");
        helper.succeed();
    }

    /** Saves the level as the server does, reads the file back and compares it with the simulation that runs. */
    @GameTest(template = "empty")
    public static void theLevelsSaveHoldsTheRunningSimulation(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        server.overworld().save(null, true, false);
        try (NativeSimBridge restarted = new NativeSimBridge(4096, 65536)) {
            restarted.importWorldSnapshot(NeutronWorldSavedData.read(NeutronWorldSavedData.file(server)).world());
            NativeSimBridge.WorldState running = NeutronSimManager.getInstance().bridge().worldState();
            helper.assertTrue(running.tick() > 0, "the simulation must have run");
            helper.assertTrue(running.equals(restarted.worldState()), "saved " + restarted.worldState() + ", but it is " + running);
        } catch (IOException e) {
            helper.fail("The saved simulation cannot be read: " + e);
            return;
        }
        helper.succeed();
    }

    /** Own batch: the clock listens to every player of the server. */
    @GameTest(template = "empty", batch = "world_clock")
    public static void theWorldsClockFollowsPlayersAndTheSetting(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        NeutronSimManager manager = NeutronSimManager.getInstance();
        int usual = NeutronConfig.WORLD_SPEED_PERCENT.get();
        Awake.whenOver(helper, () -> {
            NeutronConfig.WORLD_SPEED_PERCENT.set(usual);
            server.tickRateManager().stopStepping();
            server.tickRateManager().setFrozen(false);
        });
        long[] start = new long[2];
        ServerPlayer[] player = new ServerPlayer[1];
        Runnable mark = () -> {
            start[0] = server.getTickCount();
            start[1] = manager.worldClockProgress();
        };
        Consumer<Integer> movedAt = speed -> {
            long expected = (server.getTickCount() - start[0]) * speed;
            long moved = manager.worldClockProgress() - start[1];
            helper.assertTrue(moved == expected, "at " + speed + " % the clock must move by " + expected + ", but moved by " + moved);
        };
        helper.assertTrue(usual == 100, "an hour of the world for an hour played is the default");
        helper.assertTrue(server.getPlayerCount() == 0, "another test left a player behind");
        mark.run();
        helper.startSequence().thenExecuteAfter(5, () -> {
            movedAt.accept(0);
            player[0] = SubLevelGameTests.joinWithRecordedPackets(helper.getLevel());
            mark.run();
        }).thenExecuteAfter(5, () -> {
            movedAt.accept(100);
            NeutronConfig.WORLD_SPEED_PERCENT.set(300);
            mark.run();
        }).thenExecuteAfter(5, () -> {
            movedAt.accept(300);
            NeutronConfig.WORLD_SPEED_PERCENT.set(0);
            mark.run();
        }).thenExecuteAfter(5, () -> {
            movedAt.accept(0);
            NeutronConfig.WORLD_SPEED_PERCENT.set(usual);
            server.tickRateManager().setFrozen(true);
            server.tickRateManager().stepGameIfPaused(20);
            mark.run();
        }).thenExecuteAfter(5, () -> {
            boolean stepping = server.tickRateManager().isFrozen() && server.tickRateManager().runsNormally();
            int ticks = server.getTickCount() - (int) start[0];
            long moved = manager.worldClockProgress() - start[1];
            // Before anything can fail: a frozen server would run no other test.
            server.tickRateManager().stopStepping();
            server.tickRateManager().setFrozen(false);
            server.getPlayerList().remove(player[0]);
            helper.assertTrue(stepping && ticks >= 5, "the frozen server must have been stepped, but made " + ticks + " ticks");
            helper.assertTrue(moved == 0, "the clock must stand still in a frozen game, also while it is stepped, but moved by " + moved);
        }).thenSucceed();
    }

    @GameTest(template = "empty")
    public static void survivalRecipesBlockEvictionAndLagCompCommandsWorkLive(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        String[] expectedRecipes = {
            "resonant_crystal",
            "neutron_crystal_block",
            "shield_projector",
            "kinetic_flux_generator",
            "viscous_turbine",
            "emp_turret_base",
            "accelerator_breech",
            "accelerator_coil",
            "emp_launcher",
            "neutron_blueprint"
        };
        for (String r : expectedRecipes) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, r);
            helper.assertTrue(
                server.getRecipeManager().byKey(id).isPresent(),
                "Missing Survival crafting recipe: " + id
            );
        }

        // Verify ShieldProjectorBlock adds tracked state on click and evicts it cleanly on removal.
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        BlockPos pos = new BlockPos(2, 1, 2);
        helper.setBlock(pos, CombatBlocks.SHIELD_PROJECTOR.get());
        helper.useBlock(pos, helper.makeMockPlayer(GameType.SURVIVAL));
        int trackedAfterClick = mgr.trackedShieldCount();
        helper.assertTrue(trackedAfterClick >= 1, "shield projector must register on click");
        helper.setBlock(pos, Blocks.AIR);
        helper.assertTrue(
            mgr.trackedShieldCount() < trackedAfterClick,
            "breaking shield projector must evict tracked state via onRemove"
        );

        // Verify live /neutron perf & /neutron lagcomp-test against Rust.
        CommandSourceStack source = server.createCommandSourceStack().withPermission(4).withSuppressedOutput();
        try {
            helper.assertTrue(
                server.getCommands().getDispatcher().execute("neutron perf", source) == 1,
                "/neutron perf must succeed"
            );
            helper.assertTrue(
                server.getCommands().getDispatcher().execute("neutron lagcomp-test 10", source) == 1,
                "/neutron lagcomp-test must succeed with 200ms clamp"
            );
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            helper.fail("Command syntax error: " + e.getMessage());
            return;
        }
        helper.succeed();
    }

    /** In a batch of its own: the ships it builds reach far into the space of the tests beside it. */
    @GameTest(template = "empty", batch = "ship_blueprints")
    public static void automatedSurvivalShipJourneyEndToEnd(GameTestHelper helper) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        helper.assertTrue(mgr.isRunning(), "Rust SIMD bridge must be live for E2E journey");

        ServerLevel level = helper.getLevel();
        int before = mgr.trackedShieldCount();
        BlockPos origin = helper.absolutePos(new BlockPos(0, 2, 0));
        PremadeShipBlueprints.SpawnResult skiff = PremadeShipBlueprints.spawn(
            helper.getLevel(), origin, PremadeShipBlueprints.Preset.GUNBOAT_SKIFF, 0
        );
        helper.assertTrue(skiff.blocksPlaced() >= 100, "Starter Gunboat Skiff must assemble >= 100 blocks");
        helper.assertTrue(skiff.shieldsRegistered() == 1, "Skiff must register 1 active 3D shield dome");

        PremadeShipBlueprints.SpawnResult drydock = PremadeShipBlueprints.spawn(
            helper.getLevel(), origin.offset(18, 0, 0), PremadeShipBlueprints.Preset.DRYDOCK_SLIPWAY, 1
        );
        helper.assertTrue(drydock.drydocksRegistered() == 1, "Drydock slipway must register 1 hologram zone");

        NeutronBattleSnapshotPayload snap = Turbines.snapshot(helper.getLevel().dimension(), ship -> true);
        helper.assertTrue(!mgr.shieldDomes(helper.getLevel().dimension(), ship -> true).isEmpty(), "players must be told of active shield domes");
        helper.assertTrue(!snap.drydockHolos().isEmpty(), "Battle snapshot must include active drydock holos");

        int[] labScenarios = {
            NeutronLabActionPayload.ACTION_DEMO_SWARM_SALVO,
            NeutronLabActionPayload.ACTION_DEMO_CARRIER_VS_AA,
            NeutronLabActionPayload.ACTION_DEMO_PIPE_BREACH,
            NeutronLabActionPayload.ACTION_DEMO_ISOLATION_VALVE,
            NeutronLabActionPayload.ACTION_DEMO_DRYDOCK_REPAIR,
            NeutronLabActionPayload.ACTION_DEMO_TORPEDO_CIWS,
            NeutronLabActionPayload.ACTION_DEMO_ARMOR_RANGE,
            NeutronLabActionPayload.ACTION_DEMO_LAG_COMP
        };
        for (int actionId : labScenarios) {
            NeutronLabService.LabActionResult res = NeutronLabService.executeAction(
                helper.getLevel(), origin, actionId, 1
            );
            helper.assertTrue(res.success(), "Lab scenario " + actionId + " failed: " + res.summary());
        }

        // Verify unloaded-chunk guard aborts cleanly without forcing synchronous chunk generation
        PremadeShipBlueprints.SpawnResult unloaded = PremadeShipBlueprints.spawn(
            helper.getLevel(), origin.offset(100_000, 0, 100_000), PremadeShipBlueprints.Preset.GUNBOAT_SKIFF, 0
        );
        helper.assertTrue(!unloaded.succeeded() && unloaded.blocksPlaced() == 0, "Unloaded chunk spawn must abort cleanly");

        // Verify /neutron spawn command also works live through Brigadier at a loaded position
        MinecraftServer server = helper.getLevel().getServer();
        CommandSourceStack source = server.createCommandSourceStack()
            .withPermission(4)
            .withPosition(Vec3.atCenterOf(origin))
            .withSuppressedOutput();
        try {
            helper.assertTrue(
                server.getCommands().getDispatcher().execute("neutron spawn destroyer 1", source) == 1,
                "/neutron spawn destroyer 1 must succeed at loaded position"
            );
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            helper.fail("Command syntax error: " + e.getMessage());
            return;
        }
        // The ships stay, but not their shields: whatever loads these chunks again would have them beside its own. The skiff and
        // the destroyer of the command, which stands a little off, have one each.
        for (BlockPos projector : List.of(skiff.origin().offset(0, 2, 2), origin.offset(0, 5, 25))) {
            helper.assertTrue(level.getBlockEntity(projector) instanceof ShieldProjectorBlockEntity, "a ship's shield projector must stand at " + projector + ", not " + level.getBlockState(projector));
            level.setBlockAndUpdate(projector, Blocks.AIR.defaultBlockState());
        }
        helper.assertTrue(mgr.trackedShieldCount() == before, "all shields built here must go, " + mgr.trackedShieldCount() + " are left of " + before + " before");
        helper.succeed();
    }
}
