package dev.projectneutron.neutron.gametest;

import com.simibubi.create.AllBlocks;
import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.net.NeutronBattleSnapshotPayload.ShieldDomeDto;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.SableCompanion;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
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

/**
 * `SubLevelAdapter` against a real Sable rigid body that falls, drifts and yaws in the GameTest server (D-001).
 *
 * The test runs in its own batch, 40 blocks up, so ships that other tests spawn cannot touch the body.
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

    private SubLevelGameTests() {}

    @GameTest(template = "empty", batch = "sable")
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

    /** A projector used and broken on the flying ship is tracked, sent and evicted by its ship-local anchor. */
    private static void shieldStateIsShipLocal(
        GameTestHelper helper, ServerLevel level, SubLevelAdapter.Anchor shield, BlockPos plotPos
    ) {
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(plotPos), Direction.UP, plotPos, false);
        level.getBlockState(plotPos).useWithoutItem(level, helper.makeMockPlayer(GameType.SURVIVAL), hit);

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
        List<BlockPos> blocks = new ArrayList<>();
        for (int i = 0; i < row.size(); i++) {
            blocks.add(dock.east(i));
            level.setBlock(dock.east(i), row.get(i), Block.UPDATE_ALL);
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

    private static Vec3 world(GameTestHelper helper, ServerLevel level, long subLevelId, Vec3 local) {
        Vec3 pos = SubLevelAdapter.toWorldPos(level, subLevelId, local);
        helper.assertTrue(pos != null, "sub-level " + subLevelId + " must be loaded");
        return pos;
    }

    private static void assertNear(GameTestHelper helper, String what, Vec3 actual, Vec3 expected, double tolerance) {
        helper.assertTrue(actual.distanceTo(expected) <= tolerance, what + " is " + actual + ", expected " + expected);
    }
}
