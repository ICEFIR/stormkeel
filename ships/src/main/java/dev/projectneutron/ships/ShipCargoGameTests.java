package dev.projectneutron.ships;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.contraptions.ControlledContraptionEntity;
import com.simibubi.create.content.contraptions.actors.seat.SeatBlock;
import com.simibubi.create.content.contraptions.actors.seat.SeatEntity;
import com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import dev.projectneutron.neutron.gametest.Awake;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Nothing loose is lost or doubled. Every loose thing lives in exactly one level at a time: in the host level while it is
 * aboard, in the world otherwise. The tests count things in both levels together, most of them in every tick.
 */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipCargoGameTests {
    private ShipCargoGameTests() {}

    // --- Counting. ---

    private static AABB around(ServerShip ship) {
        return AABB.ofSize(ship.pose().position(), 160, 400, 160);
    }

    private static List<Entity> loose(ServerShip ship) {
        List<Entity> all = new ArrayList<>(ship.host.getEntities((Entity) null, EntityTraffic.space(ship).inflate(40)));
        all.addAll(ship.worldLevel().getEntities((Entity) null, around(ship)));
        return all;
    }

    private static int in(ItemStack stack, Item item) {
        int inside = 0;
        for (ItemStack content : stack.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).nonEmptyItems()) {
            inside += in(content, item);
        }
        return (stack.is(item) ? stack.getCount() : 0) + inside * stack.getCount();
    }

    /** How many of an item exist: placed in the hull, stored in it, or loose in either level. */
    private static int count(ServerShip ship, Item item) {
        int count = 0;
        for (Entity entity : loose(ship)) {
            if (entity instanceof ItemEntity drop) {
                count += in(drop.getItem(), item);
            } else if (entity instanceof FallingBlockEntity falling && falling.getBlockState().getBlock().asItem() == item) {
                count++;
            }
        }
        BlockPos far = ship.origin.offset(ship.size.getX() - 1, ship.size.getY() - 1, ship.size.getZ() - 1);
        for (BlockPos pos : BlockPos.betweenClosed(ship.origin, far)) {
            if (ship.host.getBlockState(pos).getBlock().asItem() == item) {
                count++;
            }
            if (ship.host.getBlockEntity(pos) instanceof Container container) {
                count += container.countItem(item);
                for (int slot = 0; slot < container.getContainerSize(); slot++) {
                    ItemStack stack = container.getItem(slot);
                    count += stack.is(item) ? 0 : in(stack, item);
                }
            }
        }
        return count;
    }

    private static Map<String, Integer> census(ServerShip ship, Item... items) {
        Map<String, Integer> census = new TreeMap<>();
        for (Item item : items) {
            census.put(item.toString(), count(ship, item));
        }
        return census;
    }

    private static Vec3 deckPoint(ServerShip ship, double x, double y, double z) {
        return Vec3.atLowerCornerOf(ship.origin).add(x, y, z);
    }

    // --- Falling blocks. ---

    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void cargoFallingBlocksEndInOnePlace(GameTestHelper helper) {
        ServerShip ship = ShipEntityGameTests.lonelyDeck(helper, 300);
        ServerLevel world = helper.getLevel();
        boolean[] watching = new boolean[1];
        FallingBlockEntity[] overboard = new FallingBlockEntity[1];
        helper.onEachTick(() -> {
            if (watching[0]) {
                Map<String, Integer> census = census(ship, Items.SAND, Items.RED_SAND, Items.WHITE_CONCRETE_POWDER);
                helper.assertTrue(census.values().stream().allMatch(count -> count == 1), "one of each at all times, have " + census);
            }
        });
        helper.startSequence()
            .thenWaitUntil(() -> ShipEntityGameTests.waitForLand(helper, ship))
            .thenIdle(5)
            .thenExecute(() -> {
                // Falls on the deck and becomes part of the hull.
                ship.host.setBlockAndUpdate(ship.at(4, 5, 4), Blocks.SAND.defaultBlockState());
                // Falls on a torch and breaks into an item.
                ship.host.setBlockAndUpdate(ship.at(8, 1, 8), Blocks.TORCH.defaultBlockState());
                ship.host.setBlockAndUpdate(ship.at(8, 5, 8), Blocks.WHITE_CONCRETE_POWDER.defaultBlockState());
                // Comes from the world.
                Vec3 above = deckPoint(ship, 12.5, 4, 12.5);
                FallingBlockEntity rain = FallingBlockEntity.fall(world, BlockPos.containing(ship.pose().toWorld(above)), Blocks.RED_SAND.defaultBlockState());
                rain.setDeltaMovement(ship.velocityAt(above));
                // Is pushed over the edge.
                FallingBlockEntity gravel = FallingBlockEntity.fall(ship.host, ship.at(8, 5, 15), Blocks.GRAVEL.defaultBlockState());
                gravel.setDeltaMovement(0, 0.1, 0.5);
            })
            .thenIdle(1)
            .thenExecute(() -> watching[0] = true)
            .thenIdle(8)
            .thenExecute(() -> {
                List<Entity> gravel = loose(ship).stream()
                    .filter(entity -> entity instanceof FallingBlockEntity falling && falling.getBlockState().is(Blocks.GRAVEL)).toList();
                helper.assertTrue(gravel.size() == 1 && gravel.getFirst().level() == world, "gravel must fall in the world, once: " + gravel);
                helper.assertTrue(gravel.getFirst().getDeltaMovement().x > 0.5, "gravel must keep the ship's speed");
                overboard[0] = (FallingBlockEntity) gravel.getFirst();
            })
            .thenIdle(50)
            .thenExecute(() -> {
                watching[0] = false;
                helper.assertTrue(ship.host.getBlockState(ship.at(4, 1, 4)).is(Blocks.SAND), "sand must lie on the deck");
                helper.assertTrue(ship.host.getBlockState(ship.at(8, 1, 8)).is(Blocks.TORCH), "the torch must stand");
                helper.assertTrue(loose(ship).stream().noneMatch(FallingBlockEntity.class::isInstance)
                    || loose(ship).stream().filter(FallingBlockEntity.class::isInstance).allMatch(entity -> entity == overboard[0]), "all others must have landed");
            })
            .thenWaitUntil(() -> helper.assertTrue(overboard[0].isRemoved(), "gravel still falling at " + overboard[0].position()))
            .thenExecute(() -> {
                helper.assertTrue(overboard[0].getRemovalReason() == Entity.RemovalReason.DISCARDED, "gravel must land, but " + overboard[0].getRemovalReason());
                BlockPos end = overboard[0].blockPosition();
                int blocks = 0;
                for (BlockPos pos : BlockPos.betweenClosed(end.offset(-1, -1, -1), end.offset(1, 1, 1))) {
                    blocks += world.getBlockState(pos).is(Blocks.GRAVEL) ? 1 : 0;
                }
                int items = world.getEntitiesOfClass(ItemEntity.class, new AABB(end).inflate(3), item -> item.getItem().is(Items.GRAVEL)).size();
                helper.assertTrue(blocks + items == 1, "gravel must end as one block or one item, have " + blocks + " and " + items + " near " + end);
            })
            .thenSucceed();
    }

    // --- Contraptions. ---

    /** Two arms on a bearing turn by a quarter. One of them ends outside the hull, where no block can stand. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void cargoOfAContraptionSurvivesTheEdge(GameTestHelper helper) {
        ServerShip ship = ShipEntityGameTests.lonelyDeck(helper, 600);
        Level host = ship.host;
        BlockPos bearing = ship.at(14, 1, 8);
        Item[] items = {Items.CHEST, Items.FURNACE, Items.LIME_SHULKER_BOX, Items.SLIME_BLOCK, Items.NAUTILUS_SHELL, Items.HEART_OF_THE_SEA, Items.PHANTOM_MEMBRANE};
        Map<String, Integer> before = new TreeMap<>();
        helper.startSequence()
            .thenWaitUntil(() -> ShipEntityGameTests.waitForLand(helper, ship))
            .thenExecute(() -> {
                host.setBlockAndUpdate(bearing, AllBlocks.MECHANICAL_BEARING.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
                host.setBlockAndUpdate(ship.at(14, 2, 8), Blocks.SLIME_BLOCK.defaultBlockState());
                for (int side : new int[] {-1, 1}) {
                    host.setBlockAndUpdate(ship.at(14, 2, 8 + side), Blocks.SLIME_BLOCK.defaultBlockState());
                    host.setBlockAndUpdate(ship.at(14, 2, 8 + 2 * side), Blocks.SLIME_BLOCK.defaultBlockState());
                    fill(host, ship.at(14, 2, 8 + 3 * side), Blocks.CHEST, new ItemStack(Items.NAUTILUS_SHELL, 5));
                    fill(host, ship.at(14, 3, 8 + 2 * side), Blocks.FURNACE, new ItemStack(Items.HEART_OF_THE_SEA, 7));
                    fill(host, ship.at(14, 1, 8 + 2 * side), Blocks.LIME_SHULKER_BOX, new ItemStack(Items.PHANTOM_MEMBRANE, 3));
                }
            })
            .thenIdle(2)
            .thenExecute(() -> {
                before.putAll(census(ship, items));
                helper.assertTrue(before.get(Items.NAUTILUS_SHELL.toString()) == 10, "the count itself is wrong: " + before);
                ((MechanicalBearingBlockEntity) host.getBlockEntity(bearing)).assemble();
                ControlledContraptionEntity arms = host.getEntitiesOfClass(ControlledContraptionEntity.class, EntityTraffic.space(ship)).getFirst();
                helper.assertTrue(arms.getContraption().getBlocks().size() == 11, "both arms must move, blocks " + arms.getContraption().getBlocks().size());
                helper.assertTrue(host.getBlockState(ship.at(14, 2, 11)).isAir(), "the chest must have left its place");
                arms.setAngle(90);
                ((MechanicalBearingBlockEntity) host.getBlockEntity(bearing)).disassemble();
            })
            .thenIdle(20)
            .thenExecute(() -> {
                Map<String, Integer> after = census(ship, items);
                helper.assertTrue(after.equals(before), "had " + before + ", now " + after);
                helper.assertTrue(host.getBlockState(ship.at(11, 2, 8)).is(Blocks.CHEST), "one chest must stand on the deck");
                List<ItemEntity> stuck = host.getEntitiesOfClass(ItemEntity.class, EntityTraffic.space(ship).inflate(40),
                    item -> !ship.contains(item.blockPosition()) && item.getY() < ship.origin.getY() + ship.size.getY());
                helper.assertTrue(stuck.isEmpty(), "nothing may hang in the space beside the hull: " + stuck);
            })
            .thenSucceed();
    }

    private static void fill(Level level, BlockPos pos, Block block, ItemStack stack) {
        level.setBlockAndUpdate(pos, block.defaultBlockState());
        ((Container) level.getBlockEntity(pos)).setItem(1, stack);
    }

    // --- What belongs to blocks stays with them. ---

    @GameTest(template = "empty", timeoutTicks = 600)
    public static void cargoNeverTakesGlueOrSeatsAlong(GameTestHelper helper) {
        ServerShip ship = ShipEntityGameTests.lonelyDeck(helper, 900);
        ServerLevel world = helper.getLevel();
        Entity[] things = new Entity[4];
        helper.startSequence()
            .thenWaitUntil(() -> ShipEntityGameTests.waitForLand(helper, ship))
            .thenIdle(5)
            .thenExecute(() -> {
                // The ship flies through somebody's glued blocks and past somebody's seat.
                Vec3 spot = ship.pose().toWorld(deckPoint(ship, 10, 1.05, 8));
                things[0] = new SuperGlueEntity(world, AABB.ofSize(spot.add(0, 1, 0), 2, 2, 2));
                world.addFreshEntity(things[0]);
                BlockPos seat = BlockPos.containing(ship.pose().toWorld(deckPoint(ship, 8, 1.5, 4)));
                world.setBlockAndUpdate(seat, AllBlocks.SEATS.get(DyeColor.RED).getDefaultState());
                Pig pig = EntityType.PIG.create(world);
                pig.setPos(Vec3.atBottomCenterOf(seat));
                world.addFreshEntity(pig);
                SeatBlock.sitDown(world, seat, pig);
                things[1] = pig;
                things[2] = pig.getVehicle();
                // Glue of the ship itself whose middle lies outside the hull.
                things[3] = new SuperGlueEntity(ship.host, new AABB(ship.at(15, 1, 8)).expandTowards(4, 0, 0));
                ship.host.addFreshEntity(things[3]);
            })
            .thenIdle(10)
            .thenExecute(() -> {
                helper.assertTrue(!things[0].isRemoved(), "the ship took the glue of a building");
                helper.assertTrue(things[2] instanceof SeatEntity && !things[2].isRemoved() && things[1].getVehicle() == things[2], "the ship took the seat");
                helper.assertTrue(!things[3].isRemoved(), "the ship lost its own glue");
                things[1].discard();
                things[0].discard();
            })
            .thenSucceed();
    }

    // --- Changing places. ---

    /** Nobody is near, so the land below is not loaded. */
    @GameTest(template = "empty", timeoutTicks = 6000)
    public static void cargoOverboardWaitsInUnloadedLand(GameTestHelper helper) {
        ServerLevel world = helper.getLevel();
        ServerShip ship = FixedPath.launch(world.dimension(), new Vec3(200_000, 100, 200_000), DemoDeck.SIZE);
        Vec3[] left = new Vec3[1];
        helper.startSequence()
            .thenExecute(() -> {
                ItemEntity item = new ItemEntity(ship.host, 0, 0, 0, new ItemStack(Items.NAUTILUS_SHELL, 9));
                item.setPos(deckPoint(ship, 8, 4, 15.8));
                item.setDeltaMovement(0, 0.1, 0.5);
                ship.host.addFreshEntity(item);
            })
            .thenWaitUntil(() -> {
                left[0] = ship.pose().position();
                helper.assertTrue(ship.host.getEntitiesOfClass(ItemEntity.class, EntityTraffic.space(ship).inflate(40)).isEmpty(), "item still aboard");
            })
            .thenExecute(() -> helper.assertTrue(!world.isLoaded(BlockPos.containing(left[0])), "the land must not be loaded, or this tests nothing"))
            .thenIdle(40)
            .thenExecute(() -> {
                for (int x = -2; x <= 2; x++) {
                    for (int z = -2; z <= 2; z++) {
                        Awake.hold(world, (BlockPos.containing(left[0]).getX() >> 4) + x, (BlockPos.containing(left[0]).getZ() >> 4) + z, true);
                    }
                }
            })
            // The saved entities come from the disk, which may take longer than many quick test ticks.
            .thenWaitUntil(() -> helper.assertTrue(
                ChunkPos.rangeClosed(new ChunkPos(BlockPos.containing(left[0])), 2).allMatch(chunk -> world.areEntitiesLoaded(chunk.toLong())), "land still loading"))
            .thenIdle(5)
            .thenExecute(() -> {
                List<ItemEntity> found = world.getEntitiesOfClass(ItemEntity.class, AABB.ofSize(left[0], 80, 400, 80));
                helper.assertTrue(found.size() == 1 && found.getFirst().getItem().getCount() == 9, "one stack of nine must turn up, found " + found);
            })
            .thenSucceed();
    }

    /** A shower of items goes over the edge of one ship and down on another that flies below it. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void cargoFallsFromShipToShip(GameTestHelper helper) {
        ServerShip upper = ShipEntityGameTests.lonelyDeck(helper, 1200);
        ServerShip lower = FixedPath.launch(helper.getLevel().dimension(), upper.pose().position().add(0, -10, 12), DemoDeck.SIZE);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                lower.host.setBlockAndUpdate(lower.at(x, 0, z), Blocks.SMOOTH_STONE.defaultBlockState());
            }
        }
        boolean[] watching = new boolean[1];
        helper.onEachTick(() -> {
            if (watching[0]) {
                int total = loose(upper).stream().mapToInt(ShipCargoGameTests::shells).sum() + aboard(lower);
                helper.assertTrue(total == 60, "60 at all times, have " + total + ", " + aboard(upper) + " above and " + aboard(lower) + " below");
            }
        });
        helper.startSequence()
            .thenWaitUntil(() -> ShipEntityGameTests.waitForLand(helper, upper))
            .thenExecute(() -> {
                for (int i = 0; i < 20; i++) {
                    ItemEntity item = new ItemEntity(upper.host, 0, 0, 0, new ItemStack(Items.NAUTILUS_SHELL, 3));
                    item.setPos(deckPoint(upper, 6 + i % 7, 2 + i % 3, 13 + i % 3));
                    item.setDeltaMovement(0, 0.2, 0.6);
                    upper.host.addFreshEntity(item);
                }
                watching[0] = true;
            })
            .thenIdle(80)
            .thenExecute(() -> {
                helper.assertTrue(aboard(upper) == 0, "all must have left the upper ship, " + aboard(upper) + " did not");
                helper.assertTrue(aboard(lower) >= 30, "most must lie on the lower ship, have " + aboard(lower));
                watching[0] = false;
            })
            .thenSucceed();
    }

    private static int shells(Entity entity) {
        return entity instanceof ItemEntity item ? in(item.getItem(), Items.NAUTILUS_SHELL) : 0;
    }

    private static int aboard(ServerShip ship) {
        return ship.host.getEntities((Entity) null, EntityTraffic.space(ship).inflate(20)).stream().mapToInt(ShipCargoGameTests::shells).sum();
    }
}
