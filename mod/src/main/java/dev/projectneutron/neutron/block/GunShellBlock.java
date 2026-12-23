package dev.projectneutron.neutron.block;

import com.simibubi.create.api.contraption.transformable.TransformableBlock;
import com.simibubi.create.content.contraptions.StructureTransform;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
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
import org.jetbrains.annotations.Nullable;

/**
 * A quarter of a shell for a great dwarven gun, for show only. Two by two blocks make its round body, and it stands or lies any way.
 *
 * A new quarter fits itself to the shell it is put against: four side by side make a ring in whatever order and wherever they were clicked,
 * and before or behind one it goes on with the next part. `CORNER` counts as on a shell that stands: 0 north west, then with the clock; a lying one is that shell tipped over.
 */
public class GunShellBlock extends Fitting implements TransformableBlock {
    /** The way its nose points. */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;
    public static final IntegerProperty CORNER = IntegerProperty.create("corner", 0, 3);
    public static final EnumProperty<Part> PART = EnumProperty.create("part", Part.class);

    /** Layers as in `scripts/gun_shell.py`, without the shallow grooves: from, to and half the width in sixteenths. */
    private static final int[][] FULL = {{0, 16, 16}}, NOSE = {{0, 6, 16}, {6, 10, 13}, {10, 13, 10}, {13, 15, 7}, {15, 16, 4}};

    /** So many pieces of a shell are looked at, from one end to the other. */
    private static final int LONGEST = 16;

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
        return new LinkedHashSet<>(List.of(corner < 2 ? north : north.getOpposite(), corner == 1 || corner == 2 ? east : east.getOpposite()));   // always in this order, on every computer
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

    /** A place and the quarter that belongs there. */
    private record Place(BlockPos at, BlockState quarter) {}

    /** The other three of a quarter's ring. */
    private static List<Place> ring(BlockPos pos, BlockState state) {
        Direction[] out = outward(state).toArray(Direction[]::new);
        BlockState a = across(state, out[0]), b = across(state, out[1]);
        return List.of(new Place(pos.relative(out[0], -1), a), new Place(pos.relative(out[1], -1), b), new Place(pos.relative(out[0], -1).relative(out[1], -1), across(a, out[1])));
    }

    /** Whether two lie in the same corner of a shell that points the same way, whatever their parts. */
    private boolean alike(BlockState one, BlockState other) {
        return one.is(this) && other.is(this) && one.getValue(FACING) == other.getValue(FACING) && one.getValue(CORNER).equals(other.getValue(CORNER));
    }

    /** This quarter with all that go on from it before and behind, in the same corner. */
    private List<BlockPos> column(Level level, BlockPos pos, BlockState state) {
        List<BlockPos> out = new ArrayList<>(List.of(pos));
        for (Direction way : List.of(state.getValue(FACING), state.getValue(FACING).getOpposite())) {
            for (BlockPos at = pos.relative(way); out.size() < LONGEST && alike(SubLevelAdapter.getNeighborState(level, pos, at), state); at = at.relative(way)) {
                out.add(at);
            }
        }
        return out;
    }

    /** Whether a quarter may still turn to another corner: it and those behind and before it have no mates but those in `ring`. */
    private boolean loose(Level level, BlockPos pos, BlockState state, Set<BlockPos> ring) {
        for (BlockPos at : column(level, pos, state)) {
            for (Place mate : ring(at, state)) {
                if (alike(SubLevelAdapter.getNeighborState(level, pos, mate.at), mate.quarter) && !ring.contains(mate.at.offset(pos.subtract(at)))) {
                    return false;
                }
            }
        }
        return true;
    }

    /** How well a new quarter fits: the more others its ring has, the better, best if they lie right already; -1 if one in it belongs to another shell. */
    private int fits(Level level, BlockPos pos, BlockState state) {
        List<Place> ring = ring(pos, state);
        Set<BlockPos> places = ring.stream().map(Place::at).collect(Collectors.toSet());
        int score = 0;
        for (Place mate : ring) {
            BlockState there = SubLevelAdapter.getNeighborState(level, pos, mate.at);
            if (!there.is(this)) {
                continue;
            }
            boolean right = alike(there, mate.quarter);
            if (!right && (there.getValue(FACING) != state.getValue(FACING) || !loose(level, mate.at, there, places))) {
                return -1;
            }
            score += right ? 5 : 4;
        }
        return score;
    }

    /** Beside others it joins the fullest ring that still has room, wherever it was clicked; a full one takes no more. Else it goes on before or behind one. */
    @Override
    protected BlockState placed(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Direction clicked = context.getClickedFace().getOpposite();
        List<Direction> ways = new ArrayList<>(List.of(clicked));   // first the one that was clicked
        ways.addAll(List.of(Direction.values()));
        BlockState before = null, best = null;
        for (Direction to : ways) {
            BlockState near = SubLevelAdapter.getNeighborState(level, pos, pos.relative(to));
            if (before == null && near.is(this) && near.getValue(FACING).getAxis() == to.getAxis()) {
                BlockState beyond = SubLevelAdapter.getNeighborState(level, pos, pos.relative(to, 2));
                boolean longer = beyond.is(this) && beyond.getValue(FACING) == near.getValue(FACING) && beyond.getValue(PART) == Part.BODY;
                Part part = to == near.getValue(FACING) ? before(near.getValue(PART), longer) : after(near.getValue(PART), longer);
                before = near.setValue(PART, part).setValue(WATERLOGGED, false);
            }
        }
        int most = 0;
        for (Direction to : ways) {
            BlockState near = SubLevelAdapter.getNeighborState(level, pos, pos.relative(to));
            for (int corner = 0; near.is(this) && near.getValue(FACING).getAxis() != to.getAxis() && corner < 4; corner++) {
                BlockState state = near.setValue(CORNER, corner).setValue(WATERLOGGED, false);
                int score = outward(state).contains(to) || before != null && !alike(before, state) ? 0 : fits(level, pos, state);   // its mate across lies on the side away from it
                if (score > most) {
                    most = score;
                    best = state;
                }
            }
        }
        if (best != null) {
            return best.setValue(PART, common(level, pos, best));
        }
        return before != null ? before : alone(context, level, pos, clicked);
    }

    /** The first of a shell: it lies on what was clicked; else its axis goes through the corner next to the click, unless another shell stands there. */
    private BlockState alone(BlockPlaceContext context, Level level, BlockPos pos, Direction clicked) {
        Direction facing = context.isSecondaryUseActive() ? context.getHorizontalDirection() : context.getClickedFace();
        Vec3 in = context.getClickLocation().subtract(Vec3.atCenterOf(pos));
        Direction[] out = new Direction[2];
        int n = 0;
        for (Direction way : outward(facing, 0)) {
            out[n++] = way.getAxis() == clicked.getAxis() ? clicked : in.dot(Vec3.atLowerCornerOf(way.getNormal())) > 0 ? way.getOpposite() : way;
        }
        BlockState wanted = at(defaultBlockState(), facing, Set.of(out[0], out[1]));
        for (int turn = 0; turn < 4; turn++) {
            BlockState state = (turn & 1) == 0 ? wanted : across(wanted, out[0]);
            state = (turn & 2) == 0 ? state : across(state, out[1]);
            boolean lies = facing.getAxis() == clicked.getAxis() || outward(state).contains(clicked);
            if (lies && ring(pos, state).stream().noneMatch(mate -> SubLevelAdapter.getNeighborState(level, pos, mate.at).is(this))) {
                return state;
            }
        }
        return wanted;
    }

    /**
     * The one part that all four of a ring get: what most of those that already stand there are. Of as many, one that is no foot, since a first
     * quarter begins as a foot and becomes another part only by hand or on top of others.
     */
    private Part common(Level level, BlockPos pos, BlockState state) {
        int[] count = new int[Part.values().length];
        for (Place mate : ring(pos, state)) {
            BlockState there = SubLevelAdapter.getNeighborState(level, pos, mate.at);
            if (there.is(this)) {
                count[there.getValue(PART).ordinal()]++;
            }
        }
        Part most = state.getValue(PART);
        for (Part part : Part.values()) {
            int more = count[part.ordinal()] - count[most.ordinal()];
            most = more > 0 || more == 0 && most == Part.BASE && count[part.ordinal()] > 0 ? part : most;
        }
        return most;
    }

    /** Those of its ring that lay another way turn to it, with all that stands on them; and all four become the same part. */
    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide || fits(level, pos, state) <= 0) {
            return;
        }
        Map<BlockPos, BlockState> turned = new LinkedHashMap<>();   // found out before any of them turns
        for (Place mate : ring(pos, state)) {
            BlockState there = SubLevelAdapter.getNeighborState(level, pos, mate.at);
            if (there.is(this) && !alike(there, mate.quarter)) {
                column(level, mate.at, there).forEach(at -> turned.put(at, SubLevelAdapter.getNeighborState(level, pos, at).setValue(CORNER, mate.quarter.getValue(CORNER))));
            }
        }
        for (Place mate : ring(pos, state)) {
            BlockState there = turned.getOrDefault(mate.at, SubLevelAdapter.getNeighborState(level, pos, mate.at));
            if (there.is(this) && there.getValue(PART) != state.getValue(PART)) {
                turned.put(mate.at, there.setValue(PART, state.getValue(PART)));
            }
        }
        turned.forEach((at, quarter) -> level.setBlock(at, quarter, Block.UPDATE_ALL));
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
            for (Place mate : ring(pos, state)) {
                BlockState there = SubLevelAdapter.getNeighborState(level, pos, mate.at);
                if (alike(there, mate.quarter)) {
                    level.setBlock(mate.at, there.setValue(PART, part), Block.UPDATE_ALL);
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
