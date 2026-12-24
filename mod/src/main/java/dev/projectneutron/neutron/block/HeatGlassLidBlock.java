package dev.projectneutron.neutron.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * A thin lid of heat glass on a gutter of lava. It lies in the block above the lava and is cut into panes like {@link HeatGlassFloorBlock}. On a stair the
 * pane before the next step stands on it, so one block can hold both.
 */
public class HeatGlassLidBlock extends HeatGlassFloorBlock {
    public static final EnumProperty<Riser> RISER = EnumProperty.create("riser", Riser.class);
    private static final VoxelShape LID = box(0, 0, 0, 16, 2, 16);

    /** On which side of its block a pane stands on the lid. */
    public enum Riser implements StringRepresentable {
        NONE, NORTH, EAST, SOUTH, WEST;

        static Riser at(Direction side) {
            return valueOf(side.name());
        }

        private @Nullable Direction side() {
            return this == NONE ? null : Direction.valueOf(name());
        }

        @Override
        public String getSerializedName() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    HeatGlassLidBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(RISER, Riser.NONE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(RISER);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        Direction side = state.getValue(RISER).side();
        return side == null ? LID : Shapes.or(LID, HeatGlassRiserBlock.SHAPES.get(side));
    }

    @Override
    protected boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
        return state.getValue(RISER) == Riser.NONE && context.getItemInHand().is(BuildingBlocks.HEAT_GLASS_RISER.asItem());
    }

    /** A lid laid where a riser stands takes it over. */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState lid = super.getStateForPlacement(context), there = context.getLevel().getBlockState(context.getClickedPos());
        return lid != null && there.getBlock() instanceof HeatGlassRiserBlock ? lid.setValue(RISER, Riser.at(there.getValue(HeatGlassRiserBlock.FACING))) : lid;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        Direction side = state.getValue(RISER).side();
        BlockState out = super.rotate(state, rotation);
        return side == null ? out : out.setValue(RISER, Riser.at(rotation.rotate(side)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        Direction side = state.getValue(RISER).side();
        BlockState out = super.mirror(state, mirror);
        return side == null ? out : out.setValue(RISER, Riser.at(mirror.mirror(side)));
    }
}
