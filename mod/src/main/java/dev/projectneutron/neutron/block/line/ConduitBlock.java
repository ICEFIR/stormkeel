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

/** Thin crystal line on a dark bed, with four levels of light. A sneaking player with an empty hand changes those of one piece. */
public class ConduitBlock extends SurfaceLine {
    /** How brightly the crystal shines: 0 dark, 3 full. */
    public static final IntegerProperty GLOW = IntegerProperty.create("glow", 0, 3);
    private static final int[] LIGHT = {0, 3, 6, 10};
    private static final String FAMILY = "crystal_conduit";

    public ConduitBlock(Properties properties) {
        super(FAMILY, 12, 3, properties.lightLevel(state -> LIGHT[state.getValue(GLOW)]));
        registerDefaultState(defaultBlockState().setValue(GLOW, 2));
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

    /** Half a conduit, for a line exactly between two rows of blocks. */
    public static class Half extends SurfaceLine.Half {
        public Half(Properties properties) {
            super(FAMILY, 12, 3, properties.lightLevel(state -> LIGHT[state.getValue(GLOW)]));
            registerDefaultState(defaultBlockState().setValue(GLOW, 2));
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
