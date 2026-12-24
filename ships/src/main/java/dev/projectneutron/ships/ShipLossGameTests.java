package dev.projectneutron.ships;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;

import java.util.List;

import static dev.projectneutron.ships.ShipTargetGameTests.loadLand;

/** What a pilot feels when parts of the ship are shot away in flight. */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipLossGameTests {
    private static final BlockPos THRUSTER = new BlockPos(1, 1, 15);
    private static final BlockPos LIFT_CORE = new BlockPos(1, 0, 6);

    private ShipLossGameTests() {}

    /** A skiff with a player at the wheel, who sends the same keys in every tick. */
    private static final class Flight {
        final ServerShip ship;
        final ServerPlayer player;
        int keys;
        private boolean steers;

        Flight(GameTestHelper helper, int lane) {
            Vec3 at = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 80, -15000 - 200 * lane);
            loadLand(helper, at, 96);
            ship = Skiff.build(helper.getLevel(), at);
            player = ShipIsolationGameTests.member(helper);
            ServerShips.get().board(player, ship, Skiff.DECK.add(Vec3.atLowerCornerOf(ship.origin)));
            helper.onEachTick(() -> {
                if (steers) {
                    ship.helm.keys(player, keys);
                }
            });
        }

        void take(GameTestHelper helper) {
            helper.assertTrue(ship.helm.take(player, ship.origin.offset(Skiff.HELM)) == null, "the wheel is free");
            steers = true;
        }

        void byHandOnly() {
            ship.host.setBlockAndUpdate(ship.origin.offset(Skiff.CONTROL), Blocks.AIR.defaultBlockState());
        }

        /** As a shell does it. */
        void loses(BlockPos part) {
            ServerShips.get().forWeapons().of(ship.host, ship.origin).shootAway(List.of(ship.origin.offset(part)));
        }

        boolean has(BlockPos part) {
            return !ship.host.getBlockState(ship.origin.offset(part)).isAir();
        }

        ShipDrive drive() {
            return ServerShips.get().fleet(ship.world).driveOf(ship);
        }

        Vec3 bow() {
            Vector3d ahead = ship.pose().rotation().transform(new Vector3d(0, 0, -1));
            return new Vec3(ahead.x, ahead.y, ahead.z);
        }

        Vec3 at() {
            return ship.pose().position();
        }

        /** In blocks per second. */
        Vec3 velocity() {
            return ship.pose().position().subtract(ship.previousPose().position()).scale(20);
        }

        void end() {
            steers = false;
            ShipIsolationGameTests.leave(player);
            ServerShips.get().remove(ship);
        }
    }

    /** One of two main thrusters goes while both push. The other goes on, and the control holds the course against its uneven push. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void lossOfAThrusterKeepsTheCourse(GameTestHelper helper) {
        Flight flight = new Flight(helper, 3);
        int[] groups = new int[1];
        Vec3[] at = new Vec3[1];
        double[] turned = new double[1];
        boolean[] shot = new boolean[1];
        helper.onEachTick(() -> {
            if (shot[0]) {
                turned[0] = Math.max(turned[0], Math.abs(flight.bow().x));
            }
        });
        helper.startSequence()
            .thenExecute(() -> {
                flight.take(helper);
                flight.keys = HelmPackets.AHEAD;
            })
            // Her control has woken up, and she is still getting faster.
            .thenWaitUntil(() -> helper.assertTrue(flight.drive().generation == 2 && flight.velocity().z < -5, "her control must get her under way, is " + flight.drive().generation + ", has " + flight.velocity()))
            .thenExecute(() -> {
                groups[0] = flight.drive().groups;
                at[0] = flight.at();
                flight.loses(THRUSTER);
                shot[0] = true;
            })
            .thenIdle(3)
            .thenExecute(() -> {
                helper.assertTrue(!flight.has(THRUSTER), "the block is gone");
                helper.assertTrue(flight.drive().groups == groups[0] - 1, "so is its push: " + flight.drive().groups + " groups of " + groups[0]);
            })
            .thenIdle(120)
            .thenExecute(() -> {
                shot[0] = false;
                Vec3 way = flight.at().subtract(at[0]);
                NeutronShips.LOGGER.info("SKIFF lost a thruster: went {}, has {} m/s, turned by {} degrees at most", way, flight.velocity(), Math.toDegrees(Math.asin(turned[0])));
                helper.assertTrue(turned[0] < 0.05, "the bow must stay on course, but its sine was off by " + turned[0]);
                helper.assertTrue(flight.velocity().z < -12, "one thruster is enough to get faster, has " + flight.velocity());
                helper.assertTrue(Math.abs(way.x) < 3 && Math.abs(way.y) < 2, "and straight on, but she went " + way);
                flight.end();
            })
            .thenSucceed();
    }

    /** Two skiffs lose the same lift core. By hand she lists and sinks until somebody moves the lever; with a control she stays where she is. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void lossOfALiftCoreIsFeltByHand(GameTestHelper helper) {
        Flight byHand = new Flight(helper, 4);
        Flight controlled = new Flight(helper, 5);
        byHand.byHandOnly();
        double[] height = new double[2];
        int[] groups = new int[2];
        helper.startSequence()
            .thenExecute(() -> {
                byHand.take(helper);
                controlled.take(helper);
            })
            .thenIdle(80)
            .thenExecute(() -> {
                helper.assertTrue(byHand.drive().generation == 0 && controlled.drive().generation == 2, "one by hand, one by its control");
                helper.assertTrue(Math.abs(byHand.velocity().y) < 0.3 && Math.abs(controlled.velocity().y) < 0.1, "both hang still");
                height[0] = byHand.at().y;
                height[1] = controlled.at().y;
                groups[0] = byHand.drive().groups;
                groups[1] = controlled.drive().groups;
                byHand.loses(LIFT_CORE);
                controlled.loses(LIFT_CORE);
            })
            .thenIdle(80)
            .thenExecute(() -> {
                double sank = height[0] - byHand.at().y;
                double held = height[1] - controlled.at().y;
                NeutronShips.LOGGER.info("SKIFF lost a lift core: by hand she sank {} blocks in 4 s, with a control {}", sank, held);
                helper.assertTrue(byHand.drive().groups == groups[0] - 1 && controlled.drive().groups == groups[1] - 1, "each has lost one group");
                helper.assertTrue(sank > 3 && sank < 60, "by hand she must sink, but not drop: " + sank);
                helper.assertTrue(byHand.velocity().y > -12, "a crippled ship does not fall like a stone, has " + byHand.velocity());
                helper.assertTrue(Math.abs(held) < 1, "the control must hold her height, but she sank " + held);
                helper.assertTrue(Math.abs(controlled.bow().y) < 0.05, "and level, points to " + controlled.bow());
                byHand.end();
                controlled.end();
            })
            .thenSucceed();
    }
}
