package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;

/** What a crew cuts into a wooden wall in idle hours. Sneaking with an empty hand picks another carving. */
public class WoodCarvingBlock extends WallSignBlock {
    public static final EnumProperty<Carving> CARVING = EnumProperty.create("carving", Carving.class);
    private static final MapCodec<WoodCarvingBlock> CODEC = simpleCodec(WoodCarvingBlock::new);

    public enum Carving implements StringRepresentable {
        SHIP("ship"), TALLY("tally"), NAMES("names");

        private final String name;

        Carving(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    WoodCarvingBlock(Properties properties) {
        super(0.5, properties);
        registerDefaultState(defaultBlockState().setValue(CARVING, Carving.SHIP));
    }

    @Override
    protected MapCodec<WoodCarvingBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(CARVING);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return ByHand.cycle(state, CARVING, level, pos, player, SoundEvents.AXE_STRIP, 0.6f, 1.3f);
    }
}
