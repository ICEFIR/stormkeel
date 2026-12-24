package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.pattern.BlockInWorld;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * A thin lid of heat glass on a gutter of lava. It lies in the block above the lava and is cut into panes like {@link HeatGlassFloorBlock}. On a stair the
 * pane before the next step stands on it, so one block can hold both.
 */
public class HeatGlassLidBlock extends HeatGlassFloorBlock {
    /**
     * It aims at the surface of lava as a lily pad does at that of water, and at running lava too: so one walks along a full gutter and closes it lid by lid.
     * Anywhere else it is laid like any block.
     */
    static final class Item extends BlockItem {
        Item(Block lid, Properties properties) {
            super(lid, properties);
        }

        /**
         * A block clicked through lava would have the lid put into the lava itself, so nothing happens here and the game goes on to `use`. Only what was clicked
         * decides, never the player's look: the server may still have an old one here, while a click that ends in `use` brings its own.
         */
        @Override
        public InteractionResult useOn(UseOnContext context) {
            BlockPos at = new BlockPlaceContext(context).getClickedPos();
            return isLava(SubLevelAdapter.getNeighborState(context.getLevel(), context.getClickedPos(), at)) ? InteractionResult.PASS : super.useOn(context);
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            ItemStack stack = player.getItemInHand(hand);
            return new InteractionResultHolder<>(onLava(level, player, hand, stack), stack);
        }

        /** Lava itself, not a pipe that holds some. */
        private static boolean isLava(BlockState there) {
            return there.getBlock() instanceof LiquidBlock && there.getFluidState().is(FluidTags.LAVA);
        }

        /** Lays it over the lava one looks at; passes if one looks at something else. */
        private InteractionResult onLava(Level level, Player player, InteractionHand hand, ItemStack stack) {
            BlockHitResult hit = getPlayerPOVHitResult(level, player, ClipContext.Fluid.ANY);
            BlockPos lava = hit.getBlockPos(), over = lava.above();
            if (hit.getType() != HitResult.Type.BLOCK || !isLava(SubLevelAdapter.getNeighborState(level, lava, lava))) {
                return InteractionResult.PASS;
            }
            BlockState there = SubLevelAdapter.getNeighborState(level, lava, over);
            BlockPlaceContext place = new BlockPlaceContext(player, hand, stack, new BlockHitResult(hit.getLocation(), Direction.UP, over, false));
            boolean allowed = level.mayInteract(player, lava) && level.mayInteract(player, over) && (player.mayBuild() || stack.canPlaceOnBlockInAdventureMode(new BlockInWorld(level, lava, false)));
            // Nothing at all lies beyond the edge of a ship's plot; where something stands over the lava no lid goes above that, and none into a fall or its spring.
            return allowed && place.replacingClickedOnBlock() && there.getFluidState().isEmpty() && !there.is(Blocks.VOID_AIR) ? place(place) : InteractionResult.FAIL;
        }
    }

    public static final EnumProperty<Riser> RISER = EnumProperty.create("riser", Riser.class);
    private static final VoxelShape LID = box(0, 0, 0, 16, 2, 16);

    /** On which side of its block a pane stands on the lid. */
    public enum Riser implements StringRepresentable {
        NONE, NORTH, EAST, SOUTH, WEST;

        static Riser at(Direction side) {
            return valueOf(side.name());
        }

        private @Nullable Direction side() {
            return this == NONE ? null : Direction.valueOf(name());
        }

        @Override
        public String getSerializedName() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    HeatGlassLidBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(RISER, Riser.NONE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(RISER);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        Direction side = state.getValue(RISER).side();
        return side == null ? LID : Shapes.or(LID, HeatGlassRiserBlock.SHAPES.get(side));
    }

    @Override
    protected boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
        return state.getValue(RISER) == Riser.NONE && context.getItemInHand().is(BuildingBlocks.HEAT_GLASS_RISER.asItem());
    }

    @Override
    public boolean shouldDisplayFluidOverlay(BlockState state, BlockAndTintGetter level, BlockPos pos, FluidState fluid) {
        return state.getValue(RISER) != Riser.NONE && fluid.getType() instanceof DeepLava;
    }

    /** A lid laid where a riser stands takes it over. */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState lid = super.getStateForPlacement(context), there = context.getLevel().getBlockState(context.getClickedPos());
        return lid != null && there.getBlock() instanceof HeatGlassRiserBlock ? lid.setValue(RISER, Riser.at(there.getValue(HeatGlassRiserBlock.FACING))) : lid;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        Direction side = state.getValue(RISER).side();
        BlockState out = super.rotate(state, rotation);
        return side == null ? out : out.setValue(RISER, Riser.at(rotation.rotate(side)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        Direction side = state.getValue(RISER).side();
        BlockState out = super.mirror(state, mirror);
        return side == null ? out : out.setValue(RISER, Riser.at(mirror.mirror(side)));
    }
}
