package dev.projectneutron.neutron.flora;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SupportType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Hangs from a ceiling, as long as one likes: each piece below another makes that one a strand, and only the lowest carries the lantern. */
public class HangingLanternBlock extends Block implements GrowsMore {
    private static final MapCodec<HangingLanternBlock> CODEC = simpleCodec(HangingLanternBlock::new);
    public static final BooleanProperty TIP = BooleanProperty.create("tip");
    private static final VoxelShape STRAND = box(4, 0, 4, 12, 16, 12), LANTERN = box(3, 0, 3, 13, 16, 13);

    HangingLanternBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(TIP, true));
    }

    @Override
    protected MapCodec<? extends HangingLanternBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(TIP);
    }

    /** Every colour goes with every other of the same sort. */
    private boolean isStrand(BlockState state) {
        return state.getBlock().getClass() == getClass();
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        return defaultBlockState().setValue(TIP, !isStrand(SubLevelAdapter.getNeighborState(context.getLevel(), pos, pos.below())));
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        BlockPos ceiling = pos.above();
        BlockState above = SubLevelAdapter.getNeighborState(level, pos, ceiling);
        return isStrand(above) || above.isFaceSturdy(level, ceiling, Direction.DOWN, SupportType.CENTER);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (direction == Direction.UP && !state.canSurvive(level, pos)) {
            return Blocks.AIR.defaultBlockState();
        }
        return direction == Direction.DOWN ? state.setValue(TIP, !isStrand(neighbor)) : state;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(TIP) ? LANTERN : STRAND;
    }
}
