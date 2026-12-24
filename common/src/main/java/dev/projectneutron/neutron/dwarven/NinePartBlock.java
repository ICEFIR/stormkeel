package dev.projectneutron.neutron.dwarven;

import dev.projectneutron.neutron.compat.Surroundings;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jetbrains.annotations.Nullable;

/**
 * One thing three blocks wide and three blocks high or deep. It is put down by its middle and stands whole or not at all, as the great clock does: one
 * part that goes takes the others along, and a part that finds itself without them goes too. The middle gives the item back.
 */
public abstract class NinePartBlock extends Block {
    /** Where the part is, from 0 to 2; the middle is 1, 1. */
    public static final IntegerProperty ACROSS = IntegerProperty.create("across", 0, 2), ALONG = IntegerProperty.create("along", 0, 2);

    protected NinePartBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(ACROSS, 1).setValue(ALONG, 1));
    }

    /** The way in which `ACROSS` grows. */
    abstract Direction across(BlockState state);

    /** The way in which `ALONG` grows. */
    abstract Direction along(BlockState state);

    /** The middle as it is put down, without a look at the space round it. */
    abstract BlockState middle(BlockPlaceContext context);

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(ACROSS, ALONG);
    }

    /** All nine states of the thing that `state` is a part of, counted from 0 to 8; 4 is the middle. */
    private static BlockState part(BlockState state, int part) {
        return state.setValue(ACROSS, part % 3).setValue(ALONG, part / 3);
    }

    /** Where another part is of the thing that has `state` at `pos`. */
    private BlockPos at(BlockPos pos, BlockState state, int part) {
        return pos.relative(across(state), part % 3 - state.getValue(ACROSS)).relative(along(state), part / 3 - state.getValue(ALONG));
    }

    private boolean stands(Level level, BlockPos pos, BlockState state, int part) {
        return Surroundings.state(level, pos, at(pos, state, part)) == part(state, part);
    }

    // --- Placing ---------------------------------------------------------------------------------------

    /** All nine spaces must be free of blocks and bodies, inside the world and open to this player. */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState middle = middle(context);
        Level level = context.getLevel();
        Player player = context.getPlayer();
        BlockPos pos = context.getClickedPos();
        for (int part = 0; part < 9; part++) {
            BlockPos cell = at(pos, middle, part);
            boolean open = !level.isOutsideBuildHeight(cell) && level.getWorldBorder().isWithinBounds(cell) && (player == null || level.mayInteract(player, cell));
            BlockState there = Surroundings.state(level, pos, cell);   // void air is where a ship's own space ends
            if (!open || there.is(Blocks.VOID_AIR) || !there.canBeReplaced(BlockPlaceContext.at(context, cell, context.getClickedFace())) || !level.isUnobstructed(part(middle, part), cell, player == null ? CollisionContext.empty() : CollisionContext.of(player))) {
                return null;
            }
        }
        return middle;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        if (!level.isClientSide) {
            for (int part = 0; part < 9; part++) {
                if (part != 4) {
                    level.setBlock(at(pos, state, part), part(state, part), UPDATE_ALL);
                }
            }
        }
    }

    // --- Going -----------------------------------------------------------------------------------------

    /** Whoever has all things gets none back: then the middle goes first, and quietly. */
    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide && player.isCreative() && state != part(state, 4) && stands(level, pos, state, 4)) {
            level.setBlock(at(pos, state, 4), Blocks.AIR.defaultBlockState(), UPDATE_ALL | UPDATE_SUPPRESS_DROPS);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    /** Takes the other parts along. Who moves it lifts all nine one by one, and then nothing breaks. */
    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moved) {
        super.onRemove(state, level, pos, next, moved);
        if (level.isClientSide || moved || next.is(this)) {
            return;
        }
        for (int part = 0; part < 9; part++) {
            BlockPos cell = at(pos, state, part);
            if (!cell.equals(pos) && stands(level, pos, state, part)) {
                level.destroyBlock(cell, part == 4);
            }
        }
    }

    /** A structure, a ship, a command or a claim may bring only some of the parts; so each looks once when all are in place. */
    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moved) {
        if (!old.is(this)) {
            level.scheduleTick(pos, this, 1);
        }
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction way, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        level.scheduleTick(pos, this, 1);
        return state;
    }

    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        for (int part = 0; part < 9; part++) {
            if (!stands(level, pos, state, part)) {
                level.destroyBlock(pos, true);
                return;
            }
        }
    }
}
