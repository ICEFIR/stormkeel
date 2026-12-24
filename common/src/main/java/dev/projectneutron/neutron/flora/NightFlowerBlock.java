package dev.projectneutron.neutron.flora;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/**
 * A flower that is closed by day and opens at night, slowly and in steps. Each one notices the dusk in its own time, with its next random tick, and folds at its own pace, so a bed
 * of them never moves together. Between dusk and dawn it does nothing.
 */
public class NightFlowerBlock extends LowFlowerBlock {
    public static final int WIDE = 3;
    public static final IntegerProperty OPEN = IntegerProperty.create("open", 0, WIDE);
    private final FaeFlora.Row row;

    NightFlowerBlock(FaeFlora.Row row, Properties properties) {
        super(row, 15, properties);
        this.row = row;
        registerDefaultState(defaultBlockState().setValue(OPEN, 0));
    }

    @Override
    protected MapCodec<? extends NightFlowerBlock> codec() {
        return simpleCodec(p -> new NightFlowerBlock(row, p));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(OPEN);
    }

    private static int wanted(Level level) {
        return level.isNight() ? WIDE : 0;
    }

    /** Ticks from one step to the next, a little different for each place: two to four seconds. */
    static int pace(BlockPos pos) {
        return 40 + (int) Math.floorMod(Mth.getSeed(pos), 41L);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = super.getStateForPlacement(context);
        return state == null ? null : state.setValue(OPEN, wanted(context.getLevel()));
    }

    @Override
    protected void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (state.getValue(OPEN) != wanted(level) && !level.getBlockTicks().hasScheduledTick(pos, this)) {
            level.scheduleTick(pos, this, pace(pos));
        }
    }

    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        int open = state.getValue(OPEN), next = open + Integer.signum(wanted(level) - open);
        if (next != open) {
            level.setBlock(pos, state.setValue(OPEN, next), UPDATE_CLIENTS);
        }
        if (next != wanted(level)) {
            level.scheduleTick(pos, this, pace(pos));
        }
    }
}
