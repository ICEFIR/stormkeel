package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * A window that burns outward, towards `FACING`, and is clear from within. Each picture is drawn on one side only: from outside one sees the
 * lit panes of a hearth window and nothing behind them, from inside a faintly warm pane and what lies beyond.
 */
public final class LanternGlassBlock extends CrystalWindowBlock {
    private static final MapCodec<CrystalWindowBlock> CODEC = simpleCodec(LanternGlassBlock::new);

    LanternGlassBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<CrystalWindowBlock> codec() {
        return CODEC;
    }

    /** Nothing is drawn between two pieces of a window, also where it turns a corner. */
    @Override
    protected boolean skipRendering(BlockState state, BlockState neighbor, Direction side) {
        return neighbor.is(this) && side != state.getValue(FACING) || super.skipRendering(state, neighbor, side);
    }

    /**
     * Where the fire and the clear pane go on, for the client. They run on in one plane, also from the fire into a `hearth_window`, and round
     * every corner where two walls of this block meet. At an outer corner the last block of one wall burns on its side too, as the end of the other wall.
     * The game draws anew only the blocks around a change, so nothing looks further than one block from the `middle`, the block that is drawn.
     */
    public record Joins(Function<BlockPos, BlockState> blocks, BlockPos middle) {
        private record Side(BlockPos pos, Direction face) {}

        private BlockState at(BlockPos pos) {
            return Math.abs(pos.getX() - middle.getX()) <= 1 && Math.abs(pos.getY() - middle.getY()) <= 1 && Math.abs(pos.getZ() - middle.getZ()) <= 1 ? blocks.apply(pos) : Blocks.AIR.defaultBlockState();
        }

        private boolean lantern(BlockPos pos) {
            return at(pos).getBlock() instanceof LanternGlassBlock;
        }

        /** Whether a block burns on a side, and nothing of the kind stands before that side. */
        private boolean burns(BlockPos pos, Direction face) {
            BlockState state = at(pos);
            if (lantern(pos.relative(face)) || at(pos.relative(face)).is(BuildingBlocks.HEARTH_WINDOW)) {
                return false;
            }
            if (!lantern(pos)) {
                return state.is(BuildingBlocks.HEARTH_WINDOW);
            }
            Direction out = state.getValue(FACING);
            return out == face || out.getAxis() != face.getAxis() && looks(pos.relative(out.getOpposite()), face);
        }

        private boolean looks(BlockPos pos, Direction way) {
            return lantern(pos) && at(pos).getValue(FACING) == way;
        }

        /** Whether a block shows its clear pane on a side: at its back, and where a wall that turns away goes on from its narrow side. */
        private boolean clear(BlockPos pos, Direction face) {
            if (!lantern(pos) || lantern(pos.relative(face))) {
                return false;
            }
            Direction out = at(pos).getValue(FACING);
            return out == face.getOpposite() || out.getAxis() != face.getAxis() && looks(pos.relative(out), face.getOpposite()) && !burns(pos, face);
        }

        /** Whether the drawn block shows its clear pane on a side. */
        public boolean clear(Direction face) {
            return clear(middle, face);
        }

        /** Whether the drawn block burns on a side. */
        public boolean burns(Direction face) {
            return burns(middle, face);
        }

        /** The side of a block into which the fire or the pane goes on; null where it ends. */
        private @Nullable Side next(Side from, Direction to, boolean fire) {
            BlockPos beside = from.pos.relative(to), before = beside.relative(from.face);
            boolean over = looks(from.pos, fire ? to : to.getOpposite());
            if (lantern(from.pos)) {
                if (!over && lantern(before) && !looks(before, fire ? from.face.getOpposite() : from.face) && (fire ? burns(before, to.getOpposite()) : clear(before, to.getOpposite()))) {
                    return new Side(before, to.getOpposite());
                }
                if (fire ? burns(from.pos, to) : clear(from.pos, to)) {
                    return new Side(from.pos, to);
                }
            }
            if (over || looks(beside, fire ? to.getOpposite() : to)) {
                return null;   // a narrow side goes on only to the wall that it ends: whether the next block has fire or pane there may hang on one two away
            }
            return (fire ? burns(beside, from.face) : clear(beside, from.face)) ? new Side(beside, from.face) : null;
        }

        /** Whether the picture on a side of the drawn block goes on to another side. */
        public boolean runs(Direction face, Direction to) {
            return next(new Side(middle, face), to, burns(middle, face)) != null;
        }

        /** The same for the corner between two sides: both go on, and what lies beyond each goes on beyond the other too. */
        public boolean runs(Direction face, Direction one, Direction two) {
            boolean fire = burns(middle, face);
            Side here = new Side(middle, face), first = next(here, one, fire), second = next(here, two, fire);
            return first != null && second != null && next(first, two, fire) != null && next(second, one, fire) != null;
        }
    }

    @Override
    protected VoxelShape getVisualShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return Shapes.empty();
    }

    @Override
    protected float getShadeBrightness(BlockState state, BlockGetter level, BlockPos pos) {
        return 1;
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return true;
    }
}
