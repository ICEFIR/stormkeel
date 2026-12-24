package dev.projectneutron.neutron.block;

import com.simibubi.create.content.equipment.wrench.IWrenchable;
import dev.projectneutron.neutron.compat.Surroundings;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.TransparentBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Glass for those who keep watch, as hard as the white armour of the fae (`data_maps/block/armour.json`): deep blue from outside, and from within nothing of it is seen. Each of the four sides is an outer one or
 * not, as a block at a corner has two. Only outer sides are drawn, and those only from outside, so a band of it has no frame and no joint;
 * `VeilSteps` says how it goes round stepped corners.
 */
public final class VeilglassBlock extends TransparentBlock implements IWrenchable {
    public static final Map<Direction, BooleanProperty> OUTER = new EnumMap<>(Map.of(
        Direction.NORTH, BlockStateProperties.NORTH, Direction.EAST, BlockStateProperties.EAST, Direction.SOUTH, BlockStateProperties.SOUTH, Direction.WEST, BlockStateProperties.WEST));

    VeilglassBlock(Properties properties) {
        super(properties);
        registerDefaultState(outer(defaultBlockState(), side -> side == Direction.NORTH));
    }

    private static BlockState outer(BlockState state, Predicate<Direction> outer) {
        for (Map.Entry<Direction, BooleanProperty> side : OUTER.entrySet()) {
            state = state.setValue(side.getValue(), outer.test(side.getKey()));
        }
        return state;
    }

    private static VeilSteps.Piece piece(BlockGetter level, BlockPos pos, BlockState state) {
        if (state.getBlock() instanceof VeilglassBlock) {
            return VeilSteps.Piece.glass(OUTER.keySet().stream().filter(side -> state.getValue(OUTER.get(side))).collect(Collectors.toUnmodifiableSet()));
        }
        if (!state.canOcclude()) {
            return VeilSteps.Piece.AIR;
        }
        VoxelShape shape = state.getOcclusionShape(level, pos);   // a slab hides only what lies behind its full side
        return new VeilSteps.Piece(Set.of(), true, Direction.stream().filter(side -> Block.isFaceFull(shape, side)).collect(Collectors.toUnmodifiableSet()));
    }

    public static VeilSteps steps(BlockGetter level, BlockPos pos) {
        return new VeilSteps(at -> piece(level, at, Surroundings.state(level, pos, at)), pos);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        OUTER.values().forEach(builder::add);
    }

    /** Outside is where one looks, as one builds from the room, or where one stands when sneaking. Put against a piece of the same glass, it carries that one on. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        BlockState on = Surroundings.state(context.getLevel(), pos, pos.relative(context.getClickedFace().getOpposite()));
        if (on.is(this) && !context.replacingClickedOnBlock() && !context.isSecondaryUseActive()) {
            return on;
        }
        Direction look = context.getHorizontalDirection(), out = context.isSecondaryUseActive() ? look.getOpposite() : look;
        return outer(defaultBlockState(), side -> side == out);
    }

    /** On a side: makes it an outer one or no longer, but the last one stays. From above or below, where all sides can be reached from within: turns the block. */
    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        Direction side = context.getClickedFace();
        BlockState now = side.getAxis().isVertical() ? rotate(state, Rotation.CLOCKWISE_90) : state.cycle(OUTER.get(side));
        if (OUTER.values().stream().noneMatch(now::getValue)) {
            return InteractionResult.PASS;
        }
        Level level = context.getLevel();
        if (!level.isClientSide) {
            level.setBlock(context.getClickedPos(), now, Block.UPDATE_ALL);
            IWrenchable.playRotateSound(level, context.getClickedPos());
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> lines, TooltipFlag flag) {
        lines.add(Component.translatable(getDescriptionId() + ".about").withStyle(ChatFormatting.GRAY));
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return true;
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
        BlockState out = state;
        for (Map.Entry<Direction, BooleanProperty> side : OUTER.entrySet()) {
            out = out.setValue(OUTER.get(turn.apply(side.getKey())), state.getValue(side.getValue()));
        }
        return out;
    }
}
