package dev.projectneutron.ships;

import dev.projectneutron.neutron.gametest.Awake;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Items, mobs and carts aboard: they come aboard, stay with the rolling deck, are saved, and leave at the edge. */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipEntityGameTests {
    /** How many chunks of land lie ready in the direction of flight. */
    private static final int LAND = 9;

    private ShipEntityGameTests() {}

    /** A bare moving deck in loaded world chunks. */
    static ServerShip deck(GameTestHelper helper) {
        return deck(helper, CreateShipGameTests.launch(helper));
    }

    /** Alone in the sky, out of reach of the ships and drops of other tests. */
    static ServerShip lonelyDeck(GameTestHelper helper, int distance) {
        return deck(helper, lonely(helper, distance));
    }

    private static ServerShip lonely(GameTestHelper helper, int distance) {
        Vec3 start = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 60, distance);
        return FixedPath.launch(helper.getLevel().dimension(), start, DemoDeck.SIZE);
    }

    /** The world does not list what lies in land that is loaded but not active yet, so counting must wait for it. */
    static void waitForLand(GameTestHelper helper, ServerShip ship) {
        BlockPos at = BlockPos.containing(ship.pose().position());
        for (int x = -1; x <= 3; x++) {
            for (int z = -1; z <= 2; z++) {
                helper.assertTrue(helper.getLevel().isPositionEntityTicking(at.offset(16 * x, 0, 16 * z)), "land still loading");
            }
        }
        // Aboard it is the same, and in the ring around the hull, through which everything goes overboard.
        helper.assertTrue(plotIsActive(ship), "ship still loading");
    }

    private static boolean plotIsActive(ServerShip ship) {
        ChunkPos first = new ChunkPos(ship.origin);
        ChunkPos last = new ChunkPos(ship.origin.offset(ship.size).offset(-1, -1, -1));
        return ChunkPos.rangeClosed(new ChunkPos(first.x - 1, first.z - 1), new ChunkPos(last.x + 1, last.z + 1))
            .allMatch(chunk -> ship.host.isPositionEntityTicking(chunk.getWorldPosition()));
    }

    private static ServerShip deck(GameTestHelper helper, ServerShip ship) {
        wake(helper, ship);
        return floor(ship);
    }

    /** Room for what goes overboard: outside, it would hang still in the air. */
    private static void wake(GameTestHelper helper, ServerShip ship) {
        BlockPos at = BlockPos.containing(ship.pose().position());
        Awake.land(helper, at.offset(-16, 0, -32), at.offset(16 * LAND, 0, 48));
    }

    private static ServerShip floor(ServerShip ship) {
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                ship.host.setBlockAndUpdate(ship.at(x, 0, z), Blocks.SMOOTH_STONE.defaultBlockState());
            }
        }
        return ship;
    }

    private static <T extends Entity> T aboard(ServerShip ship, Class<T> type) {
        List<T> found = ship.host.getEntitiesOfClass(type, EntityTraffic.space(ship).inflate(2));
        return found.isEmpty() ? null : found.getFirst();
    }

    private static <T extends Entity> T spawnAbove(GameTestHelper helper, ServerShip ship, T entity, double x, double y, double z) {
        Vec3 host = Vec3.atLowerCornerOf(ship.origin).add(x, y, z);
        entity.setPos(ship.pose().toWorld(host));
        entity.setDeltaMovement(ship.velocityAt(host));
        helper.getLevel().addFreshEntity(entity);
        return entity;
    }

    @GameTest(template = "empty", timeoutTicks = 300)
    public static void aboardThingsFromTheWorldLandAndStay(GameTestHelper helper) {
        ServerShip ship = deck(helper);
        Vec3[] rest = new Vec3[2];
        helper.startSequence()
            .thenWaitUntil(() -> waitForLand(helper, ship))
            .thenIdle(5)
            .thenExecute(() -> {
                spawnAbove(helper, ship, new ItemEntity(helper.getLevel(), 0, 0, 0, new ItemStack(Items.DIAMOND, 3)), 4, 2, 4);
                Pig pig = EntityType.PIG.create(helper.getLevel());
                pig.setNoAi(false);
                pig.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED).setBaseValue(0);
                spawnAbove(helper, ship, pig, 8, 2, 8);
                spawnAbove(helper, ship, EntityType.MINECART.create(helper.getLevel()), 11, 2, 5);
            })
            .thenIdle(40)
            .thenExecute(() -> {
                Entity item = aboard(ship, ItemEntity.class);
                Entity pig = aboard(ship, Pig.class);
                Entity cart = aboard(ship, net.minecraft.world.entity.vehicle.Minecart.class);
                String others = "";
                for (ServerShip other : ServerShips.get().all()) { // A ship in the way would take what is meant for this one.
                    others += aboard(other, net.minecraft.world.entity.vehicle.Minecart.class) == null ? "" : " ship " + other.id + " at " + other.pose().position();
                }
                helper.assertTrue(item != null && pig != null && cart != null, "all three must come aboard ship " + ship.id + " at " + ship.pose().position() + ": "
                    + item + pig + cart + ", carts on" + others + ", in the world: "
                    + helper.getLevel().getEntitiesOfClass(net.minecraft.world.entity.vehicle.Minecart.class, AABB.ofSize(ship.pose().position(), 400, 400, 400)));
                for (Entity entity : List.of(item, pig, cart)) {
                    helper.assertTrue(entity.onGround(), entity + " must rest on the deck");
                    helper.assertTrue(Math.abs(entity.getY() - ship.origin.getY() - 1) < 0.01, entity + " must rest at deck height");
                }
                rest[0] = item.position();
                rest[1] = cart.position();
            })
            .thenIdle(150) // More than one full roll of 25 degrees each way.
            .thenExecute(() -> {
                helper.assertTrue(aboard(ship, ItemEntity.class).position().distanceTo(rest[0]) < 0.01, "item must not slide");
                helper.assertTrue(aboard(ship, net.minecraft.world.entity.vehicle.Minecart.class).position().distanceTo(rest[1]) < 0.01, "cart must not slide");
                helper.assertTrue(aboard(ship, Pig.class) != null, "pig must still be aboard");
            })
            .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 600)
    public static void aboardThingsLeaveAtTheEdgeWithShipSpeed(GameTestHelper helper) {
        ServerShip ship = deck(helper);
        helper.startSequence()
            .thenWaitUntil(() -> waitForLand(helper, ship))
            .thenIdle(5)
            .thenExecute(() -> {
                ItemEntity item = new ItemEntity(ship.host, ship.origin.getX() + 8, ship.origin.getY() + 1.2, ship.origin.getZ() + 15.8, new ItemStack(Items.EMERALD));
                item.setDeltaMovement(0, 0.1, 0.4);
                ship.host.addFreshEntity(item);
            })
            .thenIdle(6)
            .thenExecute(() -> {
                ItemEntity still = aboard(ship, ItemEntity.class);
                helper.assertTrue(still == null, "item must have left, is at " + (still == null ? "" : still.position().subtract(Vec3.atLowerCornerOf(ship.origin))));
                Vec3 edge = ship.pose().toWorld(Vec3.atLowerCornerOf(ship.origin).add(8, 1, 17));
                List<ItemEntity> found = helper.getLevel().getEntitiesOfClass(ItemEntity.class, AABB.ofSize(edge, 8, 8, 8));
                String others = "";
                for (Entity entity : helper.getLevel().getAllEntities()) {
                    others += entity.getType() + " at " + ship.pose().toHost(entity.position()).subtract(Vec3.atLowerCornerOf(ship.origin)) + "; ";
                }
                helper.assertTrue(found.size() == 1, "item must be in the world beside the ship, found " + found.size() + " of " + others);
                helper.assertTrue(found.getFirst().getDeltaMovement().x > 0.5, "item must keep the ship's speed");
            })
            .thenIdle(30)
            .thenExecute(() -> helper.assertTrue(aboard(ship, ItemEntity.class) == null, "item must not flicker back aboard"))
            .thenSucceed();
    }

    /** Around a ship that has just come, chunks are not active yet. What goes overboard there may be late, but not lost. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void aboardNothingIsLostOverboardOfANewShip(GameTestHelper helper) {
        ServerShip ship = floor(lonely(helper, 1800));
        ship.motion = ShipMotion.standing(ship.pose());
        boolean[] hidden = new boolean[1];
        ItemEntity item = new ItemEntity(ship.host, ship.origin.getX() + 8, ship.origin.getY() + 1.2, ship.origin.getZ() + 16.2, new ItemStack(Items.DIAMOND));
        item.setNoGravity(true);
        item.setDeltaMovement(0, 0, 0.1);
        ship.host.addFreshEntity(item);
        ChunkPos below = new ChunkPos(BlockPos.containing(ship.pose().toWorld(item.position())));
        helper.assertTrue(!Awake.runs(helper.getLevel(), below), "the land must still sleep, or this tests nothing");
        AABB beside = AABB.ofSize(ship.pose().position(), 60, 60, 60);
        helper.onEachTick(() -> {
            int seen = helper.getLevel().getEntitiesOfClass(ItemEntity.class, beside, found -> found.getItem().is(Items.DIAMOND)).size()
                + ship.host.getEntitiesOfClass(ItemEntity.class, EntityTraffic.space(ship).inflate(20)).size();
            helper.assertTrue(seen <= 1, "never two of it");
            hidden[0] |= seen == 0;
        });
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(ship.host.getEntitiesOfClass(ItemEntity.class, EntityTraffic.space(ship).inflate(20)).isEmpty() && plotIsActive(ship), "still aboard"))
            .thenExecute(() -> wake(helper, ship))
            .thenWaitUntil(() -> waitForLand(helper, ship))
            .thenIdle(20)
            .thenExecute(() -> {
                NeutronShips.LOGGER.info("Overboard of a new ship: hidden for a while: {}", hidden[0]);
                helper.assertTrue(helper.getLevel().getEntitiesOfClass(ItemEntity.class, beside, found -> found.getItem().is(Items.DIAMOND)).size() == 1,
                    "it must have arrived in the world, once");
            })
            .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 600)
    public static void aboardOnlyWhatTouchesTheHull(GameTestHelper helper) {
        ServerShip ship = deck(helper);
        helper.startSequence()
            .thenWaitUntil(() -> waitForLand(helper, ship))
            .thenIdle(5)
            .thenExecute(() -> {
                ItemEntity passing = new ItemEntity(helper.getLevel(), 0, 0, 0, new ItemStack(Items.FEATHER));
                passing.setNoGravity(true);
                spawnAbove(helper, ship, passing, 8, 5, 8).setDeltaMovement(Vec3.ZERO);
            })
            .thenIdle(30)
            .thenExecute(() -> helper.assertTrue(aboard(ship, ItemEntity.class) == null, "an item in the air above the deck must be left behind"))
            .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 600)
    public static void aboardItemsReachCrewHoppersAndDisk(GameTestHelper helper) {
        ServerShip ship = deck(helper);
        BlockPos hopper = ship.at(3, 1, 3);
        helper.startSequence()
            // On a busy computer the land aboard may take more than the 20 ticks below until loose things are found in it.
            .thenWaitUntil(() -> waitForLand(helper, ship))
            .thenExecute(() -> {
                ship.host.setBlockAndUpdate(hopper, Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, net.minecraft.core.Direction.DOWN));
                ship.host.addFreshEntity(new ItemEntity(ship.host, hopper.getX() + 0.5, hopper.getY() + 1.2, hopper.getZ() + 0.5, new ItemStack(Items.COAL, 5)));
                ItemEntity loose = new ItemEntity(ship.host, ship.origin.getX() + 8.5, ship.origin.getY() + 1.1, ship.origin.getZ() + 8.5, new ItemStack(Items.GOLD_INGOT, 7));
                loose.setDeltaMovement(Vec3.ZERO);
                ship.host.addFreshEntity(loose);
                ExperienceOrb orb = new ExperienceOrb(ship.host, ship.origin.getX() + 9, ship.origin.getY() + 1.1, ship.origin.getZ() + 8.5, 10);
                orb.setDeltaMovement(Vec3.ZERO); // Orbs start with a random hop.
                ship.host.addFreshEntity(orb);
            })
            .thenIdle(20)
            .thenExecute(() -> {
                helper.assertTrue(((HopperBlockEntity) ship.host.getBlockEntity(hopper)).countItem(Items.COAL) == 5, "hopper must take loose coal");
                ServerShips.get().unload(ship);
            })
            .thenWaitUntil(() -> helper.assertTrue(
                ship.host.getChunkSource().getChunkNow(ship.chunks().getFirst().x, ship.chunks().getFirst().z) == null, "chunk still loaded"
            ))
            .thenExecute(() -> ServerShips.get().load(ship))
            .thenWaitUntil(() -> helper.assertTrue(aboard(ship, ItemEntity.class) != null, "item must come back from disk"))
            .thenExecute(() -> {
                var crew = ShipIsolationGameTests.member(helper);
                crew.setGameMode(GameType.SURVIVAL);
                ServerShips.get().board(crew, ship, Vec3.atLowerCornerOf(ship.origin).add(8.5, 1, 9.2));
                EntityTraffic.pickUp(ShipPlayer.of(crew));
                ShipPlayer.of(crew).endRide();
                helper.assertTrue(crew.getInventory().countItem(Items.GOLD_INGOT) == 7, "crew must pick the gold up");
                helper.assertTrue(crew.totalExperience == 10, "crew must collect experience, has " + crew.totalExperience);
                helper.assertTrue(aboard(ship, ItemEntity.class) == null, "picked item must be gone");
                helper.assertTrue(crew.level() == helper.getLevel(), "crew must be back in the world");
                ShipIsolationGameTests.leave(crew);
            })
            .thenSucceed();
    }
}
