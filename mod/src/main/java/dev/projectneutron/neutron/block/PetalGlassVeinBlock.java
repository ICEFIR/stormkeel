package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;

/**
 * Petal glass with a piece of a dark line on its front and back, for a V of any size.
 *
 * The line climbs four blocks for each one it goes across. A new block carries on the line it touches; an empty hand picks
 * the next piece.
 */
public class PetalGlassVeinBlock extends BuildingBlocks.PetalGlassBlock {
    public static final EnumProperty<Direction.Axis> AXIS = BlockStateProperties.HORIZONTAL_AXIS;
    public static final EnumProperty<Vein> VEIN = EnumProperty.create("vein", Vein.class);

    /** A stroke from the foot of a block to its head; both ends in quarters of the block's width. `drawnOn` ends where another block takes over. */
    private record Stroke(int foot, int head, boolean footDrawnOn, boolean headDrawnOn) {
        /** 2 if this stroke, `dx` and `dy` blocks away, runs straight on from the other, 1 if the two meet at a bend, else 0. */
        private int meets(Stroke other, int dx, int dy) {
            int best = 0;
            for (int end = 0; end <= 1; end++) {
                for (int otherEnd = 0; otherEnd <= 1; otherEnd++) {
                    boolean open = (end == 0 ? footDrawnOn : headDrawnOn) && (otherEnd == 0 ? other.footDrawnOn : other.headDrawnOn);
                    if (open && 4 * dx + (end == 0 ? foot : head) == (otherEnd == 0 ? other.foot : other.head) && dy + end == otherEnd) {
                        best = Math.max(best, end != otherEnd && head - foot == other.head - other.foot ? 2 : 1);
                    }
                }
            }
            return best;
        }
    }

    /** Pieces of a line as seen looking north, or east for a block on the x axis. A new block takes the first that fits best. */
    public enum Vein implements StringRepresentable {
        LEFT_1(stroke(4, 3)), LEFT_2(stroke(3, 2)), LEFT_3(stroke(2, 1)), LEFT_4(stroke(1, 0)),
        RIGHT_1(stroke(0, 1)), RIGHT_2(stroke(1, 2)), RIGHT_3(stroke(2, 3)), RIGHT_4(stroke(3, 4)),
        POINT_DOWN(new Stroke(2, 1, false, true), new Stroke(2, 3, false, true)), ARMS_DOWN(stroke(1, 0), stroke(3, 4)),
        POINT_UP(new Stroke(1, 2, true, false), new Stroke(3, 2, true, false)), ARMS_UP(stroke(0, 1), stroke(4, 3));

        private final Stroke[] strokes;

        Vein(Stroke... strokes) {
            this.strokes = strokes;
        }

        private static Stroke stroke(int foot, int head) {
            return new Stroke(foot, head, true, true);
        }

        private int meets(Vein other, int dx, int dy) {
            int sum = 0;
            for (Stroke mine : strokes) {
                for (Stroke theirs : other.strokes) {
                    sum += theirs.meets(mine, dx, dy);
                }
            }
            return sum;
        }

        Vein mirrored() {
            return ordinal() >= 8 ? this : values()[(ordinal() + 4) % 8];
        }

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    PetalGlassVeinBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(AXIS, Direction.Axis.Z).setValue(VEIN, Vein.POINT_DOWN));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(AXIS, VEIN);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction.Axis axis = context.getHorizontalDirection().getAxis();
        Vec3 at = context.getClickLocation().subtract(Vec3.atLowerCornerOf(context.getClickedPos()));
        return defaultBlockState().setValue(AXIS, axis).setValue(VEIN, choose(context.getLevel(), context.getClickedPos(), axis, axis == Direction.Axis.Z ? at.x : at.z, at.y));
    }

    /** The piece that best carries on what is around; with nothing around, a point in the middle of the block and a stroke at its sides. */
    private Vein choose(Level level, BlockPos pos, Direction.Axis axis, double across, double up) {
        int[] scores = new int[Vein.values().length];
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                if (dx == 0 && dy == 0) {
                    continue;
                }
                BlockState near = SubLevelAdapter.getNeighborState(level, pos, axis == Direction.Axis.Z ? pos.offset(dx, dy, 0) : pos.offset(0, dy, dx));
                if (near.is(this) && near.getValue(AXIS) == axis) {
                    for (Vein vein : Vein.values()) {
                        scores[vein.ordinal()] += vein.meets(near.getValue(VEIN), dx, dy);
                    }
                }
            }
        }
        Vein best = across < 1 / 3.0 ? Vein.LEFT_1 : across > 2 / 3.0 ? Vein.RIGHT_1 : up < 0.5 ? Vein.POINT_DOWN : Vein.POINT_UP;
        int most = 0;
        for (Vein vein : Vein.values()) {
            if (scores[vein.ordinal()] > most) {
                most = scores[vein.ordinal()];
                best = vein;
            }
        }
        return best;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!player.getMainHandItem().isEmpty() || !player.mayBuild()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            level.setBlock(pos, state.cycle(VEIN), Block.UPDATE_ALL);
            level.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 1, 1);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** The picture is read looking north or east, so a turn that ends looking south or west reads it from behind. */
    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        Direction.Axis axis = state.getValue(AXIS);
        Direction seen = rotation.rotate(axis == Direction.Axis.Z ? Direction.NORTH : Direction.EAST);
        BlockState turned = state.setValue(AXIS, seen.getAxis());
        return seen == Direction.NORTH || seen == Direction.EAST ? turned : turned.setValue(VEIN, state.getValue(VEIN).mirrored());
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        boolean swaps = mirror == (state.getValue(AXIS) == Direction.Axis.Z ? Mirror.FRONT_BACK : Mirror.LEFT_RIGHT);
        return swaps ? state.setValue(VEIN, state.getValue(VEIN).mirrored()) : state;
    }
}
