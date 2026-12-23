package dev.projectneutron.neutron.block;

import com.simibubi.create.api.contraption.transformable.TransformableBlock;
import com.simibubi.create.content.contraptions.StructureTransform;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A quarter of a shell for a great dwarven gun, for show only. Two by two blocks make its round body, and it stands or lies any way.
 *
 * A new quarter fits itself to the shell it is put against: beside another it closes the ring, before or behind one it goes on with the
 * next part. `CORNER` counts as on a shell that stands: 0 north west, then with the clock; a lying one is that shell tipped over.
 */
public class GunShellBlock extends Fitting implements TransformableBlock {
    /** The way its nose points. */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;
    public static final IntegerProperty CORNER = IntegerProperty.create("corner", 0, 3);
    public static final EnumProperty<Part> PART = EnumProperty.create("part", Part.class);

    /** Layers as in `scripts/gun_shell.py`, without the shallow grooves: from, to and half the width in sixteenths. */
    private static final int[][] FULL = {{0, 16, 16}}, NOSE = {{0, 6, 16}, {6, 10, 13}, {10, 13, 10}, {13, 15, 7}, {15, 16, 4}};

    private final Map<BlockState, VoxelShape> shapes;

    public enum Part implements StringRepresentable {
        BASE("base"), BAND("band"), BODY("body"), NOSE("nose");

        private final String id;

        Part(String id) {
            this.id = id;
        }

        @Override
        public String getSerializedName() {
            return id;
        }
    }

    GunShellBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.UP).setValue(CORNER, 0).setValue(PART, Part.BASE));
        shapes = getShapeForEachState(GunShellBlock::shape);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(FACING, CORNER, PART);
    }

    @Override
    protected Property<?> part() {
        return PART;
    }

    // --- Where a quarter lies ------------------------------------------------------------------------

    /** The two ways from the shell's axis to this quarter. */
    public static Set<Direction> outward(BlockState state) {
        return outward(state.getValue(FACING), state.getValue(CORNER));
    }

    private static Set<Direction> outward(Direction facing, int corner) {
        Direction north = facing == Direction.UP ? Direction.NORTH : facing == Direction.DOWN ? Direction.SOUTH : Direction.DOWN;   // where these two go when it is tipped over
        Direction east = facing.getAxis().isVertical() ? Direction.EAST : facing.getClockWise();
        return Set.of(corner < 2 ? north : north.getOpposite(), corner == 1 || corner == 2 ? east : east.getOpposite());
    }

    private static BlockState at(BlockState state, Direction facing, Set<Direction> outward) {
        for (int corner = 0; corner < 4; corner++) {
            if (outward(facing, corner).equals(outward)) {
                return state.setValue(FACING, facing).setValue(CORNER, corner);
            }
        }
        throw new IllegalArgumentException("no corner of a shell pointing " + facing + " lies " + outward);
    }

    /** The quarter on the other side of the axis along `side`. */
    private static BlockState across(BlockState state, Direction side) {
        Set<Direction> out = outward(state);
        Direction kept = out.stream().filter(way -> way.getAxis() != side.getAxis()).findFirst().orElseThrow();
        return at(state, state.getValue(FACING), Set.of(kept, out.contains(side) ? side.getOpposite() : side));
    }

    // --- Placing -------------------------------------------------------------------------------------

    @Override
    protected BlockState placed(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Direction clicked = context.getClickedFace().getOpposite();
        for (int k = -1; k < 6; k++) {   // first the one that was clicked
            Direction to = k < 0 ? clicked : Direction.from3DDataValue(k);
            BlockState near = SubLevelAdapter.getNeighborState(level, pos, pos.relative(to));
            if (near.is(this) && outward(near).contains(to)) {
                return across(near, to).setValue(WATERLOGGED, false);
            }
        }
        for (int k = -1; k < 6; k++) {
            Direction to = k < 0 ? clicked : Direction.from3DDataValue(k);
            BlockState near = SubLevelAdapter.getNeighborState(level, pos, pos.relative(to));
            if (near.is(this) && near.getValue(FACING).getAxis() == to.getAxis()) {
                BlockState beyond = SubLevelAdapter.getNeighborState(level, pos, pos.relative(to, 2));
                boolean longer = beyond.is(this) && beyond.getValue(FACING) == near.getValue(FACING) && beyond.getValue(PART) == Part.BODY;
                Part part = to == near.getValue(FACING) ? before(near.getValue(PART), longer) : after(near.getValue(PART), longer);
                return near.setValue(PART, part).setValue(WATERLOGGED, false);
            }
        }
        Direction facing = context.isSecondaryUseActive() ? context.getHorizontalDirection() : context.getClickedFace();
        Vec3 in = context.getClickLocation().subtract(Vec3.atCenterOf(pos));
        BlockState state = defaultBlockState();
        Direction[] out = new Direction[2];
        int n = 0;
        for (Direction way : outward(facing, 0)) {   // it lies on what was clicked; else its axis goes through the corner next to the click, so the shell grows that way
            out[n++] = way.getAxis() == clicked.getAxis() ? clicked : in.dot(Vec3.atLowerCornerOf(way.getNormal())) > 0 ? way.getOpposite() : way;
        }
        return at(state, facing, Set.of(out[0], out[1]));
    }

    /** What follows towards the nose: a foot, the band, two plain pieces and the nose. */
    private static Part after(Part part, boolean longer) {
        return switch (part) {
            case BASE -> Part.BAND;
            case BAND -> Part.BODY;
            case BODY -> longer ? Part.NOSE : Part.BODY;
            case NOSE -> Part.BASE;
        };
    }

    private static Part before(Part part, boolean longer) {
        return switch (part) {
            case NOSE -> Part.BODY;
            case BODY -> longer ? Part.BAND : Part.BODY;
            case BAND -> Part.BASE;
            case BASE -> Part.NOSE;
        };
    }

    /** Changes the part of all the quarters around the axis, as far as they stand. */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        InteractionResult result = super.useWithoutItem(state, level, pos, player, hit);
        if (result.consumesAction() && !level.isClientSide) {
            Part part = level.getBlockState(pos).getValue(PART);
            Direction[] out = outward(state).toArray(Direction[]::new);
            BlockState[] rest = {across(state, out[0]), across(state, out[1]), across(across(state, out[0]), out[1])};
            BlockPos[] places = {pos.relative(out[0], -1), pos.relative(out[1], -1), pos.relative(out[0], -1).relative(out[1], -1)};
            for (int i = 0; i < 3; i++) {
                BlockState there = SubLevelAdapter.getNeighborState(level, pos, places[i]);
                if (there.is(this) && there.getValue(FACING) == rest[i].getValue(FACING) && there.getValue(CORNER).equals(rest[i].getValue(CORNER)) && there.getValue(PART) == state.getValue(PART)) {
                    level.setBlock(places[i], there.setValue(PART, part), Block.UPDATE_ALL);
                }
            }
        }
        return result;
    }

    // --- Turning, drawing and shape --------------------------------------------------------------------

    private static BlockState turned(BlockState state, UnaryOperator<Direction> turn) {
        Direction[] out = outward(state).toArray(Direction[]::new);
        return at(state, turn.apply(state.getValue(FACING)), Set.of(turn.apply(out[0]), turn.apply(out[1])));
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

    /** Sides that the rest of the same shell covers are not drawn. */
    @Override
    protected boolean skipRendering(BlockState state, BlockState neighbor, Direction side) {
        Direction facing = state.getValue(FACING);
        if (!neighbor.is(this) || neighbor.getValue(FACING) != facing) {
            return false;
        }
        if (side.getAxis() == facing.getAxis()) {
            return neighbor.getValue(CORNER).equals(state.getValue(CORNER)) && (side == facing || neighbor.getValue(PART) != Part.NOSE);
        }
        return neighbor.getValue(PART) == state.getValue(PART) && outward(state).contains(side.getOpposite()) && across(state, side).getValue(CORNER).equals(neighbor.getValue(CORNER));
    }

    private static VoxelShape shape(BlockState state) {
        Direction facing = state.getValue(FACING);
        Direction[] out = outward(state).toArray(Direction[]::new);
        VoxelShape all = Shapes.empty();
        for (int[] layer : state.getValue(PART) == Part.NOSE ? NOSE : FULL) {
            int r = layer[2], flat = Math.round(r / 2f), step = Math.round(r * 0.75f);
            for (int[] wide : new int[][] {{r, flat}, {step, step}, {flat, r}}) {
                double[] low = new double[3], high = new double[3];
                span(facing, layer[0], layer[1], low, high);
                span(out[0], 0, wide[0], low, high);
                span(out[1], 0, wide[1], low, high);
                all = Shapes.or(all, box(low[0], low[1], low[2], high[0], high[1], high[2]));
            }
        }
        return all.optimize();
    }

    /** From and to along a way, counted from the side of the space where it begins. */
    private static void span(Direction way, int from, int to, double[] low, double[] high) {
        boolean up = way.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        low[way.getAxis().ordinal()] = up ? from : 16 - to;
        high[way.getAxis().ordinal()] = up ? to : 16 - from;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapes.get(state);
    }
}
