package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DirectionProperty;

/**
 * Forge lava on its way down: over its top towards `FACING`, and down that side. Rows of it, on a stair or stacked to a
 * fall, look like one stream with a hot core in the middle and cooled sides, whatever its width.
 */
public class ForgeStreamBlock extends Block {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    /** How far the client can look along a row from any block; what lies beyond counts as more of the stream. */
    public static final int SIGHT = 16;

    /** The pictures of a stream, by the most lanes they have room for. */
    public enum Picture implements StringRepresentable {
        THREAD(1), FALL(8), RUN(20);

        public final int lanes;

        Picture(int lanes) {
            this.lanes = lanes;
        }

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** What one block of a stream shows: a picture, and which lane of it, counted from the left as one looks down the stream towards oneself. */
    public record Lane(Picture picture, int number) {}

    ForgeStreamBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    /** Which way the lanes are counted: to the right of someone the stream flows towards. */
    public static Direction across(Direction facing) {
        return facing.getCounterClockWise();
    }

    public static Lane lane(BlockGetter level, BlockPos pos, BlockState state) {
        Direction right = across(state.getValue(FACING));
        int along = pos.getX() * right.getStepX() + pos.getZ() * right.getStepZ();
        return lane(count(level, pos, state, right.getOpposite()), count(level, pos, state, right), along);
    }

    /** Blocks of the same stream beside this one, at the same height and flowing the same way. */
    private static int count(BlockGetter level, BlockPos pos, BlockState state, Direction way) {
        for (int n = 1; n <= SIGHT; n++) {
            if (SubLevelAdapter.getNeighborState(level, pos, pos.relative(way, n)) != state) {
                return n - 1;
            }
        }
        return SIGHT + 1;
    }

    /**
     * The lane for a block with so many others to its left and right. A narrow stream leaves out lanes between side and core,
     * never the sides or the core. One wider than its picture parts into several pours, laid out by its place `along` the row.
     * Near an edge the far one can be out of sight, so whether the row is wider stays open; there the lanes are counted from the near edge.
     */
    public static Lane lane(int left, int right, int along) {
        int width = left + right + 1;
        Picture picture = width == 1 ? Picture.THREAD : width <= Picture.FALL.lanes ? Picture.FALL : Picture.RUN;
        int sides = width < 4 ? 1 : width <= picture.lanes ? 2 : picture.lanes - SIGHT;
        if (left < sides) {
            return new Lane(picture, left);
        }
        if (right < sides) {
            return new Lane(picture, picture.lanes - 1 - right);
        }
        return new Lane(picture, width > picture.lanes ? Math.floorMod(along, picture.lanes) : left - width / 2 + picture.lanes / 2);
    }

    /** Goes on where it touches the same stream; elsewhere it flows towards the player. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        BlockState beside = SubLevelAdapter.getNeighborState(context.getLevel(), pos, pos.relative(context.getClickedFace().getOpposite()));
        return beside.is(this) ? beside : defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    public void stepOn(Level level, BlockPos pos, BlockState state, Entity entity) {
        ForgeLavaBlock.burn(level, entity);
        super.stepOn(level, pos, state, entity);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.setValue(FACING, mirror.mirror(state.getValue(FACING)));
    }
}
