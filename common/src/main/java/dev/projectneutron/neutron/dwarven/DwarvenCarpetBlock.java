package dev.projectneutron.neutron.dwarven;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.Surroundings;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Crimson wool with a plain border that runs round the whole of it. It lies on whatever is below, as a carpet of the game does. */
public final class DwarvenCarpetBlock extends SpreadBlock {
    private static final VoxelShape SHAPE = box(0, 0, 0, 16, 1, 16);

    DwarvenCarpetBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<DwarvenCarpetBlock> codec() {
        return simpleCodec(DwarvenCarpetBlock::new);
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return !Surroundings.state(level, pos, pos.below()).isAir();
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction way, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return way == Direction.DOWN && neighbor.isAir() ? Blocks.AIR.defaultBlockState() : super.updateShape(state, way, neighbor, level, pos, neighborPos);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }
}
