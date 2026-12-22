package dev.projectneutron.neutron.block;

import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;

/** Dark pane with two small lights, upright or slanted. A sneaking player with an empty hand changes their color. */
public class GalleryWindow extends Block {
    public static final EnumProperty<Lights> LIGHTS = EnumProperty.create("lights", Lights.class);

    public enum Lights implements StringRepresentable {
        WHITE("white"), BLUE("blue"), AMBER("amber");

        private final String id;

        Lights(String id) {
            this.id = id;
        }

        @Override
        public String getSerializedName() {
            return id;
        }
    }

    GalleryWindow(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(LIGHTS, Lights.WHITE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(LIGHTS);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return nextLights(state, level, pos, player);
    }

    private static InteractionResult nextLights(BlockState state, Level level, BlockPos pos, Player player) {
        if (!player.isSecondaryUseActive() || !player.getMainHandItem().isEmpty() || !player.mayBuild()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            level.setBlock(pos, state.cycle(LIGHTS), Block.UPDATE_ALL);
            level.playSound(null, pos, SoundEvents.CHISELED_BOOKSHELF_INSERT, SoundSource.BLOCKS, 1, 0.7f);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** In a slanted band the upper row starts white and the lower row blue. */
    public static class Slope extends SlopeBlock {
        Slope(Properties properties) {
            super(Pitch.STEEP, properties);
            registerDefaultState(defaultBlockState().setValue(LIGHTS, Lights.BLUE));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(LIGHTS);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            BlockState state = super.getStateForPlacement(context);
            return state.setValue(LIGHTS, state.getValue(HALF) == DoubleBlockHalf.UPPER ? Lights.WHITE : Lights.BLUE);
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            return nextLights(state, level, pos, player);
        }
    }
}
