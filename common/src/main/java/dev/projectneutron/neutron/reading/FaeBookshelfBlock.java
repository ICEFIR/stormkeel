package dev.projectneutron.neutron.reading;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.Surroundings;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Inventory;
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
public class FaeBookshelfBlock extends HorizontalDirectionalBlock implements EntityBlock {
    /** Nothing of the same piece stands on it. */
    public static final BooleanProperty TOP = BooleanProperty.create("top");
    /** Under a full block the wall is filled up to it, else one would look over the arch at whatever lies above. Only the uppermost shows it. */
    public static final BooleanProperty CLOSED = BooleanProperty.create("closed");
    /** The two open places, as seen from the front: on the left and on the right. */
    public static final List<EnumProperty<Shown>> PLACES = List.of(EnumProperty.create("first", Shown.class), EnumProperty.create("second", Shown.class));
    /** How far its frame stands back, in sixteenths; `FRONT` in `scripts/fae_reading.py`. */
    static final double FRONT = 4.5;

    /**
     * All that others see of a place. The first three are decoration or a gap. The others stand for a real thing, which lies in the shelf's memory; the state
     * says so because whoever moves, copies or splits a ship asks the state for it, and because a client must know what it may reach for.
     */
    public enum Shown implements StringRepresentable {
        EMPTY, BOOK, CRYSTAL, KEPT_BOOK, KEPT_CRYSTAL, KEPT_OTHER;

        static Shown of(ItemStack real) {
            return real.is(FaeReading.SHELF_BOOKS) ? KEPT_BOOK : real.is(FaeReading.SHELF_CRYSTALS) ? KEPT_CRYSTAL : KEPT_OTHER;
        }

        public boolean real() {
            return compareTo(KEPT_BOOK) >= 0;
        }

        /** What is left of it to see where nothing real lies. */
        public Shown decoration() {
            return switch (this) {
                case KEPT_BOOK -> BOOK;
                case KEPT_CRYSTAL -> CRYSTAL;
                case KEPT_OTHER -> EMPTY;
                default -> this;
            };
        }

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    FaeBookshelfBlock(Properties properties) {
        super(properties);
        BlockState state = defaultBlockState().setValue(FACING, Direction.NORTH).setValue(Ends.LEFT, true).setValue(Ends.RIGHT, true).setValue(TOP, true).setValue(CLOSED, false);
        registerDefaultState(state.setValue(PLACES.get(0), Shown.EMPTY).setValue(PLACES.get(1), Shown.EMPTY));
    }

    @Override
    public MapCodec<? extends FaeBookshelfBlock> codec() {
        return simpleCodec(FaeBookshelfBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, Ends.LEFT, Ends.RIGHT, TOP, CLOSED);
        PLACES.forEach(builder::add);
    }

    // --- What lies in it ---

    /** Whether something real lies in it, so that it has a memory. */
    static boolean holds(BlockState state) {
        return PLACES.stream().anyMatch(place -> state.getValue(place).real());
    }

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return holds(state) ? new FaeShelfEntity(pos, state) : null;
    }

    static ItemStack kept(Level level, BlockPos pos, int place) {
        return level.getBlockEntity(pos) instanceof FaeShelfEntity shelf ? shelf.get(place) : ItemStack.EMPTY;
    }

    /** Lays one thing into a place where nothing real lies; on the server only. */
    static boolean put(Level level, BlockPos pos, int place, ItemStack one) {
        BlockState state = level.getBlockState(pos);
        if (level.isClientSide || !(state.getBlock() instanceof FaeBookshelfBlock) || !kept(level, pos, place).isEmpty()) {
            return false;
        }
        BlockState now = state.setValue(PLACES.get(place), Shown.of(one));
        level.setBlock(pos, now, QUIETLY);
        if (!(level.getBlockEntity(pos) instanceof FaeShelfEntity shelf)) {
            return false;
        }
        shelf.set(place, one);
        level.blockEntityChanged(pos);
        tell(level, pos, state, now);
        level.playSound(null, pos, one.is(Items.ENCHANTED_BOOK) ? SoundEvents.CHISELED_BOOKSHELF_INSERT_ENCHANTED : one.is(FaeReading.SHELF_CRYSTALS) ? SoundEvents.AMETHYST_CLUSTER_PLACE : SoundEvents.CHISELED_BOOKSHELF_INSERT, SoundSource.BLOCKS, 1, 1);
        return true;
    }

    /** Takes out one of what really lies there; decoration stays and gives nothing. On the server only. */
    static ItemStack take(Level level, BlockPos pos, int place) {
        BlockState state = level.getBlockState(pos);
        if (level.isClientSide || !(state.getBlock() instanceof FaeBookshelfBlock) || !(level.getBlockEntity(pos) instanceof FaeShelfEntity shelf) || shelf.get(place).isEmpty()) {
            return ItemStack.EMPTY;
        }
        ItemStack out = shelf.get(place).split(1);   // damaged data may hold more than one: they come out one by one
        level.blockEntityChanged(pos);
        BlockState now = fitting(state.setValue(PLACES.get(place), Shown.EMPTY), shelf);
        level.setBlock(pos, now, QUIETLY);
        tell(level, pos, state, now);
        level.playSound(null, pos, out.is(Items.ENCHANTED_BOOK) ? SoundEvents.CHISELED_BOOKSHELF_PICKUP_ENCHANTED : out.is(FaeReading.SHELF_CRYSTALS) ? SoundEvents.AMETHYST_CLUSTER_HIT : SoundEvents.CHISELED_BOOKSHELF_PICKUP, SoundSource.BLOCKS, 1, 1);
        return out;
    }

    /** State and contents change together before anybody hears of it: a neighbour may answer at once by taking, filling or breaking the shelf. */
    private static final int QUIETLY = Block.UPDATE_KNOWN_SHAPE;

    private static void tell(Level level, BlockPos pos, BlockState before, BlockState now) {
        level.markAndNotifyBlock(pos, level.getChunkAt(pos), before, now, Block.UPDATE_ALL, Block.UPDATE_LIMIT);
    }

    /** The state that goes with what lies in a shelf; places without a real thing keep their decoration. */
    private static BlockState fitting(BlockState state, FaeShelfEntity shelf) {
        for (int place = 0; place < PLACES.size(); place++) {
            ItemStack real = shelf.get(place);
            state = state.setValue(PLACES.get(place), real.isEmpty() ? state.getValue(PLACES.get(place)).decoration() : Shown.of(real));
        }
        return state;
    }

    /** Once after loading: a printed schematic names a book without having it, and damaged or older data may say one thing and hold another. What is there counts. */
    static void settle(Level level, BlockPos pos, FaeShelfEntity shelf) {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof FaeBookshelfBlock) || level.getBlockEntity(pos) != shelf) {
            return;
        }
        BlockState now = fitting(state, shelf);
        if (now != state) {
            level.setBlock(pos, now, QUIETLY);
            tell(level, pos, state, now);
        } else if (!holds(now)) {
            level.removeBlockEntity(pos);
        }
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

    /** The client goes by the state, the server by what is there. */
    private static boolean taken(BlockState state, Level level, BlockPos pos, int place) {
        return level.isClientSide ? state.getValue(PLACES.get(place)).real() : !kept(level, pos, place).isEmpty();
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        int place = place(state, hit);
        if (place < 0 || !stack.is(FaeReading.SHELF_THINGS) || taken(state, level, pos, place)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;   // as Minecraft's shelf: a full hand takes out as well
        }
        if (!level.isClientSide) {
            player.awardStat(Stats.ITEM_USED.get(stack.getItem()));
            ItemStack one = stack.consumeAndReturn(1, player);
            if (!put(level, pos, place, one)) {
                give(player, one);
                return ItemInteractionResult.FAIL;
            }
            level.gameEvent(player, GameEvent.BLOCK_CHANGE, pos);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        int place = place(state, hit);
        if (place < 0 || !taken(state, level, pos, place)) {
            return InteractionResult.PASS;   // so the other hand has its turn
        }
        if (!level.isClientSide) {
            give(player, take(level, pos, place));
            level.gameEvent(player, GameEvent.BLOCK_CHANGE, pos);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** To the player, or before their feet. A full inventory in creative mode would swallow it and say that all is well. */
    private static void give(Player player, ItemStack one) {
        Inventory bag = player.getInventory();
        boolean swallowed = player.hasInfiniteMaterials() && bag.getFreeSlot() < 0 && bag.getSlotWithRemainingSpace(one) < 0;
        if (swallowed || !bag.add(one)) {
            player.drop(one, false);
        }
    }

    /** Whoever breaks a shelf, or sets one without real things over it, gets back what lay in it. */
    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState now, boolean moving) {
        boolean stays = now.is(this);
        if ((!stays || holds(state) && !holds(now)) && level.getBlockEntity(pos) instanceof FaeShelfEntity shelf) {
            List<ItemStack> all = shelf.empty();
            level.removeBlockEntity(pos);
            all.forEach(stack -> Containers.dropItemStack(level, pos.getX(), pos.getY(), pos.getZ(), stack));
            if (!stays) {
                level.updateNeighbourForOutputSignal(pos, this);
            }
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
        BlockState below = Surroundings.state(level, pos, pos.below());
        boolean led = Ends.goesOn(state, below) && below.getValue(Ends.LEFT) != below.getValue(Ends.RIGHT);
        return Ends.paired(state, level, pos, !led || below.getValue(Ends.RIGHT), !led || below.getValue(Ends.LEFT)).setValue(TOP, Ends.endsAt(state, level, pos, Direction.UP))
            .setValue(CLOSED, closes(level, pos.above(), Surroundings.state(level, pos, pos.above())));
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

    /** What stands against the wall behind it and begins this far from its front. */
    static VoxelShape standing(BlockState state, double front) {
        return switch (state.getValue(FACING)) {
            case SOUTH -> box(0, 0, 0, 16, 16, 16 - front);
            case WEST -> box(front, 0, 0, 16, 16, 16);
            case EAST -> box(0, 0, 0, 16 - front, 16, 16);
            default -> box(0, 0, front, 16, 16, 16);
        };
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return standing(state, FRONT);
    }
}
