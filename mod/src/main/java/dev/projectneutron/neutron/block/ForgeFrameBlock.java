package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.Locale;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import org.jetbrains.annotations.Nullable;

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

    private static Direction side(Direction.Axis axis, Opening straight) {
        Direction right = HeatGlassBlock.right(axis);
        return straight.up > 0 ? Direction.UP : straight.up < 0 ? Direction.DOWN : straight.across > 0 ? right : right.getOpposite();
    }

    private static final Opening[] STRAIGHT = {Opening.UP, Opening.DOWN, Opening.LEFT, Opening.RIGHT};

    /** Turns to the glass beside it; without any it goes on with the frame it is put against, and else lies under the window to come. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Direction face = context.getClickedFace();
        BlockState on = SubLevelAdapter.getNeighborState(level, pos, pos.relative(face.getOpposite()));
        BlockState state = defaultBlockState().setValue(AXIS, context.getHorizontalDirection().getAxis());
        if (on.is(this) && face.getAxis() != on.getValue(AXIS)) {
            Opening opening = on.getValue(OPENING);
            boolean along = !opening.corner() && side(on.getValue(AXIS), opening).getAxis() != face.getAxis();
            state = state.setValue(AXIS, on.getValue(AXIS)).setValue(OPENING, along ? opening : state.getValue(OPENING)).setValue(PLATE, along ? on.getValue(PLATE).other() : Plate.FIRST);
        } else if (on.getBlock() instanceof HeatGlassBlock && face.getAxis() != on.getValue(HeatGlassBlock.AXIS)) {
            state = state.setValue(AXIS, on.getValue(HeatGlassBlock.AXIS));
        }
        Opening found = opening(level, pos, state);
        return found == null ? state : state.setValue(OPENING, found);
    }

    /** Where the opening lies by what is beside this block: towards glass, or across the corner where two beams meet; nothing if neither is there. */
    private @Nullable Opening opening(LevelAccessor level, BlockPos pos, BlockState state) {
        Direction.Axis axis = state.getValue(AXIS);
        int across = 0, up = 0;
        for (Opening way : STRAIGHT) {
            BlockState other = SubLevelAdapter.getNeighborState(level, pos, pos.relative(side(axis, way)));
            if (glass(other, axis)) {
                return way;
            }
            if (other.is(this) && other.getValue(AXIS) == axis && !other.getValue(OPENING).corner()) {   // a beam that ends here
                Opening beam = other.getValue(OPENING);
                if (way.across != 0 && beam.up != 0) {
                    across = way.across;
                } else if (way.up != 0 && beam.across != 0) {
                    up = way.up;
                }
            }
        }
        return across != 0 && up != 0 ? Opening.of(across, up) : null;
    }

    private static boolean glass(BlockState other, Direction.Axis axis) {
        return other.getBlock() instanceof HeatGlassBlock && other.getValue(HeatGlassBlock.AXIS) == axis;
    }

    /** Turns to glass that is put beside it, unless there is glass already where it opens. */
    @Override
    protected BlockState updateShape(BlockState state, Direction side, BlockState other, LevelAccessor level, BlockPos pos, BlockPos at) {
        Direction.Axis axis = state.getValue(AXIS);
        if (glass(other, axis)) {
            Opening now = state.getValue(OPENING);
            BlockPos before = pos.relative(HeatGlassBlock.right(axis), now.across).above(now.up);
            for (Opening way : STRAIGHT) {
                if (side(axis, way) == side && !glass(SubLevelAdapter.getNeighborState(level, pos, before), axis)) {
                    return state.setValue(OPENING, way);
                }
            }
        }
        return state;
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
