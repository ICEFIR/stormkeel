package dev.projectneutron.neutron.flora;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A crystal that soaks up daylight: bud, growing, ripe. It grows only under the open sky by day, and ripens only with a free space above, for then it is two blocks high.
 * The upper block is the ripe crystal itself: harvested or broken it gives one bud, and the plant below starts anew.
 */
public class LightCrystalBlock extends BushBlock {
    public static final int RIPE = 2;
    public static final IntegerProperty AGE = BlockStateProperties.AGE_2;
    public static final EnumProperty<DoubleBlockHalf> HALF = BlockStateProperties.DOUBLE_BLOCK_HALF;
    private static final VoxelShape BUD = box(2, 0, 2, 14, 10, 14), WHOLE = box(2, 0, 2, 14, 16, 14), TOP = box(4, 0, 4, 12, 14, 12);
    private final FaeFlora.Row row;

    LightCrystalBlock(FaeFlora.Row row, Properties properties) {
        super(properties);
        this.row = row;
        registerDefaultState(defaultBlockState().setValue(AGE, 0).setValue(HALF, DoubleBlockHalf.LOWER));
    }

    @Override
    protected MapCodec<? extends LightCrystalBlock> codec() {
        return simpleCodec(p -> new LightCrystalBlock(row, p));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(AGE, HALF);
    }

    private static boolean isTop(BlockState state) {
        return state.getValue(HALF) == DoubleBlockHalf.UPPER;
    }

    private boolean isRipe(BlockState state, DoubleBlockHalf half) {
        return state.is(this) && state.getValue(AGE) == RIPE && state.getValue(HALF) == half;
    }

    @Override
    protected boolean mayPlaceOn(BlockState ground, BlockGetter level, BlockPos pos) {
        return super.mayPlaceOn(ground, level, pos) || ground.is(row.ground());
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return isTop(state) ? isRipe(SubLevelAdapter.getNeighborState(level, pos, pos.below()), DoubleBlockHalf.LOWER) : super.canSurvive(state, level, pos);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (!state.canSurvive(level, pos)) {
            return Blocks.AIR.defaultBlockState();
        }
        return direction == Direction.UP && isRipe(state, DoubleBlockHalf.LOWER) && !isRipe(neighbor, DoubleBlockHalf.UPPER) ? state.setValue(AGE, 0) : state;
    }

    @Override
    protected boolean isRandomlyTicking(BlockState state) {
        return state.getValue(AGE) < RIPE;
    }

    @Override
    protected void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (level.isDay() && level.canSeeSky(pos) && random.nextInt(row.grows()) == 0) {
            grow(state, level, pos);
        }
    }

    /** The next step, if there is room for it. */
    public void grow(BlockState state, ServerLevel level, BlockPos pos) {
        int next = state.getValue(AGE) + 1;
        if (next == RIPE) {
            BlockPos above = pos.above();
            if (level.isOutsideBuildHeight(above) || !SubLevelAdapter.getNeighborState(level, pos, above).isAir()
                || !level.setBlock(above, state.setValue(AGE, RIPE).setValue(HALF, DoubleBlockHalf.UPPER), UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE)) {
                return;
            }
        }
        level.setBlock(pos, state.setValue(AGE, next), UPDATE_ALL);
    }

    /** By hand, with or without something in it: the lower half goes back to a bud, and with that the ripe crystal above comes off and drops. */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        BlockPos foot = isTop(state) ? pos.below() : pos;
        if (!player.mayBuild() || !isRipe(SubLevelAdapter.getNeighborState(level, pos, foot), DoubleBlockHalf.LOWER)) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            level.setBlock(foot, state.setValue(HALF, DoubleBlockHalf.LOWER).setValue(AGE, 0), UPDATE_ALL);
            level.playSound(null, foot, SoundEvents.AMETHYST_CLUSTER_BREAK, SoundSource.BLOCKS, 1, 1.2f);
            level.gameEvent(player, GameEvent.BLOCK_CHANGE, foot);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** In creative mode nothing drops, so the ripe crystal goes before it could fall off. */
    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide && player.isCreative() && isRipe(state, DoubleBlockHalf.LOWER) && isRipe(SubLevelAdapter.getNeighborState(level, pos, pos.above()), DoubleBlockHalf.UPPER)) {
            level.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE | UPDATE_SUPPRESS_DROPS);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return isTop(state) ? TOP : state.getValue(AGE) == 0 ? BUD : WHOLE;
    }
}
