package dev.projectneutron.ships;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import com.simibubi.create.content.contraptions.piston.LinearActuatorBlockEntity;
import com.simibubi.create.content.contraptions.piston.MechanicalPistonBlock;
import com.simibubi.create.content.contraptions.piston.PistonExtensionPoleBlock;
import com.simibubi.create.content.contraptions.pulley.PulleyBlock;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlock;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import dev.projectneutron.neutron.gametest.Awake;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;

/** Create's lifts move blocks aboard, at rest and in a turn, and put them down in the ship. */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipLiftGameTests {
    private static final Vec3i SIZE = new Vec3i(16, 14, 16);
    /** What the lifts carry. Nothing else aboard is made of it. */
    private static final Block LOAD = Blocks.IRON_BLOCK;

    private ShipLiftGameTests() {}

    /** One lift with its motor, and which way that has to turn. */
    private static final class Lift {
        final ServerShip ship;
        final BlockPos motor;
        final BlockPos lift;
        int out = 1;

        Lift(ServerShip ship, BlockPos motor, BlockPos lift) {
            this.ship = ship;
            this.motor = motor;
            this.lift = lift;
        }

        LinearActuatorBlockEntity entity() {
            return (LinearActuatorBlockEntity) ship.host.getBlockEntity(lift);
        }

        void turn(int speed) {
            ((CreativeMotorBlockEntity) ship.host.getBlockEntity(motor)).generatedSpeed.setValue(speed * out);
        }

        boolean isMoving() {
            return !ship.host.getEntitiesOfClass(AbstractContraptionEntity.class, EntityTraffic.space(ship)).isEmpty();
        }

        /** Where the load stands, as blocks, in places of the ship. */
        List<BlockPos> load() {
            List<BlockPos> found = new ArrayList<>();
            for (BlockPos pos : BlockPos.betweenClosed(0, 0, 0, SIZE.getX() - 1, SIZE.getY() - 1, SIZE.getZ() - 1)) {
                if (ship.host.getBlockState(ship.origin.offset(pos)).is(LOAD)) {
                    found.add(pos.immutable());
                }
            }
            return found;
        }
    }

    private static ServerShip deck(GameTestHelper helper, int lane) {
        Vec3 at = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 100, -1600 - 100 * lane);
        Awake.land(helper, BlockPos.containing(at), 32); // what comes into the world there by mistake must be seen
        ServerShip ship = ServerShips.get().create(helper.getLevel().dimension(), at, SIZE);
        Awake.until(helper, ship.host, ship.chunks()); // A motor that does not run yet would look like one that turns the wrong way.
        for (int x = 0; x < SIZE.getX(); x++) {
            for (int z = 0; z < SIZE.getZ(); z++) {
                ship.host.setBlockAndUpdate(ship.at(x, 0, z), Blocks.STONE.defaultBlockState());
            }
        }
        return ship;
    }

    /** Runs the lift one way until it has put its load down, and checks that all of it is there. */
    private static GameTestSequence move(GameTestHelper helper, GameTestSequence steps, Lift lift, int speed, String what, List<BlockPos> target) {
        int[] ticks = new int[1];
        boolean[] moved = new boolean[1];
        helper.onEachTick(() -> {
            if (ticks[0] >= 0) {
                ticks[0]++;
                moved[0] |= lift.isMoving();
            }
        });
        return steps
            .thenExecute(() -> {
                moved[0] = false;
                ticks[0] = 0;
                lift.turn(speed);
            })
            .thenWaitUntil(() -> helper.assertTrue(moved[0] && !lift.isMoving(), what + ": still waiting, moved " + moved[0] + ", offset " + lift.entity().offset))
            .thenExecute(() -> {
                NeutronShips.LOGGER.info("LIFT {}: {} ticks at {} rpm, load at {}", what, ticks[0], speed, lift.load());
                helper.assertTrue(lift.load().equals(target), what + ": the load must stand at " + target + ", is at " + lift.load());
                Level world = helper.getLevel();
                AABB around = AABB.ofSize(lift.ship.pose().position(), 40, 40, 40);
                helper.assertTrue(world.getEntitiesOfClass(AbstractContraptionEntity.class, around).isEmpty(), what + ": nothing of it may move in the world");
                BlockPos.betweenClosedStream(around).forEach(pos -> helper.assertTrue(!world.getBlockState(pos).is(LOAD), what + ": a block was put down in the world at " + pos));
            });
    }

    /**
     * The motor's sign that lets the lift go out is Create's business. It is found by the first movement: a lift at home can only go
     * out, so the wrong way moves nothing. How soon it moves is not known, as the land aboard may still be asleep, so both ways
     * take turns until it does.
     */
    private static GameTestSequence findWay(GameTestHelper helper, Lift lift) {
        int[] tried = {-1};
        return helper.startSequence()
            .thenIdle(5)
            .thenWaitUntil(() -> {
                boolean moves = lift.entity().offset > 0;
                if (!moves && ++tried[0] % 20 == 0) {
                    lift.out = tried[0] % 40 == 0 ? 1 : -1;
                    lift.turn(4);
                }
                helper.assertTrue(moves, "the lift moves neither way");
            })
            .thenExecute(() -> lift.turn(-32)) // Home, from wherever that was.
            .thenIdle(60);
    }

    private static final Course CIRCLE = seconds -> new Course.Wish(
        new Vec3(-6 * Math.sin(0.3 * seconds), 0, -6 * Math.cos(0.3 * seconds)), new Quaterniond().rotateY(0.3 * seconds));

    private static GameTestSequence fly(GameTestHelper helper, GameTestSequence steps, Lift lift) {
        return steps
            .thenExecute(() -> {
                String refused = ServerShips.get().launch(lift.ship, CIRCLE);
                helper.assertTrue(refused == null, "launch: " + refused);
            })
            .thenIdle(60);
    }

    private static List<BlockPos> plate(int y) {
        List<BlockPos> plate = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(7, y, 7, 9, y, 9)) {
            plate.add(pos.immutable());
        }
        return plate;
    }

    /** A hammer: nine blocks fall five blocks onto one that stands on deck, and are drawn up again. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void ropePulleyAboard(GameTestHelper helper) {
        ServerShip ship = deck(helper, 0);
        Lift lift = new Lift(ship, ship.at(7, 11, 8), ship.at(8, 11, 8));
        for (int y = 1; y < 4; y++) {
            ship.host.setBlockAndUpdate(ship.at(8, y, 8), Blocks.STONE.defaultBlockState());
        }
        ship.host.setBlockAndUpdate(ship.at(8, 4, 8), Blocks.ANVIL.defaultBlockState());
        plate(10).forEach(pos -> ship.host.setBlockAndUpdate(ship.origin.offset(pos), LOAD.defaultBlockState()));
        ship.host.addFreshEntity(new SuperGlueEntity(ship.host, new AABB(Vec3.atLowerCornerOf(ship.at(7, 10, 7)), Vec3.atLowerCornerOf(ship.at(10, 11, 10)))));
        ship.host.setBlockAndUpdate(lift.lift, AllBlocks.ROPE_PULLEY.getDefaultState().setValue(PulleyBlock.HORIZONTAL_AXIS, Direction.Axis.X));
        ship.host.setBlockAndUpdate(lift.motor, AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(CreativeMotorBlock.FACING, Direction.EAST));
        GameTestSequence steps = findWay(helper, lift);
        steps = move(helper, steps, lift, 256, "at rest, falling", plate(5));
        steps = move(helper, steps, lift, -32, "at rest, drawn up", plate(10));
        steps = fly(helper, steps, lift);
        steps = move(helper, steps, lift, 256, "in a turn, falling", plate(5));
        steps = move(helper, steps, lift, -32, "in a turn, drawn up", plate(10));
        steps.thenExecute(() -> ServerShips.get().remove(ship)).thenSucceed();
    }

    /** A piston pushes one block three blocks along the deck. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void pistonAboard(GameTestHelper helper) {
        ServerShip ship = deck(helper, 1);
        Lift lift = new Lift(ship, ship.at(6, 2, 7), ship.at(6, 2, 8));
        for (int x = 3; x < 6; x++) {
            ship.host.setBlockAndUpdate(ship.at(x, 2, 8), AllBlocks.PISTON_EXTENSION_POLE.getDefaultState().setValue(PistonExtensionPoleBlock.FACING, Direction.EAST));
        }
        ship.host.setBlockAndUpdate(lift.lift, AllBlocks.STICKY_MECHANICAL_PISTON.getDefaultState()
            .setValue(MechanicalPistonBlock.FACING, Direction.EAST).setValue(MechanicalPistonBlock.AXIS_ALONG_FIRST_COORDINATE, false));
        ship.host.setBlockAndUpdate(ship.at(7, 2, 8), LOAD.defaultBlockState());
        ship.host.setBlockAndUpdate(lift.motor, AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(CreativeMotorBlock.FACING, Direction.SOUTH));
        List<BlockPos> in = List.of(new BlockPos(7, 2, 8));
        List<BlockPos> out = List.of(new BlockPos(10, 2, 8));
        GameTestSequence steps = findWay(helper, lift);
        steps = move(helper, steps, lift, 64, "piston at rest, out", out);
        steps = move(helper, steps, lift, -64, "piston at rest, in", in);
        steps = fly(helper, steps, lift);
        steps = move(helper, steps, lift, 64, "piston in a turn, out", out);
        steps = move(helper, steps, lift, -64, "piston in a turn, in", in);
        steps.thenExecute(() -> ServerShips.get().remove(ship)).thenSucceed();
    }
}
