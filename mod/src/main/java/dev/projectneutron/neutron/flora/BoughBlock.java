package dev.projectneutron.neutron.flora;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The trunk of a small fae tree. Stacked, it grows thinner towards the top and bends once, to the side it looks at; it spreads roots on the ground and reaches out an
 * arm to every crown beside it.
 */
public class BoughBlock extends HorizontalDirectionalBlock {
    public enum Girth implements StringRepresentable {
        THIN, MIDDLE, THICK;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public enum Arm implements StringRepresentable {
        NONE, LOW, HIGH;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private static final MapCodec<BoughBlock> CODEC = simpleCodec(BoughBlock::new);
    public static final EnumProperty<Girth> GIRTH = EnumProperty.create("girth", Girth.class);
    public static final BooleanProperty ROOTS = BooleanProperty.create("roots");
    public static final Map<Direction, EnumProperty<Arm>> ARMS = Map.of(
        Direction.NORTH, EnumProperty.create("north", Arm.class), Direction.EAST, EnumProperty.create("east", Arm.class),
        Direction.SOUTH, EnumProperty.create("south", Arm.class), Direction.WEST, EnumProperty.create("west", Arm.class));
    private static final VoxelShape THICK = box(4, 0, 4, 12, 16, 12);
    /** Of a trunk that bends to the east. */
    private static final double[] MIDDLE = {5, 0, 4.5, 13, 16, 11}, THIN = {8.5, 0, 6, 12.5, 16, 10};

    BoughBlock(Properties properties) {
        super(properties);
        BlockState state = defaultBlockState().setValue(FACING, Direction.EAST).setValue(GIRTH, Girth.THIN).setValue(ROOTS, false);
        for (EnumProperty<Arm> arm : ARMS.values()) {
            state = state.setValue(arm, Arm.NONE);
        }
        registerDefaultState(state);
    }

    @Override
    protected MapCodec<BoughBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, GIRTH, ROOTS);
        ARMS.values().forEach(builder::add);
    }

    /** A trunk follows the bend of the piece it is put on or under; a new one bends to the player's right. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        BlockState state = defaultBlockState().setValue(FACING, context.getHorizontalDirection().getClockWise());
        for (Direction way : new Direction[] {Direction.UP, Direction.DOWN}) {
            BlockState next = SubLevelAdapter.getNeighborState(level, pos, pos.relative(way));
            state = next.is(this) ? state.setValue(FACING, next.getValue(FACING)) : state;
        }
        for (Direction way : Direction.values()) {
            state = joined(state, way, SubLevelAdapter.getNeighborState(level, pos, pos.relative(way)), level, pos.relative(way));
        }
        return girded(state, SubLevelAdapter.getNeighborState(level, pos, pos.above()));
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction way, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return girded(joined(state, way, neighbor, level, neighborPos), SubLevelAdapter.getNeighborState(level, pos, pos.above()));
    }

    private BlockState joined(BlockState state, Direction way, BlockState neighbor, BlockGetter level, BlockPos neighborPos) {
        if (way == Direction.DOWN) {
            return state.setValue(ROOTS, !neighbor.is(this) && !(neighbor.getBlock() instanceof CrownBlock) && neighbor.isFaceSturdy(level, neighborPos, Direction.UP));
        }
        if (way == Direction.UP) {
            return state;
        }
        return state.setValue(ARMS.get(way), !(neighbor.getBlock() instanceof CrownBlock) ? Arm.NONE : switch (neighbor.getValue(CrownBlock.PLACE)) {
            case HANGING -> Arm.LOW;
            case RAISED -> Arm.HIGH;
            case SEATED -> Arm.NONE;
        });
    }

    /** The topmost piece is thin, the one below it leads over to the thick ones, and what stands on the ground is always thick. */
    private BlockState girded(BlockState state, BlockState above) {
        Girth girth = state.getValue(ROOTS) ? Girth.THICK : !above.is(this) ? Girth.THIN : above.getValue(GIRTH) == Girth.THIN ? Girth.MIDDLE : Girth.THICK;
        return state.setValue(GIRTH, girth);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        BlockState turned = super.rotate(state, rotation);
        for (Direction way : ARMS.keySet()) {
            turned = turned.setValue(ARMS.get(rotation.rotate(way)), state.getValue(ARMS.get(way)));
        }
        return turned;
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        BlockState turned = state.setValue(FACING, mirror.mirror(state.getValue(FACING)));
        for (Direction way : ARMS.keySet()) {
            turned = turned.setValue(ARMS.get(mirror.mirror(way)), state.getValue(ARMS.get(way)));
        }
        return turned;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(GIRTH) == Girth.THICK ? THICK : bent(state.getValue(GIRTH) == Girth.MIDDLE ? MIDDLE : THIN, state.getValue(FACING));
    }

    private static VoxelShape bent(double[] b, Direction way) {
        return switch (way) {
            case SOUTH -> box(16 - b[5], b[1], b[0], 16 - b[2], b[4], b[3]);
            case WEST -> box(16 - b[3], b[1], 16 - b[5], 16 - b[0], b[4], 16 - b[2]);
            case NORTH -> box(b[2], b[1], 16 - b[3], b[5], b[4], 16 - b[0]);
            default -> box(b[0], b[1], b[2], b[3], b[4], b[5]);
        };
    }
}
