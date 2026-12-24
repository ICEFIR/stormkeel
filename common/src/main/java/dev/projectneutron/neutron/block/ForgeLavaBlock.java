package dev.projectneutron.neutron.block;

import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;

/** Lava of a ship's forge that stays where it is put: it neither flows nor sets fire, but burns who walks on it, as magma does. A sneaking player with an empty hand lets it cool. */
public class ForgeLavaBlock extends Block {
    public static final EnumProperty<Crust> CRUST = EnumProperty.create("crust", Crust.class);

    public enum Crust implements StringRepresentable {
        LAKE("lake", 15), RIM("rim", 10), SET("set", 3), FURNACE("furnace", 15), BLAZE("blaze", 15);

        final int light;
        private final String id;

        Crust(String id, int light) {
            this.id = id;
            this.light = light;
        }

        /** Lava that lies open: not set, nor the fire behind a window. */
        boolean isOpen() {
            return this == LAKE || this == RIM;
        }

        @Override
        public String getSerializedName() {
            return id;
        }
    }

    ForgeLavaBlock(Properties properties) {
        super(properties.lightLevel(state -> state.getValue(CRUST).light));
        registerDefaultState(defaultBlockState().setValue(CRUST, Crust.LAKE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(CRUST);
    }

    /** A crust that has set can be walked on. */
    @Override
    public void stepOn(Level level, BlockPos pos, BlockState state, Entity entity) {
        if (state.getValue(CRUST) != Crust.SET) {
            burn(level, entity);
        }
        super.stepOn(level, pos, state, entity);
    }

    /** As much as magma burns; sneaking and fire resistance protect. */
    static void burn(Level level, Entity entity) {
        if (!entity.isSteppingCarefully() && entity instanceof LivingEntity) {
            entity.hurt(level.damageSources().hotFloor(), 1);
        }
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!player.isSecondaryUseActive() || !player.getMainHandItem().isEmpty() || !player.mayBuild()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            level.setBlock(pos, state.cycle(CRUST), Block.UPDATE_ALL);
            level.playSound(null, pos, SoundEvents.LAVA_EXTINGUISH, SoundSource.BLOCKS, 0.4f, 1.2f);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
