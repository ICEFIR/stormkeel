package dev.projectneutron.neutron.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Locale;

/** Rope mesh with cork floats. It hangs on a wall or from a ceiling and lies in a heap on a floor; sneak with an empty hand to change the form. */
public class FishingNetBlock extends OrnamentBlock {
    public static final EnumProperty<Form> FORM = EnumProperty.create("form", Form.class);
    private static final MapCodec<FishingNetBlock> CODEC = simpleCodec(FishingNetBlock::new);

    public enum Form implements StringRepresentable {
        /** A sheet close to the wall behind it. */
        WALL,
        /** A sheet across the middle of the space. */
        HANGING,
        /** Thrown over the block below, falling down the side it faces. */
        DRAPED,
        HEAP;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    FishingNetBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FORM, Form.HEAP));
    }

    @Override
    protected MapCodec<FishingNetBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(FORM);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return super.getStateForPlacement(context).setValue(FORM, switch (context.getClickedFace()) {
            case UP -> Form.HEAP;
            case DOWN -> Form.HANGING;
            default -> Form.WALL;
        });
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!player.isSecondaryUseActive() || !player.getMainHandItem().isEmpty() || !player.mayBuild()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            level.setBlock(pos, state.cycle(FORM), Block.UPDATE_ALL);
            level.playSound(null, pos, SoundEvents.WOOL_PLACE, SoundSource.BLOCKS, 0.7f, 1.1f);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return switch (state.getValue(FORM)) {
            case WALL -> switch (state.getValue(FACING)) {
                case SOUTH -> box(0, 0, 0, 16, 16, 3);
                case WEST -> box(13, 0, 0, 16, 16, 16);
                case EAST -> box(0, 0, 0, 3, 16, 16);
                default -> box(0, 0, 13, 16, 16, 16);
            };
            case HANGING -> state.getValue(FACING).getAxis() == Direction.Axis.Z ? box(0, 0, 6, 16, 16, 10) : box(6, 0, 0, 10, 16, 16);
            case DRAPED -> box(0, 0, 0, 16, 1, 16);
            case HEAP -> box(1, 0, 1, 15, 5, 15);
        };
    }
}
