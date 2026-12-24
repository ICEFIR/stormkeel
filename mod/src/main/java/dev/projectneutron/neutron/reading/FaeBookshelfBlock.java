package dev.projectneutron.neutron.reading;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * A shelf in ivory and gold. Two beside each other become one piece, with a pillar at each end and a round arch over the uppermost row; a third begins
 * the next piece, so that a long wall is a row of arches. A row above keeps to the pairs of the one below.
 *
 * <p>Most of its books are part of it. Two places are open: they show what the state says, and a player can put a book, a crystal or another of
 * {@link FaeReading#SHELF_THINGS} there. What shows without lying in the shelf's memory is decoration. It gives nothing, and what is put there takes its place.
 */
public final class FaeBookshelfBlock extends HorizontalDirectionalBlock implements EntityBlock {
    /** Nothing of the same piece stands on it. */
    public static final BooleanProperty TOP = BooleanProperty.create("top");
    /** Under a full block the wall is filled up to it, else one would look over the arch at whatever lies above. Only the uppermost shows it. */
    public static final BooleanProperty CLOSED = BooleanProperty.create("closed");
    /** The two open places, as seen from the front: on the left and on the right. */
    public static final List<EnumProperty<Shown>> PLACES = List.of(EnumProperty.create("first", Shown.class), EnumProperty.create("second", Shown.class));
    /** Something lies in it, so it has a memory. This stands in the state because whoever moves, copies or splits a ship asks the state for it. */
    public static final BooleanProperty USED = BooleanProperty.create("used");
    /** How far its frame stands back, in sixteenths; `FRONT` in `scripts/fae_reading.py`. */
    static final double FRONT = 4.5;

    /** All that others see of what lies in a place. */
    public enum Shown implements StringRepresentable {
        EMPTY, BOOK, CRYSTAL, OTHER;

        static Shown of(ItemStack stack) {
            return stack.isEmpty() ? EMPTY : stack.is(FaeReading.SHELF_BOOKS) ? BOOK : stack.is(FaeReading.SHELF_CRYSTALS) ? CRYSTAL : OTHER;
        }

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    FaeBookshelfBlock(Properties properties) {
        super(properties);
        BlockState state = defaultBlockState().setValue(FACING, Direction.NORTH).setValue(Ends.LEFT, true).setValue(Ends.RIGHT, true).setValue(TOP, true).setValue(CLOSED, false).setValue(USED, false);
        registerDefaultState(state.setValue(PLACES.get(0), Shown.EMPTY).setValue(PLACES.get(1), Shown.EMPTY));
    }

    @Override
    public MapCodec<FaeBookshelfBlock> codec() {
        return simpleCodec(FaeBookshelfBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, Ends.LEFT, Ends.RIGHT, TOP, CLOSED, USED);
        PLACES.forEach(builder::add);
    }

    // --- What lies in it ---

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(USED) ? new FaeShelfEntity(pos, state) : null;
    }

    static ItemStack kept(Level level, BlockPos pos, int place) {
        return level.getBlockEntity(pos) instanceof FaeShelfEntity shelf ? shelf.get(place) : ItemStack.EMPTY;
    }

    /** Lays one thing into a place where nothing real lies. */
    static boolean put(Level level, BlockPos pos, int place, ItemStack one) {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof FaeBookshelfBlock) || !kept(level, pos, place).isEmpty()) {
            return false;
        }
        level.setBlock(pos, state.setValue(PLACES.get(place), Shown.of(one)).setValue(USED, true), Block.UPDATE_ALL);
        if (!(level.getBlockEntity(pos) instanceof FaeShelfEntity shelf)) {
            level.setBlock(pos, state, Block.UPDATE_ALL);
            return false;
        }
        shelf.set(place, one);
        changed(level, pos, one.is(Items.ENCHANTED_BOOK) ? SoundEvents.CHISELED_BOOKSHELF_INSERT_ENCHANTED : one.is(FaeReading.SHELF_CRYSTALS) ? SoundEvents.AMETHYST_CLUSTER_PLACE : SoundEvents.CHISELED_BOOKSHELF_INSERT);
        return true;
    }

    /** Takes out what really lies there; decoration stays and gives nothing. */
    static ItemStack take(Level level, BlockPos pos, int place) {
        if (!(level.getBlockEntity(pos) instanceof FaeShelfEntity shelf) || shelf.get(place).isEmpty()) {
            return ItemStack.EMPTY;
        }
        ItemStack out = shelf.get(place);
        shelf.set(place, ItemStack.EMPTY);
        level.setBlock(pos, level.getBlockState(pos).setValue(PLACES.get(place), Shown.EMPTY).setValue(USED, shelf.count() > 0), Block.UPDATE_ALL);
        changed(level, pos, out.is(Items.ENCHANTED_BOOK) ? SoundEvents.CHISELED_BOOKSHELF_PICKUP_ENCHANTED : out.is(FaeReading.SHELF_CRYSTALS) ? SoundEvents.AMETHYST_CLUSTER_HIT : SoundEvents.CHISELED_BOOKSHELF_PICKUP);
        return out;
    }

    private static void changed(Level level, BlockPos pos, SoundEvent sound) {
        level.playSound(null, pos, sound, SoundSource.BLOCKS, 1, 1);
        level.updateNeighbourForOutputSignal(pos, level.getBlockState(pos).getBlock());
    }

    /** Which open place one looks at: the nearer one, at any height of the front; -1 beside it. */
    private static int place(BlockState state, BlockHitResult hit) {
        Direction front = state.getValue(FACING);
        if (hit.getDirection() != front) {
            return -1;
        }
        Vec3 from = hit.getLocation().subtract(Vec3.atCenterOf(hit.getBlockPos()));
        return from.dot(Vec3.atLowerCornerOf(front.getCounterClockWise().getNormal())) < 0 ? 0 : 1;
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        int place = place(state, hit);
        if (place < 0 || !stack.is(FaeReading.SHELF_THINGS)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (level.isClientSide) {
            return ItemInteractionResult.SUCCESS;   // only the server knows whether what shows there is real
        }
        if (!kept(level, pos, place).isEmpty()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;   // as Minecraft's shelf: a full hand takes it out as well
        }
        if (put(level, pos, place, stack.copyWithCount(1))) {
            player.awardStat(Stats.ITEM_USED.get(stack.getItem()));
            stack.consume(1, player);
            level.gameEvent(player, GameEvent.BLOCK_CHANGE, pos);
        }
        return ItemInteractionResult.CONSUME;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        int place = place(state, hit);
        if (place < 0 || !state.getValue(USED) || state.getValue(PLACES.get(place)) == Shown.EMPTY) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        ItemStack out = take(level, pos, place);
        if (out.isEmpty()) {
            return InteractionResult.PASS;
        }
        if (!player.getInventory().add(out)) {
            player.drop(out, false);
        }
        level.gameEvent(player, GameEvent.BLOCK_CHANGE, pos);
        return InteractionResult.CONSUME;
    }

    /** Whoever sets another state over a used shelf gets back what lay in it. */
    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState now, boolean moving) {
        boolean stays = now.is(this);
        if (state.getValue(USED) && !(stays && now.getValue(USED))) {
            if (level.getBlockEntity(pos) instanceof FaeShelfEntity shelf) {
                for (int place = 0; place < PLACES.size(); place++) {
                    Containers.dropItemStack(level, pos.getX(), pos.getY(), pos.getZ(), shelf.get(place));
                }
                shelf.clearContent();
            }
            level.removeBlockEntity(pos);
            level.updateNeighbourForOutputSignal(pos, this);
        }
        if (!stays) {
            level.invalidateCapabilities(pos);
        }
        super.onRemove(state, level, pos, now, moving);
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState before, boolean moving) {
        super.onPlace(state, level, pos, before, moving);
        if (!before.is(this)) {
            level.invalidateCapabilities(pos);
        }
    }

    @Override
    protected boolean hasAnalogOutputSignal(BlockState state) {
        return true;
    }

    /** How full it is, as of a chest: 0, 8 or 15. Only what really lies there counts. */
    @Override
    protected int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos) {
        int real = level.getBlockEntity(pos) instanceof FaeShelfEntity shelf ? shelf.count() : 0;
        return real == 0 ? 0 : 1 + 14 * real / PLACES.size();
    }

    // --- How it joins ---

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
        BlockGetter level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        BlockState below = SubLevelAdapter.getNeighborState(level, pos, pos.below());
        boolean led = Ends.goesOn(state, below) && below.getValue(Ends.LEFT) != below.getValue(Ends.RIGHT);
        return Ends.paired(state, level, pos, !led || below.getValue(Ends.RIGHT), !led || below.getValue(Ends.LEFT)).setValue(TOP, Ends.endsAt(state, level, pos, Direction.UP))
            .setValue(CLOSED, closes(level, pos.above(), SubLevelAdapter.getNeighborState(level, pos, pos.above())));
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return direction == Direction.UP ? state.setValue(TOP, !Ends.goesOn(state, neighbor)).setValue(CLOSED, closes(level, neighborPos, neighbor)) : Ends.kept(state, direction, neighbor);
    }

    private static boolean closes(BlockGetter level, BlockPos pos, BlockState above) {
        return above.isFaceSturdy(level, pos, Direction.DOWN);
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return Ends.mirrored(state, super.mirror(state, mirror), mirror);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return switch (state.getValue(FACING)) {
            case SOUTH -> box(0, 0, 0, 16, 16, 16 - FRONT);
            case WEST -> box(FRONT, 0, 0, 16, 16, 16);
            case EAST -> box(0, 0, 0, 16 - FRONT, 16, 16);
            default -> box(0, 0, FRONT, 16, 16, 16);
        };
    }
}
