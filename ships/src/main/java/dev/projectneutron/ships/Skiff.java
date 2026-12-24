package dev.projectneutron.ships;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** The smallest ship with all that it takes to fly, for {@link FlightCommand} and tests. Its bow points along -Z. */
final class Skiff {
    static final Vec3i SIZE = new Vec3i(7, 4, 16);
    static final BlockPos HELM = new BlockPos(3, 2, 8);
    /** Beside the wheel, to starboard. */
    static final BlockPos RING = new BlockPos(5, 2, 8);
    static final BlockPos CONTROL = new BlockPos(3, 2, 13);
    /** Behind the wheel. */
    static final Vec3 DECK = new Vec3(3.5, 2, 9.5);

    private Skiff() {}

    /** It stands still in the world until somebody launches it. */
    static ServerShip build(ServerLevel world, Vec3 at) {
        ServerShip ship = ServerShips.get().create(world.dimension(), at, SIZE);
        for (BlockPos pos : BlockPos.betweenClosed(0, 0, 0, SIZE.getX() - 1, SIZE.getY() - 1, SIZE.getZ() - 1)) {
            BlockState state = block(pos.getX(), pos.getY(), pos.getZ());
            if (!state.isAir()) {
                ship.host.setBlockAndUpdate(ship.origin.offset(pos), state);
            }
        }
        return ship;
    }

    private static BlockState part(ShipPartBlock.Facing block, Direction pushes) {
        return block.defaultBlockState().setValue(ShipPartBlock.Facing.FACING, pushes);
    }

    private static BlockState block(int x, int y, int z) {
        int side = Math.abs(x - 3);
        BlockPos at = new BlockPos(x, y, z);
        if (side > Math.min(3, z + 1)) { // The bow narrows.
            return Blocks.AIR.defaultBlockState();
        }
        if (y == 0 && side <= 2 && z > 0) {
            if (side == 2 && (z == 3 || z == 6 || z == 10 || z == 13)) {
                return ShipBlocks.LIFT_CORE.get().defaultBlockState();
            }
            if (x == 3 && (z == 9 || z == 15)) {
                return part(z == 9 ? ShipBlocks.FIN.get() : ShipBlocks.RUDDER.get(), Direction.NORTH);
            }
            return Blocks.CUT_COPPER.defaultBlockState(); // The strengths of the thrusters are for a ship of about 450 t.
        }
        if (y == 1) {
            if (side == 2 && z == 15) {
                return part(ShipBlocks.THRUSTER.get(), Direction.NORTH);
            }
            if (side == 3 && (z == 4 || z == 13)) {
                return part(ShipBlocks.STEERING_JET.get(), x < 3 ? Direction.EAST : Direction.WEST);
            }
            return Blocks.SPRUCE_PLANKS.defaultBlockState();
        }
        if (at.equals(HELM)) {
            return ShipBlocks.HELM.get().defaultBlockState().setValue(HelmBlock.FACING, Direction.NORTH);
        }
        if (at.equals(RING)) {
            return ShipBlocks.SIGHTING_RING.get().defaultBlockState();
        }
        if (at.equals(CONTROL)) {
            return ShipBlocks.CONTROL.get().defaultBlockState().setValue(ControlBlock.GENERATION, 2);
        }
        return y == 2 && side == Math.min(3, z + 1) ? Blocks.SPRUCE_SLAB.defaultBlockState() : Blocks.AIR.defaultBlockState();
    }
}
