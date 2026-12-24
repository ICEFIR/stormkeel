package dev.projectneutron.ships;

import dev.projectneutron.neutron.ship.EngineWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/** The thrusters of a ship in flight as they were at its launch, and what they did in the last tick. */
final class ShipDrive {
    final EngineWorld.Thrusters thrusters = new EngineWorld.Thrusters();
    /** Which of the ship's axes the bow lies along, as {@link EngineWorld#setThrusters} counts them. */
    final int bow;
    /** The same as a direction aboard. */
    final Direction ahead;

    /** Shares from 0 to 1 of what the thrusters can do. */
    double lift;
    double push;
    double turn;
    /** All that they can lift, next to the ship's weight. Below 1 it sinks. */
    double reserve;
    /** Metres per second squared, and seconds until then. A guess until the engine has said it. */
    double brake = 3;
    double brakesAfter = 0.3;
    double kilowatts;
    /** Thrusters that stand together count as one. A group whose last block is gone is gone too. */
    int groups;
    /** Of the control that flies the ship now. It comes and goes a little later than its block. */
    int generation;
    final EngineWorld.Order levers = new EngineWorld.Order();

    private ShipDrive(Direction ahead) {
        this.ahead = ahead;
        bow = switch (ahead) {
            case EAST -> 0;
            case WEST -> 2;
            case SOUTH -> 3;
            default -> 1;
        };
    }

    /**
     * Null without a thruster. One that does not hang on the hull is none.
     *
     * @throws IllegalArgumentException if there are more than the engine takes
     */
    @Nullable
    static ShipDrive of(HullBlocks hull) {
        Map<BlockPos, BlockState> parts = hull.parts();
        // The first wheel tells where ahead is. A ship without one is moved by nobody.
        Direction ahead = parts.values().stream().filter(state -> state.getBlock() instanceof HelmBlock).findFirst()
            .map(state -> state.getValue(HelmBlock.FACING)).orElse(Direction.NORTH);
        ShipDrive drive = new ShipDrive(ahead);
        parts.forEach((at, state) -> {
            if (state.getBlock() instanceof ShipPartBlock part && hull.has(at)) {
                if (drive.thrusters.count() == EngineWorld.MAX_THRUSTERS) {
                    throw new IllegalArgumentException("it has more than " + EngineWorld.MAX_THRUSTERS + " thrusters, lift cores and fins");
                }
                Direction way = part.way(state);
                drive.thrusters.add(at.getX(), at.getY(), at.getZ(), part.make, way.getStepX(), way.getStepY(), way.getStepZ(), 1);
            }
        });
        return drive.thrusters.count() == 0 ? null : drive;
    }

    void read(EngineWorld.Flown flown, int i) {
        lift = flown.lift(i);
        push = flown.push(i);
        turn = flown.turn(i);
        reserve = flown.reserve(i);
        brake = flown.brake(i);
        brakesAfter = flown.brakesAfter(i);
        kilowatts = flown.kilowatts(i);
        generation = flown.generation(i);
        groups = flown.groups(i);
        flown.levers(i, levers);
    }
}
