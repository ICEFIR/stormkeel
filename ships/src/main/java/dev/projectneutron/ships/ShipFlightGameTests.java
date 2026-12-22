package dev.projectneutron.ships;

import dev.projectneutron.neutron.ship.EngineFault;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;

/** Ships that the physics engine moves. */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipFlightGameTests {
    private static final double SPEED = 8;

    private ShipFlightGameTests() {}

    private static ServerShip gunboat(GameTestHelper helper, int number) {
        return Gunboat.build(helper.getLevel(), Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 80 + 20 * number, 2000));
    }

    private static double degreesBetween(Quaterniond one, Quaterniond other) {
        return Math.toDegrees(one.conjugate(new Quaterniond()).mul(other).angle());
    }

    /** Straight ahead with a player on deck: where the ship is follows from its speed, and the player stays where they stood. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void flightCarriesItsCrew(GameTestHelper helper) {
        ServerShip ship = gunboat(helper, 0);
        ServerPlayer player = ShipIsolationGameTests.member(helper);
        player.setGameMode(GameType.SURVIVAL);
        Vec3 spot = Gunboat.DECK.add(Vec3.atLowerCornerOf(ship.origin));
        Course straight = Course.fly(new Vec3(0, 0, -SPEED), new Quaterniond());
        ShipPose[] before = new ShipPose[1];
        helper.startSequence()
            .thenExecute(() -> {
                before[0] = ship.pose();
                helper.assertTrue(ServerShips.get().launch(ship, straight) == null, "the engine must take the gunboat");
                helper.assertTrue(ServerShips.get().launch(ship, straight) != null, "but only once");
                ServerShips.get().board(player, ship, spot);
            })
            .thenIdle(1)
            .thenExecute(() -> helper.assertTrue(ship.pose().position().distanceTo(before[0].position()) < 0.05, "it must start where it stood"))
            .thenIdle(200) // Time to come up to speed.
            .thenExecute(() -> before[0] = ship.pose())
            .thenIdle(100)
            .thenExecute(() -> {
                Vec3 flown = ship.pose().position().subtract(before[0].position());
                helper.assertTrue(flown.distanceTo(new Vec3(0, 0, -5 * SPEED)) < 0.5, "five seconds at 8 m/s, flown " + flown);
                helper.assertTrue(degreesBetween(ship.pose().rotation(), new Quaterniond()) < 1, "it must stay level");
                ShipPlayer rider = ShipPlayer.of(player);
                helper.assertTrue(rider.ridden() == ship && rider.feet().distanceTo(spot) < 0.01, "the player must stand where they stood");
                helper.assertTrue(player.position().distanceTo(ship.pose().toWorld(spot)) < 0.01, "and be drawn there");
                ShipIsolationGameTests.leave(player);
            })
            .thenSucceed();
    }

    /** After a restart a ship must stand where it had flown to, not where it was built. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void flightIsSavedWhereTheShipIs(GameTestHelper helper) {
        ServerShip ship = gunboat(helper, 10);
        Vec3 built = ship.pose().position();
        helper.startSequence()
            .thenExecute(() -> {
                ship.host.getDataStorage().save(); // As the last autosave before the flight.
                helper.assertTrue(ServerShips.get().launch(ship, Course.fly(new Vec3(0, 0, -SPEED), new Quaterniond().rotateY(0.5))) == null, "launch");
            })
            .thenIdle(80)
            .thenExecute(() -> {
                ShipPose saved = ServerShips.get().saveAndRead().stream().filter(each -> each.id() == ship.id).findFirst().orElseThrow().pose();
                helper.assertTrue(ship.pose().position().distanceTo(built) > 3, "it must have flown");
                helper.assertTrue(saved.position().equals(ship.pose().position()), "saved at " + saved.position() + ", but it is at " + ship.pose().position());
                helper.assertTrue(degreesBetween(saved.rotation(), ship.pose().rotation()) < 1.0E-3, "saved with another attitude");
            })
            .thenSucceed();
    }

    /** Not a number, endless or beyond the engine's limits: refused where it comes in, and a ship whose course goes bad on the way stops. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void flightRefusesAnImpossibleCourse(GameTestHelper helper) {
        ServerShip ship = gunboat(helper, 12);
        ServerShips ships = ServerShips.get();
        List<Course> impossible = List.of(
            Course.fly(new Vec3(Double.NaN, 0, 0), new Quaterniond()), Course.fly(new Vec3(0, Double.POSITIVE_INFINITY, 0), new Quaterniond()),
            Course.fly(new Vec3(0, 0, 1.0E6), new Quaterniond()), Course.fly(Vec3.ZERO, new Quaterniond(0, 0, 0, 0)), Course.fly(Vec3.ZERO, new Quaterniond(0, Double.NaN, 0, 1))
        );
        Vec3[] at = new Vec3[1];
        helper.startSequence()
            .thenExecute(() -> {
                impossible.forEach(course -> helper.assertTrue(ships.launch(ship, course) != null, "launched on " + course.at(0)));
                Course goesBad = seconds -> new Course.Wish(new Vec3(0, seconds < 1 ? 2 : Double.NaN, 0), new Quaterniond());
                helper.assertTrue(ships.launch(ship, goesBad) == null, "it begins well");
                impossible.forEach(course -> helper.assertTrue(!ships.steer(ship, course), "steered to " + course.at(0)));
            })
            .thenIdle(100)
            .thenExecute(() -> at[0] = ship.pose().position())
            .thenIdle(20)
            .thenExecute(() -> {
                helper.assertTrue(ship.pose().position().distanceTo(at[0]) < 0.05, "it must hover once its course is no good, but moved " + ship.pose().position().subtract(at[0]));
                helper.assertTrue(ships.steer(ship, Course.fly(new Vec3(0, 2, 0), new Quaterniond())), "and still obey");
            })
            .thenIdle(60)
            .thenExecute(() -> helper.assertTrue(ship.pose().position().y > at[0].y + 1, "it must climb again"))
            .thenSucceed();
    }

    /** A flying ship goes: the engine lets go of it, its rider is set down, and the others fly on. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void flightEndsWhenTheShipIsRemoved(GameTestHelper helper) {
        ServerShip ship = gunboat(helper, 14);
        ServerShip other = gunboat(helper, 16);
        ServerPlayer player = ShipIsolationGameTests.member(helper);
        player.setGameMode(GameType.SURVIVAL);
        Course ahead = Course.fly(new Vec3(0, 0, -SPEED), new Quaterniond());
        Vec3[] at = new Vec3[1];
        helper.startSequence()
            .thenExecute(() -> {
                ServerShips.get().board(player, ship, Gunboat.DECK.add(Vec3.atLowerCornerOf(ship.origin)));
                helper.assertTrue(ServerShips.get().launch(ship, ahead) == null && ServerShips.get().launch(other, ahead) == null, "launch");
            })
            .thenIdle(60)
            .thenExecute(() -> {
                ServerShips.get().remove(ship);
                helper.assertTrue(!ServerShips.get().fleet(ship.world).carries(ship), "the engine must have let go of it");
                helper.assertTrue(ShipPlayer.of(player).ridden() == null && player.onGround() | player.level().getBlockState(player.blockPosition().below()).isSolid(), "its rider must stand on the ground");
                helper.assertTrue(ServerShips.get().launch(ship, ahead) != null, "what is on its way out must not fly again");
                at[0] = other.pose().position();
                ShipIsolationGameTests.leave(player);
            })
            .thenIdle(20)
            .thenExecute(() -> helper.assertTrue(other.pose().position().distanceTo(at[0]) > 4, "the other ship must fly on"))
            .thenWaitUntil(() -> helper.assertTrue(ServerShips.get().byId(ship.id) == null, "still being emptied"))
            .thenSucceed();
    }

    /** One step moves all: three gunboats on different courses, and each follows its own. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void flightOfThreeShipsInOneStep(GameTestHelper helper) {
        List<ServerShip> ships = new ArrayList<>();
        List<Vec3> before = new ArrayList<>();
        List<Vec3> wishes = List.of(new Vec3(4, 0, 0), new Vec3(0, 2, 0), new Vec3(0, 0, 6));
        helper.startSequence()
            .thenExecute(() -> {
                for (int i = 0; i < 3; i++) {
                    Vec3 wish = wishes.get(i);
                    ServerShip ship = gunboat(helper, 1 + i);
                    ships.add(ship);
                    helper.assertTrue(ServerShips.get().launch(ship, Course.fly(wish, new Quaterniond())) == null, "launch");
                }
            })
            .thenIdle(200)
            .thenExecute(() -> ships.forEach(ship -> before.add(ship.pose().position())))
            .thenIdle(60)
            .thenExecute(() -> {
                for (int i = 0; i < 3; i++) {
                    Vec3 flown = ships.get(i).pose().position().subtract(before.get(i));
                    helper.assertTrue(flown.distanceTo(wishes.get(i).scale(3)) < 0.5, "ship " + i + " wants " + wishes.get(i) + " m/s, flew " + flown + " in 3 s");
                }
            })
            .thenSucceed();
    }

    /** What the engine cannot take stays where it is, and the next ship flies as if nothing had been. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void flightRefusedIsHarmless(GameTestHelper helper) {
        Vec3 at = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 180, 2000);
        ServerShip empty = ServerShips.get().create(helper.getLevel().dimension(), at, new Vec3i(8, 8, 8));
        ServerShip split = ServerShips.get().create(helper.getLevel().dimension(), at.add(20, 0, 0), new Vec3i(8, 8, 8));
        split.host.setBlockAndUpdate(split.at(1, 1, 1), Blocks.STONE.defaultBlockState());
        split.host.setBlockAndUpdate(split.at(5, 5, 5), Blocks.STONE.defaultBlockState());
        ServerShip whole = gunboat(helper, 6);
        Course up = Course.fly(new Vec3(0, 2, 0), new Quaterniond());
        helper.startSequence()
            .thenExecute(() -> {
                helper.assertTrue(ServerShips.get().launch(empty, up) != null, "a ship without blocks cannot fly");
                helper.assertTrue(ServerShips.get().launch(split, up) != null, "a ship in two pieces cannot fly");
                helper.assertTrue(ServerShips.get().launch(whole, up) == null, "a whole one can");
            })
            .thenIdle(60)
            .thenExecute(() -> {
                helper.assertTrue(empty.pose().position().equals(at) && split.pose().position().equals(at.add(20, 0, 0)), "the refused ones must stand still");
                helper.assertTrue(whole.pose().position().y > at.y + 1, "the whole one must climb");
            })
            .thenSucceed();
    }

    /** The engine of another dimension fails on purpose: its ship stops where it is, its crew can walk off, everybody else flies on. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void flightEndsGentlyWhenTheEngineFails(GameTestHelper helper) {
        var nether = helper.getLevel().getServer().getLevel(net.minecraft.world.level.Level.NETHER);
        ServerShip ship = Gunboat.build(nether, new Vec3(3000, 100, 3000));
        ServerShip other = gunboat(helper, 8);
        Course east = Course.fly(new Vec3(4, 0, 0), new Quaterniond());
        Vec3[] last = new Vec3[2];
        helper.startSequence()
            .thenExecute(() -> {
                helper.assertTrue(ServerShips.get().launch(ship, east) == null && ServerShips.get().launch(other, east) == null, "launch");
            })
            .thenIdle(40)
            .thenExecute(() -> {
                last[0] = ship.pose().position();
                last[1] = other.pose().position();
                try {
                    ServerShips.get().fleet(nether.dimension()).failNextTick();
                } catch (EngineFault fault) {
                    throw new IllegalStateException(fault);
                }
            })
            .thenIdle(20)
            .thenExecute(() -> {
                helper.assertTrue(ServerShips.get().fleet(nether.dimension()).hasFailed(), "the engine must have failed");
                helper.assertTrue(ship.pose().position().equals(last[0]) && ship.velocityAt(ship.pose().pivot()).equals(Vec3.ZERO), "its ship must stand still where it last was");
                helper.assertTrue(other.pose().position().x > last[1].x + 1, "ships of another dimension must fly on");
                helper.assertTrue(ServerShips.get().launch(ship, east) != null, "nothing can be launched there any more");
            })
            .thenSucceed();
    }
}
