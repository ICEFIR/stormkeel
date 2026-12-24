package dev.projectneutron.neutron.block;

import java.util.EnumMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * One winding of an electric gun on its iron plate. It looks out to `FACING` and lies across the barrel, which runs `ALONG`; windings side by side make one
 * unbroken bar. `GLOW` rises to the shot. The half one leaves the inner half of its block free.
 */
public class GunCoilBlock extends Block {
    public static final DirectionProperty FACING = BlockStateProperties.FACING;
    public static final EnumProperty<Direction.Axis> ALONG = EnumProperty.create("along", Direction.Axis.class);
    public static final IntegerProperty GLOW = IntegerProperty.create("glow", 0, 4);

    private final Map<Direction, VoxelShape> shapes = new EnumMap<>(Direction.class);

    GunCoilBlock(boolean half, Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.UP).setValue(ALONG, Direction.Axis.Z).setValue(GLOW, 0));
        double back = half ? 8 : 0;
        for (Direction out : Direction.values()) {
            boolean up = out.getAxisDirection() == Direction.AxisDirection.POSITIVE;
            double low = up ? back : 0.5, high = up ? 15.5 : 16 - back;
            shapes.put(out, box(out.getAxis() == Direction.Axis.X ? low : 0, out.getAxis() == Direction.Axis.Y ? low : 0, out.getAxis() == Direction.Axis.Z ? low : 0,
                out.getAxis() == Direction.Axis.X ? high : 16, out.getAxis() == Direction.Axis.Y ? high : 16, out.getAxis() == Direction.Axis.Z ? high : 16));
        }
    }

    static int light(BlockState state) {
        return new int[] {0, 3, 6, 10, 13}[state.getValue(GLOW)];
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ALONG, GLOW);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapes.get(state.getValue(FACING));
    }

    /** Towards the player, with the barrel level and across the look, or along it on a floor or ceiling. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction out = context.getNearestLookingDirection().getOpposite();
        Direction.Axis along = out.getAxis().isVertical() ? context.getHorizontalDirection().getAxis() : out.getClockWise().getAxis();
        return defaultBlockState().setValue(FACING, out).setValue(ALONG, along);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        Direction.Axis along = state.getValue(ALONG);
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING))).setValue(ALONG, along.isVertical() ? along : rotation.rotate(Direction.get(Direction.AxisDirection.POSITIVE, along)).getAxis());
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.setValue(FACING, mirror.mirror(state.getValue(FACING)));
    }
}
