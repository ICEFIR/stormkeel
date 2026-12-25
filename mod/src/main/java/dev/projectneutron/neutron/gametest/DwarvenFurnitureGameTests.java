package dev.projectneutron.neutron.gametest;

import com.simibubi.create.content.contraptions.StructureTransform;
import com.simibubi.create.content.contraptions.actors.seat.SeatBlock;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.dwarven.BunkBedBlock;
import dev.projectneutron.neutron.dwarven.DwarvenBenchBlock;
import dev.projectneutron.neutron.dwarven.DwarvenFurniture;
import dev.projectneutron.neutron.dwarven.DwarvenTableBlock;
import dev.projectneutron.neutron.dwarven.IronLanternBlock;
import dev.projectneutron.neutron.dwarven.IronStoveBlock;
import dev.projectneutron.neutron.dwarven.KeepsakeBlock;
import dev.projectneutron.neutron.dwarven.NinePartBlock;
import dev.projectneutron.neutron.dwarven.SeaChartBlock;
import dev.projectneutron.neutron.dwarven.StovePipeBlock;
import dev.projectneutron.neutron.dwarven.WallRowBlock;
import dev.projectneutron.neutron.reading.Ends;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Furniture of dwarven rooms: what of it is the game's own must work as there. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DwarvenFurnitureGameTests {
    private static final BlockPos POS = new BlockPos(2, 2, 2);

    private DwarvenFurnitureGameTests() {}

    /** Uses `stack` on the top of the block at `at`, as a player who looks north does. */
    private static Player use(GameTestHelper helper, BlockPos at, ItemStack stack) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.setYRot(180);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        BlockPos on = helper.absolutePos(at);
        stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(on).add(0, 0.5, 0), Direction.UP, on, false)));
        return player;
    }

    private static void place(GameTestHelper helper, BlockPos at, Block block) {
        helper.setBlock(at.below(), Blocks.IRON_BLOCK);
        use(helper, at.below(), new ItemStack(block));
    }

    private static void click(GameTestHelper helper, BlockPos at, ItemStack stack) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        BlockPos on = helper.absolutePos(at);
        helper.getLevel().getBlockState(on).useWithoutItem(helper.getLevel(), player, new BlockHitResult(Vec3.atCenterOf(on), Direction.UP, on, false));
    }

    private static int dropped(GameTestHelper helper, Item item) {
        return helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(helper.absolutePos(POS)).inflate(6)).stream().map(ItemEntity::getItem).filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    @GameTest(template = "empty", batch = "dwarven_beds")
    public static void aBunkBedIsABedOfTheGame(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        for (BunkBedBlock bed : DwarvenFurniture.beds()) {
            helper.setBlock(POS.north().below(), Blocks.IRON_BLOCK);
            place(helper, POS, bed);
            BlockState foot = helper.getBlockState(POS), head = helper.getBlockState(POS.north());
            helper.assertTrue(foot.is(bed) && foot.getValue(BedBlock.PART) == BedPart.FOOT && head.is(bed) && head.getValue(BedBlock.PART) == BedPart.HEAD && head.getValue(BedBlock.FACING) == Direction.NORTH, "its foot lies here and its head beyond: " + foot + ", " + head);
            BlockPos pillow = helper.absolutePos(POS.north());
            helper.assertTrue(level.getBlockEntity(pillow) == null, "it needs no block entity");
            helper.assertTrue(PoiTypes.forState(head).orElseThrow().is(PoiTypes.HOME) && PoiTypes.forState(foot).isEmpty(), "a villager may live in it, as in any bed, by its head");
            helper.assertTrue(BedBlock.findStandUpPosition(EntityType.PLAYER, level, pillow, Direction.NORTH, 0).isPresent(), "one can get up beside it, and so be born there again");
            level.destroyBlock(helper.absolutePos(POS), true);
            helper.assertBlockPresent(Blocks.AIR, POS.north());
            helper.assertTrue(dropped(helper, bed.asItem()) == 1, "both halves give one bed, not " + dropped(helper, bed.asItem()));
            helper.killAllEntities();
        }
        helper.succeed();
    }

    /** Two over each other, both slept in. */
    @GameTest(template = "empty", batch = "dwarven_sleep")
    public static void twoSleepOverEachOther(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        for (int floor = 0; floor < 2; floor++) {
            BlockPos at = POS.above(floor);
            BlockState foot = DwarvenFurniture.GREEN_BED.get().defaultBlockState().setValue(BedBlock.FACING, Direction.NORTH);
            level.setBlock(helper.absolutePos(at.north()), foot.setValue(BedBlock.PART, BedPart.HEAD), Block.UPDATE_CLIENTS);
            level.setBlock(helper.absolutePos(at), foot, Block.UPDATE_CLIENTS);
        }
        for (int floor = 0; floor < 2; floor++) {
            BlockPos head = POS.above(floor).north(), pillow = helper.absolutePos(head);
            Villager one = helper.spawn(EntityType.VILLAGER, head.above(2));
            one.startSleeping(pillow);
            helper.assertTrue(one.isSleeping() && level.getBlockState(pillow).isBed(level, pillow, one), "bed " + floor + " takes a sleeper");
            helper.assertTrue(helper.getBlockState(head).getValue(BedBlock.OCCUPIED) && helper.getBlockState(head.south()).getValue(BedBlock.OCCUPIED), "bed " + floor + " is taken, both halves");
            one.stopSleeping();
            helper.assertTrue(!helper.getBlockState(head).getValue(BedBlock.OCCUPIED), "bed " + floor + " is free again");
        }
        helper.killAllEntities();
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "dwarven_table")
    public static void tablesOfOneHeadingJoinOnAllSides(GameTestHelper helper) {
        Block table = DwarvenFurniture.TABLE.get();
        List.of(POS, POS.east(), POS.south()).forEach(at -> place(helper, at, table));
        BlockState corner = helper.getBlockState(POS);
        helper.assertTrue(corner.getValue(DwarvenTableBlock.AXIS) == Direction.Axis.X, "its boards lie across the look: " + corner);
        helper.assertTrue(corner.getValue(PipeBlock.EAST) && corner.getValue(PipeBlock.SOUTH) && !corner.getValue(PipeBlock.WEST) && !corner.getValue(PipeBlock.NORTH), "it goes on to the east and the south only: " + corner);
        for (Rotation turn : Rotation.values()) {
            BlockState turned = corner.rotate(turn);
            helper.assertTrue(turned.getValue(PipeBlock.PROPERTY_BY_DIRECTION.get(turn.rotate(Direction.EAST))) && turned.getValue(PipeBlock.PROPERTY_BY_DIRECTION.get(turn.rotate(Direction.SOUTH))), turn + ": " + turned);
            helper.assertTrue(turned.getValue(DwarvenTableBlock.AXIS) == turn.rotate(Direction.EAST).getAxis(), turn + " turns the boards, too: " + turned);
        }
        helper.assertTrue(corner.mirror(Mirror.FRONT_BACK).getValue(PipeBlock.WEST) && !corner.mirror(Mirror.FRONT_BACK).getValue(PipeBlock.EAST), "a mirror changes east and west");
        helper.setBlock(POS.east(), table.defaultBlockState().setValue(DwarvenTableBlock.AXIS, Direction.Axis.Z));
        helper.assertTrue(!helper.getBlockState(POS).getValue(PipeBlock.EAST), "boards that run the other way are another table");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "dwarven_bench")
    public static void oneSitsOnABenchOfTwo(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Block bench = DwarvenFurniture.BENCH.get();
        List.of(POS, POS.east()).forEach(at -> place(helper, at, bench));
        BlockState west = helper.getBlockState(POS), east = helper.getBlockState(POS.east());   // both look south, so their left is the west
        helper.assertTrue(west.getBlock() instanceof DwarvenBenchBlock && west.getValue(HorizontalDirectionalBlock.FACING) == Direction.SOUTH, "it looks at who puts it down: " + west);
        helper.assertTrue(west.getValue(Ends.LEFT) && !west.getValue(Ends.RIGHT) && !east.getValue(Ends.LEFT) && east.getValue(Ends.RIGHT), "legs at the ends only: " + west + ", " + east);
        click(helper, POS, ItemStack.EMPTY);
        BlockPos at = helper.absolutePos(POS);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        level.getBlockState(at).useItemOn(new ItemStack(Items.RED_DYE), level, player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false));
        helper.assertTrue(SeatBlock.isSeatOccupied(level, at) && level.getBlockState(at).is(bench), "one sits there, and a dye does not change it");
        helper.killAllEntities();
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "dwarven_chest", timeoutTicks = 200)
    public static void aSeaChestKeepsThingsAndFeedsAHopper(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        helper.setBlock(POS.below(), Blocks.HOPPER);
        helper.setBlock(POS, DwarvenFurniture.SEA_CHEST.get().defaultBlockState().setValue(BarrelBlock.FACING, Direction.EAST));
        BlockPos at = helper.absolutePos(POS);
        if (!(level.getBlockEntity(at) instanceof BarrelBlockEntity chest)) {
            throw new GameTestAssertException("it must keep things, but has " + level.getBlockEntity(at));
        }
        helper.assertTrue(chest.getContainerSize() == 27, "27 places");
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        chest.startOpen(player);
        helper.assertTrue(helper.getBlockState(POS).getValue(BarrelBlock.OPEN), "its lid stands open while somebody looks in");
        chest.stopOpen(player);
        helper.assertTrue(!helper.getBlockState(POS).getValue(BarrelBlock.OPEN), "and closes after them");
        helper.assertTrue(helper.getBlockState(POS).getMenuProvider(level, at).getDisplayName().equals(DwarvenFurniture.SEA_CHEST.get().getName()), "who only watches reads its own name, too");
        ItemStack named = new ItemStack(DwarvenFurniture.SEA_CHEST.get());
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Tools"));
        chest.applyComponentsFromItemStack(named);
        helper.assertTrue(helper.getBlockState(POS).getMenuProvider(level, at).getDisplayName().getString().equals("Tools"), "and a name somebody gave it stays");
        chest.setItem(5, new ItemStack(Items.COAL, 3));
        helper.succeedWhen(() -> {
            helper.assertTrue(level.getBlockEntity(at.below()) instanceof HopperBlockEntity hopper && hopper.countItem(Items.COAL) >= 1, "a hopper below draws from it");
            level.destroyBlock(at, true);
            int coal = dropped(helper, Items.COAL) + (level.getBlockEntity(at.below()) instanceof HopperBlockEntity below ? below.countItem(Items.COAL) : 0);
            helper.assertTrue(coal == 3 && dropped(helper, DwarvenFurniture.SEA_CHEST.get().asItem()) == 1, "broken it gives back itself and all that was in it, not " + coal + " of 3");
            helper.killAllEntities();
        });
    }

    @GameTest(template = "empty", batch = "dwarven_stove")
    public static void aShovelPutsTheStoveOutAndAFlintLightsIt(GameTestHelper helper) {
        place(helper, POS, DwarvenFurniture.STOVE.get());
        helper.assertTrue(helper.getBlockState(POS).getValue(IronStoveBlock.LIT) && helper.getBlockState(POS).getLightEmission() == 13 && !helper.getBlockState(POS).hasBlockEntity(), "it burns at once, without a block entity");
        use(helper, POS, new ItemStack(Items.IRON_SHOVEL));
        helper.assertTrue(!helper.getBlockState(POS).getValue(IronStoveBlock.LIT) && helper.getBlockState(POS).getLightEmission() == 0, "a shovel puts it out");
        use(helper, POS, new ItemStack(Items.FLINT_AND_STEEL));
        helper.assertTrue(helper.getBlockState(POS).getValue(IronStoveBlock.LIT), "flint and steel light it");
        Block pipe = DwarvenFurniture.STOVE_PIPE.get();
        List.of(POS.above(), POS.above(2)).forEach(at -> use(helper, at.below(), new ItemStack(pipe)));
        helper.assertTrue(!helper.getBlockState(POS.above()).getValue(StovePipeBlock.TOP) && helper.getBlockState(POS.above(2)).getValue(StovePipeBlock.TOP), "only the last pipe has a collar");
        helper.succeed();
    }

    /** A keepsake stands on a table, and an empty hand goes once through all looks; a full hand changes nothing. */
    @GameTest(template = "empty", batch = "dwarven_looks")
    public static void anEmptyHandTakesTheNextLook(GameTestHelper helper) {
        helper.setBlock(POS.below(), DwarvenFurniture.TABLE.get());
        use(helper, POS.below(), new ItemStack(DwarvenFurniture.KEEPSAKE.get()));
        BlockState first = helper.getBlockState(POS);
        helper.assertTrue(first.is(DwarvenFurniture.KEEPSAKE.get()) && first.getValue(KeepsakeBlock.SUNK) == 1, "it stands on the table, not over it: " + first);
        click(helper, POS, new ItemStack(Items.STICK));
        helper.assertTrue(helper.getBlockState(POS) == first, "a full hand changes nothing");
        Player guest = helper.makeMockPlayer(GameType.ADVENTURE);
        guest.getAbilities().mayBuild = false;
        BlockPos on = helper.absolutePos(POS);
        first.useWithoutItem(helper.getLevel(), guest, new BlockHitResult(Vec3.atCenterOf(on), Direction.UP, on, false));
        helper.assertTrue(helper.getBlockState(POS) == first, "nor does who may not build");
        for (KeepsakeBlock.Thing thing : KeepsakeBlock.Thing.values()) {
            BlockState now = helper.getBlockState(POS);
            helper.assertTrue(now.getValue(KeepsakeBlock.THING) == thing && now.getLightEmission() == (thing == KeepsakeBlock.Thing.CANDLE ? 5 : thing == KeepsakeBlock.Thing.CAP ? 3 : 0), "now " + thing + ": " + now);
            click(helper, POS, ItemStack.EMPTY);
        }
        helper.assertTrue(helper.getBlockState(POS) == first, "after twelve it begins again");
        helper.setBlock(POS, DwarvenFurniture.COAT_HOOKS.get());
        click(helper, POS, ItemStack.EMPTY);
        helper.assertTrue(helper.getBlockState(POS).getValue(WallRowBlock.Hooks.HUNG) == WallRowBlock.Hooks.Hung.OCHRE_VIOLET, "hooks, too");
        helper.setBlock(POS, DwarvenFurniture.WALL_SHELF.get());
        click(helper, POS, ItemStack.EMPTY);
        helper.assertTrue(helper.getBlockState(POS).getValue(WallRowBlock.Shelf.KEPT) == WallRowBlock.Shelf.Kept.BOOKS, "and shelves");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "dwarven_lantern")
    public static void aLanternHangsWhereSomethingHoldsIt(GameTestHelper helper) {
        IronLanternBlock lantern = DwarvenFurniture.LANTERN.get();
        for (AttachFace face : AttachFace.values()) {
            BlockState state = lantern.defaultBlockState().setValue(IronLanternBlock.FACE, face).setValue(HorizontalDirectionalBlock.FACING, Direction.EAST);
            Direction holder = face == AttachFace.WALL ? Direction.WEST : face == AttachFace.FLOOR ? Direction.DOWN : Direction.UP;
            helper.setBlock(POS.relative(holder), face == AttachFace.CEILING ? Blocks.CHAIN : Blocks.IRON_BLOCK);
            helper.setBlock(POS, state);
            helper.assertTrue(helper.getBlockState(POS) == state && state.getLightEmission() == 15, "it holds at the " + face + ": " + helper.getBlockState(POS));
            helper.setBlock(POS.relative(holder), Blocks.AIR);
            helper.assertBlockPresent(Blocks.AIR, POS);
        }
        helper.killAllEntities();
        helper.succeed();
    }

    /** The state of each of the nine parts round `middle`, or null where there is none. */
    private static void whole(GameTestHelper helper, BlockPos middle, BlockState one, Direction across, Direction along, String when) {
        for (int part = 0; part < 9; part++) {
            BlockState wanted = one.setValue(NinePartBlock.ACROSS, part % 3).setValue(NinePartBlock.ALONG, part / 3), got = helper.getBlockState(middle.relative(across, part % 3 - 1).relative(along, part / 3 - 1));
            helper.assertTrue(got == wanted, when + ": wanted " + wanted + ", got " + got);
        }
    }

    /** A wheel and a banner come and go as a whole, whichever part is broken, and give one item back. */
    @GameTest(template = "empty", batch = "dwarven_nine")
    public static void whatIsThreeBlocksWideComesAndGoesAsAWhole(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos middle = POS.above(2);
        for (NinePartBlock block : List.of(DwarvenFurniture.WHEEL_LAMP.get(), DwarvenFurniture.MOUNTAIN_BANNER.get())) {
            Direction across = Direction.EAST, along = block == DwarvenFurniture.WHEEL_LAMP.get() ? Direction.SOUTH : Direction.DOWN;
            for (int part = 0; part < 9; part++) {
                helper.setBlock(middle.below(), Blocks.IRON_BLOCK);
                BlockState one = put(helper, middle, block);
                whole(helper, middle, one, across, along, block + ", part " + part);
                level.destroyBlock(helper.absolutePos(middle.relative(across, part % 3 - 1).relative(along, part / 3 - 1)), true);
                for (int other = 0; other < 9; other++) {
                    helper.assertBlockPresent(Blocks.AIR, middle.relative(across, other % 3 - 1).relative(along, other / 3 - 1));
                }
                helper.assertTrue(dropped(helper, block.asItem()) == 1, block + " broken at part " + part + " gives one, not " + dropped(helper, block.asItem()));
                helper.killAllEntities();
            }
            put(helper, middle, block);
            BlockPos corner = middle.relative(across).relative(along);
            Player maker = helper.makeMockPlayer(GameType.CREATIVE);
            block.playerWillDestroy(level, helper.absolutePos(corner), helper.getBlockState(corner), maker);
            level.setBlock(helper.absolutePos(corner), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            helper.assertBlockPresent(Blocks.AIR, middle);
            helper.assertTrue(dropped(helper, block.asItem()) == 0, "whoever has all things gets none back");
            helper.setBlock(corner, Blocks.IRON_BLOCK);
            put(helper, middle, block);
            helper.assertBlockPresent(Blocks.AIR, middle);
            helper.setBlock(corner, Blocks.AIR);
        }
        helper.succeed();
    }

    /** Puts a thing down with its middle at `middle`, on whatever is below, by a player who looks north. */
    private static BlockState put(GameTestHelper helper, BlockPos middle, Block block) {
        BlockPos at = helper.absolutePos(middle);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.setYRot(180);
        ItemStack stack = new ItemStack(block);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        if (block == DwarvenFurniture.MOUNTAIN_BANNER.get()) {   // against a wall behind it; below it there is no room for a floor
            helper.setBlock(middle.below(), Blocks.AIR);
            helper.setBlock(middle.north(), Blocks.IRON_BLOCK);
            stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(at).add(0, 0, -0.5), Direction.SOUTH, at.north(), false)));
        } else {
            stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(at).add(0, -0.5, 0), Direction.UP, at.below(), false)));
        }
        return helper.getBlockState(middle);
    }

    /** Turned or mirrored, as with a ship or a structure, all parts still find each other, and a sign stays readable. */
    @GameTest(template = "empty", batch = "dwarven_nine_turned")
    public static void nineTurnedPartsStillMakeOne(GameTestHelper helper) {
        for (NinePartBlock block : List.of(DwarvenFurniture.WHEEL_LAMP.get(), DwarvenFurniture.MOUNTAIN_BANNER.get())) {
            boolean lamp = block == DwarvenFurniture.WHEEL_LAMP.get();
            BlockState one = block.defaultBlockState();   // a banner that looks north has its right in the west
            for (Rotation turn : Rotation.values()) {
                for (Mirror mirror : Mirror.values()) {
                    BlockState turned = one.mirror(mirror).rotate(turn);
                    Direction across = lamp ? Direction.EAST : turned.getValue(HorizontalDirectionalBlock.FACING).getCounterClockWise(), along = lamp ? Direction.SOUTH : Direction.DOWN;
                    for (int part = 0; part < 9; part++) {
                        BlockState state = one.setValue(NinePartBlock.ACROSS, part % 3).setValue(NinePartBlock.ALONG, part / 3).mirror(mirror).rotate(turn);
                        Direction ours = lamp ? Direction.EAST : Direction.WEST;
                        BlockPos from = BlockPos.ZERO.relative(ours, part % 3 - 1).relative(along, part / 3 - 1);
                        BlockPos to = StructureTemplate.transform(from, mirror, turn, BlockPos.ZERO);
                        BlockPos wanted = BlockPos.ZERO.relative(across, state.getValue(NinePartBlock.ACROSS) - 1).relative(along, state.getValue(NinePartBlock.ALONG) - 1);
                        helper.assertTrue(to.equals(wanted), block + ", " + mirror + ", " + turn + ", part " + part + ": lies at " + to + ", but says " + wanted);
                    }
                }
            }
        }
        helper.succeed();
    }

    /** A command or a structure may bring only some parts: what is not whole goes by itself, and only the middle gives something back. */
    @GameTest(template = "empty", batch = "dwarven_nine_partly")
    public static void whatIsNotWholeGoesByItself(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos middle = POS.above(2);
        BlockState lamp = DwarvenFurniture.WHEEL_LAMP.get().defaultBlockState();
        helper.startSequence().thenExecute(() -> level.setBlock(helper.absolutePos(middle), lamp, Block.UPDATE_CLIENTS))   // as a command does
            .thenExecuteAfter(3, () -> {
                helper.assertBlockPresent(Blocks.AIR, middle);
                helper.killAllEntities();
                bring(helper, middle, lamp, 8);
            }).thenExecuteAfter(3, () -> {
                for (int part = 0; part < 9; part++) {
                    helper.assertBlockPresent(Blocks.AIR, middle.offset(part % 3 - 1, 0, part / 3 - 1));
                }
                helper.assertTrue(dropped(helper, DwarvenFurniture.WHEEL_LAMP.get().asItem()) == 1, "eight parts give one lamp back, not " + dropped(helper, DwarvenFurniture.WHEEL_LAMP.get().asItem()));
                helper.killAllEntities();
                bring(helper, middle, lamp, -1);
            }).thenExecuteAfter(5, () -> {
                whole(helper, middle, lamp, Direction.EAST, Direction.SOUTH, "brought whole");
                helper.assertTrue(dropped(helper, DwarvenFurniture.WHEEL_LAMP.get().asItem()) == 0, "and nothing falls off");
            }).thenSucceed();
    }

    /** Whatever is set, replaced or taken away in a row, each chart is single or has one partner that knows it. */
    @GameTest(template = "empty", batch = "dwarven_chart_row")
    public static void inARowNoChartHasTwoPartners(GameTestHelper helper) {
        BlockState chart = DwarvenFurniture.SEA_CHART.get().defaultBlockState();
        for (Direction front : Direction.Plane.HORIZONTAL) {
            Direction right = front.getCounterClockWise();
            BlockPos start = POS.above().relative(right.getOpposite(), 2);
            for (int[] order : new int[][] {{1, 2, 0, 1}, {1, 0, 2, 1}}) {   // a pair, a single beside it, and then the half in the middle anew
                for (int at : order) {
                    command(helper, start.relative(right, at), chart.setValue(HorizontalDirectionalBlock.FACING, front));
                    partners(helper, start, right, front + ", replaced");
                }
                for (int at = 0; at < 5; at++) {
                    helper.setBlock(start.relative(right, at), Blocks.AIR);
                }
            }
            RandomSource dice = RandomSource.create(7 + front.get2DDataValue());
            for (int step = 0; step < 400; step++) {
                BlockState next = dice.nextInt(4) == 0 ? Blocks.AIR.defaultBlockState() : chart.setValue(HorizontalDirectionalBlock.FACING, dice.nextInt(8) == 0 ? front.getOpposite() : front)
                    .setValue(Ends.LEFT, dice.nextBoolean()).setValue(Ends.RIGHT, dice.nextBoolean()).setValue(KeepsakeBlock.SUNK, dice.nextInt(6) == 0 ? 1 : 0);
                command(helper, start.relative(right, dice.nextInt(5)), next);
                partners(helper, start, right, front + ", step " + step + " with " + next);
            }
            for (int at = 0; at < 5; at++) {
                helper.setBlock(start.relative(right, at), Blocks.AIR);
            }
        }
        helper.succeed();
    }

    private static void partners(GameTestHelper helper, BlockPos start, Direction right, String when) {
        for (int at = 0; at < 5; at++) {
            BlockPos pos = start.relative(right, at);
            BlockState state = helper.getBlockState(pos);
            if (state.isAir()) {
                continue;
            }
            helper.assertTrue(state.getValue(Ends.LEFT) || state.getValue(Ends.RIGHT), when + ": a chart in the middle of two, " + state);
            Direction left = state.getValue(HorizontalDirectionalBlock.FACING).getClockWise();
            if (!state.getValue(Ends.LEFT)) {
                BlockState other = helper.getBlockState(pos.relative(left));
                helper.assertTrue(other == state.setValue(Ends.LEFT, true).setValue(Ends.RIGHT, false), when + ": the left half of " + state + " is " + other);
            }
            if (!state.getValue(Ends.RIGHT)) {
                BlockState other = helper.getBlockState(pos.relative(left.getOpposite()));
                helper.assertTrue(other == state.setValue(Ends.RIGHT, true).setValue(Ends.LEFT, false), when + ": the right half of " + state + " is " + other);
            }
        }
    }

    /** Sets a block as `/setblock` does: it looks at its neighbours first. */
    private static void command(GameTestHelper helper, BlockPos at, BlockState state) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(at);
        BlockState fitted = Block.updateFromNeighbourShapes(state, level, pos);
        level.setBlock(pos, fitted.isAir() ? state : fitted, Block.UPDATE_CLIENTS);
        level.blockUpdated(pos, state.getBlock());
    }

    /** Sets the parts one by one and quietly, as a structure does, all but one. */
    private static void bring(GameTestHelper helper, BlockPos middle, BlockState one, int without) {
        for (int part = 0; part < 9; part++) {
            if (part != without) {
                helper.getLevel().setBlock(helper.absolutePos(middle.offset(part % 3 - 1, 0, part / 3 - 1)), one.setValue(NinePartBlock.ACROSS, part % 3).setValue(NinePartBlock.ALONG, part / 3), Block.UPDATE_CLIENTS);
            }
        }
    }

    /** A lamp does not go through somebody who stands under its rim, nor over the edge of what a player may touch; a cloth goes in front of anybody. */
    @GameTest(template = "empty", batch = "dwarven_nine_room")
    public static void allNinePlacesMustBeFree(GameTestHelper helper) {
        BlockPos middle = POS.above(2);
        var someone = ModuleGameTests.stand(helper, Vec3.atBottomCenterOf(helper.absolutePos(middle.west())));
        helper.setBlock(middle.below(), Blocks.IRON_BLOCK);
        put(helper, middle, DwarvenFurniture.WHEEL_LAMP.get());
        helper.assertBlockPresent(Blocks.AIR, middle);
        BlockState cloth = put(helper, middle, DwarvenFurniture.MOUNTAIN_BANNER.get());
        helper.assertTrue(cloth.is(DwarvenFurniture.MOUNTAIN_BANNER.get()), "a cloth is in nobody's way: " + cloth);
        helper.getLevel().destroyBlock(helper.absolutePos(middle), false);
        someone.discard();
        helper.setBlock(middle.north(), Blocks.AIR);   // the wall behind the cloth
        helper.setBlock(middle.below(), Blocks.IRON_BLOCK);
        helper.assertTrue(put(helper, middle, DwarvenFurniture.WHEEL_LAMP.get()).is(DwarvenFurniture.WHEEL_LAMP.get()), "with room on all sides it hangs");
        helper.getLevel().destroyBlock(helper.absolutePos(middle), false);   // so only the border can be in its way now
        double size = helper.getLevel().getWorldBorder().getSize(), x = helper.getLevel().getWorldBorder().getCenterX(), z = helper.getLevel().getWorldBorder().getCenterZ();
        try {   // the edge runs between the middle and its western neighbour
            helper.getLevel().getWorldBorder().setCenter(helper.absolutePos(middle).getX() + 50, helper.absolutePos(middle).getZ());
            helper.getLevel().getWorldBorder().setSize(100);
            put(helper, middle, DwarvenFurniture.WHEEL_LAMP.get());
            helper.assertBlockPresent(Blocks.AIR, middle);
        } finally {
            helper.getLevel().getWorldBorder().setCenter(x, z);
            helper.getLevel().getWorldBorder().setSize(size);
        }
        helper.assertTrue(put(helper, middle, DwarvenFurniture.WHEEL_LAMP.get()).is(DwarvenFurniture.WHEEL_LAMP.get()), "and again when the border is far");
        helper.killAllEntities();
        helper.succeed();
    }

    /** Under the rim one bumps against a lantern only, and that hangs where it is drawn: on the outer side of each middle block. */
    @GameTest(template = "empty", batch = "dwarven_lamp_shape")
    public static void aLanternUnderTheWheelTakesOnlyItsOwnRoom(GameTestHelper helper) {
        BlockState lamp = DwarvenFurniture.WHEEL_LAMP.get().defaultBlockState();
        for (int part = 0; part < 9; part++) {
            int x = part % 3 - 1, z = part / 3 - 1;
            List<AABB> low = lamp.setValue(NinePartBlock.ACROSS, part % 3).setValue(NinePartBlock.ALONG, part / 3).getCollisionShape(helper.getLevel(), BlockPos.ZERO).toAabbs().stream().filter(box -> box.minY < 0.5).toList();
            helper.assertTrue(low.size() == Math.abs(x + z) % 2, "part " + part + ": " + low);
            for (AABB box : low) {
                Vec3 middle = box.getCenter().subtract(0.5, 0, 0.5);
                helper.assertTrue(box.getXsize() < 0.5 && box.getZsize() < 0.5 && middle.x * x + middle.z * z > 0.2, "part " + part + ": " + box);
            }
        }
        helper.succeed();
    }

    /** Lamp and banner go aboard whole, and a part broken there takes the rest along. */
    @GameTest(template = "empty", batch = "dwarven_nine_ship", timeoutTicks = 200)
    public static void lampAndBannerGoAboard(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos dock = helper.absolutePos(new BlockPos(0, 40, 0)), lamp = dock.offset(1, 4, 2), cloth = dock.offset(1, 2, 0);
        Map<BlockPos, BlockState> all = new LinkedHashMap<>();
        for (BlockPos at : BlockPos.betweenClosed(dock.offset(0, 0, -1), dock.offset(2, 0, 3))) {
            all.put(at.immutable(), Blocks.IRON_BLOCK.defaultBlockState());
        }
        for (BlockPos at : BlockPos.betweenClosed(dock.offset(0, 1, -1), dock.offset(2, 5, -1))) {
            all.put(at.immutable(), Blocks.IRON_BLOCK.defaultBlockState());
        }
        for (BlockPos at : BlockPos.betweenClosed(dock.offset(0, 5, 0), dock.offset(2, 5, 3))) {
            all.put(at.immutable(), Blocks.IRON_BLOCK.defaultBlockState());
        }
        BlockState wheel = DwarvenFurniture.WHEEL_LAMP.get().defaultBlockState(), banner = DwarvenFurniture.MOUNTAIN_BANNER.get().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH);
        for (int part = 0; part < 9; part++) {
            all.put(lamp.offset(part % 3 - 1, 0, part / 3 - 1), wheel.setValue(NinePartBlock.ACROSS, part % 3).setValue(NinePartBlock.ALONG, part / 3));
            all.put(cloth.offset(part % 3 - 1, 1 - part / 3, 0), banner.setValue(NinePartBlock.ACROSS, part % 3).setValue(NinePartBlock.ALONG, part / 3));
        }
        all.forEach(level::setBlockAndUpdate);
        ServerSubLevel ship = ModuleGameTests.ship(helper, SubLevelAssemblyHelper.assembleBlocks(level, dock, List.copyOf(all.keySet()), new BoundingBox3i(dock.getX(), dock.getY(), dock.getZ() - 1, dock.getX() + 3, dock.getY() + 6, dock.getZ() + 4)));
        BlockPos origin = ship.getPlot().getCenterBlock();
        helper.runAfterDelay(5, () -> {
            all.forEach((at, state) -> helper.assertTrue(level.getBlockState(origin.offset(at.subtract(dock))) == state, state + " must come aboard, but there is " + level.getBlockState(origin.offset(at.subtract(dock)))));
            helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(dock).inflate(12)).isEmpty(), "and nothing falls off");
            level.destroyBlock(origin.offset(lamp.subtract(dock)).offset(1, 0, 1), false);
            for (int part = 0; part < 9; part++) {
                helper.assertTrue(level.getBlockState(origin.offset(lamp.subtract(dock)).offset(part % 3 - 1, 0, part / 3 - 1)).isAir(), "aboard, too, one part takes the others along");
            }
            helper.succeed();
        });
    }

    @GameTest(template = "empty", batch = "dwarven_chart_step")
    public static void chartsDoNotJoinOverAStepAndTurnInAMirror(GameTestHelper helper) {
        BlockState chart = DwarvenFurniture.SEA_CHART.get().defaultBlockState();
        for (boolean high : new boolean[] {false, true}) {   // whichever lies there first
            BlockPos table = POS, block = POS.east();
            helper.setBlock(table.below(), DwarvenFurniture.TABLE.get());
            helper.setBlock(block.below(), Blocks.IRON_BLOCK);
            for (BlockPos at : high ? List.of(block, table) : List.of(table, block)) {
                use(helper, at.below(), new ItemStack(DwarvenFurniture.SEA_CHART.get()));
            }
            for (BlockPos at : List.of(table, block)) {
                BlockState got = helper.getBlockState(at);
                helper.assertTrue(got.is(DwarvenFurniture.SEA_CHART.get()) && got.getValue(Ends.LEFT) && got.getValue(Ends.RIGHT), "over a step each is its own: " + got);
                helper.setBlock(at, Blocks.AIR);
            }
        }
        BlockState left = chart.setValue(Ends.RIGHT, false);
        for (Direction front : Direction.Plane.HORIZONTAL) {   // set by a command, whichever half comes first
            for (boolean rightFirst : new boolean[] {false, true}) {
                BlockState one = left.setValue(HorizontalDirectionalBlock.FACING, front), two = one.setValue(Ends.LEFT, false).setValue(Ends.RIGHT, true);
                BlockPos beside = POS.relative(front.getCounterClockWise());
                List<BlockPos> order = rightFirst ? List.of(beside, POS) : List.of(POS, beside);
                order.forEach(at -> command(helper, at, at.equals(POS) ? one : two));
                helper.assertTrue(helper.getBlockState(POS) == one && helper.getBlockState(beside) == two, front + ": both halves stay one chart, not " + helper.getBlockState(POS) + ", " + helper.getBlockState(beside));
                order.forEach(at -> helper.setBlock(at, Blocks.AIR));
            }
        }
        for (Mirror mirror : List.of(Mirror.FRONT_BACK, Mirror.LEFT_RIGHT)) {
            BlockState by = ((SeaChartBlock) left.getBlock()).transform(left, new StructureTransform(BlockPos.ZERO, Direction.Axis.Y, Rotation.NONE, mirror));
            helper.assertTrue(by == left.mirror(mirror) && !by.getValue(Ends.LEFT) && by.getValue(Ends.RIGHT), "Create and the game mirror alike: " + by + ", " + left.mirror(mirror));
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "dwarven_chart")
    public static void twoChartsMakeOneOnATable(GameTestHelper helper) {
        List<BlockPos> row = List.of(POS, POS.east(), POS.east(2));
        row.forEach(at -> helper.setBlock(at.below(), DwarvenFurniture.TABLE.get()));
        row.forEach(at -> use(helper, at.below(), new ItemStack(DwarvenFurniture.SEA_CHART.get())));
        BlockState a = helper.getBlockState(row.get(0)), b = helper.getBlockState(row.get(1)), c = helper.getBlockState(row.get(2));
        helper.assertTrue(a.is(DwarvenFurniture.SEA_CHART.get()) && a.getValue(KeepsakeBlock.SUNK) == 1, "it lies on the table: " + a);
        helper.assertTrue(a.getValue(Ends.LEFT) && !a.getValue(Ends.RIGHT) && !b.getValue(Ends.LEFT) && b.getValue(Ends.RIGHT), "two make one: " + a + ", " + b);
        helper.assertTrue(c.getValue(Ends.LEFT) && c.getValue(Ends.RIGHT), "a third begins the next: " + c);
        helper.setBlock(row.get(0), Blocks.AIR);
        helper.assertTrue(helper.getBlockState(row.get(1)).getValue(Ends.LEFT), "one left over ends on both sides");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "dwarven_carpet")
    public static void aCarpetJoinsAndNeedsAFloor(GameTestHelper helper) {
        Block carpet = DwarvenFurniture.CARPET.get();
        List.of(POS, POS.east(), POS.south()).forEach(at -> place(helper, at, carpet));
        BlockState corner = helper.getBlockState(POS);
        helper.assertTrue(corner.is(carpet) && corner.getValue(PipeBlock.EAST) && corner.getValue(PipeBlock.SOUTH) && !corner.getValue(PipeBlock.WEST) && !corner.getValue(PipeBlock.NORTH), "it goes on to the east and the south only: " + corner);
        helper.setBlock(POS.east().below(), Blocks.AIR);
        helper.assertBlockPresent(Blocks.AIR, POS.east());
        helper.assertTrue(!helper.getBlockState(POS).getValue(PipeBlock.EAST), "and has a border there now");
        helper.killAllEntities();
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "dwarven_stool")
    public static void oneSitsOnAStool(GameTestHelper helper) {
        place(helper, POS, DwarvenFurniture.STOOL.get());
        click(helper, POS, ItemStack.EMPTY);
        ServerLevel level = helper.getLevel();
        BlockPos at = helper.absolutePos(POS);
        level.getBlockState(at).useItemOn(new ItemStack(Items.RED_DYE), level, helper.makeMockPlayer(GameType.SURVIVAL), InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false));
        helper.assertTrue(SeatBlock.isSeatOccupied(level, at) && level.getBlockState(at).is(DwarvenFurniture.STOOL.get()), "one sits there, and a dye does not change it");
        helper.killAllEntities();
        helper.succeed();
    }

    /** Along a wall hooks, shelves and book cases go on in each other, and their space turns with them. */
    @GameTest(template = "empty", batch = "dwarven_walls")
    public static void aRowAlongAWallEndsAtItsEnds(GameTestHelper helper) {
        for (Block block : List.of(DwarvenFurniture.COAT_HOOKS.get(), DwarvenFurniture.WALL_SHELF.get(), DwarvenFurniture.BOOKSHELF.get())) {
            List.of(POS, POS.east(), POS.east(2)).forEach(at -> place(helper, at, block));
            BlockState middle = helper.getBlockState(POS.east());
            helper.assertTrue(middle.is(block) && !middle.getValue(Ends.LEFT) && !middle.getValue(Ends.RIGHT) && helper.getBlockState(POS).getValue(Ends.LEFT) && helper.getBlockState(POS.east(2)).getValue(Ends.RIGHT), "three in a row: " + middle);
            for (Direction way : Direction.Plane.HORIZONTAL) {
                AABB space = block.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, way).getShape(helper.getLevel(), helper.absolutePos(POS)).bounds();
                Vec3 middleOf = space.getCenter().subtract(0.5, 0.5, 0.5);
                helper.assertTrue(middleOf.x * way.getStepX() + middleOf.z * way.getStepZ() < -0.1, "it stands at its back when it looks " + way + ": " + space);
            }
            List.of(POS, POS.east(), POS.east(2)).forEach(at -> helper.setBlock(at, Blocks.AIR));
        }
        helper.succeed();
    }

    /** A lamp let into an iron floor lights the room as if nothing were round it. */
    @GameTest(template = "empty", batch = "dwarven_lamp", timeoutTicks = 600)
    public static void theFlushLampLightsTheRoom(GameTestHelper helper) {
        BlockPos.betweenClosed(POS.offset(-1, 0, -1), POS.offset(1, 0, 1)).forEach(at -> helper.setBlock(at, Blocks.IRON_BLOCK));
        helper.setBlock(POS, BuildingBlocks.DARK_IRON_LAMP.get());
        BlockPos over = helper.absolutePos(POS.above());
        helper.startSequence().thenIdle(20).thenWaitUntil(() -> {
            int near = helper.getLevel().getBrightness(LightLayer.BLOCK, over), beside = helper.getLevel().getBrightness(LightLayer.BLOCK, over.east());
            helper.assertTrue(near == 14 && beside == 13, "over the lamp " + near + ", over the floor beside it " + beside);
        }).thenSucceed();
    }
}
