package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A window that burns outward, towards `FACING`, and is clear from within. Each picture is drawn on one side only: from outside one sees the
 * lit panes of a hearth window and nothing behind them, from inside a faintly warm pane and what lies beyond.
 */
public final class LanternGlassBlock extends CrystalWindowBlock {
    private static final MapCodec<CrystalWindowBlock> CODEC = simpleCodec(LanternGlassBlock::new);

    LanternGlassBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<CrystalWindowBlock> codec() {
        return CODEC;
    }

    /** No rim between two pieces of a window, also where it turns a corner. */
    @Override
    protected boolean skipRendering(BlockState state, BlockState neighbor, Direction side) {
        return neighbor.is(this) && side.getAxis() != state.getValue(FACING).getAxis() || super.skipRendering(state, neighbor, side);
    }

    @Override
    protected VoxelShape getVisualShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return Shapes.empty();
    }

    @Override
    protected float getShadeBrightness(BlockState state, BlockGetter level, BlockPos pos) {
        return 1;
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return true;
    }
}
