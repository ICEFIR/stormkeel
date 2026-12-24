package dev.projectneutron.neutron.dwarven;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.block.StandingBlock;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;

/** What somebody has brought from home, by the bed. One block for all twelve things; an empty hand takes the next one. */
public final class KeepsakeBlock extends StandingBlock {
    public enum Thing implements StringRepresentable {
        TOY_SHIP, CAP, PIPE, BOOK, CANDLE, BOOTS, MUG, GEAR, BEAR, HORN, STONE, COMB;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public static final EnumProperty<Thing> THING = EnumProperty.create("thing", Thing.class);

    KeepsakeBlock(Properties properties) {
        super(box(3, 0, 3, 13, 10, 13), properties);
        registerDefaultState(defaultBlockState().setValue(THING, Thing.TOY_SHIP));
    }

    /** Only the candle and the lamp of the cap shine, and only a little. */
    static int light(BlockState state) {
        return switch (state.getValue(THING)) {
            case CANDLE -> 5;
            case CAP -> 3;
            default -> 0;
        };
    }

    @Override
    protected MapCodec<KeepsakeBlock> codec() {
        return simpleCodec(KeepsakeBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(THING);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return Looks.next(state, THING, level, pos, player);
    }
}
