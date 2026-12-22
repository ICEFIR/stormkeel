package dev.projectneutron.neutron.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.FrontAndTop;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;

import java.util.Locale;

/** Iron plate with one of the eight signs of the dwarves. It faces the player who places it. An empty hand picks the next sign, and lights it or puts it out when sneaking. */
public class RunePlateBlock extends Block {
    /** The side that shows the sign, and where the sign's head points. */
    public static final EnumProperty<FrontAndTop> ORIENTATION = BlockStateProperties.ORIENTATION;
    public static final EnumProperty<Sign> SIGN = EnumProperty.create("sign", Sign.class);
    public static final BooleanProperty LIT = BlockStateProperties.LIT;

    public enum Sign implements StringRepresentable {
        FLAME, HELM, SHIELD, KEEP, GEAR, MOUNTAIN, PICKAXE, BELL;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    RunePlateBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(ORIENTATION, FrontAndTop.NORTH_UP).setValue(SIGN, Sign.FLAME).setValue(LIT, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(ORIENTATION, SIGN, LIT);
    }

    /** On a floor or ceiling, too, the sign stands upright for the player. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction front = context.getNearestLookingDirection().getOpposite();
        Direction ahead = context.getHorizontalDirection();
        Direction head = front == Direction.UP ? ahead : front == Direction.DOWN ? ahead.getOpposite() : Direction.UP;
        return defaultBlockState().setValue(ORIENTATION, FrontAndTop.fromFrontAndTop(front, head));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!player.getMainHandItem().isEmpty() || !player.mayBuild()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            level.setBlock(pos, player.isSecondaryUseActive() ? state.cycle(LIT) : state.cycle(SIGN), Block.UPDATE_ALL);
            level.playSound(null, pos, SoundEvents.CHISELED_BOOKSHELF_INSERT, SoundSource.BLOCKS, 1, 0.7f);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(ORIENTATION, rotation.rotation().rotate(state.getValue(ORIENTATION)));
    }

    /** Moves the plate to the other side; the sign itself is never drawn mirrored. */
    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        FrontAndTop now = state.getValue(ORIENTATION);
        return state.setValue(ORIENTATION, FrontAndTop.fromFrontAndTop(mirror.mirror(now.front()), mirror.mirror(now.top())));
    }
}
