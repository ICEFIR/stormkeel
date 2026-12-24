package dev.projectneutron.neutron.dwarven;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.Surroundings;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FaceAttachedHorizontalDirectionalBlock;
import net.minecraft.world.level.block.SupportType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A lantern of dark iron and amber glass. It stands, hangs from a chain or a ceiling, or hangs from a bracket on a wall, away from which it faces. */
public final class IronLanternBlock extends FaceAttachedHorizontalDirectionalBlock {
    private static final VoxelShape STANDS = box(5, 0, 5, 11, 9, 11), HANGS = box(5, 1, 5, 11, 10, 11), NORTH = box(5, 2, 5, 11, 15, 16);

    IronLanternBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(FACE, AttachFace.FLOOR));
    }

    @Override
    protected MapCodec<IronLanternBlock> codec() {
        return simpleCodec(IronLanternBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, FACE);
    }

    /** What holds a lantern of the game holds this one: a chain or a fence is enough. */
    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        Direction away = getConnectedDirection(state);
        BlockPos holder = pos.relative(away.getOpposite());
        return Surroundings.state(level, pos, holder).isFaceSturdy(level, holder, away, SupportType.CENTER);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return switch (state.getValue(FACE)) {
            case FLOOR -> STANDS;
            case CEILING -> HANGS;
            case WALL -> WallRowBlock.turned(NORTH, state.getValue(FACING));
        };
    }
}
