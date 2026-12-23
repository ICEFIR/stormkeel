package dev.projectneutron.neutron.flora;

import dev.projectneutron.neutron.block.ByHand;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.PlaceOnWaterBlockItem;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.WaterlilyBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.pattern.BlockInWorld;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A lily on still water. Sneaking with an empty hand turns the open flower into a bud, a bare pad and back. */
public class FaeLilyBlock extends WaterlilyBlock implements GrowsMore {
    public enum Form implements StringRepresentable {
        BLOOM, BUD, PAD;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Put on the water one looks at. The game's own item forgets to ask there whether a player in adventure mode may build. */
    static final class Item extends PlaceOnWaterBlockItem {
        Item(Block lily, Properties properties) {
            super(lily, properties);
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            ItemStack stack = player.getItemInHand(hand);
            BlockPos water = getPlayerPOVHitResult(level, player, ClipContext.Fluid.SOURCE_ONLY).getBlockPos();
            if (!player.mayBuild() && !stack.canPlaceOnBlockInAdventureMode(new BlockInWorld(level, water, false))) {
                return InteractionResultHolder.pass(stack);
            }
            return super.use(level, player, hand);
        }
    }

    public static final EnumProperty<Form> FORM = EnumProperty.create("form", Form.class);
    private static final VoxelShape PAD = box(1, 0, 1, 15, 1.5, 15), OPEN = box(1, 0, 1, 15, 8, 15), CLOSED = box(3, 0, 3, 13, 15, 13);
    private final FaeFlora.Row row;

    FaeLilyBlock(FaeFlora.Row row, Properties properties) {
        super(properties);
        this.row = row;
        registerDefaultState(defaultBlockState().setValue(FORM, Form.BLOOM));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FORM);
    }

    @Override
    protected boolean mayPlaceOn(BlockState water, BlockGetter level, BlockPos pos) {
        return super.mayPlaceOn(water, level, pos) || water.is(row.ground()) && level.getFluidState(pos.above()).isEmpty();
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return ByHand.cycle(state, FORM, level, pos, player, SoundEvents.BIG_DRIPLEAF_PLACE, 0.7f, 1.2f);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return switch (state.getValue(FORM)) {
            case BLOOM -> OPEN;
            case BUD -> CLOSED;
            case PAD -> PAD;
        };
    }
}
