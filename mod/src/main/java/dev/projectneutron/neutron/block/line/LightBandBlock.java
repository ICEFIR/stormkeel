package dev.projectneutron.neutron.block.line;

import dev.projectneutron.neutron.block.ByHand;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Even line of light, narrow on a pale rail, or without one narrow or half a block wide, from unlit to full in six levels, so that a long one can fade. A
 * sneaking player with an empty hand changes the level of one piece. It is blue; yellow dye makes a piece gold, and blue dye makes it blue again.
 */
public class LightBandBlock extends SurfaceLine {
    /** How bright it looks, and the light it gives with it: 0 unlit, 5 full. */
    public static final IntegerProperty GLOW = IntegerProperty.create("glow", 0, 5);
    private static final int[] LIGHT = {0, 2, 4, 6, 8, 10};

    public enum Tint implements StringRepresentable {
        BLUE, GOLD;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public static final EnumProperty<Tint> COLOR = EnumProperty.create("color", Tint.class);

    private static ItemInteractionResult dye(ItemStack held, BlockState state, Level level, BlockPos pos, Player player) {
        Tint wanted = held.is(Items.YELLOW_DYE) ? Tint.GOLD : held.is(Items.BLUE_DYE) ? Tint.BLUE : null;
        if (wanted == null || wanted == state.getValue(COLOR) || !player.mayBuild()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (!level.isClientSide) {
            level.setBlock(pos, state.setValue(COLOR, wanted), Block.UPDATE_ALL);
            level.playSound(null, pos, SoundEvents.DYE_USE, SoundSource.BLOCKS, 1, 1);
            held.consume(1, player);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    /** Bands of one `family` join; `width` and `height` in sixteenths. */
    public LightBandBlock(String family, double width, double height, Properties properties) {
        super(family, width, height, properties.lightLevel(state -> LIGHT[state.getValue(GLOW)]));
        registerDefaultState(defaultBlockState().setValue(GLOW, 5).setValue(COLOR, Tint.BLUE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(GLOW, COLOR);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return ByHand.cycle(state, GLOW, level, pos, player, SoundEvents.CHISELED_BOOKSHELF_INSERT, 1, 1.4f);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack held, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        return dye(held, state, level, pos, player);
    }

    /** Half a band, for a line exactly between two rows of blocks. */
    public static class Half extends SurfaceLine.Half {
        public Half(Properties properties) {
            super("blue_light_band", 6, 2, properties.lightLevel(state -> LIGHT[state.getValue(GLOW)]));
            registerDefaultState(defaultBlockState().setValue(GLOW, 5).setValue(COLOR, Tint.BLUE));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(GLOW, COLOR);
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            return ByHand.cycle(state, GLOW, level, pos, player, SoundEvents.CHISELED_BOOKSHELF_INSERT, 1, 1.4f);
        }

        @Override
        protected ItemInteractionResult useItemOn(ItemStack held, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
            return dye(held, state, level, pos, player);
        }
    }
}
