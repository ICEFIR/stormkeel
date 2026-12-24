package dev.projectneutron.ships;

import dev.projectneutron.neutron.gametest.Awake;
import static dev.projectneutron.ships.ShipRulesGameTests.around;
import static dev.projectneutron.ships.ShipRulesGameTests.fill;
import static dev.projectneutron.ships.ShipRulesGameTests.host;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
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

        Refusal(GameTestHelper helper, Level door) {
            atDoor = event -> {
                if (event.getLevel() == door && join.contains(event.getEntity().getUUID())) {
                    event.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(EntityTravelToDimensionEvent.class, atStart);
            NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, atDoor);
            Awake.whenOver(helper, this::end);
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
        Refusal refusal = new Refusal(helper, world);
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
        Refusal outside = new Refusal(helper, world);
        Refusal aboard = new Refusal(helper, ship.host);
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

    /** In the world and aboard together. */
    private static Map<String, Integer> everywhere(ServerShip ship) {
        Map<String, Integer> found = around(ship.worldLevel(), ship.pose().position());
        around(ship.host, host(ship, 8, 1, 8)).forEach((what, count) -> found.merge(what, count, Integer::sum));
        return found;
    }

    /** Over the deck of a ship, in the world, and staying there. */
    private static <T extends Entity> T over(ServerShip ship, T entity, double x, double z) {
        entity.setPos(ship.pose().toWorld(host(ship, x, 1.02, z)));
        entity.setNoGravity(true); // The deck does not carry whoever is not let aboard.
        entity.setDeltaMovement(Vec3.ZERO);
        if (entity instanceof Mob mob) {
            mob.setNoAi(true);
        }
        ship.worldLevel().addFreshEntity(entity);
        return entity;
    }

    /** What is not let aboard must not take along what lies there, whichever of the two is larger. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void refusedStackLeavesTheOthersAlone(GameTestHelper helper) {
        ServerShip ship = ShipEntityGameTests.lonelyDeck(helper, 3300);
        ship.motion = ShipMotion.standing(ship.pose());
        ServerLevel world = helper.getLevel();
        Refusal aboard = new Refusal(helper, ship.host);
        helper.startSequence()
            .thenWaitUntil(() -> ShipEntityGameTests.waitForLand(helper, ship))
            .thenIdle(5)
            .thenExecute(() -> {
                ship.host.addFreshEntity(still(ship, new ItemStack(Items.EMERALD, 1), 4));
                ship.host.addFreshEntity(still(ship, new ItemStack(Items.DIAMOND, 2), 12));
            })
            .thenIdle(5)
            .thenExecute(() -> {
                ItemEntity larger = new ItemEntity(world, 0, 0, 0, new ItemStack(Items.EMERALD, 2));
                ItemEntity smaller = new ItemEntity(world, 0, 0, 0, new ItemStack(Items.DIAMOND, 1));
                aboard.join.add(larger.getUUID());
                aboard.join.add(smaller.getUUID());
                over(ship, larger, 4, 8);
                over(ship, smaller, 12, 8);
            })
            .thenIdle(50)
            .thenExecute(() -> {
                expect(helper, "while refused", around(ship.host, host(ship, 8, 1, 8)), "minecraft:emerald", 1, "minecraft:diamond", 2);
                expect(helper, "while refused", everywhere(ship), "minecraft:emerald", 3, "minecraft:diamond", 3);
                aboard.join.clear();
            })
            .thenIdle(50)
            .thenExecute(() -> {
                expect(helper, "in the end", around(ship.host, host(ship, 8, 1, 8)), "minecraft:emerald", 3, "minecraft:diamond", 3);
                aboard.end();
            })
            .thenSucceed();
    }

    private static ItemEntity still(ServerShip ship, ItemStack stack, double x) {
        Vec3 at = host(ship, x, 1, 8);
        return new ItemEntity(ship.host, at.x, at.y, at.z, stack, 0, 0, 0);
    }

    /** Only the boat is refused, only the pig, or only that one sits in the other. Each must be there once, and be saved. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void refusedRidersAndMountsAreThereOnce(GameTestHelper helper) {
        ServerShip ship = ShipEntityGameTests.lonelyDeck(helper, 3600);
        ship.motion = ShipMotion.standing(ship.pose());
        ServerLevel world = helper.getLevel();
        Refusal aboard = new Refusal(helper, ship.host);
        Set<UUID> pairs = new HashSet<>();
        Set<UUID> mayNotMount = new HashSet<>();
        Consumer<EntityMountEvent> veto = event -> {
            if (event.isMounting() && mayNotMount.contains(event.getEntityMounting().getUUID())) {
                event.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(EntityMountEvent.class, veto);
        Awake.whenOver(helper, () -> NeoForge.EVENT_BUS.unregister(veto));
        Runnable whole = () -> {
            expect(helper, "always", everywhere(ship), "boat", 3, "pig", 3);
            for (ServerLevel level : new ServerLevel[] {world, ship.host}) {
                for (UUID id : pairs) {
                    Entity entity = level.getEntity(id);
                    if (entity != null) {
                        entity.getPassengers().forEach(rider -> helper.assertTrue(level.getEntity(rider.getUUID()) == rider, "a rider nobody knows: " + rider));
                        helper.assertTrue(entity.getVehicle() == null || level.getEntity(entity.getVehicle().getUUID()) == entity.getVehicle(), "rides on nothing: " + entity);
                    }
                }
            }
        };
        helper.startSequence()
            .thenWaitUntil(() -> ShipEntityGameTests.waitForLand(helper, ship))
            .thenIdle(5)
            .thenExecute(() -> {
                for (int i = 0; i < 3; i++) {
                    Entity boat = EntityType.BOAT.create(world);
                    Entity pig = EntityType.PIG.create(world);
                    pairs.add(boat.getUUID());
                    pairs.add(pig.getUUID());
                    if (i < 2) {
                        aboard.join.add((i == 0 ? boat : pig).getUUID());
                    }
                    over(ship, boat, 3 + 5 * i, 8);
                    over(ship, pig, 3 + 5 * i, 8);
                    helper.assertTrue(pig.startRiding(boat, true), "the pig must ride");
                    if (i == 2) {
                        mayNotMount.add(pig.getUUID());
                    }
                }
            })
            .thenIdle(3)
            .thenExecute(whole)
            .thenIdle(47)
            .thenExecute(() -> {
                whole.run();
                helper.assertTrue(around(ship.host, host(ship, 8, 1, 8)).getOrDefault("boat", 0) == 2, "two boats may come aboard");
                aboard.join.clear();
                ship.cargo.save().forEach(entry -> helper.fail("nothing may wait: " + entry));
                mayNotMount.addAll(pairs); // And on the way out nobody may mount.
                ServerShips.get().remove(ship);
            })
            .thenWaitUntil(() -> helper.assertTrue(ServerShips.get().byId(ship.id) == null, "still being emptied"))
            .thenExecute(() -> {
                expect(helper, "in the end", around(world, ship.pose().position()), "boat", 3, "pig", 3);
                whole.run();
                aboard.end();
                NeoForge.EVENT_BUS.unregister(veto);
            })
            .thenSucceed();
    }

    /** Thousands that are refused for good must not keep one waiting that is welcome. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void refusedCargoDoesNotBlockTheRest(GameTestHelper helper) {
        ServerShip ship = ShipEntityGameTests.lonelyDeck(helper, 3900);
        ship.motion = ShipMotion.standing(ship.pose());
        ServerLevel world = helper.getLevel();
        Refusal refusal = new Refusal(helper, world);
        int ahead = 4000;
        helper.startSequence()
            .thenWaitUntil(() -> ShipEntityGameTests.waitForLand(helper, ship))
            .thenExecute(() -> {
                for (int i = 0; i < ahead; i++) {
                    ItemEntity item = still(ship, new ItemStack(Items.STICK), 8);
                    refusal.travel.add(item.getUUID());
                    ship.cargo.take(item, false);
                }
                ship.cargo.take(still(ship, new ItemStack(Items.DIAMOND), 8), false);
            })
            .thenIdle(ahead / CargoLedger.PER_TICK + 2)
            .thenExecute(() -> {
                expect(helper, "behind the others", everywhere(ship), "minecraft:diamond", 1, "minecraft:stick", 0);
                helper.assertTrue(ship.cargo.save().size() == ahead, "all others still wait");
                ServerShips.get().drop(ship); // Without them: four thousand sticks are of no use to anyone.
                refusal.end();
            })
            .thenSucceed();
    }

    /** An animal just read from disk does not know its fence post yet, only where it was, and that is a place aboard. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void tiedAnimalLeavesItsPostBehind(GameTestHelper helper) {
        ServerShip ship = ShipEntityGameTests.lonelyDeck(helper, 4200);
        ship.motion = ShipMotion.standing(ship.pose());
        ServerLevel world = helper.getLevel();
        Entity[] cow = {EntityType.COW.create(ship.host)};
        Refusal refusal = new Refusal(helper, world);
        refusal.travel.add(cow[0].getUUID()); // So that it can be looked at on its way.
        helper.startSequence()
            .thenWaitUntil(() -> ShipEntityGameTests.waitForLand(helper, ship))
            .thenExecute(() -> {
                cow[0].setPos(host(ship, 8.5, 1, 8.5));
                CompoundTag tag = new CompoundTag();
                cow[0].save(tag);
                tag.put("leash", NbtUtils.writeBlockPos(ship.at(6, 1, 8)));
                cow[0] = EntityType.loadEntityRecursive(tag, ship.host, each -> each);
                ship.host.addFreshEntity(cow[0]);
                ServerShips.get().remove(ship); // Before its first tick.
            })
            .thenIdle(3)
            .thenExecute(() -> {
                // In the world it would look for its post at the place aboard, make one there, and tear itself loose.
                ListTag waiting = ship.cargo.save();
                helper.assertTrue(waiting.size() == 1 && !waiting.getCompound(0).getCompound("Entity").contains("leash"), "it must not take its post along: " + waiting);
                refusal.end();
            })
            .thenWaitUntil(() -> helper.assertTrue(ServerShips.get().byId(ship.id) == null, "still being emptied"))
            .thenIdle(3)
            .thenExecute(() -> {
                expect(helper, "in the end", around(world, ship.pose().position()), "cow", 1, "minecraft:lead", 1);
                Cow landed = (Cow) world.getEntity(cow[0].getUUID());
                helper.assertTrue(landed != null && landed != cow[0] && landed.getLeashData() == null, "it must be free");
            })
            .thenSucceed();
    }

    /** Not allowed to travel: it waits in the list, not in the void beside the deck, and gets no older. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void refusedTravelOverTheEdgeWaits(GameTestHelper helper) {
        ServerShip ship = ShipEntityGameTests.lonelyDeck(helper, 4500);
        ship.motion = ShipMotion.standing(ship.pose());
        Refusal refusal = new Refusal(helper, helper.getLevel());
        helper.startSequence()
            .thenWaitUntil(() -> ShipEntityGameTests.waitForLand(helper, ship))
            .thenIdle(5)
            .thenExecute(() -> {
                ItemEntity item = new ItemEntity(ship.host, 0, 0, 0, new ItemStack(Items.EMERALD, 2), 0, 0.1, 0.4);
                item.setPos(host(ship, 8, 1.2, 15.8));
                item.lifespan = 100;
                refusal.travel.add(item.getUUID());
                ship.host.addFreshEntity(item);
            })
            .thenIdle(200)
            .thenExecute(() -> {
                expect(helper, "while refused", everywhere(ship), "minecraft:emerald", 0);
                helper.assertTrue(ship.cargo.save().size() == 1, "one must wait, there are " + ship.cargo.save().size());
                refusal.end();
            })
            .thenWaitUntil(() -> helper.assertTrue(ship.cargo.isEmpty(), "may leave now"))
            .thenExecute(() -> expect(helper, "in the end", everywhere(ship), "minecraft:emerald", 2))
            .thenSucceed();
    }

    /** Whoever was not let aboard has never left, so it needs no leave to come back, also after a stop of the server. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void refusedBoardingNeedsNoWayBack(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        ServerShip ship = ShipEntityGameTests.lonelyDeck(helper, 4800);
        ship.motion = ShipMotion.standing(ship.pose());
        ServerLevel world = helper.getLevel();
        Refusal aboard = new Refusal(helper, ship.host);
        Refusal outside = new Refusal(helper, world);
        Entity pig = EntityType.PIG.create(world);
        UUID id = pig.getUUID();
        Consumer<EntityTravelToDimensionEvent> noWayOut = event -> {
            if (event.getEntity().getUUID().equals(id) && event.getDimension() == world.dimension()) {
                event.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(EntityTravelToDimensionEvent.class, noWayOut);
        Awake.whenOver(helper, () -> NeoForge.EVENT_BUS.unregister(noWayOut));
        ServerShip[] again = new ServerShip[1];
        helper.startSequence()
            .thenWaitUntil(() -> ShipEntityGameTests.waitForLand(helper, ship))
            .thenIdle(5)
            .thenExecute(() -> {
                aboard.join.add(id);
                over(ship, pig, 8.5, 8.5);
            })
            .thenIdle(5)
            .thenExecute(() -> {
                helper.assertTrue(world.getEntity(id) != null && world.getEntity(id) != pig && ship.cargo.isEmpty(), "it must be back in the world at once");
                outside.join.add(id); // The next time not even that works.
            })
            .thenWaitUntil(() -> helper.assertTrue(!ship.cargo.isEmpty(), "waiting for its next attempt to board"))
            .thenExecute(() -> {
                ServerShips.Saved saved = onDisk(ship);
                ships.drop(ship);
                again[0] = ships.restore(saved);
                outside.join.clear();
            })
            .thenIdle(CargoLedger.RETRY + 5)
            .thenExecute(() -> {
                helper.assertTrue(world.getEntity(id) != null && again[0].cargo.isEmpty(), "it must be back in the world, with nobody's leave");
                aboard.end();
                outside.end();
                NeoForge.EVENT_BUS.unregister(noWayOut);
            })
            .thenSucceed();
    }

    /** Anyone may refuse anything at any moment. At every moment each one is in exactly one place, and in the end in the world. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void randomRefusalsLoseNobody(GameTestHelper helper) {
        long seed = System.nanoTime();
        Random random = new Random(seed);
        ServerShips ships = ServerShips.get();
        ServerShip[] ship = {ShipEntityGameTests.lonelyDeck(helper, 5100)};
        ship[0].motion = ShipMotion.standing(ship[0].pose());
        ServerLevel world = helper.getLevel();
        ServerLevel host = ship[0].host;
        Set<UUID> all = new HashSet<>();
        boolean[] moody = {true};
        Consumer<EntityTravelToDimensionEvent> travel = event -> {
            if (moody[0] && all.contains(event.getEntity().getUUID()) && random.nextInt(3) == 0) {
                event.setCanceled(true);
            }
        };
        Consumer<EntityJoinLevelEvent> join = event -> {
            if (moody[0] && all.contains(event.getEntity().getUUID()) && random.nextInt(3) == 0) {
                event.setCanceled(true);
            }
        };
        Consumer<EntityMountEvent> mount = event -> {
            if (moody[0] && all.contains(event.getEntityMounting().getUUID()) && random.nextInt(3) == 0) {
                event.setCanceled(true);
            }
        };
        Runnable once = () -> {
            Map<UUID, Integer> places = new HashMap<>();
            for (ServerLevel level : new ServerLevel[] {world, host}) {
                all.stream().filter(id -> level.getEntity(id) != null).forEach(id -> places.merge(id, 1, Integer::sum));
            }
            if (ships.byId(ship[0].id) != null) {
                ship[0].cargo.save().forEach(entry -> places.merge(((CompoundTag) entry).getCompound("Entity").getUUID("UUID"), 1, Integer::sum));
            }
            helper.assertTrue(places.size() == all.size() && places.values().stream().allMatch(count -> count == 1),
                "with seed " + seed + " there are " + places.size() + " of " + all.size() + ": " + places);
        };
        boolean[] watching = new boolean[1];
        helper.onEachTick(() -> {
            if (watching[0]) {
                once.run();
            }
        });
        helper.startSequence()
            .thenWaitUntil(() -> ShipEntityGameTests.waitForLand(helper, ship[0]))
            .thenIdle(5)
            .thenExecute(() -> {
                for (int i = 0; i < 6; i++) {
                    Entity boat = EntityType.BOAT.create(world);
                    Entity pig = EntityType.PIG.create(world);
                    over(ship[0], boat, 2.5 + 2.2 * i, 4);
                    over(ship[0], pig, 2.5 + 2.2 * i, 4);
                    pig.startRiding(boat, true);
                    Entity cart = EntityType.CHEST_MINECART.create(world);
                    over(ship[0], cart, 2.5 + 2.2 * i, 11);
                    Entity cow = EntityType.COW.create(host); // Beside the deck, on its way out.
                    cow.setPos(host(ship[0], 2.5 + 2.2 * i, 1.5, 17.5));
                    cow.setNoGravity(true);
                    ((Mob) cow).setNoAi(true);
                    host.addFreshEntity(cow);
                    all.addAll(List.of(boat.getUUID(), pig.getUUID(), cart.getUUID(), cow.getUUID()));
                }
                NeoForge.EVENT_BUS.addListener(EntityTravelToDimensionEvent.class, travel);
                Awake.whenOver(helper, () -> NeoForge.EVENT_BUS.unregister(travel));
                NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, join);
                Awake.whenOver(helper, () -> NeoForge.EVENT_BUS.unregister(join));
                NeoForge.EVENT_BUS.addListener(EntityMountEvent.class, mount);
                Awake.whenOver(helper, () -> NeoForge.EVENT_BUS.unregister(mount));
                watching[0] = true;
            })
            .thenIdle(150)
            .thenExecute(() -> ships.remove(ship[0]))
            .thenIdle(5)
            .thenExecute(() -> {
                if (ships.byId(ship[0].id) != null) {
                    ServerShips.Saved saved = onDisk(ship[0]);
                    ships.drop(ship[0]);
                    ship[0] = ships.restore(saved);
                }
            })
            .thenIdle(60)
            .thenExecute(() -> moody[0] = false)
            .thenWaitUntil(() -> helper.assertTrue(ships.byId(ship[0].id) == null, "all may leave now"))
            .thenExecute(() -> {
                once.run();
                watching[0] = false;
                all.forEach(id -> helper.assertTrue(world.getEntity(id) != null, "with seed " + seed + " not in the world: " + id));
                NeoForge.EVENT_BUS.unregister(travel);
                NeoForge.EVENT_BUS.unregister(join);
                NeoForge.EVENT_BUS.unregister(mount);
            })
            .thenSucceed();
    }
}
