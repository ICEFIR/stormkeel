package dev.projectneutron.ships;

import dev.projectneutron.neutron.gametest.Awake;
import dev.projectneutron.neutron.ship.EngineWorld;
import java.util.Arrays;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;

import static dev.projectneutron.ships.ShipTargetGameTests.fill;
import static dev.projectneutron.ships.ShipTargetGameTests.loadLand;

/** A player takes the wheel of a small ship and flies it. The keys come in as from a client. */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipHelmGameTests {
    private ShipHelmGameTests() {}

    /** Always in the middle of a chunk, so that a ship is as far from the edge of one in every run. */
    private static Vec3 lane(GameTestHelper helper, int lane) {
        BlockPos place = helper.absolutePos(BlockPos.ZERO).offset(0, 80, -15000 - 200 * lane);
        Vec3 at = Vec3.atCenterOf(new ChunkPos(place).getMiddleBlockPosition(place.getY()));
        loadLand(helper, at, 96);
        return at;
    }

    private static ServerShip skiff(GameTestHelper helper, int lane) {
        return Skiff.build(helper.getLevel(), lane(helper, lane));
    }

    private static double northEnd(ServerShip ship) {
        return ShipTargets.box(ship, ship.pose()).minZ;
    }

    /** No land north of this line, for 800 blocks to both sides. */
    private static void missingNorthOf(GameTestHelper helper, ShipFleet fleet, Vec3 start, double edge) {
        fleet.ground.missing = chunk -> Math.abs(ChunkPos.getX(chunk) * 16 - start.x) < 800 && ChunkPos.getZ(chunk) * 16 + 16 <= edge && ChunkPos.getZ(chunk) * 16 > edge - 2000;
        Awake.whenOver(helper, () -> fleet.ground.missing = null);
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

    /** Whatever the engine says about the brakes, and however near the land is that is missing, the engine must be able to take what comes of it. */
    @GameTest(template = "empty")
    public static void helmBoundIsAlwaysANumber(GameTestHelper helper) {
        EngineWorld.Order order = new EngineWorld.Order();
        double[] frees = {-5, 0, 1, 2, Math.nextUp(2.0), Math.nextDown(2.0), 2 + 1.0E-12, 2.001, 3, 500, 1.0E300, Double.POSITIVE_INFINITY, Double.NaN};
        double[] others = {0, -0.0, 1.0E-300, 1.0E-9, 0.3, 1.2, 0.8 * 3.4, 6, 1000, 1.0E300, Double.POSITIVE_INFINITY, Double.NaN, -1};
        for (double free : frees) {
            for (double brake : others) {
                for (double late : others) {
                    double most = ShipFleet.fastest(free, brake, late);
                    order.bound(1, 0, most); // Throws if it is no speed.
                    helper.assertTrue(free > 2 || most == 0, "no way is left, but " + most + " m/s are allowed at " + free);
                }
            }
        }
        helper.assertTrue(Math.abs(ShipFleet.fastest(302, 6, 1) - (Math.sqrt(36 + 3600) - 6)) < 1.0E-9, "300 blocks are enough for 54 m/s");
        helper.succeed();
    }

    /**
     * Full ahead towards land that does not come. Her own thrusters bring her to rest before it, the engine never has to hold
     * her, and the pilot reads why she waits. She can go back from there, along the edge, and with her stern towards it, while
     * the land is still missing. When it comes she goes on.
     */
    @GameTest(batch = "helmEdge", template = "empty", timeoutTicks = 6000)
    public static void helmStopsBeforeMissingLand(GameTestHelper helper) {
        ServerShip ship = skiff(helper, 3);
        ServerPlayer player = aboard(helper, ship);
        helper.assertTrue(ship.helm.take(player, wheel(ship)) == null, "the wheel is free"); // This launches her.
        ShipFleet fleet = ServerShips.get().fleet(ship.world);
        Vec3 start = ship.pose().position();
        double edge = Math.floor((start.z - 320) / 16) * 16;
        missingNorthOf(helper, fleet, start, edge);
        int[] keys = {HelmPackets.AHEAD};
        int[] held = new int[1];
        double[] nearest = {Double.MAX_VALUE};
        double[] fastest = new double[1];
        Vec3[] from = new Vec3[1];
        boolean[] over = new boolean[1];
        helper.onEachTick(() -> {
            if (over[0]) {
                return;
            }
            ship.helm.keys(player, keys[0]);
            held[0] += fleet.isHeld(ship) ? 1 : 0;
            nearest[0] = Math.min(nearest[0], northEnd(ship) - edge);
            fastest[0] = Math.max(fastest[0], speed(ship));
        });
        Runnable rests = () -> helper.assertTrue(speed(ship) < 0.1, "she must come to rest: " + fleet.howItFlies(ship));
        // Her stern does not point there exactly, and along the edge she stays free.
        Runnable comesNoNearer = () -> helper.assertTrue(20 * Math.abs(ship.pose().position().z - ship.previousPose().position().z) < 0.1,
            "she must come no nearer to the edge: " + fleet.howItFlies(ship));
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(speed(ship) > 15, "she must fly fast, has " + speed(ship) + " m/s"))
            .thenWaitUntil(rests)
            .thenIdle(60)
            .thenExecute(() -> {
                NeutronShips.LOGGER.info("SKIFF from {} m/s to rest {} blocks before the land that is missing, held in {} ticks", fastest[0], northEnd(ship) - edge, held[0]);
                helper.assertTrue(northEnd(ship) - edge < 50, "she must come near the edge, is " + (northEnd(ship) - edge) + " blocks before it");
                helper.assertTrue(speed(ship) < 0.2 && fleet.whatHolds(ship) != null, "the pilot must be told why she waits");
                from[0] = ship.pose().position();
                keys[0] = HelmPackets.ASTERN;
            })
            .thenWaitUntil(() -> helper.assertTrue(ship.pose().position().z > from[0].z + 20, "back from the edge: " + fleet.howItFlies(ship)))
            .thenExecute(() -> {
                helper.assertTrue(fleet.whatHolds(ship) == null, "nothing holds her on the way back");
                keys[0] = HelmPackets.AHEAD;
            })
            .thenIdle(100)
            .thenWaitUntil(() -> helper.assertTrue(northEnd(ship) < edge + 40 && speed(ship) < 0.1, "to the edge again: " + fleet.howItFlies(ship)))
            .thenExecute(() -> keys[0] = HelmPackets.STARBOARD)
            .thenWaitUntil(() -> helper.assertTrue(bow(ship).x > 0.95, "the bow must come round beside the edge, points to " + bow(ship)))
            .thenExecute(() -> keys[0] = 0)
            .thenIdle(60)
            .thenExecute(() -> {
                from[0] = ship.pose().position();
                keys[0] = HelmPackets.AHEAD;
            })
            .thenWaitUntil(() -> helper.assertTrue(ship.pose().position().x > from[0].x + 60 && speed(ship) > 5, "along the edge: " + fleet.howItFlies(ship)))
            .thenExecute(() -> keys[0] = HelmPackets.STARBOARD)
            .thenWaitUntil(() -> helper.assertTrue(bow(ship).z > 0.95, "the stern must come round towards the edge, the bow points to " + bow(ship)))
            .thenExecute(() -> keys[0] = 0)
            .thenIdle(100)
            .thenExecute(() -> keys[0] = HelmPackets.ASTERN)
            .thenIdle(200)
            .thenWaitUntil(comesNoNearer)
            .thenExecute(() -> {
                helper.assertTrue(northEnd(ship) - edge < 50, "astern she must come near the edge too, is " + (northEnd(ship) - edge) + " blocks before it");
                from[0] = ship.pose().position();
                keys[0] = HelmPackets.AHEAD;
            })
            .thenWaitUntil(() -> helper.assertTrue(ship.pose().position().z > from[0].z + 20, "ahead, away from the edge: " + fleet.howItFlies(ship)))
            .thenExecute(() -> keys[0] = HelmPackets.ASTERN)
            .thenIdle(200)
            .thenWaitUntil(comesNoNearer)
            .thenExecute(() -> {
                NeutronShips.LOGGER.info("SKIFF at the edge: nearest {} blocks, held in {} ticks", nearest[0], held[0]);
                helper.assertTrue(held[0] == 0, "the engine had to hold her for " + held[0] + " ticks");
                helper.assertTrue(nearest[0] > 7, "she came as near as " + nearest[0] + " blocks to land that is missing");
                fleet.ground.missing = null;
            })
            .thenWaitUntil(() -> helper.assertTrue(speed(ship) > 5 && northEnd(ship) < edge, "she must go on when the land comes: " + fleet.howItFlies(ship)))
            .thenExecute(() -> {
                helper.assertTrue(fleet.whatHolds(ship) == null, "nothing holds her any more");
                over[0] = true;
                ShipIsolationGameTests.leave(player);
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** She begins fourteen blocks from land that is missing. The way back is free from the first moment on, the way ahead is not. */
    @GameTest(batch = "helmEdgeNear", template = "empty", timeoutTicks = 1200)
    public static void helmGoesBackFromMissingLand(GameTestHelper helper) {
        Vec3 at = lane(helper, 4);
        double edge = Math.floor(at.z / 16) * 16;
        ServerShip ship = Skiff.build(helper.getLevel(), new Vec3(at.x, at.y, edge + 14 + Skiff.SIZE.getZ() / 2.0));
        helper.assertTrue(Math.abs(northEnd(ship) - edge - 14) < 0.6, "she must begin 14 blocks from the edge, is at " + (northEnd(ship) - edge));
        ServerPlayer player = aboard(helper, ship);
        helper.assertTrue(ship.helm.take(player, wheel(ship)) == null, "the wheel is free");
        ShipFleet fleet = ServerShips.get().fleet(ship.world);
        missingNorthOf(helper, fleet, at, edge);
        Vec3 from = ship.pose().position();
        int[] keys = {HelmPackets.AHEAD};
        boolean[] over = new boolean[1];
        helper.onEachTick(() -> {
            if (!over[0]) {
                ship.helm.keys(player, keys[0]);
            }
        });
        helper.startSequence()
            .thenIdle(100)
            .thenExecute(() -> {
                helper.assertTrue(ship.pose().position().z > from.z - 3, "there is no land ahead, but she went " + (from.z - ship.pose().position().z) + " blocks");
                keys[0] = HelmPackets.ASTERN;
            })
            .thenIdle(100)
            .thenExecute(() -> {
                helper.assertTrue(ship.pose().position().z > from.z + 10, "back she must be free: " + fleet.howItFlies(ship));
                over[0] = true;
                ShipIsolationGameTests.leave(player);
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    private static ServerShip deck(GameTestHelper helper, int lane, Vec3i size) {
        ServerShip ship = ServerShips.get().create(helper.getLevel().dimension(), lane(helper, lane), size);
        fill(ship, BlockPos.ZERO, new BlockPos(6, 0, 6), Blocks.SPRUCE_PLANKS);
        return ship;
    }

    private static final BlockPos DECK_WHEEL = new BlockPos(3, 1, 3);

    private static ServerPlayer atWheel(GameTestHelper helper, ServerShip ship, BlockPos wheel) {
        ship.host.setBlockAndUpdate(ship.origin.offset(wheel), ShipBlocks.HELM.get().defaultBlockState().setValue(HelmBlock.FACING, Direction.NORTH));
        ServerPlayer player = ShipIsolationGameTests.member(helper);
        ServerShips.get().board(player, ship, Vec3.atBottomCenterOf(ship.origin.offset(wheel)).add(0, 0, 1));
        return player;
    }

    /** A thruster across a gap hangs on nothing. The deck with the wheel has none then, so the engine carries it by itself. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void helmKnowsNoLooseThruster(GameTestHelper helper) {
        ServerShip ship = deck(helper, 5, new Vec3i(9, 4, 9));
        ship.host.setBlockAndUpdate(ship.origin.offset(8, 0, 8), ShipBlocks.THRUSTER.get().defaultBlockState());
        ServerPlayer player = atWheel(helper, ship, DECK_WHEEL);
        Vec3 from = ship.pose().position();
        boolean[] over = new boolean[1];
        helper.onEachTick(() -> {
            if (!over[0]) {
                ship.helm.keys(player, HelmPackets.AHEAD);
            }
        });
        helper.assertTrue(ship.helm.take(player, ship.origin.offset(DECK_WHEEL)) == null, "the wheel is free");
        helper.startSequence()
            .thenIdle(200)
            .thenExecute(() -> {
                Vec3 way = ship.pose().position().subtract(from);
                helper.assertTrue(ServerShips.get().fleet(ship.world).driveOf(ship) == null, "no thruster is hers");
                helper.assertTrue(way.z < -10 && Math.abs(way.y) < 1, "she must fly on ahead and keep her height, but went " + way);
                over[0] = true;
                ShipIsolationGameTests.leave(player);
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** More lift cores than the engine takes. That shows only once the ship is read, and then the pilot is let go. The engine keeps nothing of her. */
    @GameTest(batch = "helmRefused", template = "empty", timeoutTicks = 1200)
    public static void helmIsGivenBackIfSheCannotFly(GameTestHelper helper) {
        ServerShip ship = deck(helper, 6, new Vec3i(17, 20, 17));
        fill(ship, BlockPos.ZERO, new BlockPos(16, 15, 16), ShipBlocks.LIFT_CORE.get());
        BlockPos wheel = new BlockPos(8, 16, 8);
        ServerPlayer player = atWheel(helper, ship, wheel);
        int hulls = EngineWorld.Hull.waiting();
        GameTestSequence steps = helper.startSequence();
        for (int i = 0; i < 3; i++) {
            steps.thenExecute(() -> helper.assertTrue(ship.helm.take(player, ship.origin.offset(wheel)) == null && ship.helm.helmsman() == player, "at first nobody knows"))
                .thenWaitUntil(() -> helper.assertTrue(!ServerShips.get().fleet(ship.world).isReading(ship), "it must be refused"))
                .thenIdle(1)
                .thenExecute(() -> {
                    helper.assertTrue(!ServerShips.get().fleet(ship.world).carries(ship) && ship.unfitUntil > 0, "the engine cannot have her");
                    helper.assertTrue(ship.helm.helmsman() == null, "nobody steers a ship that does not fly");
                    helper.assertTrue(EngineWorld.Hull.waiting() == hulls, "her hull must be given back, " + EngineWorld.Hull.waiting() + " are kept and not " + hulls);
                });
        }
        steps.thenExecute(() -> {
                ShipIsolationGameTests.leave(player);
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** All land north of a line is missing. Along that line nothing holds a ship, wherever the chunks begin, but towards it something does. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void edgeIsFreeAlongIt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Vec3 at = lane(helper, 8);
        double edge = Math.floor(at.z / 16) * 16;
        double west = Math.floor(at.x / 16) * 16;
        try (EngineWorld engine = EngineWorld.open(1, level.getMinSection(), level.getMaxSection(), true)) {
            ShipGround ground = new ShipGround(level, engine);
            ShipGround.Room room = new ShipGround.Room();
            double free = Double.POSITIVE_INFINITY;
            ground.missing = chunk -> ChunkPos.getZ(chunk) * 16 < edge;
            for (int offset = 0; offset < 16; offset++) {
                for (double gap : new double[] {7, 9, 12, 20}) {
                    AABB hull = new AABB(west + offset + 0.5, at.y, edge + gap, west + offset + 16.5, at.y + 4, edge + gap + 7);
                    for (int way = -1; way <= 1; way += 2) {
                        room.clear();
                        ground.look(hull, 8.96, new Vec3(12 * way, 0, 0), 12, 40, room);
                        helper.assertTrue(room.ways[0] == free && room.ways[1] == free && room.ways[2] == free && (room.ways[3] == 0 || gap == 20),
                            "along the edge she is free, at " + offset + " and " + gap + " blocks from it, but has " + Arrays.toString(room.ways));
                    }
                }
            }
            // Beside the end of a strip: around its corner land is missing to both sides, but nowhere behind the ship.
            ground.missing = chunk -> ChunkPos.getZ(chunk) * 16 < edge || ChunkPos.getX(chunk) * 16 >= west + 32;
            room.clear();
            ground.look(new AABB(west + 6.5, at.y, edge + 9, west + 22.5, at.y + 4, edge + 16), 8.96, new Vec3(12, 0, -12), 17, 40, room);
            helper.assertTrue(room.ways[0] == 0 && room.ways[1] == free && room.ways[2] == free && room.ways[3] == 0, "in the corner two sides are closed, not " + Arrays.toString(room.ways));
            ground.close();
        }
        helper.succeed();
    }

    private static double along(ShipFleet.Bound bound, double x, double z) {
        return bound.x() * x + bound.z() * z;
    }

    /** What the engine is told if land is missing on two sides, whatever she does and whatever is asked. */
    @GameTest(template = "empty")
    public static void helmBoundKeepsToAllLimits(GameTestHelper helper) {
        ShipGround.Room room = new ShipGround.Room();
        room.clear();
        helper.assertTrue(ShipFleet.Bound.of(room, new Vec3(20, 0, 0), new Vec3(12, 0, 0)) == null, "without missing land there is no limit");
        room.ways[0] = 10;
        room.ways[3] = 0;
        ShipFleet.Bound north = ShipFleet.Bound.of(room, new Vec3(4, 0, 0), new Vec3(0, 0, -12));
        helper.assertTrue(along(north, 0, -1) > 0.999 && north.most() < 1.0E-9, "drifting east and asked to go north, the north is closed, not " + north);
        for (int i = 0; i < 4000; i++) {
            double[] n = new double[6];
            for (int k = 0; k < 6; k++) {
                n[k] = Mth.frac((i + 1) * new double[] {0.6180339887, 0.7548776662, 0.5698402910, 0.8191725134, 0.6710436067, 0.5497004779}[k]);
            }
            room.ways[0] = i % 3 == 0 ? 0 : 15 * n[0];
            room.ways[3] = i % 5 == 0 ? 0 : 15 * n[1];
            room.speed = i % 2 == 0 ? Double.POSITIVE_INFINITY : 2 + 20 * n[2];
            Vec3 level = new Vec3(40 * n[3] - 20, 0, 40 * n[4] - 20);
            Vec3 asked = new Vec3(Math.sin(2 * Math.PI * n[5]), 0, Math.cos(2 * Math.PI * n[5])).scale(i % 7 == 0 ? 0 : 12);
            ShipFleet.Bound bound = ShipFleet.Bound.of(room, level, asked);
            helper.assertTrue(bound != null && bound.most() >= 0 && Math.abs(along(bound, bound.x(), bound.z()) - 1) < 1.0E-9, "this is no limit: " + bound);
            boolean keeps = level.x <= room.ways[0] && -level.z <= room.ways[3] && level.length() <= room.speed;
            double over = along(bound, level.x, level.z) - bound.most();
            helper.assertTrue(!keeps || over < 1.0E-9, "she keeps to all limits, but is held back by " + bound + " at " + level);
            boolean slower = level.x > room.ways[0] + 3 || -level.z > room.ways[3] + 3 || level.length() > room.speed + 3;
            helper.assertTrue(!slower || over > 0, "she is too fast, but " + bound + " does nothing at " + level + " with " + Arrays.toString(room.ways) + " and " + room.speed);
        }
        helper.succeed();
    }

    /** Land is missing ahead and to starboard. She comes fast and turns into that corner, so that she drifts one way while she is asked to go another. */
    @GameTest(batch = "helmCorner", template = "empty", timeoutTicks = 3000)
    public static void helmStopsInACorner(GameTestHelper helper) {
        ServerShip ship = skiff(helper, 9);
        ServerPlayer player = aboard(helper, ship);
        helper.assertTrue(ship.helm.take(player, wheel(ship)) == null, "the wheel is free");
        ShipFleet fleet = ServerShips.get().fleet(ship.world);
        Vec3 start = ship.pose().position();
        double north = Math.floor((start.z - 220) / 16) * 16;
        double east = Math.ceil((start.x + 160) / 16) * 16;
        fleet.ground.missing = chunk -> {
            double x = ChunkPos.getX(chunk) * 16;
            double z = ChunkPos.getZ(chunk) * 16;
            return (z + 16 <= north || x >= east) && x < east + 1000 && x > east - 1500 && z > north - 1000 && z < north + 1500;
        };
        Awake.whenOver(helper, () -> fleet.ground.missing = null);
        int[] keys = {HelmPackets.AHEAD};
        int[] held = new int[1];
        double[] nearest = {Double.MAX_VALUE};
        boolean[] over = new boolean[1];
        Vec3[] rest = new Vec3[1];
        Supplier<Vec3> clear = () -> { // Blocks to the land that is missing in the east and in the north.
            AABB hull = ShipTargets.box(ship, ship.pose());
            return new Vec3(east - hull.maxX, 0, hull.minZ - north);
        };
        helper.onEachTick(() -> {
            if (over[0]) {
                return;
            }
            ship.helm.keys(player, keys[0]);
            held[0] += fleet.isHeld(ship) ? 1 : 0;
            nearest[0] = Math.min(nearest[0], Math.min(clear.get().x, clear.get().z));
        });
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(speed(ship) > 15, "she must fly fast, has " + speed(ship) + " m/s"))
            .thenExecute(() -> keys[0] = HelmPackets.AHEAD | HelmPackets.STARBOARD)
            .thenWaitUntil(() -> helper.assertTrue(bow(ship).x > 0.5, "the bow must come round, points to " + bow(ship)))
            .thenExecute(() -> keys[0] = HelmPackets.AHEAD)
            .thenIdle(300)
            .thenWaitUntil(() -> helper.assertTrue(speed(ship) < 0.1, "she must come to rest: " + fleet.howItFlies(ship)))
            .thenIdle(40)
            .thenExecute(() -> {
                NeutronShips.LOGGER.info("SKIFF in the corner: nearest {} blocks, held in {} ticks, bow to {}", nearest[0], held[0], bow(ship));
                helper.assertTrue(held[0] == 0, "the engine had to hold her for " + held[0] + " ticks");
                rest[0] = clear.get();
                helper.assertTrue(rest[0].x < 40 && rest[0].z < 40, "she must lie in the corner, near both sides, but has " + rest[0].x + " and " + rest[0].z + " blocks");
                keys[0] = HelmPackets.ASTERN;
            })
            .thenWaitUntil(() -> helper.assertTrue(clear.get().x > rest[0].x + 5 && clear.get().z > rest[0].z + 5, "out of the corner, away from both sides: " + fleet.howItFlies(ship)))
            .thenExecute(() -> {
                over[0] = true;
                ShipIsolationGameTests.leave(player);
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** A command gives her another course. The pilot gets their own keys back, and can take the wheel again. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void helmIsGivenBackWithAnotherCourse(GameTestHelper helper) {
        ServerShip ship = skiff(helper, 7);
        ServerPlayer player = aboard(helper, ship);
        Course hold = Course.hover(ship.pose().rotation());
        helper.assertTrue(ship.helm.take(player, wheel(ship)) == null, "the wheel is free");
        boolean[] at = new boolean[1];
        Vec3[] from = new Vec3[1];
        helper.onEachTick(() -> {
            if (at[0]) {
                ship.helm.keys(player, HelmPackets.AHEAD);
            }
        });
        helper.startSequence()
            .thenIdle(5)
            .thenExecute(() -> helper.assertTrue(ship.helm.helmsman() == player && ServerShips.get().steer(ship, hold), "she must hold"))
            .thenIdle(2)
            .thenExecute(() -> {
                helper.assertTrue(ship.helm.helmsman() == null, "she follows another course, so nobody has the wheel");
                helper.assertTrue(ship.helm.take(player, wheel(ship)) == null, "and it can be taken again");
                // In the same tick: the click that follows a command must count too.
                helper.assertTrue(ServerShips.get().steer(ship, hold), "she must hold again");
                helper.assertTrue(ship.helm.take(player, wheel(ship)) == null && ServerShips.get().fleet(ship.world).follows(ship, ship.helm), "the click must take her back");
                at[0] = true;
                from[0] = ship.pose().position();
            })
            .thenIdle(100)
            .thenExecute(() -> {
                helper.assertTrue(ship.helm.helmsman() == player && ship.pose().position().z < from[0].z - 10, "she must obey again");
                at[0] = false;
                ShipIsolationGameTests.leave(player);
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** The dimension is closed while somebody steers there. */
    @GameTest(batch = "helmLevelGoes", template = "empty", timeoutTicks = 600)
    public static void helmIsGivenBackWhenTheLevelGoes(GameTestHelper helper) {
        ServerLevel end = helper.getLevel().getServer().getLevel(Level.END);
        ServerShip ship = Skiff.build(end, new Vec3(3000, 200, 3000));
        ServerPlayer player = ShipIsolationGameTests.member(helper);
        player.teleportTo(end, 3000, 205, 3000, 0, 0);
        ServerShips.get().board(player, ship, Skiff.DECK.add(Vec3.atLowerCornerOf(ship.origin)));
        helper.startSequence()
            .thenIdle(5)
            .thenExecute(() -> helper.assertTrue(ship.helm.take(player, wheel(ship)) == null, "the wheel is free"))
            .thenIdle(5)
            .thenExecute(() -> {
                helper.assertTrue(ship.helm.helmsman() == player, "the wheel is taken");
                ServerShips.get().closeFleet(end);
            })
            .thenIdle(2)
            .thenExecute(() -> {
                helper.assertTrue(ship.helm.helmsman() == null, "no ship flies there any more, so nobody steers");
                helper.assertTrue(ship.helm.take(player, wheel(ship)) == null && ship.helm.helmsman() == player, "it can be taken again");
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
