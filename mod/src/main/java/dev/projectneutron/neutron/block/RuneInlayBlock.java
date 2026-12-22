package dev.projectneutron.neutron.block;

import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;

/** One square of a large sign, or one piece of a glowing line. A new block is at rest, a dull red; a sneaking player with an empty hand changes its glow. */
public class RuneInlayBlock extends Block {
    public static final EnumProperty<Glow> GLOW = EnumProperty.create("glow", Glow.class);

    public enum Glow implements StringRepresentable {
        DARK("dark", 0), DULL("dull", 2), LIT("lit", 7);

        final int light;
        private final String id;

        Glow(String id, int light) {
            this.id = id;
            this.light = light;
        }

        @Override
        public String getSerializedName() {
            return id;
        }
    }

    RuneInlayBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(GLOW, Glow.DULL));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!player.isSecondaryUseActive() || !player.getMainHandItem().isEmpty() || !player.mayBuild()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            level.setBlock(pos, state.cycle(GLOW), Block.UPDATE_ALL);
            level.playSound(null, pos, SoundEvents.CHISELED_BOOKSHELF_INSERT, SoundSource.BLOCKS, 1, 0.7f);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(GLOW);
    }
}
