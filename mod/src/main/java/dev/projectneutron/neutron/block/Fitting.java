package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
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
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/** Small modelled piece of a ship that fills only part of its space. A sneaking player with an empty hand goes from one part to the next. */
public abstract class Fitting extends Block implements SimpleWaterloggedBlock {
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;

    Fitting(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(WATERLOGGED, false));
    }

    /** The property a player changes by hand, if it has several parts. */
    protected @Nullable Property<?> part() {
        return null;
    }

    protected abstract BlockState placed(BlockPlaceContext context);

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(WATERLOGGED);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return placed(context).setValue(WATERLOGGED, context.getLevel().getFluidState(context.getClickedPos()).is(Fluids.WATER));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return part() == null ? InteractionResult.PASS : ByHand.cycle(state, part(), level, pos, player, SoundEvents.CHISELED_BOOKSHELF_INSERT, 1, 1);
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
        return super.updateShape(state, direction, neighbor, level, pos, neighborPos);
    }

    @Override
    protected boolean isPathfindable(BlockState state, PathComputationType type) {
        return false;
    }

    /** A square post in the middle of its space, from `low` to `high` along the way it points. */
    private static VoxelShape post(Direction way, double width, double low, double high) {
        double a = 8 - width / 2, b = 8 + width / 2;
        return switch (way) {
            case UP -> box(a, low, a, b, high, b);
            case DOWN -> box(a, 16 - high, a, b, 16 - low, b);
            case SOUTH -> box(a, a, low, b, b, high);
            case NORTH -> box(a, a, 16 - high, b, b, 16 - low);
            case EAST -> box(low, a, a, high, b, b);
            case WEST -> box(16 - high, a, a, 16 - low, b, b);
        };
    }

    /** A piece that points away from the surface it is placed on. */
    private abstract static class Pointing extends Fitting {
        static final DirectionProperty FACING = BlockStateProperties.FACING;

        private Pointing(Properties properties) {
            super(properties);
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(FACING);
        }

        @Override
        protected BlockState placed(BlockPlaceContext context) {
            return defaultBlockState().setValue(FACING, context.getClickedFace());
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

    /** Slender tower: a base with a golden foot, as many shafts as wanted, and a crystal tip. It stands on a floor, sticks out of a wall or hangs. */
    public static final class Spire extends Pointing {
        public static final EnumProperty<Part> PART = EnumProperty.create("part", Part.class);

        public enum Part implements StringRepresentable {
            BASE("base", way -> Shapes.or(post(way, 10, 0, 2), post(way, 8, 2, 16))), SHAFT("shaft", way -> post(way, 6, 0, 16)), TIP("tip", way -> Shapes.or(post(way, 6, 0, 8), post(way, 4, 8, 16)));

            private final String id;
            private final Map<Direction, VoxelShape> shapes;

            Part(String id, Function<Direction, VoxelShape> shape) {
                this.id = id;
                this.shapes = Direction.stream().collect(Collectors.toMap(way -> way, shape));
            }

            @Override
            public String getSerializedName() {
                return id;
            }
        }

        Spire(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(FACING, Direction.UP).setValue(PART, Part.SHAFT));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(PART);
        }

        @Override
        protected Property<?> part() {
            return PART;
        }

        /** A new piece at either end of a spire keeps the direction of that spire. */
        @Override
        protected BlockState placed(BlockPlaceContext context) {
            BlockState on = SubLevelAdapter.getNeighborState(context.getLevel(), context.getClickedPos(), context.getClickedPos().relative(context.getClickedFace().getOpposite()));
            BlockState state = super.placed(context);
            return on.is(this) && on.getValue(FACING).getAxis() == context.getClickedFace().getAxis() ? state.setValue(FACING, on.getValue(FACING)) : state;
        }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return state.getValue(PART).shapes.get(state.getValue(FACING));
        }
    }

    /** Large crystal in a golden cup. */
    public static final class CutCrystal extends Pointing {
        private static final Map<Direction, VoxelShape> SHAPES = Direction.stream().collect(Collectors.toMap(way -> way, way -> Shapes.or(post(way, 12, 0, 5), post(way, 10, 5, 9), post(way, 7, 9, 15))));

        CutCrystal(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(FACING, Direction.UP));
        }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return SHAPES.get(state.getValue(FACING));
        }
    }

    /** Upright blade of crystal. Its pieces stack to any height and choose their parts themselves; it leans a little the way it faces, in eighths of a turn. */
    public static final class Blade extends Fitting {
        public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
        /** An eighth of a turn further to the right than `FACING`. */
        public static final BooleanProperty TURNED = BooleanProperty.create("turned");
        public static final EnumProperty<Part> PART = EnumProperty.create("part", Part.class);

        public enum Part implements StringRepresentable {
            BUD("bud", 13, 10), FOOT("foot", 14, 12), SHAFT("shaft", 12, 12), SHOULDER("shoulder", 11, 10), TIP("tip", 9, 6);

            private final String id;
            final int light;
            private final VoxelShape shape;

            Part(String id, int light, double width) {
                this.id = id;
                this.light = light;
                this.shape = post(Direction.UP, width, 0, 16);
            }

            @Override
            public String getSerializedName() {
                return id;
            }
        }

        Blade(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(TURNED, false).setValue(PART, Part.BUD));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(FACING, TURNED, PART);
        }

        /** Eighths of a turn to the right, from south. */
        private static BlockState toward(BlockState state, int eighths) {
            return state.setValue(FACING, Direction.from2DDataValue(Math.floorMod(eighths, 8) / 2)).setValue(TURNED, Math.floorMod(eighths, 2) == 1);
        }

        private static int eighths(BlockState state) {
            return 2 * state.getValue(FACING).get2DDataValue() + (state.getValue(TURNED) ? 1 : 0);
        }

        private boolean joins(BlockState state, BlockState other) {
            return other.is(this) && eighths(state) == eighths(other);
        }

        /** The part this piece is, between what stands above and below it. */
        private BlockState fitted(BlockState state, BlockGetter level, BlockPos pos) {
            BlockState above = SubLevelAdapter.getNeighborState(level, pos, pos.above());
            boolean foot = !joins(state, SubLevelAdapter.getNeighborState(level, pos, pos.below()));
            if (!joins(state, above)) {
                return state.setValue(PART, foot ? Part.BUD : Part.TIP);
            }
            return state.setValue(PART, foot ? Part.FOOT : above.getValue(PART) == Part.TIP ? Part.SHOULDER : Part.SHAFT);
        }

        /** A new piece on or under a blade goes on with it; any other leans away from the player. */
        @Override
        protected BlockState placed(BlockPlaceContext context) {
            BlockPos pos = context.getClickedPos();
            Direction face = context.getClickedFace();
            BlockState on = face.getAxis() == Direction.Axis.Y ? SubLevelAdapter.getNeighborState(context.getLevel(), pos, pos.relative(face.getOpposite())) : defaultBlockState();
            int way = face.getAxis() == Direction.Axis.Y && on.is(this) ? eighths(on) : Math.round(context.getRotation() / 45);
            return fitted(toward(defaultBlockState(), way), context.getLevel(), pos);
        }

        @Override
        protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
            BlockState next = super.updateShape(state, direction, neighbor, level, pos, neighborPos);
            return direction.getAxis() == Direction.Axis.Y ? fitted(next, level, pos) : next;
        }

        /** Pieces of one blade hide the ends where they meet; only the wide foot under a tip shows its rim. */
        @Override
        protected boolean skipRendering(BlockState state, BlockState neighbor, Direction side) {
            return side.getAxis() == Direction.Axis.Y && joins(state, neighbor) && !(side == Direction.UP && neighbor.getValue(PART) == Part.TIP && state.getValue(PART) != Part.SHOULDER);
        }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return state.getValue(PART).shape;
        }

        @Override
        protected BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        }

        @Override
        protected BlockState mirror(BlockState state, Mirror mirror) {
            return switch (mirror) {
                case NONE -> state;
                case LEFT_RIGHT -> toward(state, 4 - eighths(state));
                case FRONT_BACK -> toward(state, -eighths(state));
            };
        }
    }

    /**
     * A block of something round whose middle is a corner of blocks: the rim of a lake, a low island, the foot of a crystal. Its pieces go from due east of the middle to the
     * diagonal; turned and mirrored they make the whole circle. It lies on the course over the water and reaches down into it. A new piece beside another goes on round the
     * same middle. `block_meshes.round_piece` draws them.
     */
    public abstract static class Round extends Fitting {
        public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
        public static final BooleanProperty MIRRORED = BooleanProperty.create("mirrored");
        private static final int FINE = 4;           // squares along each side of a block
        private static final double SKIN = 1;        // pixels; floor over the water is drawn level with the floor beside it, but a body needs something to stand on
        private final Map<BlockState, VoxelShape> shapes;

        /** What lies less than so many blocks from the middle: open water, or something on which one stands so many pixels over the floor. */
        record Band(double until, boolean water, double top) {}

        static final class Circle {
            private final List<Band> bands;
            private final List<Spot> spots = new ArrayList<>();
            private final IntegerProperty piece;

            Circle(Band... bands) {
                this.bands = List.of(bands);
                int reach = (int) bands[bands.length - 2].until + 1;
                for (int south = 0; south < reach; south++) {
                    for (int east = reach - 1; east >= south; east--) {
                        Spot spot = new Spot(east, south);
                        Set<Band> seen = IntStream.range(0, FINE * FINE).mapToObj(i -> at(spot, i % FINE, i / FINE)).collect(Collectors.toSet());
                        double top = seen.iterator().next().top;
                        if (seen.size() > 1 || top > 0 && top < 16) {
                            spots.add(spot);
                        }
                    }
                }
                piece = IntegerProperty.create("piece", 0, spots.size() - 1);
            }

            private Band at(Spot spot, int column, int row) {
                double far = Math.hypot(spot.east + (column + 0.5) / FINE, spot.south + (row + 0.5) / FINE);
                return bands.stream().filter(band -> far < band.until).findFirst().orElseThrow();
            }

            private VoxelShape shape(Spot spot) {
                boolean wet = IntStream.range(0, FINE * FINE).anyMatch(i -> at(spot, i % FINE, i / FINE).water);
                VoxelShape shape = Shapes.empty();
                double size = 16.0 / FINE;
                for (int row = 0; row < FINE; row++) {
                    for (int from = 0, to; from < FINE; from = to) {
                        Band band = at(spot, from, row);
                        for (to = from + 1; to < FINE && at(spot, to, row) == band; ) {
                            to++;
                        }
                        if (!band.water && (wet || band.top > 0)) {
                            shape = Shapes.or(shape, box(from * size, 0, row * size, to * size, Math.max(SKIN, band.top), (row + 1) * size));
                        }
                    }
                }
                return shape.optimize();
            }
        }

        /** Blocks east and south of the middle. */
        private record Spot(int east, int south) {
            private Spot turned() {
                return new Spot(-south - 1, east);
            }
        }

        Round(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(MIRRORED, false).setValue(part(), 0));
            shapes = getShapeForEachState(state -> circle().shape(spot(state)));
        }

        /** The game asks for it before the fields of a block are set. */
        abstract Circle circle();

        @Override
        public final IntegerProperty part() {
            return circle().piece;
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(FACING, MIRRORED, part());
        }

        /** Where a piece lies from the middle. */
        private Spot spot(BlockState state) {
            List<Spot> spots = circle().spots;
            Spot spot = spots.get(state.getValue(part()));
            spot = state.getValue(MIRRORED) ? new Spot(-spot.east - 1, spot.south) : spot;
            for (Direction way = Direction.NORTH; way != state.getValue(FACING); way = way.getClockWise()) {
                spot = spot.turned();
            }
            return spot;
        }

        /** The piece beside another goes on with its circle, if the circle passes there; any other begins a new one round a middle in front of the player. */
        @Override
        protected BlockState placed(BlockPlaceContext context) {
            BlockPos pos = context.getClickedPos();
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockState beside = SubLevelAdapter.getNeighborState(context.getLevel(), pos, pos.relative(side));
                if (beside.is(this)) {
                    Spot spot = spot(beside), here = new Spot(spot.east - side.getStepX(), spot.south - side.getStepZ());
                    for (BlockState state : stateDefinition.getPossibleStates()) {
                        if (!state.getValue(WATERLOGGED) && spot(state).equals(here)) {
                            return state;
                        }
                    }
                }
            }
            return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getClockWise());
        }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return shapes.get(state);
        }

        @Override
        protected BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        }

        @Override
        protected BlockState mirror(BlockState state, Mirror mirror) {
            return mirror == Mirror.NONE ? state : state.setValue(FACING, mirror.mirror(state.getValue(FACING))).cycle(MIRRORED);
        }
    }

    /** Thin line of gold round a lake of 22 blocks, with the floor behind it. */
    public static final class RoundRim extends Round {
        private static final Circle CIRCLE = new Circle(new Band(11, true, 0), new Band(11.36, false, 1), new Band(99, false, 0));

        RoundRim(Properties properties) {
            super(properties);
        }

        @Override
        Circle circle() {
            return CIRCLE;
        }
    }

    /** Four low steps round an island of nine blocks; its top is one block over the floor. */
    public static final class RoundSteps extends Round {
        private static final Circle CIRCLE = new Circle(new Band(2.95, false, 16), new Band(3.45, false, 11), new Band(3.95, false, 6), new Band(4.45, false, 1), new Band(99, true, 0));

        RoundSteps(Properties properties) {
            super(properties);
        }

        @Override
        Circle circle() {
            return CIRCLE;
        }
    }

    /** A quarter of the flat stone in the water on which a crystal stands. */
    public static final class RoundFoot extends Round {
        private static final Circle CIRCLE = new Circle(new Band(0.8, false, 2), new Band(1.25, false, 1), new Band(99, true, 0));

        RoundFoot(Properties properties) {
            super(properties);
        }

        @Override
        Circle circle() {
            return CIRCLE;
        }
    }

    /** White gun barrel; `FACING` is the way it shoots. */
    public static final class Barrel extends Pointing {
        public static final EnumProperty<Part> PART = EnumProperty.create("part", Part.class);
        private static final Map<Direction, VoxelShape> SHAPES = Direction.stream().collect(Collectors.toMap(way -> way, way -> post(way, 12, 0, 16)));

        public enum Part implements StringRepresentable {
            TUBE("tube"), MUZZLE("muzzle");

            private final String id;

            Part(String id) {
                this.id = id;
            }

            @Override
            public String getSerializedName() {
                return id;
            }
        }

        Barrel(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(PART, Part.TUBE));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(PART);
        }

        @Override
        protected Property<?> part() {
            return PART;
        }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return SHAPES.get(state.getValue(FACING));
        }
    }

    /** Golden axle, or the drum around it, on which a large part swings. */
    public static final class Hinge extends Fitting {
        public static final EnumProperty<Direction.Axis> AXIS = BlockStateProperties.AXIS;
        public static final EnumProperty<Part> PART = EnumProperty.create("part", Part.class);

        public enum Part implements StringRepresentable {
            AXLE("axle", 6), DRUM("drum", 14);

            private final String id;
            private final int width;

            Part(String id, int width) {
                this.id = id;
                this.width = width;
            }

            @Override
            public String getSerializedName() {
                return id;
            }
        }

        Hinge(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(AXIS, Direction.Axis.Y).setValue(PART, Part.AXLE));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(AXIS, PART);
        }

        @Override
        protected Property<?> part() {
            return PART;
        }

        @Override
        protected BlockState placed(BlockPlaceContext context) {
            return defaultBlockState().setValue(AXIS, context.getClickedFace().getAxis());
        }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return post(Direction.fromAxisAndDirection(state.getValue(AXIS), Direction.AxisDirection.POSITIVE), state.getValue(PART).width, 0, 16);
        }

        @Override
        protected BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(AXIS, rotation.rotate(Direction.fromAxisAndDirection(state.getValue(AXIS), Direction.AxisDirection.POSITIVE)).getAxis());
        }
    }
}
