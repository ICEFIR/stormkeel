package dev.projectneutron.neutron.dwarven;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.contraptions.StructureTransform;
import dev.projectneutron.neutron.block.StandingBlock;
import dev.projectneutron.neutron.compat.Surroundings;
import dev.projectneutron.neutron.reading.Ends;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;

/** Lies on a table, also let down onto it. Two beside each other make one chart, a third begins the next. */
public final class SeaChartBlock extends StandingBlock {
    SeaChartBlock(Properties properties) {
        super(box(0, 0, 1, 16, 1.5, 15), properties);
        registerDefaultState(defaultBlockState().setValue(Ends.LEFT, true).setValue(Ends.RIGHT, true));
    }

    @Override
    protected MapCodec<SeaChartBlock> codec() {
        return simpleCodec(SeaChartBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(Ends.LEFT, Ends.RIGHT);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = super.getStateForPlacement(context);
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Direction left = Ends.left(state);
        return Ends.paired(state, level, pos, level(state, Surroundings.state(level, pos, pos.relative(left))), level(state, Surroundings.state(level, pos, pos.relative(left.getOpposite()))));
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction way, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        BlockState kept = Ends.kept(super.updateShape(state, way, neighbor, level, pos, neighborPos), way, level(state, neighbor) ? neighbor : Blocks.AIR.defaultBlockState());
        if (!kept.getValue(Ends.LEFT) && !kept.getValue(Ends.RIGHT) && way.getAxis().isHorizontal()) {   // a chart has two halves: the neighbour that waits for this one comes before a new one
            return kept.setValue(way == Ends.left(kept) ? Ends.RIGHT : Ends.LEFT, true);
        }
        if (!level(kept, neighbor) || neighbor.getValue(FACING) != kept.getValue(FACING) || !alone(kept) || !alone(neighbor)) {
            return kept;
        }
        Direction left = Ends.left(kept);   // set one after the other, as by a command, the first half found nobody yet
        return way == left ? kept.setValue(Ends.LEFT, false) : way == left.getOpposite() ? kept.setValue(Ends.RIGHT, false) : kept;
    }

    private static boolean alone(BlockState state) {
        return state.getValue(Ends.LEFT) && state.getValue(Ends.RIGHT);
    }

    /** Whether both lie at one height; over a step they do not go on in each other. */
    private static boolean level(BlockState state, BlockState other) {
        return other.is(state.getBlock()) && other.getValue(SUNK).equals(state.getValue(SUNK));
    }

    /** In a mirror its ends change sides, also when Create does it. */
    @Override
    public BlockState transform(BlockState state, StructureTransform transform) {
        return Ends.mirrored(state, super.transform(state, transform), transform.mirror == null ? Mirror.NONE : transform.mirror);
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return Ends.mirrored(state, super.mirror(state, mirror), mirror);
    }
}
