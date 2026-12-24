package dev.projectneutron.neutron.gametest;

import com.simibubi.create.content.contraptions.actors.seat.SeatBlock;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.reading.FaeBookshelfBlock;
import dev.projectneutron.neutron.reading.FaeReading;
import dev.projectneutron.neutron.reading.LayerBlock;
import dev.projectneutron.neutron.reading.ReadingLampBlock;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChiseledBookShelfBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.LecternBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.minecraft.world.level.block.entity.LecternBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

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

    /** A click on one of the six places, counted as Minecraft does: from the upper left, seen from the front. */
    private static void click(ServerLevel level, BlockPos at, int slot, Player player, ItemStack stack) {
        BlockState state = level.getBlockState(at);
        Direction front = state.getValue(HorizontalDirectionalBlock.FACING), right = front.getCounterClockWise();
        Vec3 hit = Vec3.atCenterOf(at).add(Vec3.atLowerCornerOf(front.getNormal()).scale(0.21)).add(Vec3.atLowerCornerOf(right.getNormal()).scale((slot % 3 - 1) * 0.33)).add(0, slot < 3 ? 0.25 : -0.25, 0);
        BlockHitResult result = new BlockHitResult(hit, front, at, false);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        if (!state.useItemOn(stack, level, player, InteractionHand.MAIN_HAND, result).consumesAction()) {
            state.useWithoutItem(level, player, result);
        }
    }

    private static boolean[] taken(BlockState state) {
        boolean[] out = new boolean[6];
        for (int i = 0; i < 6; i++) {
            out[i] = state.getValue(ChiseledBookShelfBlock.SLOT_OCCUPIED_PROPERTIES.get(i));
        }
        return out;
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
    public static void everyPlaceTakesABookAndGivesItBack(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        for (Direction front : Direction.Plane.HORIZONTAL) {
            helper.setBlock(POS, FaeReading.BOOKSHELF.get().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, front));
            BlockPos at = helper.absolutePos(POS);
            for (int slot = 0; slot < 6; slot++) {
                Player player = helper.makeMockPlayer(GameType.SURVIVAL);
                click(level, at, slot, player, new ItemStack(Items.BOOK));
                helper.assertTrue(taken(level.getBlockState(at))[slot] && player.getMainHandItem().isEmpty(), front + ": place " + slot + " must take the book, " + level.getBlockState(at));
            }
            helper.assertTrue(((ChiseledBookShelfBlockEntity) level.getBlockEntity(at)).count() == 6, "six books in it");
            Player reader = helper.makeMockPlayer(GameType.SURVIVAL);
            click(level, at, 4, reader, ItemStack.EMPTY);
            helper.assertTrue(reader.getInventory().countItem(Items.BOOK) == 1 && !taken(level.getBlockState(at))[4], front + ": a book comes out and leaves a gap");
            helper.setBlock(POS, Blocks.AIR);
            helper.assertItemEntityCountIs(Items.BOOK, POS, 3, 5);
            helper.killAllEntities();
        }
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
        for (int slot : new int[] {0, 2, 3}) {
            click(level, shelf, slot, helper.makeMockPlayer(GameType.SURVIVAL), new ItemStack(Items.BOOK));
        }
        BlockState before = level.getBlockState(shelf);
        ServerSubLevel ship = ModuleGameTests.ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, dock, List.copyOf(all.keySet()), new BoundingBox3i(dock.getX(), dock.getY(), dock.getZ(), dock.getX() + 4, dock.getY() + 2, dock.getZ() + 3)));
        BlockPos origin = ship.getPlot().getCenterBlock(), aboard = origin.offset(shelf.subtract(dock)), seat = origin.offset(bench.subtract(dock));
        long id = SubLevelAdapter.anchorOf(level, origin).subLevelId();
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(level.getBlockState(aboard).equals(before), "the shelf must come aboard as it was: " + before + ", got " + level.getBlockState(aboard));
            helper.assertTrue(level.getBlockEntity(aboard) instanceof ChiseledBookShelfBlockEntity books && books.count() == 3, "with its three books");
            helper.assertTrue(level.getBlockState(origin.offset(lamp.subtract(dock))).is(FaeReading.LAMP.get()) && level.getBlockState(origin.offset(lectern.subtract(dock))).is(FaeReading.LECTERN.get()), "lamp and lectern too");
            Player reader = helper.makeMockPlayer(GameType.SURVIVAL);
            click(level, aboard, 2, reader, ItemStack.EMPTY);
            helper.assertTrue(reader.getInventory().countItem(Items.BOOK) == 1 && !taken(level.getBlockState(aboard))[2], "a book can be taken out aboard");
            var guest = ModuleGameTests.stand(helper, SubLevelAdapter.toWorldPos(level, id, Vec3.atCenterOf(bench.subtract(dock)).add(0, 0.5, 0)));
            SeatBlock.sitDown(level, seat, guest);
            helper.assertTrue(guest.isPassenger() && SeatBlock.isSeatOccupied(level, seat), "and one can sit there");
            helper.succeed();
        });
    }
}
