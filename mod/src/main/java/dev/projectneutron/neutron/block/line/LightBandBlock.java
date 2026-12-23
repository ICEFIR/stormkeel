package dev.projectneutron.neutron.block.line;

import dev.projectneutron.neutron.block.ByHand;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;

/** Even line of blue light, narrow on a pale rail or half a block wide without one, from unlit to full in six levels, so that a long one can fade. A sneaking player with an empty hand changes those of one piece. */
public class LightBandBlock extends SurfaceLine {
    /** How bright it looks, and the light it gives with it: 0 unlit, 5 full. */
    public static final IntegerProperty GLOW = IntegerProperty.create("glow", 0, 5);
    private static final int[] LIGHT = {0, 2, 4, 6, 8, 10};

    /** Bands of one `family` join; `width` and `height` in sixteenths. */
    public LightBandBlock(String family, double width, double height, Properties properties) {
        super(family, width, height, properties.lightLevel(state -> LIGHT[state.getValue(GLOW)]));
        registerDefaultState(defaultBlockState().setValue(GLOW, 5));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(GLOW);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return ByHand.cycle(state, GLOW, level, pos, player, SoundEvents.CHISELED_BOOKSHELF_INSERT, 1, 1.4f);
    }

    /** Half a band, for a line exactly between two rows of blocks. */
    public static class Half extends SurfaceLine.Half {
        public Half(Properties properties) {
            super("blue_light_band", 6, 2, properties.lightLevel(state -> LIGHT[state.getValue(GLOW)]));
            registerDefaultState(defaultBlockState().setValue(GLOW, 5));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(GLOW);
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            return ByHand.cycle(state, GLOW, level, pos, player, SoundEvents.CHISELED_BOOKSHELF_INSERT, 1, 1.4f);
        }
    }
}
