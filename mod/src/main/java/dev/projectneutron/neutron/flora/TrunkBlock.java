package dev.projectneutron.neutron.flora;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.block.ByHand;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * A slim trunk that bends. A piece finds its form from where it is put, and sneaking with an empty hand changes it. A leaning piece ends at the upper edge of its block,
 * on the side it looks at; the next one lands diagonally above it, and the item puts it there by itself.
 */
public class TrunkBlock extends HorizontalDirectionalBlock {
    public enum Form implements StringRepresentable {
        FOOT, STRAIGHT, SLIM, LEAN, LAND, FORK, BRANCH;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private static final MapCodec<TrunkBlock> CODEC = simpleCodec(TrunkBlock::new);
    public static final EnumProperty<Form> FORM = EnumProperty.create("form", Form.class);
    private static final VoxelShape POST = box(4, 0, 4, 12, 16, 12);
    /** To the east; each in two steps, so that one bumps into the wood and not into the air beside it. */
    private static final double[][] LEAN = {{4.5, 0, 4.5, 13.5, 8, 11.5}, {7.5, 8, 4.5, 16, 16, 11.5}}, LAND = {{0, 0, 4.5, 6.5, 8, 11.5}, {0.5, 8, 4.5, 11.5, 16, 11.5}}, BRANCH = {{0, 3, 5.5, 8, 10, 10.5}, {8, 6, 5.5, 16, 14, 10.5}},
        FORK = {{4.5, 0, 4.5, 11.5, 9, 11.5}, {0, 8, 5.5, 16, 16, 10.5}};

    TrunkBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.EAST).setValue(FORM, Form.STRAIGHT));
    }

    @Override
    protected MapCodec<TrunkBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, FORM);
    }

    private static boolean leans(BlockState state, Direction way) {
        return state.getBlock() instanceof TrunkBlock && state.getValue(FORM) == Form.LEAN && state.getValue(FACING) == way;
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        for (Direction way : Direction.Plane.HORIZONTAL) {
            if (leans(SubLevelAdapter.getNeighborState(level, pos, pos.below().relative(way.getOpposite())), way)) {
                return defaultBlockState().setValue(FACING, way).setValue(FORM, Form.LAND);
            }
        }
        Direction side = context.getClickedFace();
        BlockState at = SubLevelAdapter.getNeighborState(level, pos, pos.relative(side.getOpposite()));
        if (side.getAxis().isHorizontal() && at.getBlock() instanceof TrunkBlock) {
            return defaultBlockState().setValue(FACING, side).setValue(FORM, Form.BRANCH);
        }
        BlockState below = SubLevelAdapter.getNeighborState(level, pos, pos.below());
        boolean grounded = !(below.getBlock() instanceof TrunkBlock || below.getBlock() instanceof ShelfBlock) && below.isFaceSturdy(level, pos.below(), Direction.UP);
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getClockWise()).setValue(FORM, grounded ? Form.FOOT : Form.STRAIGHT);
    }

    /** Goes through the forms; once round, it looks to the next side. */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        BlockState next = state.cycle(FORM);
        if (next.getValue(FORM) == Form.FOOT) {
            next = next.setValue(FACING, state.getValue(FACING).getClockWise());
        }
        return ByHand.change(next, level, pos, player, SoundEvents.CHERRY_WOOD_PLACE, 0.7f, 1.1f);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.setValue(FACING, mirror.mirror(state.getValue(FACING)));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES[state.getValue(FORM).ordinal()][state.getValue(FACING).get2DDataValue()];
    }

    private static final VoxelShape[][] SHAPES = new VoxelShape[Form.values().length][4];

    static {
        for (Form form : Form.values()) {
            for (Direction way : Direction.Plane.HORIZONTAL) {
                double[][] boxes = switch (form) {
                    case LEAN -> LEAN;
                    case LAND -> LAND;
                    case BRANCH -> BRANCH;
                    case FORK -> FORK;
                    default -> null;
                };
                SHAPES[form.ordinal()][way.get2DDataValue()] = boxes == null ? POST : Shapes.or(BoughBlock.bent(boxes[0], way), BoughBlock.bent(boxes[1], way));
            }
        }
    }

    /** On a leaning piece it goes to where that one leads. */
    static final class Item extends BlockItem {
        Item(Block trunk, Properties properties) {
            super(trunk, properties);
        }

        @Override
        public @Nullable BlockPlaceContext updatePlacementContext(BlockPlaceContext context) {
            BlockPos clicked = context.replacingClickedOnBlock() ? context.getClickedPos() : context.getClickedPos().relative(context.getClickedFace().getOpposite());
            BlockState state = SubLevelAdapter.getNeighborState(context.getLevel(), clicked, clicked);
            if (state.getBlock() instanceof TrunkBlock && state.getValue(FORM) == Form.LEAN) {
                Direction way = state.getValue(FACING);
                if (context.getClickedFace() == Direction.UP || context.getClickedFace() == way) {
                    BlockPlaceContext led = BlockPlaceContext.at(context, clicked.above().relative(way), way.getOpposite());
                    return led.replacingClickedOnBlock() ? led : null;   // no room there: it would fall back to another place, whatever stands in that
                }
            }
            return context;
        }
    }
}
