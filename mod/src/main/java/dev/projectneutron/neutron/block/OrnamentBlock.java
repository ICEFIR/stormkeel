package dev.projectneutron.neutron.block;

import com.simibubi.create.api.contraption.BlockMovementChecks;
import com.simibubi.create.api.contraption.BlockMovementChecks.CheckResult;
import com.simibubi.create.api.contraption.transformable.TransformableBlock;
import com.simibubi.create.content.contraptions.StructureTransform;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

/** A thing one walks through. It stays where it is under water, where a stream would wash it away otherwise, and rides and turns with the block it lies on. */
public abstract class OrnamentBlock extends Block implements SimpleWaterloggedBlock, TransformableBlock {
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;

    OrnamentBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(WATERLOGGED, false));
    }

    /** Create takes an ornament off before the blocks of a moving structure, puts it back after them, and carries it along with what it belongs to. */
    public static void registerMovement() {
        BlockMovementChecks.registerBrittleCheck(state -> state.getBlock() instanceof OrnamentBlock ? CheckResult.SUCCESS : CheckResult.PASS);
        BlockMovementChecks.registerMovementAllowedCheck((state, level, pos) -> state.getBlock() instanceof OrnamentBlock ? CheckResult.SUCCESS : CheckResult.PASS);   // also what no piston may push
        BlockMovementChecks.registerAttachedCheck((state, level, pos, way) -> state.getBlock() instanceof OrnamentBlock ornament ? CheckResult.of(ornament.belongsTo(level, pos, state, way)) : CheckResult.PASS);
    }

    /** Whether this ornament moves along with its neighbour on that side. */
    abstract boolean belongsTo(Level level, BlockPos pos, BlockState state, Direction way);

    /** The state after a turn that takes each direction to another one, upright or not. */
    abstract BlockState turned(BlockState state, UnaryOperator<Direction> turn);

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(WATERLOGGED);
    }

    static boolean inWater(Level level, BlockPos pos) {
        return level.getFluidState(pos).is(Fluids.WATER);
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (state.getValue(WATERLOGGED)) {
            level.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        }
        return state;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return turned(state, rotation::rotate);
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return turned(state, mirror::mirror);
    }

    /** A bearing turns about any axis, not only upright as `rotate` does. */
    @Override
    public BlockState transform(BlockState state, StructureTransform transform) {
        return turned(state, way -> transform.rotateFacing(transform.mirrorFacing(way)));
    }
}
