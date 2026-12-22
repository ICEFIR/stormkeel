package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.api.schematic.requirement.SpecialBlockItemRequirement;
import com.simibubi.create.content.schematics.requirement.ItemRequirement;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * Clock of three by three blocks. All nine carry the time; the middle one carries the item and the light.
 *
 * It stands whole or not at all: one part that goes takes the others along, and a part that finds itself without them goes too.
 */
public class GreatClockBlock extends ClockFaceBlock implements SpecialBlockItemRequirement {
    /** From the upper left, as one looks at the clock, to the lower right; 4 is the middle. */
    public static final IntegerProperty PART = IntegerProperty.create("part", 0, 8);
    public static final int MIDDLE = 4;
    private static final MapCodec<GreatClockBlock> CODEC = simpleCodec(GreatClockBlock::new);
    private static final Map<Direction, VoxelShape[]> SHAPES = shapes();

    GreatClockBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(PART, MIDDLE));
    }

    @Override
    protected MapCodec<GreatClockBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(PART);
    }

    /** Steps from the middle to the right and up. */
    private static int column(int part) {
        return part % 3 - 1;
    }

    private static int row(int part) {
        return 1 - part / 3;
    }

    /** Where another part of the clock is that has `state` at `pos`. */
    public static BlockPos at(BlockPos pos, BlockState state, int part) {
        Direction facing = state.getValue(FACING);
        return pos.relative(right(facing), column(part) - column(state.getValue(PART))).relative(top(facing), row(part) - row(state.getValue(PART)));
    }

    private boolean isPart(BlockState there, BlockState state, int part) {
        return there.is(this) && there.getValue(FACING) == state.getValue(FACING) && there.getValue(PART) == part;
    }

    private boolean isWhole(Level level, BlockPos pos, BlockState state) {
        for (int part : PART.getPossibleValues()) {
            BlockPos cell = at(pos, state, part);
            if (!isPart(SubLevelAdapter.getNeighborState(level, pos, cell), state, part)) {
                return false;
            }
        }
        return true;
    }

    // --- Placing ---------------------------------------------------------------------------------------

    /** The middle goes where one clicks; on a floor or a ceiling, the edge does. All nine spaces must be free, inside the world and open to this player. */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = super.getStateForPlacement(context).setValue(PART, switch (context.getClickedFace()) {
            case UP -> 7;
            case DOWN -> 1;
            default -> MIDDLE;
        });
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        for (int part : PART.getPossibleValues()) {
            BlockPos cell = at(pos, state, part);
            boolean open = !level.isOutsideBuildHeight(cell) && level.getWorldBorder().isWithinBounds(cell) && (context.getPlayer() == null || level.mayInteract(context.getPlayer(), cell));
            BlockState there = SubLevelAdapter.getNeighborState(level, pos, cell);   // void air is where a ship's own space ends
            if (!open || there.is(Blocks.VOID_AIR) || !there.canBeReplaced(BlockPlaceContext.at(context, cell, context.getClickedFace()))) {
                return null;
            }
        }
        return state;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        if (level.isClientSide) {
            return;
        }
        for (int part : PART.getPossibleValues()) {
            if (part != state.getValue(PART)) {
                BlockPos cell = at(pos, state, part);
                level.setBlock(cell, state.setValue(PART, part).setValue(WATERLOGGED, SubLevelAdapter.getNeighborState(level, pos, cell).getFluidState().is(Fluids.WATER)), UPDATE_ALL);
            }
        }
    }

    @Override
    void set(Level level, BlockPos pos, BlockState state) {
        for (int part : PART.getPossibleValues()) {
            BlockPos cell = at(pos, state, part);
            BlockState there = SubLevelAdapter.getNeighborState(level, pos, cell);
            if (isPart(there, state, part)) {
                level.setBlock(cell, there.setValue(HOUR, state.getValue(HOUR)).setValue(QUARTER, state.getValue(QUARTER)), UPDATE_ALL);
            }
        }
    }

    // --- Going -----------------------------------------------------------------------------------------

    /** Whoever gets no item from the block he breaks must not get it from the middle either. */
    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide && state.getValue(PART) != MIDDLE && (player.isCreative() || !player.hasCorrectToolForDrops(state, level, pos))) {
            BlockPos middle = at(pos, state, MIDDLE);
            BlockState there = SubLevelAdapter.getNeighborState(level, pos, middle);
            if (isPart(there, state, MIDDLE)) {
                level.setBlock(middle, there.getFluidState().createLegacyBlock(), UPDATE_ALL | UPDATE_SUPPRESS_DROPS);
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    /** Takes the other parts along; only the middle drops anything. A contraption lifts all nine one by one, and then nothing breaks. */
    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moved) {
        super.onRemove(state, level, pos, next, moved);
        if (level.isClientSide || moved || next.is(this)) {
            return;
        }
        for (int part : PART.getPossibleValues()) {
            BlockPos cell = at(pos, state, part);
            if (!cell.equals(pos) && isPart(SubLevelAdapter.getNeighborState(level, pos, cell), state, part)) {
                level.destroyBlock(cell, part == MIDDLE);
            }
        }
    }

    /** A structure, a contraption or a command may bring only some of the parts; so each looks once when all are in place. */
    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moved) {
        if (!old.is(this)) {
            level.scheduleTick(pos, this, 1);
        }
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        level.scheduleTick(pos, this, 1);
        return super.updateShape(state, direction, neighbor, level, pos, neighborPos);
    }

    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!isWhole(level, pos, state)) {
            level.destroyBlock(pos, true);
        }
    }

    // --- Moving ----------------------------------------------------------------------------------------

    @Override
    boolean belongsTo(Level level, BlockPos pos, BlockState state, Direction way) {
        if (super.belongsTo(level, pos, state, way)) {
            return true;
        }
        BlockPos beside = pos.relative(way);
        for (int part : PART.getPossibleValues()) {
            if (at(pos, state, part).equals(beside)) {
                return isPart(SubLevelAdapter.getNeighborState(level, pos, beside), state, part);
            }
        }
        return false;
    }

    /** Each part turns to the place in the clock where its block goes. */
    @Override
    BlockState turned(BlockState state, UnaryOperator<Direction> turn) {
        BlockState out = super.turned(state, turn);
        Direction from = state.getValue(FACING), to = out.getValue(FACING);
        BlockPos step = BlockPos.ZERO.relative(turn.apply(right(from)), column(state.getValue(PART))).relative(turn.apply(top(from)), row(state.getValue(PART)));
        return out.setValue(PART, 4 + along(step, right(to)) - 3 * along(step, top(to)));
    }

    private static int along(BlockPos step, Direction way) {
        return step.getX() * way.getStepX() + step.getY() * way.getStepY() + step.getZ() * way.getStepZ();
    }

    /** A schematic cannon places block by block and pays for each; a clock can only be put up by hand. */
    @Override
    public ItemRequirement getRequiredItems(BlockState state, @Nullable BlockEntity entity) {
        return ItemRequirement.INVALID;
    }

    // --- Form ------------------------------------------------------------------------------------------

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING))[state.getValue(PART)];
    }

    /** The slice of the eight-sided face in each space; its slanted sides in steps of four pixels. */
    private static Map<Direction, VoxelShape[]> shapes() {
        double wide = 23.5, sum = wide * Math.sqrt(2);   // from the middle to a flat side, and across plus up along a slanted one, in pixels
        Map<Direction, VoxelShape[]> out = new EnumMap<>(Direction.class);
        for (Direction facing : Direction.values()) {
            VoxelShape[] shapes = new VoxelShape[9];
            for (int part = 0; part < 9; part++) {
                VoxelShape shape = Shapes.empty();
                for (int x = 0; x < 16; x += 4) {
                    double left = 16 * column(part) - 8 + x, bottom = 16 * row(part) - 8;
                    double far = Math.max(Math.abs(left), Math.abs(left + 4));   // the outer edge of this strip
                    double half = Math.min(wide, sum - Math.min(far, wide));
                    double from = Math.max(left, -wide), to = Math.min(left + 4, wide), low = Math.max(bottom, -half), high = Math.min(bottom + 16, half);
                    if (low < high) {
                        shape = Shapes.or(shape, against(facing, from - left + x, low - bottom, to - left + x, high - bottom, 6));
                    }
                }
                shapes[part] = shape.optimize();
            }
            out.put(facing, shapes);
        }
        return out;
    }
}
