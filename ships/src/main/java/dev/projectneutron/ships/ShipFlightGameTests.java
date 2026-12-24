package dev.projectneutron.ships;

import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.ServerLives;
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
        ServerShip wrong = gunboat(helper, 24);
        Vec3 there = wrong.pose().position();
        ServerShip whole = gunboat(helper, 6);
        Course up = Course.fly(new Vec3(0, 2, 0), new Quaterniond());
        helper.startSequence()
            .thenExecute(() -> {
                helper.assertTrue(ServerShips.get().launch(empty, up) != null, "a ship without blocks cannot fly");
                helper.assertTrue(ServerShips.get().launch(wrong, Course.fly(new Vec3(1.0E9, 0, 0), new Quaterniond())) != null, "nor can any at that speed");
                helper.assertTrue(ServerShips.get().launch(whole, up) == null, "a whole one can");
            })
            .thenIdle(60)
            .thenExecute(() -> {
                helper.assertTrue(empty.pose().position().equals(at) && wrong.pose().position().equals(there), "the refused ones must stand still");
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
                ServerPlayer player = ShipIsolationGameTests.member(helper);
                player.teleportTo(nether, 3000, 100, 3040, 0, 0);
                refusedStartLeavesNothing(helper, player, east);
                ShipIsolationGameTests.leave(player);
            })
            .thenSucceed();
    }

    private static void refusedStartLeavesNothing(GameTestHelper helper, ServerPlayer player, Course course) {
        ServerShips ships = ServerShips.get();
        Vec3 stood = player.position();
        List<ServerShip> before = List.copyOf(ships.all());
        int saved = ships.saveAndRead().size();
        int tickets = tickets();
        for (int i = 0; i < 3; i++) {
            helper.assertTrue(FlightCommand.start(player, course) != null, "it must be refused");
        }
        helper.assertTrue(player.position().equals(stood) && ShipPlayer.of(player).ridden() == null, "nobody may be moved");
        helper.assertTrue(List.copyOf(ships.all()).equals(before) && ships.saveAndRead().size() == saved, "no ship may stay behind");
        helper.assertTrue(tickets() == tickets, "no land may stay loaded for it, had " + tickets + " tickets, now " + tickets());
    }

    /** How often somebody holds a chunk of the ships' level. Not counted is what Minecraft itself adds for the tick in which it reads one. */
    private static int tickets() {
        return ServerShips.get().host().getChunkSource().chunkMap.getDistanceManager().tickets.values().stream()
            .mapToInt(held -> (int) held.stream().filter(ticket -> ticket.getType() != net.minecraft.server.level.TicketType.UNKNOWN).count()).sum();
    }

    /** The command's ships are few, whatever is asked and whenever the server stopped; one that is refused was never there. */
    @GameTest(template = "empty", batch = "command", timeoutTicks = 400)
    public static void flightCommandHasALimit(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        ServerPlayer player = ShipIsolationGameTests.member(helper);
        Vec3 at = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO));
        player.teleportTo(at.x, at.y + 200, at.z + 2500);
        Course east = Course.fly(new Vec3(4, 0, 0), new Quaterniond());
        refusedStartLeavesNothing(helper, player, Course.fly(new Vec3(1.0E9, 0, 0), new Quaterniond())); // Only the launch itself finds out.
        helper.startSequence()
            .thenExecute(() -> {
                for (int i = 0; i < FlightCommand.LIMIT; i++) {
                    String refused = FlightCommand.start(player, east);
                    helper.assertTrue(refused == null, "ship " + i + ": " + refused);
                    ShipPlayer.of(player).endRide();
                    player.teleportTo(at.x, at.y + 200, at.z + 2500 + 40 * i);
                }
                refusedStartLeavesNothing(helper, player, east);
                List<ServerShips.Saved> saved = ships.saveAndRead();
                for (ServerShip ship : FlightCommand.trials()) {
                    ships.drop(ship); // The server stops,
                    ships.restore(saved.stream().filter(each -> each.id() == ship.id).findAny().orElseThrow()); // and starts.
                }
                refusedStartLeavesNothing(helper, player, east);
                player.server.getCommands().performPrefixedCommand(player.createCommandSourceStack().withPermission(2), "flight clear");
            })
            .thenWaitUntil(() -> helper.assertTrue(FlightCommand.trials().isEmpty(), "still going"))
            .thenExecute(() -> {
                helper.assertTrue(FlightCommand.start(player, east) == null, "there must be room again");
                FlightCommand.trials().forEach(ships::remove);
                ShipIsolationGameTests.leave(player);
            })
            .thenSucceed();
    }

    /** What is not loaded does not fly on, and the others do. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void flightEndsWhenThePlotIsUnloaded(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        ServerShip ship = gunboat(helper, 18);
        ServerShip other = gunboat(helper, 20);
        Course ahead = Course.fly(new Vec3(0, 0, -SPEED), new Quaterniond());
        Vec3[] at = new Vec3[2];
        Lifetime life = ServerLives.ofShip(helper.getLevel(), ship.id);
        Lifetime othersLife = ServerLives.ofShip(helper.getLevel(), other.id);
        helper.startSequence()
            .thenExecute(() -> helper.assertTrue(ships.launch(ship, ahead) == null && ships.launch(other, ahead) == null, "launch"))
            .thenIdle(60)
            .thenExecute(() -> {
                helper.assertTrue(!life.isClosed(), "she flies, so her life goes on");
                ships.unload(ship);
                helper.assertTrue(life.isClosed() && !othersLife.isClosed(), "her life ends when she is unloaded, and only hers");
                at[0] = ship.pose().position();
                at[1] = other.pose().position();
            })
            .thenWaitUntil(() -> helper.assertTrue(
                ship.host.getChunkSource().getChunkNow(ship.chunks().getFirst().x, ship.chunks().getFirst().z) == null, "chunk still loaded"))
            .thenIdle(20)
            .thenExecute(() -> {
                helper.assertTrue(!ships.fleet(ship.world).carries(ship), "the engine must have let go of it");
                helper.assertTrue(ship.pose().position().equals(at[0]), "it must stand where it was unloaded, at " + at[0] + ", is at " + ship.pose().position());
                helper.assertTrue(other.pose().position().distanceTo(at[1]) > 4, "the other ship must fly on");
                ships.load(ship);
                helper.assertTrue(ship.pose().position().equals(at[0]) && ships.launch(ship, ahead) == null, "loaded again, it can fly again");
                ships.remove(ship);
                ships.remove(other);
                helper.assertTrue(othersLife.isClosed(), "whoever is taken away has no life any more");
            })
            .thenSucceed();
    }

    /** Somebody holds on to a ship from before a restart. The one that flies now has its number, but not its orders. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void flightObeysOnlyTheShipItself(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        ServerShip old = gunboat(helper, 22);
        Course ahead = Course.fly(new Vec3(0, 0, -SPEED), new Quaterniond());
        ServerShips.Saved saved = ships.saveAndRead().stream().filter(each -> each.id() == old.id).findAny().orElseThrow();
        helper.assertTrue(ships.launch(old, ahead) == null, "launch");
        ships.drop(old);
        ServerShip now = ships.restore(saved);
        int tickets = tickets();
        helper.assertTrue(ships.launch(now, ahead) == null, "launch after the restart");
        helper.assertTrue(!ships.steer(old, Course.hover(new Quaterniond())) && !ships.fleet(now.world).carries(old), "the old one is nobody");
        Lifetime life = ServerLives.ofShip(helper.getLevel(), now.id);
        ships.load(old);
        ships.unload(old);
        ships.drop(old);
        helper.assertTrue(!life.isClosed(), "the old one must not end the life of the new one");
        helper.assertTrue(tickets() == tickets, "the old one must not touch the plot, had " + tickets + " tickets, now " + tickets());
        helper.assertTrue(ships.byId(now.id) == now && ships.steer(now, ahead), "the new one flies on and obeys");
        Vec3 at = now.pose().position();
        helper.startSequence()
            .thenIdle(100) // Longer than a plot stays without tickets.
            .thenExecute(() -> {
                helper.assertTrue(now.chunks().stream().allMatch(chunk -> now.host.isPositionEntityTicking(chunk.getWorldPosition())), "its plot must be active");
                helper.assertTrue(now.pose().position().distanceTo(at) > 4, "and it must have flown on");
                ships.remove(now);
            })
            .thenSucceed();
    }
}
