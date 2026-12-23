package dev.projectneutron.neutron.flora;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.block.ByHand;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A crown of leaves with blossoms. It sits on a trunk below it, or hangs in the lower or upper half of its space, wherever one clicks, and rests on the arms of the trunks
 * beside it. Sneaking with an empty hand makes it large or small.
 */
public class CrownBlock extends Block {
    public enum Size implements StringRepresentable {
        LARGE, SMALL;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public enum Place implements StringRepresentable {
        HANGING, RAISED, SEATED;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private static final MapCodec<CrownBlock> CODEC = simpleCodec(CrownBlock::new);
    public static final EnumProperty<Size> SIZE = EnumProperty.create("size", Size.class);
    public static final EnumProperty<Place> PLACE = EnumProperty.create("place", Place.class);
    private static final Map<Direction, BooleanProperty> ARMS = PipeBlock.PROPERTY_BY_DIRECTION;
    private static final VoxelShape HANGS = box(0, 5, 0, 16, 13, 16), HIGH = box(0, 13, 0, 16, 21, 16), SITS = box(0, 0, 0, 16, 10, 16);

    /** Half a pixel at most. */
    private static final float HAIR = 0.03f;

    CrownBlock(Properties properties) {
        super(properties);
        BlockState state = defaultBlockState().setValue(SIZE, Size.LARGE).setValue(PLACE, Place.HANGING);
        for (Direction way : Direction.Plane.HORIZONTAL) {
            state = state.setValue(ARMS.get(way), false);
        }
        registerDefaultState(state);
    }

    /** Each crown is drawn a hair off its place, so that heaps of leaves that reach into each other do not lie in one plane and flicker. */
    @Override
    public float getMaxHorizontalOffset() {
        return HAIR;
    }

    @Override
    public float getMaxVerticalOffset() {
        return HAIR;
    }

    @Override
    protected MapCodec<CrownBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(SIZE, PLACE);
        Direction.Plane.HORIZONTAL.forEach(way -> builder.add(ARMS.get(way)));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        boolean upper = context.getClickedFace() == Direction.DOWN || context.getClickedFace().getAxis().isHorizontal() && context.getClickLocation().y - pos.getY() > 0.5;
        BlockState state = defaultBlockState().setValue(PLACE, upper ? Place.RAISED : Place.HANGING);
        for (Direction way : Direction.values()) {
            state = joined(state, way, SubLevelAdapter.getNeighborState(level, pos, pos.relative(way)));
        }
        return state;
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction way, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return joined(state, way, neighbor);
    }

    private static BlockState joined(BlockState state, Direction way, BlockState neighbor) {
        boolean trunk = neighbor.getBlock() instanceof BoughBlock;
        if (way == Direction.DOWN) {
            return trunk ? state.setValue(PLACE, Place.SEATED) : state.getValue(PLACE) == Place.SEATED ? state.setValue(PLACE, Place.HANGING) : state;
        }
        return way == Direction.UP ? state : state.setValue(ARMS.get(way), trunk);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return ByHand.cycle(state, SIZE, level, pos, player, SoundEvents.CHERRY_LEAVES_PLACE, 0.7f, 1);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        BlockState turned = state;
        for (Direction way : Direction.Plane.HORIZONTAL) {
            turned = turned.setValue(ARMS.get(rotation.rotate(way)), state.getValue(ARMS.get(way)));
        }
        return turned;
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        BlockState turned = state;
        for (Direction way : Direction.Plane.HORIZONTAL) {
            turned = turned.setValue(ARMS.get(mirror.mirror(way)), state.getValue(ARMS.get(way)));
        }
        return turned;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return switch (state.getValue(PLACE)) {
            case HANGING -> HANGS;
            case RAISED -> HIGH;
            case SEATED -> SITS;
        };
    }
}
