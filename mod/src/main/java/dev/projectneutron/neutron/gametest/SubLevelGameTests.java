package dev.projectneutron.neutron.gametest;

import com.simibubi.create.AllBlocks;
import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.block.ViscousTurbineBlockEntity;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.net.NeutronBattleSnapshotPayload;
import dev.projectneutron.neutron.net.NeutronBattleSnapshotPayload.DrydockHoloDto;
import dev.projectneutron.neutron.net.NeutronBattleSnapshotPayload.ShieldDomeDto;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.SableCompanion;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelData;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelSerializer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * `SubLevelAdapter` against a real Sable rigid body that falls, drifts and yaws in the GameTest server (D-001).
 *
 * Each test runs in its own batch, 40 blocks up, so no other ship touches the body or takes its plot.
 */
@GameTestHolder(NeutronMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SubLevelGameTests {
    /** A new body has no effective mass until its first physics step; see {@link SubLevelAdapter#applyImpulse}. */
    private static final int SETTLE_TICKS = 2;
    private static final int DRIFT_TICKS = 30;
    /** The ship is a row of blocks along +X; index 1 is the breech and index 4 the shield projector. */
    private static final int BREECH = 1;
    private static final int SHIELD = 4;
    /** The tallest effect a block starts, a flak burst, is 12 blocks above it. */
    private static final double EFFECT_REACH = 16.0;

    private SubLevelGameTests() {}

    @GameTest(template = "empty", batch = "sable_flight")
    public static void adapterFollowsMovingSubLevel(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 40, 0));
        List<BlockState> row = shipRow();
        ServerSubLevel ship = assembleShip(level, dock, row);
        BlockPos plotOrigin = ship.getPlot().getCenterBlock();

        SubLevelAdapter.Anchor breech = SubLevelAdapter.anchorOf(level, plotOrigin.east(BREECH));
        SubLevelAdapter.Anchor shield = SubLevelAdapter.anchorOf(level, plotOrigin.east(SHIELD));
        long id = breech.subLevelId();
        helper.assertTrue(id > 0L && id == shield.subLevelId(), "ship blocks must share one positive sub-level id, got " + id);
        helper.assertTrue(breech.localPos().equals(BlockPos.ZERO.east(BREECH)), "wrong ship-local position " + breech.localPos());
        helper.assertTrue(
            SubLevelAdapter.anchorOf(level, dock).equals(new SubLevelAdapter.Anchor(SubLevelAdapter.MAIN_WORLD_SUBLEVEL_ID, dock)),
            "terrain must anchor to the main world"
        );

        Vec3 breechLocal = Vec3.atCenterOf(breech.localPos());
        Vec3 shieldLocal = Vec3.atCenterOf(shield.localPos());
        Vec3 docked = Vec3.atCenterOf(dock.east(BREECH));
        assertNear(helper, "docked breech", world(helper, level, id, breechLocal), docked, 1.0e-3);

        double mass = ship.getMassTracker().getMass();
        helper.startSequence().thenExecuteAfter(SETTLE_TICKS, () -> {
            // Push the shield end sideways: the ship drifts along +Z and yaws while it falls.
            helper.assertTrue(
                SubLevelAdapter.applyImpulse(level, id, shieldLocal, new Vec3(0.0, 0.0, mass)),
                "a loaded ship must receive the impulse"
            );
        }).thenExecuteAfter(DRIFT_TICKS, () -> {
            Vec3 breechNow = world(helper, level, id, breechLocal);
            Vec3 heading = world(helper, level, id, shieldLocal).subtract(breechNow);
            Vector3d velocity = RigidBodyHandle.of(ship).getLinearVelocity(new Vector3d());
            NeutronMod.LOGGER.info(
                "Sub-level {} after {} ticks: breech {} -> {}, heading {}, velocity {}",
                id, DRIFT_TICKS, docked, breechNow, heading, velocity
            );

            // The body really moves: it is in flight, clear of the dock, and has turned.
            helper.assertTrue(velocity.length() > 1.0, "ship must be moving, velocity " + velocity);
            helper.assertTrue(breechNow.distanceTo(docked) > 2.0, "ship must have left the dock, breech at " + breechNow);
            helper.assertTrue(Math.abs(heading.z) > 0.5, "ship must have yawed, heading " + heading);
            helper.assertTrue(Math.abs(heading.length() - (SHIELD - BREECH)) < 1.0e-3, "ship must stay rigid, heading " + heading);

            // Positions match Sable's own projection.
            Vec3 plotPoint = Vec3.atCenterOf(plotOrigin.east(BREECH));
            assertNear(helper, "breech in flight", breechNow, SableCompanion.INSTANCE.projectOutOfSubLevel(level, plotPoint), 1.0e-6);

            // Local lookups find the ship's blocks. The world blocks at the same spots are air.
            for (int i = 0; i < row.size(); i++) {
                BlockState found = SubLevelAdapter.getBlockState(level, id, BlockPos.ZERO.east(i));
                helper.assertTrue(found.is(row.get(i).getBlock()), "ship block " + i + " is " + found + ", expected " + row.get(i));
            }
            helper.assertTrue(level.getBlockState(BlockPos.containing(breechNow)).isAir(), "terrain under the ship must be air");
            helper.assertTrue(level.getBlockState(dock.east(BREECH)).isAir(), "assembly must have emptied the dock");

            // A world-space impulse pushes along the world axis, however the ship is turned.
            Vector3d com = new Vector3d(ship.getMassTracker().getCenterOfMass());
            Vec3 comLocal = new Vec3(com.x, com.y, com.z).subtract(Vec3.atLowerCornerOf(plotOrigin));
            helper.assertTrue(
                SubLevelAdapter.applyImpulse(level, id, comLocal, new Vec3(3.0 * mass, 0.0, 0.0)), "impulse in flight"
            );
            Vector3d kick = RigidBodyHandle.of(ship).getLinearVelocity(new Vector3d()).sub(velocity);
            assertNear(helper, "velocity change", new Vec3(kick.x, kick.y, kick.z), new Vec3(3.0, 0.0, 0.0), 0.05);

            shieldStateIsShipLocal(helper, level, shield, plotOrigin.east(SHIELD));
            staleIdsDoNotResolve(helper, level, ship, dock, row, id, breechLocal);
        }).thenSucceed();
    }

    /** Shields of removed ships must not fill the snapshot and hide a live one. */
    @GameTest(template = "empty", batch = "sable_removal", timeoutTicks = 200)
    public static void removedShipsReleaseTheirShields(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 40, 0));
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        int before = NeutronSimManager.getInstance().trackedShieldCount();
        ServerSubLevel[] ship = new ServerSubLevel[1];

        // One ship per tick: Minecraft caches chunks within a tick, and these ships all use the same plot.
        GameTestSequence sequence = helper.startSequence();
        for (int i = 0; i <= NeutronBattleSnapshotPayload.MAX_SHIELD_DOMES; i++) {
            sequence.thenExecuteAfter(1, () -> {
                if (ship[0] != null) {
                    container.removeSubLevel(ship[0], SubLevelRemovalReason.REMOVED);
                }
            }).thenExecuteAfter(1, () -> {
                ship[0] = assembleShip(level, dock, shipRow());
                use(helper, level, ship[0].getPlot().getCenterBlock().east(SHIELD));
            });
        }
        sequence.thenExecuteAfter(1, () -> {
            int added = NeutronSimManager.getInstance().trackedShieldCount() - before;
            helper.assertTrue(added == 1, "only the live ship's shield may be tracked, got " + added);
            long id = SubLevelAdapter.anchorOf(level, ship[0].getPlot().getCenterBlock()).subLevelId();
            helper.assertTrue(domesOn(level, id).size() == 1, "the live ship's shield must be in the snapshot");
            container.removeSubLevel(ship[0], SubLevelRemovalReason.REMOVED);
        }).thenSucceed();
    }

    /** Settings chosen on the ground survive assembly, unloading and reloading, under one sub-level id. */
    @GameTest(template = "empty", batch = "sable_settings")
    public static void blockSettingsFollowTheShip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 40, 0));
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        List<BlockState> row = List.of(
            NeutronBlocks.VISCOUS_TURBINE.get().defaultBlockState(),
            NeutronBlocks.SHIELD_PROJECTOR.get().defaultBlockState()
        );
        layRow(level, dock, row);
        for (int i = 0; i < 3; i++) {
            use(helper, level, dock.east());
        }
        ((ViscousTurbineBlockEntity) level.getBlockEntity(dock)).setDrydockHolo(new ViscousTurbineBlockEntity.DrydockHolo(0.35f, 2));
        ServerSubLevel ship = assembleRow(level, dock, row);
        BlockPos plotOrigin = ship.getPlot().getCenterBlock();
        long id = SubLevelAdapter.anchorOf(level, plotOrigin).subLevelId();
        SubLevelData[] saved = new SubLevelData[1];
        ServerSubLevel[] reloaded = new ServerSubLevel[1];

        helper.startSequence().thenExecuteAfter(SETTLE_TICKS, () -> {
            assertSettings(helper, level, id, "after assembly");
            saved[0] = SubLevelSerializer.toData(ship, List.of());
            container.removeSubLevel(ship, SubLevelRemovalReason.UNLOADED);
            helper.assertTrue(domesOn(level, id).isEmpty(), "an unloaded ship must have no active shield");
            helper.assertTrue(holosOn(level, id).isEmpty(), "an unloaded ship must have no active hologram");
            reloaded[0] = SubLevelSerializer.fullyLoad(level, SubLevelSerializer.fromData(saved[0].fullTag()));
        }).thenExecuteAfter(SETTLE_TICKS, () -> {
            helper.assertTrue(SubLevelAdapter.anchorOf(level, plotOrigin).subLevelId() == id, "a reloaded ship must keep its id");
            assertSettings(helper, level, id, "after reload");
            container.removeSubLevel(reloaded[0], SubLevelRemovalReason.REMOVED);
        }).thenSucceed();
    }

    /** Two ships on one plot get different ids however similar their UUIDs are; these differ in two bits. */
    @GameTest(template = "empty", batch = "sable_ids")
    public static void similarUuidsDoNotShareAnId(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 40, 0));
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        ServerSubLevel first = assembleShip(level, dock, shipRow());
        BlockPos plotOrigin = first.getPlot().getCenterBlock();
        long staleId = SubLevelAdapter.anchorOf(level, plotOrigin).subLevelId();
        UUID uuid = first.getUniqueId();
        SubLevelData data = SubLevelSerializer.toData(first, List.of());
        container.removeSubLevel(first, SubLevelRemovalReason.REMOVED);

        data.fullTag().putUUID(
            "uuid", new UUID(uuid.getMostSignificantBits() ^ 1L, uuid.getLeastSignificantBits() ^ (1L << 21))
        );
        ServerSubLevel second = SubLevelSerializer.fullyLoad(level, SubLevelSerializer.fromData(data.fullTag()));
        helper.assertTrue(second.getPlot().getCenterBlock().equals(plotOrigin), "both ships must use one plot");
        helper.assertTrue(SubLevelAdapter.anchorOf(level, plotOrigin).subLevelId() != staleId, "ships must not share an id");
        helper.assertTrue(
            !SubLevelAdapter.applyImpulse(level, staleId, Vec3.ZERO, new Vec3(1, 0, 0)), "a stale id must not move the new ship"
        );
        container.removeSubLevel(second, SubLevelRemovalReason.REMOVED);
        helper.succeed();
    }

    /** A lookup that runs past the plot's edge must not read the ship in the next plot. */
    @GameTest(template = "empty", batch = "sable_edge")
    public static void lookupsStopAtThePlotEdge(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 40, 0));
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        ServerSubLevel ship = assembleShip(level, dock, shipRow());
        ServerSubLevel neighbor = assembleShip(level, dock, shipRow());
        BlockPos offset = neighbor.getPlot().getCenterBlock().subtract(ship.getPlot().getCenterBlock());
        long id = SubLevelAdapter.anchorOf(level, ship.getPlot().getCenterBlock()).subLevelId();

        BlockState found = SubLevelAdapter.getBlockState(level, id, offset);
        helper.assertTrue(found.is(Blocks.VOID_AIR), "a lookup in the next plot must find nothing, got " + found);
        container.removeSubLevel(ship, SubLevelRemovalReason.REMOVED);
        container.removeSubLevel(neighbor, SubLevelRemovalReason.REMOVED);
        helper.succeed();
    }

    /** Every sound and particle from using a block starts at that block, on terrain and on a ship. */
    @GameTest(template = "empty", batch = "sable_effects")
    public static void blockEffectsStartAtTheBlock(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 40, 0));
        List<BlockState> row = List.of(
            NeutronBlocks.SHIELD_PROJECTOR.get().defaultBlockState(),
            NeutronBlocks.EMP_TURRET_BASE.get().defaultBlockState(),
            NeutronBlocks.VISCOUS_TURBINE.get().defaultBlockState()
        );
        layRow(level, dock, row);
        for (int i = 0; i < row.size(); i++) {
            assertEffectsAt(helper, level, dock.east(i));
        }
        ServerSubLevel ship = assembleRow(level, dock, row);
        for (int i = 0; i < row.size(); i++) {
            assertEffectsAt(helper, level, ship.getPlot().getCenterBlock().east(i));
        }
        SubLevelContainer.getContainer(level).removeSubLevel(ship, SubLevelRemovalReason.REMOVED);
        helper.succeed();
    }

    private static void assertEffectsAt(GameTestHelper helper, ServerLevel level, BlockPos pos) {
        use(helper, level, pos);
        SubLevelAdapter.Anchor anchor = SubLevelAdapter.anchorOf(level, pos);
        Vec3 center = Vec3.atCenterOf(anchor.localPos());
        String block = level.getBlockState(pos).toString();
        int effects = 0;
        for (NativeSimBridge.SimEvent ev : NeutronSimManager.getInstance().lastEvents()) {
            if (ev.opcode() != NativeSimBridge.EVT_AUDIO_EMIT && ev.opcode() != NativeSimBridge.EVT_VFX_EMIT) {
                continue;
            }
            effects++;
            String cue = block + " effect " + ev.opcode() + " on " + ev.primaryU64() + " at "
                + ev.posX() + ", " + ev.posY() + ", " + ev.posZ() + ", expected near " + anchor;
            helper.assertTrue(ev.primaryU64() == anchor.subLevelId(), cue);
            helper.assertTrue(center.distanceTo(new Vec3(ev.posX(), ev.posY(), ev.posZ())) < EFFECT_REACH, cue);
        }
        helper.assertTrue(effects > 0, block + " must emit an effect");
    }

    private static void assertSettings(GameTestHelper helper, ServerLevel level, long id, String when) {
        List<ShieldDomeDto> domes = domesOn(level, id);
        helper.assertTrue(domes.size() == 1 && domes.getFirst().shieldType() == 3, "shield mode 3 lost " + when + ": " + domes);
        List<DrydockHoloDto> holos = holosOn(level, id);
        helper.assertTrue(
            holos.size() == 1 && holos.getFirst().empireStyle() == 2 && holos.getFirst().progressFrac() == 0.35f,
            "drydock hologram lost " + when + ": " + holos
        );
    }

    private static void use(GameTestHelper helper, ServerLevel level, BlockPos pos) {
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        level.getBlockState(pos).useWithoutItem(level, helper.makeMockPlayer(GameType.SURVIVAL), hit);
    }

    /** A projector used and broken on the flying ship is tracked, sent and evicted by its ship-local anchor. */
    private static void shieldStateIsShipLocal(
        GameTestHelper helper, ServerLevel level, SubLevelAdapter.Anchor shield, BlockPos plotPos
    ) {
        use(helper, level, plotPos);

        List<ShieldDomeDto> domes = domesOn(level, shield.subLevelId());
        helper.assertTrue(domes.size() == 1, "one ship shield must be tracked, got " + domes);
        ShieldDomeDto dome = domes.getFirst();
        assertNear(
            helper, "shield dome", new Vec3(dome.x(), dome.y(), dome.z()), Vec3.atCenterOf(shield.localPos()), 1.0e-6
        );

        level.setBlock(plotPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        helper.assertTrue(domesOn(level, shield.subLevelId()).isEmpty(), "breaking the projector must evict its shield");
    }

    /** An id kept after its ship is gone resolves to nothing, even when a new ship takes over the plot. */
    private static void staleIdsDoNotResolve(
        GameTestHelper helper, ServerLevel level, ServerSubLevel ship, BlockPos dock, List<BlockState> row, long id, Vec3 local
    ) {
        BlockPos plotOrigin = ship.getPlot().getCenterBlock();
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        container.removeSubLevel(ship, SubLevelRemovalReason.REMOVED);
        ServerSubLevel next = assembleShip(level, dock, row);

        helper.assertTrue(next.getPlot().getCenterBlock().equals(plotOrigin), "Sable must reuse the freed plot");
        helper.assertTrue(SubLevelAdapter.anchorOf(level, plotOrigin).subLevelId() != id, "a new ship needs a new id");
        helper.assertTrue(SubLevelAdapter.toWorldPos(level, id, local) == null, "stale id must have no world position");
        helper.assertTrue(
            SubLevelAdapter.getBlockState(level, id, BlockPos.ZERO).is(Blocks.VOID_AIR), "stale id must have no blocks"
        );
        helper.assertTrue(!SubLevelAdapter.applyImpulse(level, id, local, new Vec3(0, 1, 0)), "stale id must have no body");
        container.removeSubLevel(next, SubLevelRemovalReason.REMOVED);
    }

    private static List<BlockState> shipRow() {
        return List.of(
            AllBlocks.SHAFT.getDefaultState(),
            NeutronBlocks.ACCELERATOR_BREECH.get().defaultBlockState(),
            NeutronBlocks.ACCELERATOR_COIL.get().defaultBlockState(),
            NeutronBlocks.ACCELERATOR_COIL.get().defaultBlockState(),
            NeutronBlocks.SHIELD_PROJECTOR.get().defaultBlockState()
        );
    }

    /** Build the row in the world and hand it to Sable's assembler, as a player's ship is assembled. */
    private static ServerSubLevel assembleShip(ServerLevel level, BlockPos dock, List<BlockState> row) {
        layRow(level, dock, row);
        return assembleRow(level, dock, row);
    }

    private static void layRow(ServerLevel level, BlockPos dock, List<BlockState> row) {
        for (int i = 0; i < row.size(); i++) {
            level.setBlock(dock.east(i), row.get(i), Block.UPDATE_ALL);
        }
    }

    private static ServerSubLevel assembleRow(ServerLevel level, BlockPos dock, List<BlockState> row) {
        List<BlockPos> blocks = new ArrayList<>();
        for (int i = 0; i < row.size(); i++) {
            blocks.add(dock.east(i));
        }
        BlockPos end = dock.east(row.size() - 1);
        BoundingBox3i bounds = new BoundingBox3i(dock.getX(), dock.getY(), dock.getZ(), end.getX(), end.getY(), end.getZ());
        return SubLevelAssemblyHelper.assembleBlocks(level, dock, blocks, bounds);
    }

    private static List<ShieldDomeDto> domesOn(ServerLevel level, long subLevelId) {
        return NeutronSimManager.getInstance().buildDimensionSnapshot(level.dimension()).shieldDomes().stream()
            .filter(dome -> dome.subLevelId() == subLevelId)
            .toList();
    }

    private static List<DrydockHoloDto> holosOn(ServerLevel level, long subLevelId) {
        return NeutronSimManager.getInstance().buildDimensionSnapshot(level.dimension()).drydockHolos().stream()
            .filter(holo -> holo.subLevelId() == subLevelId)
            .toList();
    }

    private static Vec3 world(GameTestHelper helper, ServerLevel level, long subLevelId, Vec3 local) {
        Vec3 pos = SubLevelAdapter.toWorldPos(level, subLevelId, local);
        helper.assertTrue(pos != null, "sub-level " + subLevelId + " must be loaded");
        return pos;
    }

    private static void assertNear(GameTestHelper helper, String what, Vec3 actual, Vec3 expected, double tolerance) {
        helper.assertTrue(actual.distanceTo(expected) <= tolerance, what + " is " + actual + ", expected " + expected);
    }
}
