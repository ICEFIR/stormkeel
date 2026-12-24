package dev.projectneutron.neutron.gametest;

import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllBlocks;
import dev.projectneutron.neutron.block.Turbines;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.CrystalWindowBlock;
import dev.projectneutron.neutron.block.CombatBlocks;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.block.PetalGlassVeinBlock;
import dev.projectneutron.neutron.block.SashWindowBlock;
import dev.projectneutron.neutron.block.SlopeBlock;
import dev.projectneutron.neutron.block.ViscousTurbineBlockEntity;
import dev.projectneutron.neutron.compat.ShipPose;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.ServerLives;
import dev.projectneutron.neutron.net.NeutronBattleSnapshotPayload;
import dev.projectneutron.neutron.net.NeutronBattleSnapshotPayload.DrydockHoloDto;
import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import dev.projectneutron.neutron.net.NeutronShipIdsPayload;
import dev.projectneutron.neutron.net.NeutronSimEventsPayload;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.projectneutron.neutron.sim.NeutronWorldSavedData;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.SableCompanion;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelData;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelSerializer;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * `SubLevelAdapter` against a real Sable rigid body that falls, drifts and yaws in the GameTest server (D-001).
 *
 * Each test runs in its own batch, 40 blocks up, so no other ship touches the body or takes its plot.
 */
@GameTestHolder(Neutron.MOD_ID)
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

    /** High above the test's room, with land that runs around it for a ship that drifts. */
    static BlockPos dock(GameTestHelper helper) {
        BlockPos at = helper.absolutePos(new BlockPos(0, 40, 0));
        Awake.land(helper, at, 16);
        return at;
    }

    @GameTest(template = "empty", batch = "sable_flight")
    public static void adapterFollowsMovingSubLevel(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = dock(helper);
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
            Neutron.LOGGER.info(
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

    /** What guns ask of a ship that flies and turns: its two poses, and whether it is near. */
    @GameTest(template = "empty", batch = "sable_poses")
    public static void posesAndBoundsFollowAFlyingShip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = dock(helper);
        ServerSubLevel ship = assembleShip(level, dock, Collections.nCopies(12, Blocks.IRON_BLOCK.defaultBlockState()));
        BlockPos plotOrigin = ship.getPlot().getCenterBlock();
        long id = SubLevelAdapter.anchorOf(level, plotOrigin).subLevelId();
        Vec3 tip = new Vec3(11.9, 0.5, 0.5);
        double mass = ship.getMassTracker().getMass();
        double[] turned = new double[1];
        GameTestSequence steps = helper.startSequence().thenExecuteAfter(SETTLE_TICKS, () ->
            helper.assertTrue(SubLevelAdapter.applyImpulse(level, id, tip, new Vec3(0.0, 0.0, 2.0 * mass)), "it must turn"));
        for (int tick = 0; tick < 12; tick++) {
            steps.thenExecuteAfter(1, () -> {
                SubLevelAdapter.Motion motion = SubLevelAdapter.motionOf(level, id);
                SubLevelAdapter.Poses poses = SubLevelAdapter.posesOf(level, id);
                helper.assertTrue(poses != null, "a loaded ship must have its poses");
                for (double time : new double[] {0.0, 0.5, 1.0}) {
                    Vec3 at = motion.worldAt(tip, time);
                    ShipPose pose = ShipPose.lerp(poses.before(), poses.now(), time);
                    assertNear(helper, "tip at " + time, pose.toWorld(tip.add(Vec3.atLowerCornerOf(plotOrigin))), at, 1.0e-6);
                    helper.assertTrue(SubLevelAdapter.shipsNear(level, AABB.ofSize(at, 0.01, 0.01, 0.01)).contains(id), "the ship must be near its own tip at " + time);
                }
                assertNear(helper, "tip now", motion.worldAt(tip, 0.0), world(helper, level, id, tip), 1.0e-6);
                helper.assertTrue(!SubLevelAdapter.shipsNear(level, AABB.ofSize(motion.worldAt(tip, 0.0).add(0.0, 40.0, 0.0), 1.0, 1.0, 1.0)).contains(id), "nothing is near 40 blocks above it");
                turned[0] = Math.max(turned[0], poses.before().rotation().difference(poses.now().rotation(), new Quaterniond()).normalize().angle());
            });
        }
        steps.thenExecute(() -> {
            helper.assertTrue(turned[0] > 0.01, "the ship must have turned, at most " + turned[0]);
            helper.assertTrue(SubLevelAdapter.posesOf(level, SubLevelAdapter.MAIN_WORLD_SUBLEVEL_ID) == null, "the ground is no ship");
            AABB around = AABB.ofSize(world(helper, level, id, tip), 4.0, 4.0, 4.0);
            SubLevelContainer.getContainer(level).removeSubLevel(ship, SubLevelRemovalReason.REMOVED);
            helper.assertTrue(SubLevelAdapter.posesOf(level, id) == null && !SubLevelAdapter.shipsNear(level, around).contains(id), "a ship that is gone is nowhere");
        }).thenSucceed();
    }

    /** Shields of removed ships must not fill the snapshot and hide a live one, however fast one plot is reused. */
    @GameTest(template = "empty", batch = "sable_removal")
    public static void removedShipsReleaseTheirShields(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = dock(helper);
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        int before = NeutronSimManager.getInstance().trackedShieldCount();

        for (int i = 0; i < 64; i++) {
            ServerSubLevel ship = assembleShip(level, dock, shipRow());
            use(helper, level, ship.getPlot().getCenterBlock().east(SHIELD));
            container.removeSubLevel(ship, SubLevelRemovalReason.REMOVED);
            assertShieldsAdded(helper, before, 0, "after removing ship " + i);
        }
        ServerSubLevel live = assembleShip(level, dock, shipRow());
        BlockPos projector = live.getPlot().getCenterBlock().east(SHIELD);
        use(helper, level, projector);
        long id = SubLevelAdapter.anchorOf(level, projector).subLevelId();
        helper.assertTrue(domesOn(level, id).size() == 1, "the live ship's shield must be in the snapshot");
        container.removeSubLevel(live, SubLevelRemovalReason.REMOVED);
        helper.succeed();
    }

    /** Three ships take one plot with no tick between them. Each must see only its own blocks and settings. */
    @GameTest(template = "empty", batch = "sable_same_tick")
    public static void plotReuseInOneTickKeepsShipsApart(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = dock(helper);
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        int before = NeutronSimManager.getInstance().trackedShieldCount();
        ServerSubLevel first = assembleShip(level, dock, shipRow());
        BlockPos plotOrigin = first.getPlot().getCenterBlock();
        BlockPos projector = plotOrigin.east(SHIELD);
        List<BlockState> otherRow = new ArrayList<>(shipRow());
        otherRow.set(0, NeutronBlocks.EMP_TURRET_BASE.get().defaultBlockState());
        ServerSubLevel[] ship = new ServerSubLevel[1];

        helper.startSequence().thenExecuteAfter(SETTLE_TICKS, () -> {
            use(helper, level, projector);
            assertShieldsAdded(helper, before, 1, "on the first ship");
            container.removeSubLevel(first, SubLevelRemovalReason.REMOVED);
            assertShieldsAdded(helper, before, 0, "right after the first ship is removed");
            // A click that was already on its way finds the old block in Minecraft's chunk cache.
            use(helper, level, projector);
            assertShieldsAdded(helper, before, 0, "after a late click on the removed ship");

            layRow(level, dock, otherRow);
            for (int i = 0; i < 3; i++) {
                use(helper, level, dock.east(SHIELD));
            }
            ship[0] = assembleRow(level, dock, otherRow);
            helper.assertTrue(ship[0].getPlot().getCenterBlock().equals(plotOrigin), "the second ship must reuse the plot");
            assertBlocks(helper, level, plotOrigin, otherRow);
            use(helper, level, projector);
            assertDome(helper, level, projector, 4, "in the tick the second ship is assembled");
        }).thenExecuteAfter(SETTLE_TICKS, () -> {
            assertBlocks(helper, level, plotOrigin, otherRow);
            assertDome(helper, level, projector, 4, "after the second ship has settled");
            assertShieldsAdded(helper, before, 1, "on the second ship");
            container.removeSubLevel(ship[0], SubLevelRemovalReason.REMOVED);
            ship[0] = assembleShip(level, dock, shipRow());
            assertBlocks(helper, level, plotOrigin, shipRow());
            assertShieldsAdded(helper, before, 0, "on the untouched third ship");
        }).thenExecuteAfter(SETTLE_TICKS, () -> {
            assertShieldsAdded(helper, before, 0, "after the untouched third ship has settled");
            container.removeSubLevel(ship[0], SubLevelRemovalReason.REMOVED);
        }).thenSucceed();
    }

    /**
     * Replays every packet a real connection receives. The world remembers thousands of ships; the player may learn
     * only those it tracks, before anything refers to them, and must be told to forget them again.
     */
    @GameTest(template = "empty", batch = "sable_sync", timeoutTicks = 200)
    public static void playersLearnOnlyTrackedShips(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = dock(helper);
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        NeutronWorldSavedData saved = NeutronWorldSavedData.getOrCreate(level.getServer().overworld());
        List<UUID> strangers = new ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            strangers.add(UUID.randomUUID());
            saved.assignShipId(strangers.getLast());
        }
        // The shielded ship has an id before the player arrives; the plain one gets its id from the first use.
        ServerSubLevel shielded = assembleShip(level, dock, shipRow());
        BlockPos projector = shielded.getPlot().getCenterBlock().east(SHIELD);
        use(helper, level, projector);
        long shieldedId = SubLevelAdapter.anchorOf(level, projector).subLevelId();
        BlockPos plainDock = dock.south(6);
        ServerSubLevel plain = assembleShip(level, plainDock, List.of(NeutronBlocks.EMP_TURRET_BASE.get().defaultBlockState()));
        BlockPos turret = plain.getPlot().getCenterBlock();
        ServerPlayer player = joinWithRecordedPackets(level);
        player.setNoGravity(true);
        player.setPos(Vec3.atCenterOf(dock));
        ClientReplay client = new ClientReplay(helper, player);

        helper.startSequence().thenExecuteAfter(SETTLE_TICKS, () -> {
            client.replay();
            helper.assertTrue(client.ships.equals(Map.of(shieldedId, shielded.getUniqueId())), "wrong ships known: " + client.ships);
            helper.assertTrue(client.domes.stream().anyMatch(d -> d.subLevelId() == shieldedId), "the tracked shield must arrive");

            use(helper, level, turret);
            client.replay();
            long plainId = SubLevelAdapter.anchorOf(level, turret).subLevelId();
            helper.assertTrue(client.cuesFrom.contains(plainId), "the first cue of a newly numbered ship must arrive");

            container.removeSubLevel(plain, SubLevelRemovalReason.REMOVED);
        }).thenExecuteAfter(SETTLE_TICKS, () -> {
            client.replay();
            helper.assertTrue(client.ships.keySet().equals(Set.of(shieldedId)), "a deleted ship must be forgotten: " + client.ships);
            player.setPos(Vec3.atCenterOf(dock).add(0.0, 0.0, 5000.0));
        }).thenExecuteAfter(SETTLE_TICKS, () -> {
            client.replay();
            helper.assertTrue(client.ships.isEmpty(), "an untracked ship must be forgotten: " + client.ships);
            player.setPos(Vec3.atCenterOf(dock));
        }).thenExecuteAfter(SETTLE_TICKS, () -> {
            client.replay();
            helper.assertTrue(client.ships.keySet().equals(Set.of(shieldedId)), "a ship back in range must return: " + client.ships);
            helper.assertTrue(client.domes.stream().anyMatch(d -> d.subLevelId() == shieldedId), "its shield must return too");
            strangers.forEach(saved::removeShipId);
            level.getServer().getPlayerList().remove(player);
            container.removeSubLevel(shielded, SubLevelRemovalReason.REMOVED);
        }).thenSucceed();
    }

    /** Dying in another dimension fires a respawn, not a dimension change, and must still bring the shields back. */
    @GameTest(template = "empty", batch = "sable_respawn")
    public static void shieldsReturnAfterRespawnFromAnotherDimension(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = dock(helper);
        level.setBlock(dock, CombatBlocks.SHIELD_PROJECTOR.get().defaultBlockState(), Block.UPDATE_ALL);
        use(helper, level, dock);
        ServerPlayer player = joinWithRecordedPackets(level);
        player.setPos(Vec3.atCenterOf(dock));
        player.setRespawnPosition(level.dimension(), dock.east(2), 0.0f, true, false); // else it is the world's spawn, from where nobody sees this shield
        ClientReplay client = new ClientReplay(helper, player);

        helper.startSequence().thenExecuteAfter(SETTLE_TICKS, () -> {
            client.replay();
            helper.assertTrue(!client.domes.isEmpty(), "the shield must arrive on joining");
            player.teleportTo(level.getServer().getLevel(Level.NETHER), 0.0, 80.0, 0.0, 0.0f, 0.0f);
        }).thenExecuteAfter(SETTLE_TICKS, () -> {
            client.replay();
            helper.assertTrue(client.domes.isEmpty(), "another dimension's shields must go");
            player.connection.player = level.getServer().getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
        }).thenExecuteAfter(SETTLE_TICKS, () -> {
            client.replay();
            helper.assertTrue(player.connection.player.position().closerThan(Vec3.atCenterOf(dock), 8.0), "they must respawn beside it, not at " + player.connection.player.position());
            helper.assertTrue(!client.domes.isEmpty(), "the shield must return after respawning beside it");
            level.getServer().getPlayerList().remove(player.connection.player);
            level.setBlock(dock, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }).thenSucceed();
    }

    /** Applies recorded packets in order and fails on any reference to a ship the client has not been told about. */
    static final class ClientReplay {
        private final GameTestHelper helper;
        private final EmbeddedChannel channel;
        private final Map<Long, UUID> ships = new HashMap<>();
        private final Set<Long> cuesFrom = new HashSet<>();
        final List<NeutronShieldsPayload.Dome> domes = new ArrayList<>();
        /** Every place that a sheet of light was told to go to. */
        final List<NeutronShieldsPayload.Push> pushes = new ArrayList<>();

        ClientReplay(GameTestHelper helper, ServerPlayer player) {
            this.helper = helper;
            this.channel = (EmbeddedChannel) player.connection.getConnection().channel();
        }

        void replay() {
            // Minecraft writes packets at once but flushes them at the end of the tick.
            channel.flushOutbound();
            for (Object message = channel.readOutbound(); message != null; message = channel.readOutbound()) {
                if (!(message instanceof ClientboundCustomPayloadPacket packet)) {
                    continue;
                }
                switch (packet.payload()) {
                    case NeutronShipIdsPayload ids -> {
                        ids.retired().forEach(ships::remove);
                        ids.ships().forEach(ship -> ships.put(ship.id(), ship.shipUuid()));
                    }
                    case NeutronBattleSnapshotPayload snapshot -> {
                        snapshot.drydockHolos().forEach(holo -> assertKnown(holo.subLevelId(), "hologram"));
                    }
                    case NeutronShieldsPayload shields -> {
                        if (shields.reset()) {
                            domes.clear();
                        }
                        domes.removeIf(dome -> shields.gone().contains(dome.id()) || shields.placed().stream().anyMatch(now -> now.id() == dome.id()));
                        domes.addAll(shields.placed());
                        pushes.addAll(shields.pushes());
                        shields.placed().forEach(dome -> assertKnown(dome.subLevelId(), "shield"));
                    }
                    case NeutronSimEventsPayload events -> {
                        events.audioCues().forEach(cue -> assertKnown(cue.subLevelId(), "sound"));
                        events.vfxCues().forEach(cue -> assertKnown(cue.subLevelId(), "particle"));
                        events.audioCues().forEach(cue -> cuesFrom.add(cue.subLevelId()));
                    }
                    default -> { }
                }
            }
        }

        private void assertKnown(long id, String what) {
            helper.assertTrue(
                id == SubLevelAdapter.MAIN_WORLD_SUBLEVEL_ID || ships.containsKey(id), what + " arrived before the id of ship " + id
            );
        }
    }

    /** {@link GameTestHelper#makeMockServerPlayerInLevel} with Neutron's and Sable's channels negotiated. */
    static ServerPlayer joinWithRecordedPackets(ServerLevel level) {
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "ship-sync"), false);
        ServerPlayer player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        NetworkRegistry.configureMockConnection(connection);
        level.getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
        return player;
    }

    private static void assertShieldsAdded(GameTestHelper helper, int before, int expected, String when) {
        int added = NeutronSimManager.getInstance().trackedShieldCount() - before;
        helper.assertTrue(added == expected, "expected " + expected + " tracked shields " + when + ", got " + added);
    }

    private static void assertDome(GameTestHelper helper, ServerLevel level, BlockPos projector, int type, String when) {
        List<NeutronShieldsPayload.Dome> domes = domesOn(level, SubLevelAdapter.anchorOf(level, projector).subLevelId());
        helper.assertTrue(domes.size() == 1 && domes.getFirst().shieldType() == type, "expected one mode " + type + " shield " + when + ", got " + domes);
    }

    private static void assertBlocks(GameTestHelper helper, ServerLevel level, BlockPos plotOrigin, List<BlockState> row) {
        long id = SubLevelAdapter.anchorOf(level, plotOrigin).subLevelId();
        for (int i = 0; i < row.size(); i++) {
            BlockState found = SubLevelAdapter.getBlockState(level, id, BlockPos.ZERO.east(i));
            helper.assertTrue(found.is(row.get(i).getBlock()), "ship block " + i + " is " + found + ", expected " + row.get(i));
        }
    }

    /** Settings chosen on the ground survive assembly, unloading and reloading, under one sub-level id. */
    @GameTest(template = "empty", batch = "sable_settings")
    public static void blockSettingsFollowTheShip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = dock(helper);
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        List<BlockState> row = List.of(
            NeutronBlocks.VISCOUS_TURBINE.get().defaultBlockState(),
            CombatBlocks.SHIELD_PROJECTOR.get().defaultBlockState()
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
        Lifetime life = ServerLives.ofShip(level, id);

        helper.startSequence().thenExecuteAfter(SETTLE_TICKS, () -> {
            assertSettings(helper, level, id, "after assembly");
            helper.assertTrue(!life.isClosed(), "she is there, so her life goes on");
            saved[0] = SubLevelSerializer.toData(ship, List.of());
            container.removeSubLevel(ship, SubLevelRemovalReason.UNLOADED);
            helper.assertTrue(domesOn(level, id).isEmpty(), "an unloaded ship must have no active shield");
            helper.assertTrue(holosOn(level, id).isEmpty(), "an unloaded ship must have no active hologram");
            reloaded[0] = SubLevelSerializer.fullyLoad(level, SubLevelSerializer.fromData(saved[0].fullTag()));
            helper.assertTrue(life.isClosed() && ServerLives.ofShip(level, id) != life, "she comes back at once with the same id, but to a new life");
        }).thenExecuteAfter(SETTLE_TICKS, () -> {
            helper.assertTrue(SubLevelAdapter.anchorOf(level, plotOrigin).subLevelId() == id, "a reloaded ship must keep its id");
            assertSettings(helper, level, id, "after reload");
            container.removeSubLevel(reloaded[0], SubLevelRemovalReason.REMOVED);
            helper.assertTrue(domesOn(level, id).isEmpty() && holosOn(level, id).isEmpty(), "a ship that is gone for good must leave no shield and no hologram");
        }).thenSucceed();
    }

    /** Two ships on one plot get different ids however similar their UUIDs are; these differ in two bits. */
    @GameTest(template = "empty", batch = "sable_ids")
    public static void similarUuidsDoNotShareAnId(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = dock(helper);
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
        BlockPos dock = dock(helper);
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

    /** Windows and veins join on a ship as on the ground, and never with the ship in the next plot. */
    @GameTest(template = "empty", batch = "sable_pictures")
    public static void picturesJoinWithinTheirOwnShipOnly(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = dock(helper);
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        BlockState window = BuildingBlocks.CRYSTAL_WINDOW.get().defaultBlockState().setValue(CrystalWindowBlock.FACING, Direction.SOUTH);
        List<BlockState> row = List.of(window, window);
        ServerSubLevel ship = assembleShip(level, dock, row);
        ServerSubLevel other = assembleShip(level, dock, row);
        BlockPos west = ship.getPlot().getCenterBlock();
        BlockPos stranger = other.getPlot().getCenterBlock();

        helper.assertTrue(level.getBlockState(west).equals(window) && level.getBlockState(west.east()).equals(window), "windows must come aboard as they are, got " + level.getBlockState(west));
        helper.assertTrue(level.getBlockState(stranger).is(window.getBlock()), "the other ship must be there too");
        helper.assertTrue(SubLevelAdapter.getNeighborState(level, west, stranger).is(Blocks.VOID_AIR), "a ship must not see the ship in the next plot");
        helper.assertTrue(SubLevelAdapter.getNeighborState(level, dock, west).is(Blocks.VOID_AIR), "terrain must not see a ship's plot");

        BlockState sash = BuildingBlocks.SASH_WINDOW.get().defaultBlockState().setValue(SashWindowBlock.FACING, Direction.SOUTH);
        level.setBlock(west.above(), sash, Block.UPDATE_ALL);
        level.setBlock(west.above().east(), sash.setValue(SashWindowBlock.CURTAIN, SashWindowBlock.Curtain.RED), Block.UPDATE_ALL);
        SashWindowBlock.Joins aboard = SashWindowBlock.joins(level, west.above(), sash);
        helper.assertTrue(aboard.equals(new SashWindowBlock.Joins(SashWindowBlock.RIGHT, 0)), "two sash windows aboard must share a frame and keep their own curtains, got " + aboard);

        BlockState point = BuildingBlocks.PETAL_GLASS_VEIN.get().defaultBlockState();
        level.setBlockAndUpdate(west.above().east(), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(west.above(), point);
        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        player.setYRot(180);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(west.above()), Direction.UP, west.above(), false);
        BlockState next = point.getBlock().getStateForPlacement(new BlockPlaceContext(player, InteractionHand.MAIN_HAND, new ItemStack(point.getBlock()), hit));
        helper.assertTrue(next.getValue(PetalGlassVeinBlock.VEIN) == PetalGlassVeinBlock.Vein.ARMS_DOWN, "a vein must carry on aboard a ship, got " + next);
        container.removeSubLevel(ship, SubLevelRemovalReason.REMOVED);
        container.removeSubLevel(other, SubLevelRemovalReason.REMOVED);
        helper.succeed();
    }

    /** A slope keeps its place and turn when its ship is assembled, and the next one carries it on aboard. */
    @GameTest(template = "empty", batch = "sable_pictures")
    public static void slopesCarryOnAboardAShip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = dock(helper);
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            BlockState lower = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "white_ceramic_steep_slope")).defaultBlockState().setValue(SlopeBlock.FACING, facing);
            ServerSubLevel ship = assembleShip(level, dock, List.of(lower, Blocks.STONE.defaultBlockState()));
            BlockPos at = ship.getPlot().getCenterBlock();
            helper.assertTrue(level.getBlockState(at).equals(lower), "assembling must leave a slope as it is, got " + level.getBlockState(at));
            Player player = helper.makeMockPlayer(GameType.CREATIVE);
            player.setYRot(180);
            ItemStack stack = new ItemStack(lower.getBlock());
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false);
            ((BlockItem) stack.getItem()).place(new BlockPlaceContext(player, InteractionHand.MAIN_HAND, stack, hit));
            BlockState upper = level.getBlockState(at.above());
            helper.assertTrue(upper.equals(lower.setValue(SlopeBlock.HALF, DoubleBlockHalf.UPPER)), "the upper half must stand on a ship's " + lower + ", got " + upper);
            SubLevelContainer.getContainer(level).removeSubLevel(ship, SubLevelRemovalReason.REMOVED);
        }
        helper.succeed();
    }

    /** Every sound and particle from using a block starts at that block, on terrain and on a ship. */
    @GameTest(template = "empty", batch = "sable_effects")
    public static void blockEffectsStartAtTheBlock(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = dock(helper);
        List<BlockState> row = List.of(
            CombatBlocks.SHIELD_PROJECTOR.get().defaultBlockState(),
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
        List<NeutronShieldsPayload.Dome> domes = domesOn(level, id);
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

        List<NeutronShieldsPayload.Dome> domes = domesOn(level, shield.subLevelId());
        helper.assertTrue(domes.size() == 1, "one ship shield must be tracked, got " + domes);
        NeutronShieldsPayload.Dome dome = domes.getFirst();
        helper.assertTrue(dome.block().equals(shield.localPos()), "it must know its projector, not " + dome.block());
        // It goes round the whole row, whose last block the projector is.
        assertNear(helper, "shield dome", dome.middle(), new Vec3((SHIELD + 1) / 2.0, 0.5, 0.5), 1.0e-6);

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
            CombatBlocks.SHIELD_PROJECTOR.get().defaultBlockState()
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

    private static List<NeutronShieldsPayload.Dome> domesOn(ServerLevel level, long subLevelId) {
        return NeutronSimManager.getInstance().shieldDomes(level.dimension(), ship -> true).stream()
            .filter(dome -> dome.subLevelId() == subLevelId)
            .toList();
    }

    private static List<DrydockHoloDto> holosOn(ServerLevel level, long subLevelId) {
        return Turbines.snapshot(level.dimension(), ship -> true).drydockHolos().stream()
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
