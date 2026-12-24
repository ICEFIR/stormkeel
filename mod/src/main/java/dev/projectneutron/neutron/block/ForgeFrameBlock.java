package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.Locale;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;

/**
 * Forged iron round a window of heat glass, with a bronze band along the `OPENING`. The same from both sides; `AXIS` is the way one looks
 * through the window, and left is where x, or z, grows smaller. Its plates are two blocks long: `PLATE` says which end of one this is.
 */
public class ForgeFrameBlock extends Block {
    public static final EnumProperty<Direction.Axis> AXIS = BlockStateProperties.HORIZONTAL_AXIS;
    public static final EnumProperty<Opening> OPENING = EnumProperty.create("opening", Opening.class);
    public static final EnumProperty<Plate> PLATE = EnumProperty.create("plate", Plate.class);

    /** The side on which the glass lies; for a corner piece the way across. */
    public enum Opening implements StringRepresentable {
        UP(0, 1), DOWN(0, -1), LEFT(-1, 0), RIGHT(1, 0), UP_LEFT(-1, 1), UP_RIGHT(1, 1), DOWN_LEFT(-1, -1), DOWN_RIGHT(1, -1);

        /** Steps to the right and up. */
        final int across, up;

        Opening(int across, int up) {
            this.across = across;
            this.up = up;
        }

        static Opening of(int across, int up) {
            for (Opening opening : values()) {
                if (opening.leadsTo(across, up)) {
                    return opening;
                }
            }
            throw new IllegalArgumentException(across + ", " + up);
        }

        /** Whether it opens so many steps to the right and up. */
        public boolean leadsTo(int across, int up) {
            return this.across == across && this.up == up;
        }

        boolean corner() {
            return across != 0 && up != 0;
        }

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public enum Plate implements StringRepresentable {
        FIRST, SECOND;

        Plate other() {
            return this == FIRST ? SECOND : FIRST;
        }

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    ForgeFrameBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(AXIS, Direction.Axis.Z).setValue(OPENING, Opening.UP).setValue(PLATE, Plate.FIRST));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(AXIS, OPENING, PLATE);
    }

    static BlockState with(BlockState state, ForgeWindow.Beam beam) {
        return state.setValue(OPENING, beam.opening()).setValue(PLATE, beam.plate());
    }

    /** Turns to the glass beside it, see `ForgeWindow`. Without any it goes on with the frame it is put against, until glass is laid there. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Direction face = context.getClickedFace();
        BlockState on = SubLevelAdapter.getNeighborState(level, pos, pos.relative(face.getOpposite()));
        BlockState state = defaultBlockState().setValue(AXIS, context.getHorizontalDirection().getAxis());
        if (on.is(this) && face.getAxis() != on.getValue(AXIS)) {
            Opening opening = on.getValue(OPENING);
            boolean along = !opening.corner() && (opening.across == 0) == face.getAxis().isHorizontal();
            state = along ? on.setValue(PLATE, on.getValue(PLATE).other()) : state.setValue(AXIS, on.getValue(AXIS));
        } else if (on.getBlock() instanceof HeatGlassBlock && face.getAxis() != on.getValue(HeatGlassBlock.AXIS)) {
            state = state.setValue(AXIS, on.getValue(HeatGlassBlock.AXIS));
        }
        ForgeWindow.Beam beam = ForgeWindow.beam(level, pos, state.getValue(AXIS));
        return beam == null ? state : with(state, beam);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return moved(state, rotation::rotate);
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return moved(state, mirror::mirror);
    }

    private static BlockState moved(BlockState state, UnaryOperator<Direction> turn) {
        Direction right = turn.apply(HeatGlassBlock.right(state.getValue(AXIS)));
        Direction.Axis axis = right.getAxis() == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X;
        BlockState out = state.setValue(AXIS, axis);
        if (right == HeatGlassBlock.right(axis)) {
            return out;
        }
        Opening opening = state.getValue(OPENING);
        boolean level = opening.across == 0;   // only such a beam runs the way that is turned round
        return out.setValue(OPENING, Opening.of(-opening.across, opening.up)).setValue(PLATE, level ? state.getValue(PLATE).other() : state.getValue(PLATE));
    }
}
