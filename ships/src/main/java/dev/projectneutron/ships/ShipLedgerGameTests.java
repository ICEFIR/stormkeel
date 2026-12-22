package dev.projectneutron.ships;

import static dev.projectneutron.ships.ShipRulesGameTests.around;
import static dev.projectneutron.ships.ShipRulesGameTests.fill;
import static dev.projectneutron.ships.ShipRulesGameTests.host;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;

/** Whatever leaves a ship arrives, once, whoever says no on the way and whenever the server stops. Counts, not places. */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipLedgerGameTests {
    private ShipLedgerGameTests() {}

    /** Another mod that says no, at the start of the journey or at the door. */
    private static final class Refusal {
        final Set<UUID> travel = new HashSet<>();
        final Set<UUID> join = new HashSet<>();
        private final Consumer<EntityTravelToDimensionEvent> atStart = event -> {
            if (travel.contains(event.getEntity().getUUID())) {
                event.setCanceled(true);
            }
        };
        private final Consumer<EntityJoinLevelEvent> atDoor;

        Refusal(Level door) {
            atDoor = event -> {
                if (event.getLevel() == door && join.contains(event.getEntity().getUUID())) {
                    event.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(EntityTravelToDimensionEvent.class, atStart);
            NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, atDoor);
        }

        void end() {
            NeoForge.EVENT_BUS.unregister(atStart);
            NeoForge.EVENT_BUS.unregister(atDoor);
        }
    }

    private static void expect(GameTestHelper helper, String when, Map<String, Integer> found, Object... counts) {
        for (int i = 0; i < counts.length; i += 2) {
            helper.assertTrue(found.getOrDefault((String) counts[i], 0) == (int) counts[i + 1], when + " there must be " + counts[i + 1] + " " + counts[i] + ", found " + found);
        }
    }

    private static ServerShips.Saved onDisk(ServerShip ship) {
        return ServerShips.get().saveAndRead().stream().filter(each -> each.id() == ship.id).findAny().orElseThrow();
    }

    /** From disk, refused at both doors, longer than an item lives, over a stop and a crash. */
    @GameTest(template = "empty", timeoutTicks = 1600)
    public static void removedShipDeliversEverythingOnce(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        ServerShip ship = ShipEntityGameTests.lonelyDeck(helper, 2700);
        ship.motion = ShipMotion.standing(ship.pose());
        ServerLevel world = helper.getLevel();
        Vec3 place = ship.pose().position();
        Refusal refusal = new Refusal(world);
        ServerShips.Saved[] saved = new ServerShips.Saved[1];
        Object[] all = {"cow", 1, "chest_minecart", 1, "minecraft:diamond", 9, "minecraft:emerald", 4, "minecraft:gold_ingot", 7, "boat", 1, "pig", 1};
        helper.startSequence()
            .thenWaitUntil(() -> ShipEntityGameTests.waitForLand(helper, ship))
            .thenExecute(() -> {
                var cart = EntityType.CHEST_MINECART.create(ship.host);
                cart.setPos(host(ship, 6.5, 1, 6.5));
                cart.setItem(3, new ItemStack(Items.DIAMOND, 9));
                ship.host.addFreshEntity(cart);
                refusal.join.add(cart.getUUID());
                Entity cow = EntityType.COW.create(ship.host);
                cow.setPos(host(ship, 10.5, 1, 10.5));
                ship.host.addFreshEntity(cow);
                refusal.travel.add(cow.getUUID());
                ItemEntity gold = new ItemEntity(ship.host, 0, 0, 0, new ItemStack(Items.GOLD_INGOT, 7), 0, 0, 0);
                gold.setPos(host(ship, 13.5, 1, 3.5));
                gold.lifespan = 200;
                ship.host.addFreshEntity(gold);
                refusal.travel.add(gold.getUUID());
                Entity boat = EntityType.BOAT.create(ship.host);
                boat.setPos(host(ship, 3.5, 1, 11.5));
                ship.host.addFreshEntity(boat);
                Entity pig = EntityType.PIG.create(ship.host);
                pig.setPos(boat.position());
                ship.host.addFreshEntity(pig);
                helper.assertTrue(pig.startRiding(boat, true), "the pig must ride");
                refusal.join.add(pig.getUUID());
                fill(ship, ship.at(3, 1, 3), Blocks.CHEST, new ItemStack(Items.EMERALD, 4));
            })
            .thenIdle(10)
            .thenExecute(() -> ships.unload(ship))
            .thenWaitUntil(() -> helper.assertTrue(
                ship.host.getChunkSource().getChunkNow(ship.chunks().getFirst().x, ship.chunks().getFirst().z) == null, "chunk still loaded"))
            .thenIdle(20)
            .thenExecute(() -> ships.remove(ship))
            .thenIdle(100)
            .thenExecute(() -> {
                helper.assertTrue(ships.byId(ship.id) == ship && ship.removal.isEmptied(), "the plot is done with, the ship is not");
                expect(helper, "while refused", around(world, place), "cow", 0, "chest_minecart", 0, "minecraft:diamond", 0, "minecraft:gold_ingot", 0, "pig", 0,
                    "minecraft:emerald", 4, "boat", 1);
                saved[0] = onDisk(ship);
                helper.assertTrue(saved[0].removing() && saved[0].emptied() && saved[0].cargo().size() == 4, "four must wait on disk, there are " + saved[0].cargo().size());
                ships.drop(ship); // The server stops,
                ships.restore(saved[0]); // and starts.
            })
            .thenIdle(150) // The gold would have been gone long ago.
            .thenExecute(() -> {
                helper.assertTrue(ships.byId(ship.id) != null, "it waits on after the start");
                refusal.travel.clear();
                refusal.join.clear();
            })
            .thenWaitUntil(() -> helper.assertTrue(ships.byId(ship.id) == null, "all may leave now"))
            .thenExecute(() -> {
                expect(helper, "in the end", around(world, place), all);
                ships.restore(saved[0]); // The server crashed: the world has them, the list on disk still names them.
            })
            .thenWaitUntil(() -> helper.assertTrue(ships.byId(ship.id) == null, "still busy after the crash"))
            .thenExecute(() -> {
                expect(helper, "after a crash", around(world, place), all);
                refusal.end();
            })
            .thenSucceed();
    }

    /** No ship has to end for something to be refused at the door: over the edge, and on the way aboard. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void refusedCrossingLosesNothing(GameTestHelper helper) {
        ServerShip ship = ShipEntityGameTests.lonelyDeck(helper, 3000);
        ship.motion = ShipMotion.standing(ship.pose());
        ServerLevel world = helper.getLevel();
        Vec3 place = ship.pose().position();
        Refusal outside = new Refusal(world);
        Refusal aboard = new Refusal(ship.host);
        Entity pig = EntityType.PIG.create(world);
        helper.startSequence()
            .thenWaitUntil(() -> ShipEntityGameTests.waitForLand(helper, ship))
            .thenIdle(5)
            .thenExecute(() -> {
                ItemEntity item = new ItemEntity(ship.host, 0, 0, 0, new ItemStack(Items.EMERALD, 2), 0, 0.1, 0.4);
                item.setPos(host(ship, 8, 1.2, 15.8));
                outside.join.add(item.getUUID());
                ship.host.addFreshEntity(item);
                pig.setPos(ship.pose().toWorld(host(ship, 8.5, 1.05, 8.5)));
                pig.setNoGravity(true); // The deck does not carry whoever is not let aboard.
                ((net.minecraft.world.entity.Mob) pig).setNoAi(true);
                aboard.join.add(pig.getUUID());
                world.addFreshEntity(pig);
            })
            .thenIdle(40)
            .thenExecute(() -> {
                expect(helper, "while refused", around(world, place), "minecraft:emerald", 0);
                helper.assertTrue(!ship.cargo.isEmpty(), "the ship must keep it");
                helper.assertTrue(ship.host.getEntity(pig.getUUID()) == null, "the pig is not let aboard");
                outside.join.clear();
                aboard.join.clear();
            })
            .thenIdle(60)
            .thenExecute(() -> {
                helper.assertTrue(ship.cargo.isEmpty(), "nothing is left to wait for");
                expect(helper, "in the end", around(world, place), "minecraft:emerald", 2, "pig", 0);
                helper.assertTrue(ship.host.getEntity(pig.getUUID()) != null, "the pig may come aboard now");
                outside.end();
                aboard.end();
            })
            .thenSucceed();
    }

    /** The top of a tall hull that lies on its side is far from its keel, over land that nobody has loaded. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void cargoOfATiltedShipLoadsItsOwnLanding(GameTestHelper helper) {
        ServerLevel world = helper.getLevel();
        Vec3 start = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 40, 6000);
        ServerShip ship = ServerShips.get().create(world.dimension(), start, new Vec3i(16, 120, 16));
        ShipPose tilted = new ShipPose(start, new Quaterniond().rotateZ(Math.toRadians(-80)), ship.pose().pivot());
        ship.motion = ShipMotion.standing(tilted);
        BlockPos chest = ship.at(8, 115, 8);
        helper.startSequence()
            .thenIdle(5)
            .thenExecute(() -> {
                fill(ship, chest, Blocks.CHEST, new ItemStack(Items.DIAMOND, 5));
                BlockPos below = BlockPos.containing(tilted.toWorld(Vec3.atCenterOf(chest)));
                helper.assertTrue(Math.abs(below.getX() - start.x) > 100 && !world.isLoaded(below), "the land there must not be loaded, at " + below);
                ServerShips.get().remove(ship);
            })
            .thenWaitUntil(() -> helper.assertTrue(ServerShips.get().byId(ship.id) == null, "still waiting for its land"))
            .thenExecute(() -> expect(helper, "in the end", around(world, tilted.toWorld(Vec3.atCenterOf(chest))), "minecraft:diamond", 5))
            .thenSucceed();
    }
}
