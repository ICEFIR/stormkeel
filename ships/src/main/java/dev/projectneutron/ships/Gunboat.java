package dev.projectneutron.ships;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** A small ready-made ship from vanilla blocks, for tests and {@link FlightCommand}. Its bow points along -Z. */
final class Gunboat {
    static final Vec3i SIZE = new Vec3i(7, 5, 13);
    /** On the planks behind the gun, in ship-local coordinates. */
    static final Vec3 DECK = new Vec3(3.5, 2, 9.5);

    private Gunboat() {}

    /** The ship stands still in the world until somebody launches it. */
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

    private static BlockState block(int x, int y, int z) {
        int half = Math.min(3, z); // The bow narrows to a point.
        int side = Math.abs(x - 3);
        if (side > half || y == 0 && (side > 2 || z == 0)) {
            return Blocks.AIR.defaultBlockState();
        }
        if (y == 0) {
            return Blocks.DARK_OAK_PLANKS.defaultBlockState();
        }
        if (y == 1) {
            return side == half || z == 12 ? Blocks.CUT_COPPER.defaultBlockState() : Blocks.SPRUCE_PLANKS.defaultBlockState();
        }
        if (y == 2 && (side == half || z == 12)) {
            return Blocks.IRON_BLOCK.defaultBlockState();
        }
        if (x == 3 && z == 5 && y < 4) {
            return Blocks.IRON_BLOCK.defaultBlockState();
        }
        if (x == 3 && z == 4 && y == 3) {
            return Blocks.CUT_COPPER_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH);
        }
        return Blocks.AIR.defaultBlockState();
    }
}
