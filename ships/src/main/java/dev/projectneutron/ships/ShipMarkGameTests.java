package dev.projectneutron.ships;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;

import static dev.projectneutron.ships.ShipTargetGameTests.loadLand;

/** Two players work two places of one ship: one steers, the other marks what everybody aboard then sees. Clicks come in as from a client. */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipMarkGameTests {
    /** Behind the ring. */
    private static final Vec3 AT_RING = new Vec3(5.5, 2, 9.5);

    private ShipMarkGameTests() {}

    private static Vec3 lane(GameTestHelper helper, int lane) {
        Vec3 at = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(400 * lane, 80, -24000);
        loadLand(helper, at, 128);
        return at;
    }

    private static ServerPlayer aboard(GameTestHelper helper, ServerShip ship, Vec3 place) {
        ServerPlayer player = ShipIsolationGameTests.member(helper);
        ServerShips.get().board(player, ship, place.add(Vec3.atLowerCornerOf(ship.origin)));
        return player;
    }

    private static BlockPos at(ServerShip ship, BlockPos local) {
        return ship.origin.offset(local);
    }

    private static boolean isLit(ServerShip ship, BlockPos local) {
        return ship.host.getBlockState(at(ship, local)).getValue(MarkLamp.LIT);
    }

    /** What the client of a player sends who sees the ship as it was at this tick, looks at a place and clicks. */
    private static void click(ServerShip ship, ServerPlayer player, Vec3 place, long poseTick) {
        ShipPose shown = ship.poseAt(poseTick) == null ? ship.pose() : ship.poseAt(poseTick);
        Vec3 way = place.subtract(shown.toWorld(ShipPlayer.of(player).feet()).add(0, player.getEyeHeight(), 0));
        float yaw = (float) Math.toDegrees(Math.atan2(-way.x, way.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(way.y, way.horizontalDistance()));
        ship.mark.look(player, new MarkPackets.Look(ship.id, poseTick, yaw, pitch));
    }

    private static Vec3 middle(ServerShip ship) {
        return ship.pose().toWorld(Vec3.atLowerCornerOf(ship.origin).add(3.5, 1.5, 8));
    }

    /** One flies on while the other marks a ship that flies as well. Both are told, the stones are lit, and the mark goes with the target until she is gone. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void markIsOneForAllAboard(GameTestHelper helper) {
        Vec3 here = lane(helper, 0);
        ServerShip ship = Skiff.build(helper.getLevel(), here);
        ServerShip target = Skiff.build(helper.getLevel(), here.add(30, 10, -60));
        ServerPlayer pilot = aboard(helper, ship, Skiff.DECK);
        ServerPlayer lookout = aboard(helper, ship, AT_RING);
        boolean[] flies = new boolean[1];
        Vec3[] marked = new Vec3[2];
        helper.onEachTick(() -> {
            if (flies[0]) {
                ship.helm.keys(pilot, HelmPackets.AHEAD);
            }
        });
        helper.startSequence()
            .thenExecute(() -> {
                helper.assertTrue(ship.helm.take(pilot, at(ship, Skiff.HELM)) == null, "the wheel is free");
                ship.mark.take(lookout, at(ship, Skiff.RING));
                helper.assertTrue(ship.mark.holder() == lookout && ship.helm.helmsman() == pilot, "two players at two places");
                ShipTargetGameTests.launch(helper, target, Course.fly(new Vec3(4, 0, 0), new Quaterniond()));
                flies[0] = true;
            })
            .thenIdle(20)
            .thenExecute(() -> {
                helper.assertTrue(!isLit(ship, Skiff.HELM) && !isLit(ship, Skiff.RING), "no stone is lit yet");
                click(ship, pilot, middle(target), ship.tick());
                helper.assertTrue(ship.mark.place() == null, "with somebody at the ring the pilot marks nothing");
                click(ship, lookout, middle(target), ship.tick());
                helper.assertTrue(ship.mark.place() != null && ship.mark.place().ship() == target.id, "the other ship must be marked, not " + ship.mark.place());
                marked[0] = ship.mark.place().at();
                marked[1] = target.pose().toWorld(marked[0]);
                helper.assertTrue(target.hostBounds().inflate(0.01).contains(marked[0]), "the place lies on her");
            })
            .thenIdle(2)
            .thenExecute(() -> {
                MarkPackets.State first = ship.mark.toldTo(pilot);
                MarkPackets.State second = ship.mark.toldTo(lookout);
                helper.assertTrue(first != null && first.target() == target.id && first.place().equals(marked[0]) && !first.atRing(), "the pilot must know it, was told " + first);
                helper.assertTrue(second != null && second.target() == target.id && second.place().equals(marked[0]) && second.atRing(), "so must the lookout, was told " + second);
                helper.assertTrue(isLit(ship, Skiff.HELM) && isLit(ship, Skiff.RING), "both stones are lit");
                helper.assertTrue(!isLit(target, Skiff.HELM), "but none aboard the target");
            })
            .thenIdle(60)
            .thenExecute(() -> {
                helper.assertTrue(ship.helm.helmsman() == pilot && ship.mark.holder() == lookout, "both keep their places on a flying ship");
                helper.assertTrue(ship.mark.place().at().equals(marked[0]) && target.pose().toWorld(marked[0]).x > marked[1].x + 8, "the mark flies with the target");
                ServerShips.get().remove(target);
            })
            .thenIdle(2)
            .thenExecute(() -> {
                helper.assertTrue(ship.mark.place() == null && ship.mark.toldTo(pilot).target() == MarkPackets.NOTHING, "a target that is gone is none");
                helper.assertTrue(!isLit(ship, Skiff.HELM) && !isLit(ship, Skiff.RING), "the stones go out");
                ShipIsolationGameTests.leave(pilot);
                ShipIsolationGameTests.leave(lookout);
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** One ring, one player: not for a second one, not from outside, and only as long as they stand there. Whoever steers alone marks from the wheel. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void markRingIsForOneAboard(GameTestHelper helper) {
        ServerShip ship = Skiff.build(helper.getLevel(), lane(helper, 1));
        ServerShip target = Skiff.build(helper.getLevel(), lane(helper, 1).add(0, 5, -50));
        ServerPlayer first = aboard(helper, ship, AT_RING);
        ServerPlayer second = aboard(helper, ship, Skiff.DECK);
        ServerPlayer ashore = ShipIsolationGameTests.member(helper);
        ServerPlayer[] late = new ServerPlayer[1];
        BlockPos ring = at(ship, Skiff.RING);
        helper.startSequence()
            .thenExecute(() -> {
                ship.mark.take(ashore, ring);
                helper.assertTrue(ship.mark.holder() == null, "nobody marks from outside");
                ship.mark.take(first, ring);
                ship.mark.take(second, ring);
                helper.assertTrue(ship.mark.holder() == first, "it is taken");
                click(ship, ashore, middle(target), ship.tick());
                click(ship, second, middle(target), ship.tick());
                helper.assertTrue(ship.mark.place() == null, "only the one at the ring marks");
                first.setShiftKeyDown(true);
            })
            .thenIdle(2)
            .thenExecute(() -> {
                helper.assertTrue(ship.mark.holder() == null, "who sneaks lets go");
                first.setShiftKeyDown(false);
                ship.mark.take(first, ring);
                helper.assertTrue(ship.helm.take(first, at(ship, Skiff.HELM)) == null && ship.mark.holder() == null, "who takes the wheel leaves the ring");
                click(ship, first, middle(target), ship.tick());
                helper.assertTrue(ship.mark.place() != null && ship.mark.place().ship() == target.id, "alone, the pilot marks from the wheel");
                ship.mark.take(first, ring);
                helper.assertTrue(ship.mark.holder() == first && ship.helm.helmsman() == null, "and the other way round");
                ServerShips.get().board(first, ship, AT_RING.add(0, 0, 3).add(Vec3.atLowerCornerOf(ship.origin)));
                late[0] = aboard(helper, ship, Skiff.DECK);
            })
            .thenIdle(2)
            .thenExecute(() -> {
                helper.assertTrue(ship.mark.holder() == null, "who walks away leaves the ring");
                helper.assertTrue(ship.mark.place() != null && ship.mark.toldTo(late[0]).target() == target.id, "the mark stays, and who comes later is told");
                Vec3 corner = Vec3.atLowerCornerOf(ship.origin);
                ServerShips.get().board(first, ship, AT_RING.add(corner));
                ship.mark.take(first, ring);
                helper.assertTrue(ship.mark.holder() == first, "back at the ring");
                ServerShips.get().board(first, ship, AT_RING.add(0, 0, 3).add(corner));
                ship.mark.take(second, ring);
                helper.assertTrue(ship.mark.holder() == second, "whoever left does not keep it from others, not even for a tick");
                ship.host.setBlockAndUpdate(ring, Blocks.AIR.defaultBlockState());
            })
            .thenIdle(2)
            .thenExecute(() -> {
                helper.assertTrue(ship.mark.holder() == null, "without a ring nobody is at it");
                ship.host.setBlockAndUpdate(ring, ShipBlocks.SIGHTING_RING.get().defaultBlockState());
                ship.mark.take(second, ring);
            })
            .thenIdle(6)
            .thenExecute(() -> {
                helper.assertTrue(isLit(ship, Skiff.RING), "a new ring lights up while there is a target");
                BlockState helm = ship.host.getBlockState(at(ship, Skiff.HELM));
                ship.host.setBlockAndUpdate(at(ship, Skiff.HELM), helm.setValue(HelmBlock.FACING, Direction.EAST).setValue(MarkLamp.LIT, false));
            })
            .thenIdle(2)
            .thenExecute(() -> {
                helper.assertTrue(isLit(ship, Skiff.HELM), "so does a wheel that is put there anew");
                click(ship, second, middle(ship).add(0, 300, -10), ship.tick());
                helper.assertTrue(ship.mark.place() == null, "a click on the sky takes the mark back");
                ServerShips.get().board(late[0], target, Skiff.DECK.add(Vec3.atLowerCornerOf(target.origin)));
            })
            .thenIdle(2)
            .thenExecute(() -> {
                helper.assertTrue(ship.mark.toldTo(late[0]) == null, "who is not aboard is told nothing");
                for (ServerPlayer player : new ServerPlayer[] {first, second, ashore, late[0]}) {
                    ShipIsolationGameTests.leave(player);
                }
                ServerShips.get().remove(ship);
                ServerShips.get().remove(target);
            })
            .thenSucceed();
    }

    /** Whoever has just lost the wheel marks nothing more, and a look that names no pose the ship had counts for nothing. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void markIsNotForWhoeverLeftOrMadeUpTheirPose(GameTestHelper helper) {
        Vec3 here = lane(helper, 4);
        ServerShip ship = Skiff.build(helper.getLevel(), here);
        ServerShip target = Skiff.build(helper.getLevel(), here.add(0, 5, -50));
        ServerPlayer pilot = aboard(helper, ship, Skiff.DECK);
        BlockPos wheel = at(ship, Skiff.HELM);
        BlockState helm = ship.host.getBlockState(wheel);
        Runnable sky = () -> click(ship, pilot, middle(ship).add(0, 300, -10), ship.tick());
        helper.startSequence()
            .thenExecute(() -> {
                helper.assertTrue(ship.helm.take(pilot, wheel) == null, "the wheel is free");
                click(ship, pilot, middle(target), ship.tick());
                helper.assertTrue(ship.mark.place() != null, "the pilot marks");
            })
            .thenIdle(5)
            .thenExecute(() -> {
                click(ship, pilot, middle(ship).add(0, 300, -10), ship.tick() + 5);
                click(ship, pilot, middle(ship).add(0, 300, -10), ship.tick() - 40);
                helper.assertTrue(ship.mark.place() != null, "a look with a pose of the future or of long ago changes nothing");
                ship.host.setBlockAndUpdate(wheel, Blocks.AIR.defaultBlockState());
                sky.run();
                helper.assertTrue(ship.mark.place() != null, "without a wheel nobody steers, from that moment on");
            })
            .thenIdle(5)
            .thenExecute(() -> {
                ship.host.setBlockAndUpdate(wheel, helm);
                helper.assertTrue(ship.helm.take(pilot, wheel) == null, "the wheel is back");
                Vec3 corner = Vec3.atLowerCornerOf(ship.origin);
                ServerShips.get().board(pilot, ship, Skiff.DECK.add(0, 0, 2).add(corner));
                sky.run();
                helper.assertTrue(ship.mark.place() != null, "whoever walked away does not steer, from that moment on");
            })
            .thenIdle(5)
            .thenExecute(() -> {
                ServerShips.get().board(pilot, ship, Skiff.DECK.add(Vec3.atLowerCornerOf(ship.origin)));
                helper.assertTrue(ship.helm.take(pilot, wheel) == null, "the pilot is back");
                click(ship, pilot, middle(ship).add(0, 300, -10), ship.tick() + 5);
                sky.run();
                helper.assertTrue(ship.mark.place() == null, "a refused look does not use up the next one");
                ShipIsolationGameTests.leave(pilot);
                ServerShips.get().remove(ship);
                ServerShips.get().remove(target);
            })
            .thenSucceed();
    }

    /** Nobody marks a ship behind land that is not loaded. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void markEndsWhereTheLandDoes(GameTestHelper helper) {
        Vec3 here = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 80, -28000);
        loadLand(helper, here, 40);
        ServerShip ship = Skiff.build(helper.getLevel(), here);
        ServerShip target = Skiff.build(helper.getLevel(), here.add(0, 0, -200));
        ServerPlayer lookout = aboard(helper, ship, AT_RING);
        helper.startSequence()
            .thenExecute(() -> {
                BlockPos between = BlockPos.containing(here.add(0, 0, -130));
                helper.assertTrue(helper.getLevel().getChunkSource().getChunkNow(between.getX() >> 4, between.getZ() >> 4) == null, "for this test the land between them must be missing");
                ship.mark.take(lookout, at(ship, Skiff.RING));
                click(ship, lookout, middle(target), ship.tick());
                helper.assertTrue(ship.mark.place() == null, "she lies behind missing land, but marked is " + ship.mark.place());
                ShipIsolationGameTests.leave(lookout);
                ServerShips.get().remove(ship);
                ServerShips.get().remove(target);
            })
            .thenSucceed();
    }

    /** The mark on a ship that flies out of the sight of the crew stays where she is. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void markStaysOnAShipOutOfSight(GameTestHelper helper) {
        Vec3 here = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(500, 80, -28000);
        loadLand(helper, here.add(0, 0, -130), 220);
        ServerShip ship = Skiff.build(helper.getLevel(), here);
        ServerShip target = Skiff.build(helper.getLevel(), here.add(0, 0, -235));
        ServerPlayer lookout = aboard(helper, ship, AT_RING);
        helper.startSequence()
            .thenIdle(2)
            .thenExecute(() -> {
                ship.mark.take(lookout, at(ship, Skiff.RING));
                click(ship, lookout, middle(target), ship.tick());
                helper.assertTrue(ship.mark.place() != null && ship.mark.place().ship() == target.id, "she must be marked, not " + ship.mark.place());
                ShipTargetGameTests.launch(helper, target, Course.fly(new Vec3(0, 0, -15), new Quaterniond()));
            })
            .thenIdle(1)
            .thenExecute(() -> helper.assertTrue(ship.mark.toldTo(lookout).target() == target.id, "in sight the mark is aboard of her"))
            .thenWaitUntil(() -> helper.assertTrue(!target.watchers.contains(lookout), "she must be out of sight first"))
            .thenIdle(20)
            .thenExecute(() -> {
                MarkPackets.State told = ship.mark.toldTo(lookout);
                Vec3 there = target.pose().toWorld(ship.mark.place().at());
                helper.assertTrue(ship.mark.place().ship() == target.id, "she stays the target");
                helper.assertTrue(told.target() == MarkPackets.WORLD && told.place().distanceTo(there) < 3, "the client must know where she is, " + there + ", was told " + told);
                ShipIsolationGameTests.leave(lookout);
                ServerShips.get().remove(ship);
                ServerShips.get().remove(target);
            })
            .thenSucceed();
    }

    /** A look that only grazes the first block of a long hull, right at her edge, meets it. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void markMeetsTheVeryEdge(GameTestHelper helper) {
        Vec3 here = lane(helper, 5);
        ServerShip ship = Skiff.build(helper.getLevel(), here);
        ServerPlayer lookout = aboard(helper, ship, AT_RING);
        Vec3 eye = ship.pose().toWorld(ShipPlayer.of(lookout).feet()).add(0, lookout.getEyeHeight(), 0);
        Vec3 way = new Vec3(0.25, 0, 1).normalize();
        Vec3 edge = new Vec3(0.99, 1.5, 0);
        Vec3i size = new Vec3i(32, 4, 100);
        ServerShip trial = ServerShips.get().create(helper.getLevel().dimension(), here, size);
        Vec3 off = eye.add(way.scale(40)).subtract(trial.pose().toWorld(edge.add(Vec3.atLowerCornerOf(trial.origin))));
        ServerShips.get().remove(trial);
        ServerShip target = ServerShips.get().create(helper.getLevel().dimension(), here.add(off), size);
        target.host.setBlockAndUpdate(target.origin.offset(0, 1, 0), Blocks.STONE.defaultBlockState());
        helper.startSequence()
            .thenExecute(() -> {
                ship.mark.take(lookout, at(ship, Skiff.RING));
                click(ship, lookout, eye.add(way.scale(40)), ship.tick());
                helper.assertTrue(ship.mark.place() != null && ship.mark.place().ship() == target.id, "her first block must be marked, not " + ship.mark.place());
                ShipIsolationGameTests.leave(lookout);
                ServerShips.get().remove(ship);
                ServerShips.get().remove(target);
            })
            .thenSucceed();
    }

    /** A client shows ships as they were some ticks ago. What the player saw counts, or a click on a fast ship would miss her. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void markMeetsWhatThePlayerSaw(GameTestHelper helper) {
        Vec3 here = lane(helper, 2);
        ServerShip ship = Skiff.build(helper.getLevel(), here);
        ServerShip target = Skiff.build(helper.getLevel(), here.add(-30, 0, -70));
        ServerPlayer lookout = aboard(helper, ship, AT_RING);
        long late = 6;
        Vec3[] tail = new Vec3[1];
        helper.startSequence()
            .thenExecute(() -> {
                ship.mark.take(lookout, at(ship, Skiff.RING));
                ShipTargetGameTests.launch(helper, target, Course.fly(new Vec3(20, 0, 0), new Quaterniond()));
            })
            .thenWaitUntil(() -> helper.assertTrue(target.pose().position().x - target.previousPose().position().x > 0.95, "she must be fast first"))
            .thenIdle((int) late)
            .thenExecute(() -> {
                // Her port side, where she was: she has flown on by almost her whole beam since.
                tail[0] = target.poseAt(target.tick() - late).toWorld(Vec3.atLowerCornerOf(target.origin).add(1.5, 1.5, 8));
                click(ship, lookout, tail[0], ship.tick());
                helper.assertTrue(ship.mark.place() == null || ship.mark.place().ship() != target.id, "by the present place this very look misses her");
            })
            .thenIdle(5)
            .thenExecute(() -> {
                Vec3 shown = target.poseAt(target.tick() - late).toWorld(Vec3.atLowerCornerOf(target.origin).add(1.5, 1.5, 8));
                click(ship, lookout, shown, ship.tick() - late);
                helper.assertTrue(ship.mark.place() != null && ship.mark.place().ship() == target.id, "what the player saw must be marked, not " + ship.mark.place());
                ShipIsolationGameTests.leave(lookout);
                ServerShips.get().remove(ship);
                ServerShips.get().remove(target);
            })
            .thenSucceed();
    }

    /** Land can be marked too, stays where it is, and the nearer of land and ship counts. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void markTakesTheNearest(GameTestHelper helper) {
        Vec3 here = lane(helper, 3);
        ServerShip ship = Skiff.build(helper.getLevel(), here);
        ServerShip target = Skiff.build(helper.getLevel(), here.add(0, 0, -60));
        ServerPlayer lookout = aboard(helper, ship, AT_RING);
        BlockPos wall = BlockPos.containing(here.add(0, 0, -30));
        helper.startSequence()
            .thenExecute(() -> {
                ship.mark.take(lookout, at(ship, Skiff.RING));
                BlockPos.betweenClosed(wall.offset(-6, -4, 0), wall.offset(6, 6, 0)).forEach(pos -> helper.getLevel().setBlock(pos, Blocks.STONE.defaultBlockState(), 2));
                click(ship, lookout, middle(target), ship.tick());
                helper.assertTrue(ship.mark.place() != null && ship.mark.place().ship() == MarkPackets.WORLD, "the wall stands before her, but marked is " + ship.mark.place());
                helper.assertTrue(Math.abs(ship.mark.place().at().z - wall.getZ() - 1) < 0.01, "its near side, not " + ship.mark.place().at());
                BlockPos.betweenClosed(wall.offset(-6, -4, 0), wall.offset(6, 6, 0)).forEach(pos -> helper.getLevel().setBlock(pos, Blocks.AIR.defaultBlockState(), 2));
            })
            .thenIdle(5)
            .thenExecute(() -> {
                click(ship, lookout, middle(target), ship.tick());
                helper.assertTrue(ship.mark.place() != null && ship.mark.place().ship() == target.id, "without the wall it is the ship, not " + ship.mark.place());
                ShipIsolationGameTests.leave(lookout);
                ServerShips.get().remove(ship);
                ServerShips.get().remove(target);
            })
            .thenSucceed();
    }
}
