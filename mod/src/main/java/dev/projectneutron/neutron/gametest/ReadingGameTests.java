package dev.projectneutron.neutron.gametest;

import com.simibubi.create.content.contraptions.actors.seat.SeatBlock;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingParts;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.reading.FaeBookshelfBlock.Shown;
import dev.projectneutron.neutron.reading.FaeBookshelfBlock;
import dev.projectneutron.neutron.reading.FaeReading;
import dev.projectneutron.neutron.reading.FaeShelfEntity;
import dev.projectneutron.neutron.reading.LayerBlock;
import dev.projectneutron.neutron.reading.ReadingLampBlock;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelData;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelSerializer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.LecternBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.LecternBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;

/** The furniture of the reading places: it joins, one sits on it, and no book is lost. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ReadingGameTests {
    private static final BlockPos POS = new BlockPos(2, 2, 2);

    private ReadingGameTests() {}

    private static boolean has(BlockState state, String name) {
        return state.getValue((BooleanProperty) state.getBlock().getStateDefinition().getProperty(name));
    }

    private static void expect(GameTestHelper helper, BlockPos at, boolean left, boolean right) {
        BlockState state = helper.getBlockState(at);
        helper.assertTrue(has(state, "left") == left && has(state, "right") == right, "ends of " + state + " at " + at + " must be " + left + ", " + right);
    }

    /** Places a block by hand on the floor below; the player looks north, so that its front looks south. */
    private static void place(GameTestHelper helper, BlockPos at, Block block) {
        helper.setBlock(at.below(), Blocks.IRON_BLOCK);
        placeOn(helper, at, block);
    }

    private static void placeOn(GameTestHelper helper, BlockPos at, Block block) {
        BlockPos below = helper.absolutePos(at.below());
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.setYRot(180);
        ItemStack stack = new ItemStack(block);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        stack.useOn(new BlockPlaceContext(player, InteractionHand.MAIN_HAND, stack, new BlockHitResult(Vec3.atCenterOf(below).add(0, 0.5, 0), Direction.UP, below, false)));
        helper.assertTrue(helper.getBlockState(at).is(block), block + " must stand at " + at + ", not " + helper.getBlockState(at));
    }

    private static BlockHitResult aim(BlockState state, BlockPos at, int place) {
        Direction front = state.getValue(HorizontalDirectionalBlock.FACING);
        Vec3 hit = Vec3.atCenterOf(at).add(Vec3.atLowerCornerOf(front.getNormal()).scale(0.21)).add(Vec3.atLowerCornerOf(front.getCounterClockWise().getNormal()).scale(place * 0.66 - 0.33)).add(0, -0.25, 0);
        return new BlockHitResult(hit, front, at, false);
    }

    /** A click on one of the two open places of the lower row: 0 on the left, 1 on the right. */
    private static void click(ServerLevel level, BlockPos at, int place, Player player, ItemStack stack) {
        BlockState state = level.getBlockState(at);
        BlockHitResult result = aim(state, at, place);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        if (state.useItemOn(stack, level, player, InteractionHand.MAIN_HAND, result) == ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION) {
            state.useWithoutItem(level, player, result);
        }
    }

    private static BlockState shelf(Shown first, Shown second) {
        return FaeReading.BOOKSHELF.get().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH).setValue(FaeBookshelfBlock.PLACES.get(0), first).setValue(FaeBookshelfBlock.PLACES.get(1), second);
    }

    /** `first` and `second` say what is to be seen, `real` how many of them are no decoration. */
    private static void shows(GameTestHelper helper, BlockPos at, Shown first, Shown second, int real, String when) {
        BlockState state = helper.getLevel().getBlockState(at);
        helper.assertTrue(state.is(FaeReading.BOOKSHELF.get()), when + ": it is a shelf, not " + state);
        List<Shown> now = FaeBookshelfBlock.PLACES.stream().map(state::getValue).toList();
        FaeShelfEntity shelf = helper.getLevel().getBlockEntity(at) instanceof FaeShelfEntity here ? here : null;
        int kept = shelf == null ? 0 : shelf.count();
        helper.assertTrue(looks(now.get(0), first) && looks(now.get(1), second) && kept == real && now.stream().filter(Shown::real).count() == real, when + ": " + state + " with " + kept + " things in it");
        helper.assertTrue((shelf != null) == (real > 0), when + ": it has a memory only while something lies in it, " + state);
    }

    private static boolean looks(Shown now, Shown wanted) {
        return now == wanted || now.real() && wanted != Shown.EMPTY && now.decoration() == wanted;
    }

    private static int dropped(GameTestHelper helper, Vec3 at, Item item) {
        return helper.getLevel().getEntitiesOfClass(ItemEntity.class, AABB.ofSize(at, 12, 12, 12), e -> e.getItem().is(item)).stream().mapToInt(e -> e.getItem().getCount()).sum();
    }

    @GameTest(template = "empty", batch = "reading")
    public static void shelvesStandInPairs(GameTestHelper helper) {
        Block shelf = FaeReading.BOOKSHELF.get();
        BlockPos[] row = {new BlockPos(0, 2, 2), new BlockPos(1, 2, 2), new BlockPos(2, 2, 2), new BlockPos(3, 2, 2)};   // seen from the south, the first is on the left
        for (BlockPos at : row) {
            place(helper, at, shelf);
        }
        expect(helper, row[0], true, false);
        expect(helper, row[1], false, true);
        expect(helper, row[2], true, false);
        expect(helper, row[3], false, true);
        helper.assertTrue(helper.getBlockState(row[0]).getValue(FaeBookshelfBlock.TOP), "nothing stands on it");
        for (int i : new int[] {1, 2, 0, 3}) {   // the middle two come first and must not make a pair
            placeOn(helper, row[i].above(), shelf);
        }
        for (BlockPos at : row) {
            BlockState below = helper.getBlockState(at), above = helper.getBlockState(at.above());
            helper.assertTrue(has(below, "left") == has(above, "left") && has(below, "right") == has(above, "right"), "the upper row must keep to the pairs below: " + below + ", " + above);
            helper.assertTrue(!below.getValue(FaeBookshelfBlock.TOP) && above.getValue(FaeBookshelfBlock.TOP), "the arch goes up with the piece");
        }
        helper.setBlock(row[1].above(), Blocks.AIR);
        expect(helper, row[0].above(), true, true);
        expect(helper, row[2].above(), true, false);
        helper.assertTrue(helper.getBlockState(row[1]).getValue(FaeBookshelfBlock.TOP), "and comes back");
        BlockState end = helper.getBlockState(row[0]).setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH);
        BlockState mirrored = end.mirror(Mirror.LEFT_RIGHT), turned = end.rotate(Rotation.CLOCKWISE_90);
        helper.assertTrue(has(end, "left") && !has(end, "right") && !has(mirrored, "left") && has(mirrored, "right") && has(turned, "left") && !has(turned, "right"), "a mirror changes the ends over, a turn does not: " + mirrored + ", " + turned);
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "reading")
    public static void benchAndTableGrowByHand(GameTestHelper helper) {
        for (Block block : List.of(FaeReading.BENCH.get(), FaeReading.TABLE.get())) {
            for (int x = 1; x <= 3; x++) {
                place(helper, new BlockPos(x, 2, 2), block);
            }
            expect(helper, new BlockPos(1, 2, 2), true, false);
            expect(helper, new BlockPos(2, 2, 2), false, false);
            expect(helper, new BlockPos(3, 2, 2), false, true);
            for (int x = 1; x <= 3; x++) {
                helper.setBlock(new BlockPos(x, 2, 2), Blocks.AIR);
            }
        }
        helper.succeed();
    }

    /** Who builds a ship may set an arch of three, and it stays. */
    @GameTest(template = "empty", batch = "reading")
    public static void aWiderArchStaysAsItWasSet(GameTestHelper helper) {
        BlockState shelf = FaeReading.BOOKSHELF.get().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH);
        BooleanProperty left = (BooleanProperty) shelf.getBlock().getStateDefinition().getProperty("left"), right = (BooleanProperty) shelf.getBlock().getStateDefinition().getProperty("right");
        for (int x = 1; x <= 3; x++) {
            helper.getLevel().setBlock(helper.absolutePos(new BlockPos(x, 2, 2)), shelf.setValue(left, x == 1).setValue(right, x == 3), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
        helper.setBlock(new BlockPos(2, 1, 2), Blocks.IRON_BLOCK);
        for (int x = 1; x <= 3; x++) {
            BlockPos at = helper.absolutePos(new BlockPos(x, 2, 2));
            BlockState now = Block.updateFromNeighbourShapes(helper.getLevel().getBlockState(at), helper.getLevel(), at);
            helper.assertTrue(has(now, "left") == (x == 1) && has(now, "right") == (x == 3), "shelf " + x + " of three became " + now);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "reading")
    public static void twoChandeliersHangAsOne(GameTestHelper helper) {
        BlockPos west = new BlockPos(1, 2, 2), east = west.east(), third = east.east();
        List.of(west, east, third).forEach(at -> helper.setBlock(at.above(), Blocks.IRON_BLOCK));
        List.of(west, east, third).forEach(at -> place(helper, at, FaeReading.CHANDELIER.get()));
        expect(helper, west, true, false);
        expect(helper, east, false, true);
        expect(helper, third, true, true);
        helper.assertTrue(helper.getBlockState(west).getCollisionShape(helper.getLevel(), helper.absolutePos(west)).isEmpty(), "nobody bumps into it");
        helper.setBlock(west.above(), Blocks.AIR);
        helper.assertBlockPresent(Blocks.AIR, west);
        expect(helper, east, true, true);
        helper.succeed();
    }

    /** A flight of four blocks is walked, not jumped. */
    @GameTest(template = "empty", batch = "reading")
    public static void aFlightIsWalkedUp(GameTestHelper helper) {
        BlockState stair = FaeReading.STAIR.get().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.WEST);   // its foot looks west, so it rises to the east
        BlockPos at = helper.absolutePos(POS);
        helper.setBlock(POS, stair);
        var shape = helper.getLevel().getBlockState(at).getCollisionShape(helper.getLevel(), at);
        double before = 0;
        for (int k = 0; k < 4; k++) {
            double top = shape.max(Direction.Axis.Y, 0.5, 0.125 + k / 4.0);
            helper.assertTrue(top > before && top - before <= 0.6, "step " + k + " rises from " + before + " to " + top);
            before = top;
        }
        helper.assertTrue(before == 1, "it ends at the next block, not at " + before);
        helper.assertTrue(stair.isFaceSturdy(helper.getLevel(), at, Direction.EAST) && !stair.isFaceSturdy(helper.getLevel(), at, Direction.WEST), "its back holds a lamp, its front does not");
        helper.succeed();
    }

    /** Set by hand it stands two blocks high, opens with a click, lets one through and drops one door. */
    @GameTest(template = "empty", batch = "reading")
    public static void theDoorOpensAndDropsOnce(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        place(helper, POS, FaeReading.DOOR.get());
        BlockPos at = helper.absolutePos(POS);
        helper.assertTrue(helper.getBlockState(POS.above()).is(FaeReading.DOOR.get()), "it has an upper half");
        for (boolean open : new boolean[] {true, false, true}) {
            BlockState state = level.getBlockState(at);
            state.useWithoutItem(level, helper.makeMockPlayer(GameType.SURVIVAL), new BlockHitResult(Vec3.atCenterOf(at), Direction.SOUTH, at, false));
            for (BlockPos half : List.of(at, at.above())) {
                BlockState now = level.getBlockState(half);
                helper.assertTrue(now.getValue(DoorBlock.OPEN) == open, "both halves must be " + (open ? "open: " : "shut: ") + now);
                double way = now.getCollisionShape(level, half).max(Direction.Axis.Z, 0.5, 0.5);
                helper.assertTrue(way == Double.NEGATIVE_INFINITY == open, "one goes through only while it is open: " + way);
            }
        }
        level.destroyBlock(at, true);
        helper.assertBlockPresent(Blocks.AIR, POS.above());
        int doors = dropped(helper, Vec3.atCenterOf(at), FaeReading.DOOR.get().asItem());
        helper.assertTrue(doors == 1, "one door, not " + doors);
        helper.killAllEntities();
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "reading")
    public static void aLayerNeedsWhatItLiesOn(GameTestHelper helper) {
        helper.setBlock(POS.below(), Blocks.IRON_BLOCK);
        place(helper, POS, FaeReading.IVORY_LAYER.get());
        helper.setBlock(POS.below(), Blocks.AIR);
        helper.assertBlockPresent(Blocks.AIR, POS);
        helper.setBlock(POS.above(), Blocks.IRON_BLOCK);
        helper.setBlock(POS, FaeReading.IVORY_LAYER.get().defaultBlockState().setValue(LayerBlock.HALF, Half.TOP));
        helper.assertBlockPresent(FaeReading.IVORY_LAYER.get(), POS);
        helper.setBlock(POS.above(), Blocks.AIR);
        helper.assertBlockPresent(Blocks.AIR, POS);
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "reading")
    public static void aShelfFillsUpToTheCeiling(GameTestHelper helper) {
        place(helper, POS, FaeReading.BOOKSHELF.get());
        helper.assertTrue(!helper.getBlockState(POS).getValue(FaeBookshelfBlock.CLOSED), "nothing is above it");
        helper.setBlock(POS.above(), Blocks.IRON_BLOCK);
        helper.assertTrue(helper.getBlockState(POS).getValue(FaeBookshelfBlock.CLOSED), "a ceiling is right above");
        helper.setBlock(POS.above(), Blocks.AIR);
        helper.assertTrue(!helper.getBlockState(POS).getValue(FaeBookshelfBlock.CLOSED), "and gone again");
        helper.succeed();
    }

    /** The slim one behind glass is the same shelf: it pairs, keeps things and gives them back. It never joins the other kind. */
    @GameTest(template = "empty", batch = "reading")
    public static void aWallCaseIsAShelf(GameTestHelper helper) {
        BlockPos left = new BlockPos(0, 2, 2), right = left.east();
        for (List<Block> kinds : List.of(List.<Block>of(FaeReading.WALL_CASE.get(), FaeReading.BOOKSHELF.get()), List.<Block>of(FaeReading.BOOKSHELF.get(), FaeReading.WALL_CASE.get()))) {
            place(helper, left, kinds.get(0));
            place(helper, right, kinds.get(1));   // both are free to join, and do not
            expect(helper, left, true, true);
            expect(helper, right, true, true);
            helper.setBlock(left, Blocks.AIR);
            helper.setBlock(right, Blocks.AIR);
        }
        place(helper, left, FaeReading.WALL_CASE.get());
        place(helper, right, FaeReading.WALL_CASE.get());
        expect(helper, left, true, false);
        expect(helper, right, false, true);
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(left);
        helper.assertTrue(level.getBlockState(at).getLightEmission(level, at) == 7, "its line of light shines");
        placeOn(helper, left.above(), FaeReading.WALL_CASE.get());
        helper.assertTrue(level.getBlockState(at).getLightEmission(level, at) == 0 && level.getBlockState(at.above()).getLightEmission(level, at.above()) == 7, "only from the uppermost");
        helper.setBlock(left.above(), Blocks.AIR);
        helper.assertTrue(level.getBlockState(at).getLightEmission(level, at) == 7, "and again when the upper one is gone");
        Player reader = helper.makeMockPlayer(GameType.SURVIVAL);
        click(level, at, 0, reader, new ItemStack(Items.BOOK));
        helper.assertTrue(level.getBlockEntity(at) instanceof FaeShelfEntity shelf && shelf.count() == 1 && level.getBlockState(at).getValue(FaeBookshelfBlock.PLACES.get(0)) == Shown.KEPT_BOOK, "it keeps a book: " + level.getBlockState(at));
        IItemHandler pipe = level.getCapability(Capabilities.ItemHandler.BLOCK, at, null);
        helper.assertTrue(pipe != null && pipe.getStackInSlot(0).is(Items.BOOK), "a pipe finds it as well");
        click(level, at, 0, reader, ItemStack.EMPTY);
        helper.assertTrue(reader.getInventory().countItem(Items.BOOK) == 1 && level.getBlockEntity(at) == null, "and gives it back, with nothing left behind");
        click(level, at, 1, reader, new ItemStack(Items.BOOK));
        helper.setBlock(left, Blocks.AIR);
        helper.assertTrue(dropped(helper, Vec3.atCenterOf(at), Items.BOOK) == 1, "broken, it drops what lay in it");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "reading")
    public static void aLampHangsOnThePillarOfAShelf(GameTestHelper helper) {
        BlockPos west = new BlockPos(1, 2, 1), east = west.east();
        BlockState shelf = FaeReading.BOOKSHELF.get().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH);
        helper.setBlock(west, shelf);
        helper.setBlock(east, shelf);
        BooleanProperty left = (BooleanProperty) shelf.getBlock().getStateDefinition().getProperty("left"), right = (BooleanProperty) shelf.getBlock().getStateDefinition().getProperty("right");
        helper.setBlock(west, shelf.setValue(right, false));
        helper.setBlock(east, shelf.setValue(left, false));
        BlockState lamp = FaeReading.LAMP.get().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH).setValue(ReadingLampBlock.WALL, true);
        for (BlockPos at : List.of(west.south(), east.south())) {
            BlockPos place = helper.absolutePos(at);
            helper.assertTrue(lamp.canSurvive(helper.getLevel(), place), "a pillar holds it");
            helper.setBlock(at, Block.updateFromNeighbourShapes(lamp, helper.getLevel(), place));
        }
        helper.assertTrue(helper.getBlockState(west.south()).getValue(ReadingLampBlock.ASIDE) == ReadingLampBlock.Aside.LEFT, "from the south, the pillar of the first is on the left");
        helper.assertTrue(helper.getBlockState(east.south()).getValue(ReadingLampBlock.ASIDE) == ReadingLampBlock.Aside.RIGHT, "and that of the second on the right");
        helper.setBlock(west, Blocks.AIR);
        helper.assertBlockPresent(Blocks.AIR, west.south());
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "reading")
    public static void anOpenPlaceTakesAThingAndGivesItBack(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(POS);
        for (Direction front : Direction.Plane.HORIZONTAL) {
            helper.setBlock(POS, shelf(Shown.EMPTY, Shown.EMPTY).setValue(HorizontalDirectionalBlock.FACING, front));
            shows(helper, at, Shown.EMPTY, Shown.EMPTY, 0, "new");
            Player player = helper.makeMockPlayer(GameType.SURVIVAL);
            ItemStack books = new ItemStack(Items.WRITTEN_BOOK, 3);
            books.set(DataComponents.CUSTOM_NAME, Component.literal("ours"));
            click(level, at, 0, player, books);
            shows(helper, at, Shown.BOOK, Shown.EMPTY, 1, "a book on the left");
            helper.assertTrue(books.getCount() == 2, "one book is gone from the hand, not " + (3 - books.getCount()));
            helper.assertTrue(level.getBlockState(at).getAnalogOutputSignal(level, at) == 8, "half full");
            click(level, at, 1, player, new ItemStack(BuildingParts.RESONANT_CRYSTAL.get()));
            shows(helper, at, Shown.BOOK, Shown.CRYSTAL, 2, "a crystal on the right");
            helper.assertTrue(level.getBlockState(at).getAnalogOutputSignal(level, at) == 15, "full");
            click(level, at, 0, player, ItemStack.EMPTY);
            shows(helper, at, Shown.EMPTY, Shown.CRYSTAL, 1, "the book taken out");
            helper.assertTrue(player.getInventory().items.stream().anyMatch(s -> s.is(Items.WRITTEN_BOOK) && s.getHoverName().getString().equals("ours")), "it is the same book");
            click(level, at, 1, player, ItemStack.EMPTY);
            shows(helper, at, Shown.EMPTY, Shown.EMPTY, 0, "the crystal taken out");
            helper.assertTrue(level.getBlockState(at).getAnalogOutputSignal(level, at) == 0, "empty");
            click(level, at, 0, player, new ItemStack(Items.CLOCK));
            shows(helper, at, Shown.KEPT_OTHER, Shown.EMPTY, 1, "a clock");
            click(level, at, 0, player, ItemStack.EMPTY);
            ItemStack dirt = new ItemStack(Items.DIRT);
            click(level, at, 1, player, dirt);
            shows(helper, at, Shown.EMPTY, Shown.EMPTY, 0, "dirt does not belong there");
            helper.assertTrue(dirt.getCount() == 1, "and stays in the hand");
        }
        helper.succeed();
    }

    /** What the builder of a ship lets show is part of the picture: nobody gets it, and a real thing takes its place. */
    @GameTest(template = "empty", batch = "reading")
    public static void decorationGivesNothing(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(POS);
        helper.setBlock(POS, shelf(Shown.CRYSTAL, Shown.BOOK));
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        for (int place : new int[] {0, 1}) {
            click(level, at, place, player, ItemStack.EMPTY);
        }
        shows(helper, at, Shown.CRYSTAL, Shown.BOOK, 0, "an empty hand");
        helper.assertTrue(player.getInventory().isEmpty(), "gets nothing");
        helper.assertTrue(level.getBlockState(at).getAnalogOutputSignal(level, at) == 0, "nor does a comparator see it");
        click(level, at, 0, player, new ItemStack(Items.BOOK));
        shows(helper, at, Shown.BOOK, Shown.BOOK, 1, "a real book in its place");
        click(level, at, 1, player, ItemStack.EMPTY);
        shows(helper, at, Shown.BOOK, Shown.BOOK, 1, "the other one still gives nothing");
        click(level, at, 0, player, ItemStack.EMPTY);
        shows(helper, at, Shown.EMPTY, Shown.BOOK, 0, "the real one leaves an open place");
        helper.assertTrue(player.getInventory().countItem(Items.BOOK) == 1, "one book, not " + player.getInventory().countItem(Items.BOOK));
        click(level, at, 0, player, new ItemStack(Items.BOOK));
        helper.setBlock(POS, Blocks.AIR);
        helper.assertTrue(dropped(helper, Vec3.atCenterOf(at), Items.BOOK) == 1 && dropped(helper, Vec3.atCenterOf(at), BuildingParts.RESONANT_CRYSTAL.get()) == 0, "broken, it drops the real book alone");
        helper.killAllEntities();
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "reading")
    public static void aHopperFillsAndEmptiesAShelf(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(POS);
        helper.setBlock(POS, shelf(Shown.EMPTY, Shown.CRYSTAL));
        helper.setBlock(POS.above(), Blocks.HOPPER);
        helper.setBlock(POS.below(), Blocks.HOPPER);
        IItemHandler items = level.getCapability(Capabilities.ItemHandler.BLOCK, at, Direction.UP);
        helper.assertTrue(items != null && items.getStackInSlot(1).isEmpty(), "an untouched shelf can be filled, and its decoration is no thing");
        helper.assertTrue(items.insertItem(0, new ItemStack(Items.BOOK, 5), true).getCount() == 4 && items.insertItem(0, new ItemStack(Items.DIRT), true).getCount() == 1, "one book fits, dirt does not");
        shows(helper, at, Shown.EMPTY, Shown.CRYSTAL, 0, "only asked");
        ((HopperBlockEntity) level.getBlockEntity(at.above())).setItem(0, new ItemStack(Items.BOOK, 2));
        helper.succeedWhen(() -> {
            HopperBlockEntity above = (HopperBlockEntity) level.getBlockEntity(at.above()), below = (HopperBlockEntity) level.getBlockEntity(at.below());
            helper.assertTrue(above.isEmpty() && below.countItem(Items.BOOK) == 2 && below.countItem(BuildingParts.RESONANT_CRYSTAL.get()) == 0, "both books pass through it, the decoration stays: " + below.countItem(Items.BOOK));
            helper.assertTrue(level.getBlockEntity(at) == null, "and it is plain again");
        });
    }

    /** Books and crystals in a shelf, on the ground near it and in a bag: a move never changes the sum. */
    private static int things(GameTestHelper helper, BlockPos at, Player player) {
        int inside = helper.getLevel().getBlockEntity(at) instanceof FaeShelfEntity shelf ? shelf.count() : 0;
        return inside + dropped(helper, Vec3.atCenterOf(at), Items.BOOK) + dropped(helper, Vec3.atCenterOf(at), BuildingParts.RESONANT_CRYSTAL.get())
            + player.getInventory().countItem(Items.BOOK) + player.getInventory().countItem(BuildingParts.RESONANT_CRYSTAL.get());
    }

    /** Does something once, in the middle of the next change, as soon as the neighbours of `at` hear of it. */
    private static void answer(BlockPos at, Runnable what, Runnable during) {
        boolean[] done = new boolean[1];
        Consumer<BlockEvent.NeighborNotifyEvent> listener = event -> {
            if (!done[0] && event.getPos().equals(at)) {
                done[0] = true;
                what.run();
            }
        };
        NeoForge.EVENT_BUS.addListener(listener);
        try {
            during.run();
        } finally {
            NeoForge.EVENT_BUS.unregister(listener);
        }
        if (!done[0]) {
            throw new GameTestAssertException("no neighbour of " + at + " heard of the change");
        }
    }

    /** A neighbour that answers at once, by filling, emptying or breaking the shelf, neither loses nor doubles a thing. */
    @GameTest(template = "empty", batch = "reading_answers")
    public static void aNeighbourMayAnswerAtOnce(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(POS);
        ItemStack book = new ItemStack(Items.BOOK), crystal = new ItemStack(BuildingParts.RESONANT_CRYSTAL.get());
        Supplier<IItemHandler> items = () -> level.getCapability(Capabilities.ItemHandler.BLOCK, at, Direction.UP);
        Runnable stone = () -> level.setBlockAndUpdate(at, Blocks.STONE.defaultBlockState());

        helper.setBlock(POS, shelf(Shown.EMPTY, Shown.EMPTY));
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.getInventory().selected = 8;   // each click sets the hand anew, so what is taken out must go to another slot
        ItemStack[] refused = new ItemStack[1];
        answer(at, () -> refused[0] = items.get().insertItem(0, crystal.copy(), false), () -> click(level, at, 0, player, book.copy()));
        helper.assertTrue(refused[0].getCount() == 1, "the place is taken as soon as anybody hears of it");
        shows(helper, at, Shown.BOOK, Shown.EMPTY, 1, "a second thing in the middle of putting one in");

        answer(at, () -> refused[0] = items.get().insertItem(0, crystal.copy(), false), () -> click(level, at, 0, player, ItemStack.EMPTY));
        helper.assertTrue(refused[0].isEmpty() && things(helper, at, player) == 2, "filled anew in the middle of taking out: " + things(helper, at, player));
        shows(helper, at, Shown.CRYSTAL, Shown.EMPTY, 1, "filled anew in the middle of taking out");

        answer(at, stone, () -> click(level, at, 0, player, ItemStack.EMPTY));
        helper.assertTrue(level.getBlockState(at).is(Blocks.STONE) && things(helper, at, player) == 2, "broken in the middle of taking out: " + things(helper, at, player));

        helper.setBlock(POS, shelf(Shown.EMPTY, Shown.EMPTY));
        answer(at, stone, () -> click(level, at, 1, player, book.copy()));
        helper.assertTrue(level.getBlockState(at).is(Blocks.STONE) && things(helper, at, player) == 3, "broken in the middle of putting in: " + things(helper, at, player));
        helper.killAllEntities();
        helper.succeed();
    }

    /** Creative mode says a full inventory took it and destroys it. */
    @GameTest(template = "empty", batch = "reading")
    public static void aFullInventoryLosesNothing(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(POS);
        for (boolean creative : new boolean[] {true, false}) {
            helper.setBlock(POS, shelf(Shown.EMPTY, Shown.EMPTY));
            Player player = helper.makeMockPlayer(creative ? GameType.CREATIVE : GameType.SURVIVAL);
            player.getAbilities().instabuild = creative;
            player.setPos(Vec3.atBottomCenterOf(at.south()));
            click(level, at, 0, player, new ItemStack(Items.BOOK));
            for (int slot = 0; slot < player.getInventory().items.size(); slot++) {
                player.getInventory().items.set(slot, new ItemStack(Items.STONE, 64));
            }
            click(level, at, 0, player, player.getMainHandItem());
            shows(helper, at, Shown.EMPTY, Shown.EMPTY, 0, "taken out");
            helper.assertTrue(dropped(helper, Vec3.atCenterOf(at), Items.BOOK) == 1, "one book lies on the ground, creative " + creative);
            helper.killAllEntities();
        }
        helper.succeed();
    }

    private static CompoundTag saved(ServerLevel level, BlockPos at, ItemStack... all) {
        ListTag items = new ListTag();
        for (int slot = 0; slot < all.length; slot++) {
            if (!all[slot].isEmpty()) {
                CompoundTag one = new CompoundTag();
                one.putByte("Slot", (byte) slot);
                items.add(all[slot].save(level.registryAccess(), one));
            }
        }
        CompoundTag tag = new CompoundTag();
        tag.putString("id", "neutron:fae_bookshelf");
        tag.putInt("x", at.getX());
        tag.putInt("y", at.getY());
        tag.putInt("z", at.getZ());
        tag.put("Items", items);
        return tag;
    }

    /** What is there counts, whatever the state says: after a schematic without its contents, and with damaged data. */
    @GameTest(template = "empty", batch = "reading")
    public static void aShelfSettlesAfterLoading(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos printed = helper.absolutePos(new BlockPos(0, 2, 0)), plain = helper.absolutePos(new BlockPos(2, 2, 0)), wrong = helper.absolutePos(new BlockPos(4, 2, 0)), many = helper.absolutePos(new BlockPos(0, 2, 3)), broken = helper.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(printed, shelf(Shown.KEPT_BOOK, Shown.KEPT_OTHER));
        ItemStack book = new ItemStack(Items.BOOK);
        for (BlockPos at : List.of(plain, broken)) {
            level.setBlockAndUpdate(at, shelf(Shown.EMPTY, Shown.CRYSTAL));
            level.setBlockEntity(BlockEntity.loadStatic(at, level.getBlockState(at), saved(level, at, book), level.registryAccess()));
        }
        level.setBlockAndUpdate(wrong, shelf(Shown.EMPTY, Shown.KEPT_BOOK));
        level.getBlockEntity(wrong).loadWithComponents(saved(level, wrong, book), level.registryAccess());
        level.setBlockAndUpdate(many, shelf(Shown.KEPT_BOOK, Shown.EMPTY));
        level.getBlockEntity(many).loadWithComponents(saved(level, many, book.copyWithCount(2)), level.registryAccess());
        level.setBlockAndUpdate(broken, Blocks.AIR.defaultBlockState());
        helper.assertTrue(dropped(helper, Vec3.atCenterOf(broken), Items.BOOK) == 1, "broken before it settles, it still gives its book");
        helper.killAllEntities();
        helper.runAfterDelay(3, () -> {
            shows(helper, printed, Shown.BOOK, Shown.EMPTY, 0, "printed without its contents");
            shows(helper, plain, Shown.BOOK, Shown.CRYSTAL, 1, "a book of which the state knew nothing");
            shows(helper, wrong, Shown.BOOK, Shown.BOOK, 1, "a book in the other place");
            Player player = helper.makeMockPlayer(GameType.SURVIVAL);
            click(level, wrong, 0, player, ItemStack.EMPTY);
            helper.assertTrue(player.getInventory().countItem(Items.BOOK) == 1, "it can be taken");
            IItemHandler items = level.getCapability(Capabilities.ItemHandler.BLOCK, many, Direction.DOWN);
            helper.assertTrue(items.extractItem(0, 1, true).getCount() == 1 && items.extractItem(0, 1, false).getCount() == 1, "two in one place come out one by one");
            shows(helper, many, Shown.BOOK, Shown.EMPTY, 1, "the other one stays");
            helper.assertTrue(items.extractItem(0, 64, false).getCount() == 1 && items.extractItem(0, 1, false).isEmpty(), "and comes next");
            shows(helper, many, Shown.EMPTY, Shown.EMPTY, 0, "then it is empty");
            helper.succeed();
        });
    }

    /** Through the server's own way of handling a click: a claim that denies it keeps everything in its place, and a full off hand has its turn on decoration. */
    @GameTest(template = "empty", batch = "reading_claim")
    public static void aClaimProtectsAShelf(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(POS);
        helper.setBlock(POS, shelf(Shown.EMPTY, Shown.CRYSTAL));
        click(level, at, 0, helper.makeMockPlayer(GameType.SURVIVAL), new ItemStack(Items.BOOK));
        ServerPlayer player = SubLevelGameTests.joinWithRecordedPackets(level);
        Consumer<PlayerInteractEvent.RightClickBlock> claim = event -> {
            if (event.getPos().equals(at)) {
                event.setCanceled(true);
            }
        };
        try {
            player.setGameMode(GameType.SURVIVAL);
            player.teleportTo(at.getX() + 0.5, at.getY(), at.getZ() + 2);
            NeoForge.EVENT_BUS.addListener(claim);
            Awake.whenOver(helper, () -> NeoForge.EVENT_BUS.unregister(claim));
            for (int place : new int[] {0, 1}) {
                for (ItemStack held : List.of(ItemStack.EMPTY, new ItemStack(Items.BOOK), new ItemStack(Items.DIRT))) {
                    player.setItemInHand(InteractionHand.MAIN_HAND, held.copy());
                    player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, aim(level.getBlockState(at), at, place));
                    helper.assertTrue(ItemStack.matches(player.getMainHandItem(), held), "nothing leaves the hand: " + held);
                }
            }
            shows(helper, at, Shown.BOOK, Shown.CRYSTAL, 1, "in a claim of others");
            NeoForge.EVENT_BUS.unregister(claim);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.CLOCK));
            BlockHitResult right = aim(level.getBlockState(at), at, 1);
            helper.assertTrue(!player.gameMode.useItemOn(player, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, right).consumesAction(), "an empty hand does nothing to decoration");
            player.gameMode.useItemOn(player, level, player.getOffhandItem(), InteractionHand.OFF_HAND, right);
            shows(helper, at, Shown.BOOK, Shown.KEPT_OTHER, 2, "so the other hand puts its clock there");
        } finally {
            NeoForge.EVENT_BUS.unregister(claim);
            level.getServer().getPlayerList().remove(player);
        }
        helper.succeed();
    }

    /** As a ship is copied: as a structure, over a shelf that holds something else. */
    @GameTest(template = "empty", batch = "reading")
    public static void aCopyHasItsOwnThings(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(POS), copy = at.east(2);
        helper.setBlock(POS, shelf(Shown.EMPTY, Shown.CRYSTAL));
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        click(level, at, 0, player, new ItemStack(Items.ENCHANTED_BOOK));
        StructureTemplate ship = new StructureTemplate(), read = new StructureTemplate();
        ship.fillFromWorld(level, at, new Vec3i(1, 1, 1), false, null);
        read.load(level.holderLookup(Registries.BLOCK), ship.save(new CompoundTag()));
        read.placeInWorld(level, copy, copy, new StructurePlaceSettings(), level.random, Block.UPDATE_ALL);
        shows(helper, copy, Shown.BOOK, Shown.CRYSTAL, 1, "the copy");
        click(level, copy, 0, player, ItemStack.EMPTY);
        helper.assertTrue(player.getInventory().countItem(Items.ENCHANTED_BOOK) == 1, "it holds the same book");
        shows(helper, at, Shown.BOOK, Shown.CRYSTAL, 1, "the first keeps its own");
        level.setBlockAndUpdate(at, shelf(Shown.BOOK, Shown.BOOK));
        shows(helper, at, Shown.BOOK, Shown.BOOK, 0, "another state set over it");
        helper.assertTrue(dropped(helper, Vec3.atCenterOf(at), Items.ENCHANTED_BOOK) == 1, "gives back what lay there");
        helper.killAllEntities();
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "reading")
    public static void theLecternKeepsABook(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        helper.setBlock(POS, FaeReading.LECTERN.get());
        BlockPos at = helper.absolutePos(POS);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        ItemStack book = new ItemStack(Items.WRITABLE_BOOK);
        player.setItemInHand(InteractionHand.MAIN_HAND, book);
        level.getBlockState(at).useItemOn(book, level, player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false));
        helper.assertTrue(level.getBlockState(at).getValue(LecternBlock.HAS_BOOK) && level.getBlockEntity(at) instanceof LecternBlockEntity lectern && lectern.getBook().is(Items.WRITABLE_BOOK), "a book must lie on it: " + level.getBlockState(at));
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "reading")
    public static void theLampStandsOrHangsAndShines(GameTestHelper helper) {
        BlockState lamp = FaeReading.LAMP.get().defaultBlockState();
        helper.setBlock(POS.below(), Blocks.IRON_BLOCK);
        helper.setBlock(POS, lamp);
        helper.setBlock(POS.south(), Blocks.AIR);
        helper.runAfterDelay(5, () -> {
            int beside = helper.getLevel().getBrightness(LightLayer.BLOCK, helper.absolutePos(POS.south()));
            helper.assertTrue(beside >= 13, "it must light what stands beside it, not " + beside);
            helper.setBlock(POS.below(), Blocks.AIR);
            helper.assertBlockPresent(Blocks.AIR, POS);
            helper.setBlock(POS.north(), Blocks.IRON_BLOCK);
            helper.setBlock(POS, lamp.setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH).setValue(ReadingLampBlock.WALL, true));
            helper.assertBlockPresent(FaeReading.LAMP.get(), POS);
            helper.setBlock(POS.north(), Blocks.AIR);
            helper.assertBlockPresent(Blocks.AIR, POS);
            helper.succeed();
        });
    }

    @GameTest(template = "empty", batch = "reading")
    public static void aDyeDoesNotChangeTheBench(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        helper.setBlock(POS, FaeReading.BENCH.get());
        BlockPos at = helper.absolutePos(POS);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        ItemStack dye = new ItemStack(Items.RED_DYE);
        player.setItemInHand(InteractionHand.MAIN_HAND, dye);
        level.getBlockState(at).useItemOn(dye, level, player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false));
        helper.assertTrue(level.getBlockState(at).is(FaeReading.BENCH.get()) && dye.getCount() == 1, "it stays blue and ours: " + level.getBlockState(at));
        helper.assertTrue(SeatBlock.isSeatOccupied(level, at), "one sits down with a full hand, too");
        helper.killAllEntities();
        helper.succeed();
    }

    /** All of it goes aboard with its books, and can be used there. */
    @GameTest(template = "empty", batch = "reading_ship", timeoutTicks = 200)
    public static void aLibraryGoesAboard(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 40, 0));
        Map<BlockPos, BlockState> all = new LinkedHashMap<>();
        BlockPos.betweenClosedStream(dock, dock.offset(4, 0, 3)).forEach(p -> all.put(p.immutable(), Blocks.IRON_BLOCK.defaultBlockState()));
        BlockPos shelf = dock.offset(0, 1, 0), bench = dock.offset(0, 1, 2), lamp = dock.offset(3, 1, 0), lectern = dock.offset(4, 1, 2);
        BlockState south = FaeReading.BOOKSHELF.get().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH);
        List.of(shelf, shelf.east(), shelf.above(), shelf.east().above()).forEach(p -> all.put(p, south));
        List.of(bench, bench.east()).forEach(p -> all.put(p, FaeReading.BENCH.get().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH)));
        all.put(lamp, FaeReading.LAMP.get().defaultBlockState());
        all.put(lectern, FaeReading.LECTERN.get().defaultBlockState());
        all.forEach(level::setBlockAndUpdate);
        click(level, shelf, 0, helper.makeMockPlayer(GameType.SURVIVAL), new ItemStack(Items.BOOK));
        click(level, shelf, 1, helper.makeMockPlayer(GameType.SURVIVAL), new ItemStack(BuildingParts.RESONANT_CRYSTAL.get()));
        BlockState before = level.getBlockState(shelf);
        ServerSubLevel ship = ModuleGameTests.ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, dock, List.copyOf(all.keySet()), new BoundingBox3i(dock.getX(), dock.getY(), dock.getZ(), dock.getX() + 4, dock.getY() + 2, dock.getZ() + 3)));
        BlockPos origin = ship.getPlot().getCenterBlock(), aboard = origin.offset(shelf.subtract(dock)), seat = origin.offset(bench.subtract(dock));
        long id = SubLevelAdapter.anchorOf(level, origin).subLevelId();
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(level.getBlockState(aboard).equals(before), "the shelf must come aboard as it was: " + before + ", got " + level.getBlockState(aboard));
            shows(helper, aboard, Shown.BOOK, Shown.CRYSTAL, 2, "aboard");
            shows(helper, aboard.above(), Shown.EMPTY, Shown.EMPTY, 0, "an untouched one aboard");
            helper.assertTrue(level.getBlockState(origin.offset(lamp.subtract(dock))).is(FaeReading.LAMP.get()) && level.getBlockState(origin.offset(lectern.subtract(dock))).is(FaeReading.LECTERN.get()), "lamp and lectern too");
            Player reader = helper.makeMockPlayer(GameType.SURVIVAL);
            click(level, aboard, 0, reader, ItemStack.EMPTY);
            helper.assertTrue(reader.getInventory().countItem(Items.BOOK) == 1, "a book can be taken out aboard");
            shows(helper, aboard, Shown.EMPTY, Shown.CRYSTAL, 1, "aboard, without its book");
            click(level, aboard.above(), 0, reader, new ItemStack(Items.BOOK));
            shows(helper, aboard.above(), Shown.BOOK, Shown.EMPTY, 1, "and put into another");
            var guest = ModuleGameTests.stand(helper, SubLevelAdapter.toWorldPos(level, id, Vec3.atCenterOf(bench.subtract(dock)).add(0, 0.5, 0)));
            SeatBlock.sitDown(level, seat, guest);
            helper.assertTrue(guest.isPassenger() && SeatBlock.isSeatOccupied(level, seat), "and one can sit there");
            helper.succeed();
        });
    }

    /** A ship that breaks in two keeps every book, whichever piece the shelf is on. */
    @GameTest(template = "empty", batch = "reading_split", timeoutTicks = 200)
    public static void aSplitShipKeepsTheBooksOfTheSmallPiece(GameTestHelper helper) {
        split(helper, 3, 5);
    }

    @GameTest(template = "empty", batch = "reading_split_too", timeoutTicks = 200)
    public static void aSplitShipKeepsTheBooksOfTheLargePiece(GameTestHelper helper) {
        split(helper, 5, 3);
    }

    /** Two floors joined by one block; the shelf stands on the first, `wide` by `wide` blocks, the other is `far` by `far`. */
    private static void split(GameTestHelper helper, int wide, int far) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 40, 0));
        Map<BlockPos, BlockState> all = new LinkedHashMap<>();
        BlockState iron = Blocks.IRON_BLOCK.defaultBlockState();
        BlockPos.betweenClosedStream(dock, dock.offset(wide - 1, 0, wide - 1)).forEach(p -> all.put(p.immutable(), iron));
        BlockPos joint = dock.offset(wide, 0, 1), other = joint.offset(1, 0, -1), shelf = dock.offset(1, 1, 1);
        all.put(joint, iron);
        BlockPos.betweenClosedStream(other, other.offset(far - 1, 0, far - 1)).forEach(p -> all.put(p.immutable(), iron));
        all.put(shelf, FaeReading.BOOKSHELF.get().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH));
        all.forEach(level::setBlockAndUpdate);
        for (int place : new int[] {0, 1}) {
            click(level, shelf, place, helper.makeMockPlayer(GameType.SURVIVAL), new ItemStack(Items.BOOK));
        }
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        var others = Set.copyOf(container.getAllSubLevels());
        ServerSubLevel ship = ModuleGameTests.ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, dock, List.copyOf(all.keySet()), new BoundingBox3i(dock.getX(), dock.getY(), dock.getZ(), dock.getX() + wide + far, dock.getY() + 1, dock.getZ() + Math.max(wide, far) - 1)));
        BlockPos origin = ship.getPlot().getCenterBlock();
        helper.runAfterDelay(5, () -> level.setBlockAndUpdate(origin.offset(joint.subtract(dock)), Blocks.AIR.defaultBlockState()));
        helper.runAfterDelay(25, () -> {
            int pieces = 0, shelves = 0, books = 0;
            StringBuilder seen = new StringBuilder();
            for (var piece : container.getAllSubLevels()) {
                if (others.contains(piece) || !(piece instanceof ServerSubLevel server) || server.isRemoved()) {
                    continue;
                }
                pieces++;
                ModuleGameTests.ship(helper, server);
                BlockPos middle = server.getPlot().getCenterBlock();
                for (BlockPos p : BlockPos.betweenClosed(middle.offset(-16, -8, -16), middle.offset(16, 8, 16))) {
                    if (level.getBlockState(p).is(FaeReading.BOOKSHELF.get())) {
                        shelves++;
                        int here = level.getBlockEntity(p) instanceof FaeShelfEntity kept ? kept.count() : -1;
                        books += Math.max(0, here);
                        seen.append(" piece ").append(pieces).append(": ").append(here).append(" books, ").append(level.getBlockState(p)).append(';');
                    }
                }
            }
            int loose = level.getEntitiesOfClass(ItemEntity.class, new AABB(dock).inflate(60), e -> e.getItem().is(Items.BOOK)).stream().mapToInt(e -> e.getItem().getCount()).sum();
            helper.assertTrue(pieces == 2, "it must be two ships, not " + pieces);
            helper.assertTrue(shelves == 1 && books == 2 && loose == 0, shelves + " shelves, " + books + " books kept, " + loose + " loose;" + seen);
            helper.succeed();
        });
    }

    /** Away and back, as when nobody is near or the world is closed. */
    @GameTest(template = "empty", batch = "reading_saved", timeoutTicks = 200)
    public static void aSavedShipKeepsItsBooks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 40, 0)), at = dock.offset(1, 1, 1);
        BlockPos.betweenClosedStream(dock, dock.offset(2, 0, 2)).forEach(p -> level.setBlockAndUpdate(p, Blocks.IRON_BLOCK.defaultBlockState()));
        level.setBlockAndUpdate(at, shelf(Shown.EMPTY, Shown.CRYSTAL));
        click(level, at, 0, helper.makeMockPlayer(GameType.SURVIVAL), new ItemStack(Items.ENCHANTED_BOOK));
        List<BlockPos> all = BlockPos.betweenClosedStream(dock, dock.offset(2, 1, 2)).map(BlockPos::immutable).filter(p -> !level.getBlockState(p).isAir()).toList();
        ServerSubLevel ship = ModuleGameTests.ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, dock, all, new BoundingBox3i(dock.getX(), dock.getY(), dock.getZ(), dock.getX() + 2, dock.getY() + 1, dock.getZ() + 2)));
        helper.runAfterDelay(5, () -> {
            SubLevelData saved = SubLevelSerializer.toData(ship, List.of());
            SubLevelContainer.getContainer(level).removeSubLevel(ship, SubLevelRemovalReason.UNLOADED);
            ServerSubLevel back = ModuleGameTests.ship(helper, SubLevelSerializer.fullyLoad(level, SubLevelSerializer.fromData(saved.fullTag())));
            helper.runAfterDelay(20, () -> {
                BlockPos there = back.getPlot().getCenterBlock().offset(at.subtract(dock));
                shows(helper, there, Shown.BOOK, Shown.CRYSTAL, 1, "after it was away");
                Player reader = helper.makeMockPlayer(GameType.SURVIVAL);
                click(level, there, 0, reader, ItemStack.EMPTY);
                helper.assertTrue(reader.getInventory().countItem(Items.ENCHANTED_BOOK) == 1, "with the same book");
                helper.succeed();
            });
        });
    }
}
