package dev.projectneutron.ships;

import dev.projectneutron.neutron.gametest.Awake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;

import static dev.projectneutron.ships.ShipTargetGameTests.loadLand;

/** A player takes the wheel of a small ship and flies it. The keys come in as from a client. */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipHelmGameTests {
    private ShipHelmGameTests() {}

    private static ServerShip skiff(GameTestHelper helper, int lane) {
        Vec3 at = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 80, -15000 - 200 * lane);
        loadLand(helper, at, 96);
        return Skiff.build(helper.getLevel(), at);
    }

    private static ServerPlayer aboard(GameTestHelper helper, ServerShip ship) {
        ServerPlayer player = ShipIsolationGameTests.member(helper);
        ServerShips.get().board(player, ship, Skiff.DECK.add(Vec3.atLowerCornerOf(ship.origin)));
        return player;
    }

    private static BlockPos wheel(ServerShip ship) {
        return ship.origin.offset(Skiff.HELM);
    }

    private static Vec3 bow(ServerShip ship) {
        Vector3d ahead = ship.pose().rotation().transform(new Vector3d(0, 0, -1));
        return new Vec3(ahead.x, ahead.y, ahead.z);
    }

    private static double speed(ServerShip ship) {
        return ship.pose().position().distanceTo(ship.previousPose().position()) * 20;
    }

    /** With a control the keys say where: on ahead, round to starboard, up, and when they are let go she stops. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void helmFliesTheSkiff(GameTestHelper helper) {
        ServerShip ship = skiff(helper, 0);
        ServerPlayer player = aboard(helper, ship);
        Vec3 before = ship.pose().position();
        int[] keys = new int[1];
        boolean[] at = new boolean[1];
        helper.onEachTick(() -> {
            if (at[0]) {
                ship.helm.keys(player, keys[0]);
            }
        });
        helper.startSequence()
            .thenExecute(() -> {
                helper.assertTrue(ship.helm.generation() == 2, "its control is of the second generation, not " + ship.helm.generation());
                helper.assertTrue(ship.helm.take(player, wheel(ship)) == null && ship.helm.helmsman() == player, "the wheel is free");
                at[0] = true;
                keys[0] = HelmPackets.AHEAD | HelmPackets.UP;
            })
            .thenIdle(100)
            .thenExecute(() -> {
                Vec3 way = ship.pose().position().subtract(before);
                ShipDrive drive = ServerShips.get().fleet(ship.world).driveOf(ship);
                helper.assertTrue(drive != null && drive.generation == 2 && drive.push > 0, "her thrusters and her control must fly her");
                NeutronShips.LOGGER.info("SKIFF {} t: {} m/s, lift {}, push {}, carries {} times her weight, brakes with {} m/s2 after {} s, {} kW",
                    ServerShips.get().fleet(ship.world).stateOf(ship).mass() / 1000, speed(ship), drive.lift, drive.push, drive.reserve, drive.brake, drive.brakesAfter, drive.kilowatts);
                helper.assertTrue(way.z < -10 && way.y > 5 && Math.abs(way.x) < 1, "ahead and up, but it went " + way);
                keys[0] = HelmPackets.STARBOARD;
            })
            .thenWaitUntil(() -> helper.assertTrue(bow(ship).x > 0.7, "the bow must come round to starboard, points to " + bow(ship)))
            .thenExecute(() -> keys[0] = 0)
            .thenIdle(160)
            .thenExecute(() -> {
                Vec3 bow = bow(ship);
                helper.assertTrue(bow.x > 0.5 && Math.abs(bow.y) < 0.05, "she must lie level on about her new course, points to " + bow);
                helper.assertTrue(speed(ship) < 0.2, "without a key she comes to rest, has " + speed(ship) + " m/s");
                helper.assertTrue(ShipPlayer.of(player).ridden() == ship, "the player stands where they stood");
                ShipIsolationGameTests.leave(player);
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** By hand a lever stays where it is left. When the player lets go of the wheel, she stops all the same. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void helmByHandKeepsItsLevers(GameTestHelper helper) {
        ServerShip ship = skiff(helper, 1);
        ship.host.setBlockAndUpdate(ship.origin.offset(Skiff.CONTROL), Blocks.AIR.defaultBlockState());
        ServerPlayer player = aboard(helper, ship);
        int[] keys = {HelmPackets.AHEAD};
        boolean[] at = new boolean[1];
        helper.onEachTick(() -> {
            if (at[0]) {
                ship.helm.keys(player, keys[0]);
            }
        });
        helper.startSequence()
            .thenExecute(() -> {
                helper.assertTrue(ship.helm.generation() == 0, "no control is left");
                helper.assertTrue(ship.helm.take(player, wheel(ship)) == null, "the wheel is free");
                at[0] = true;
            })
            .thenIdle(25)
            .thenExecute(() -> keys[0] = 0)
            .thenIdle(80)
            .thenExecute(() -> {
                helper.assertTrue(speed(ship) > 4, "half ahead stays half ahead, but she has " + speed(ship) + " m/s");
                keys[0] = HelmPackets.LEAVE;
            })
            .thenIdle(2)
            .thenExecute(() -> {
                helper.assertTrue(ship.helm.helmsman() == null, "the wheel must be free again");
                at[0] = false;
            })
            .thenWaitUntil(() -> helper.assertTrue(speed(ship) < 0.2, "with nobody at the wheel she comes to rest, has " + speed(ship) + " m/s"))
            .thenIdle(20)
            .thenExecute(() -> {
                helper.assertTrue(speed(ship) < 0.2, "and stays there, but has " + speed(ship) + " m/s");
                ShipIsolationGameTests.leave(player);
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /**
     * Full ahead towards land that does not come. Her own thrusters bring her to rest before it, the engine never has to hold
     * her, and the pilot reads why she waits. When the land comes she goes on by herself.
     */
    @GameTest(batch = "helmEdge", template = "empty", timeoutTicks = 2400)
    public static void helmStopsBeforeMissingLand(GameTestHelper helper) {
        ServerShip ship = skiff(helper, 3);
        ServerPlayer player = aboard(helper, ship);
        helper.assertTrue(ship.helm.take(player, wheel(ship)) == null, "the wheel is free"); // This launches her.
        ShipFleet fleet = ServerShips.get().fleet(ship.world);
        Vec3 start = ship.pose().position();
        fleet.ground.missing = chunk -> Math.abs(ChunkPos.getX(chunk) * 16 - start.x) < 400 && ChunkPos.getZ(chunk) * 16 + 16 < start.z - 320 && ChunkPos.getZ(chunk) * 16 > start.z - 2000;
        Awake.whenOver(helper, () -> fleet.ground.missing = null);
        boolean[] at = new boolean[1];
        int[] held = new int[1];
        double[] fastest = new double[1];
        helper.onEachTick(() -> {
            if (at[0]) {
                ship.helm.keys(player, HelmPackets.AHEAD);
                held[0] += fleet.isHeld(ship) ? 1 : 0;
                fastest[0] = Math.max(fastest[0], speed(ship));
            }
        });
        helper.startSequence()
            .thenExecute(() -> at[0] = true)
            .thenWaitUntil(() -> helper.assertTrue(speed(ship) > 15, "she must fly fast, has " + speed(ship) + " m/s"))
            .thenWaitUntil(() -> helper.assertTrue(speed(ship) < 0.2, "she must come to rest: " + fleet.howItFlies(ship)))
            .thenIdle(60)
            .thenExecute(() -> {
                double way = start.z - ship.pose().position().z;
                NeutronShips.LOGGER.info("SKIFF from {} m/s to rest {} blocks before the land that is missing, held in {} ticks", fastest[0], 320 - way, held[0]);
                helper.assertTrue(way > 200 && way < 320, "she must rest close before the edge, but flew " + way + " blocks");
                helper.assertTrue(held[0] == 0, "the engine had to hold her for " + held[0] + " ticks");
                helper.assertTrue(speed(ship) < 0.2 && fleet.whatHolds(ship) != null, "the pilot must be told why she waits");
                fleet.ground.missing = null;
            })
            .thenWaitUntil(() -> helper.assertTrue(speed(ship) > 10, "she must go on, has " + speed(ship) + " m/s"))
            .thenExecute(() -> {
                helper.assertTrue(fleet.whatHolds(ship) == null, "nothing holds her any more");
                at[0] = false;
                ShipIsolationGameTests.leave(player);
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** One wheel, one player: not from outside, not for a second one, and not without a wheel. A client that falls silent steers no more. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void helmIsForOneAboard(GameTestHelper helper) {
        ServerShip ship = skiff(helper, 2);
        ServerPlayer first = aboard(helper, ship);
        ServerPlayer second = aboard(helper, ship);
        ServerPlayer ashore = ShipIsolationGameTests.member(helper);
        helper.startSequence()
            .thenExecute(() -> {
                helper.assertTrue(ship.helm.take(ashore, wheel(ship)) != null && ship.helm.helmsman() == null, "nobody steers from outside");
                helper.assertTrue(ship.helm.take(first, wheel(ship)) == null, "the wheel is free");
                helper.assertTrue(ship.helm.take(second, wheel(ship)) != null && ship.helm.helmsman() == first, "it is taken now");
                ship.helm.keys(second, HelmPackets.AHEAD | HelmPackets.LEAVE);
                helper.assertTrue(ship.helm.helmsman() == first, "a stranger's keys do nothing");
                ship.helm.keys(first, HelmPackets.AHEAD);
            })
            .thenIdle(160)
            .thenExecute(() -> {
                helper.assertTrue(ship.helm.helmsman() == first && speed(ship) < 0.2, "silent for so long, she must have stopped, has " + speed(ship) + " m/s");
                ship.host.setBlockAndUpdate(wheel(ship), Blocks.AIR.defaultBlockState());
            })
            .thenIdle(2)
            .thenExecute(() -> {
                helper.assertTrue(ship.helm.helmsman() == null, "without a wheel nobody is at it");
                ship.host.setBlockAndUpdate(wheel(ship), ShipBlocks.HELM.get().defaultBlockState().setValue(HelmBlock.FACING, Direction.NORTH));
                helper.assertTrue(ship.helm.take(second, wheel(ship)) == null, "a new wheel, a new player");
                ShipIsolationGameTests.leave(second);
            })
            .thenIdle(2)
            .thenExecute(() -> {
                helper.assertTrue(ship.helm.helmsman() == null, "who leaves the game leaves the wheel");
                ShipIsolationGameTests.leave(first);
                ShipIsolationGameTests.leave(ashore);
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }
}
