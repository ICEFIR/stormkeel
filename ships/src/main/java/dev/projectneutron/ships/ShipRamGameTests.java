package dev.projectneutron.ships;

import static dev.projectneutron.ships.ShipTargetGameTests.aboardOrWaiting;
import static dev.projectneutron.ships.ShipTargetGameTests.agree;
import static dev.projectneutron.ships.ShipTargetGameTests.everywhere;
import static dev.projectneutron.ships.ShipTargetGameTests.fill;
import static dev.projectneutron.ships.ShipTargetGameTests.hullInLevel;
import static dev.projectneutron.ships.ShipTargetGameTests.launch;
import static dev.projectneutron.ships.ShipTargetGameTests.loadLand;
import static dev.projectneutron.ships.ShipTargetGameTests.lying;
import static dev.projectneutron.ships.ShipTargetGameTests.target;

import dev.projectneutron.neutron.ship.EngineWorld;
import dev.projectneutron.neutron.ship.Slipway;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;

/** Ships that run into each other. The weaker block breaks, everybody sees it, and level and engine agree afterwards. */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipRamGameTests {
    private static final Vec3i SIZE = new Vec3i(8, 6, 8);
    private static final int BLOCKS = 8 * 4 * 8;

    private ShipRamGameTests() {}

    /** Two ships of four full layers, in line. The first flies east into the second, which hovers. */
    private static final class Crash {
        final ServerShip rammer;
        final ServerShip rammed;
        final double speed;
        final double gap;
        /** The second ship was never launched. */
        boolean parked;
        /** The first has been brought to speed. */
        boolean started;

        Crash(GameTestHelper helper, int lane, Vec3i size, int layers, Block first, Block second, double speed, double gap) {
            Vec3 at = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 120, -3200 - 160 * lane);
            for (double x = 0; x < gap + 2 * size.getX(); x += 64) {
                loadLand(helper, at.add(x, 0, 0), 48 + size.getX() / 2);
            }
            this.speed = speed;
            this.gap = gap;
            rammer = ServerShips.get().create(helper.getLevel().dimension(), at, size);
            rammed = ServerShips.get().create(helper.getLevel().dimension(), at.add(size.getX() + gap, 0, 0), size);
            fill(rammer, BlockPos.ZERO, new BlockPos(size.getX() - 1, layers - 1, size.getZ() - 1), first);
            fill(rammed, BlockPos.ZERO, new BlockPos(size.getX() - 1, layers - 1, size.getZ() - 1), second);
        }

        void start(GameTestHelper helper) {
            if (!parked) {
                launch(helper, rammed, Course.fly(Vec3.ZERO, new Quaterniond()));
            }
            launch(helper, rammer, Course.fly(new Vec3(speed, 0, 0), new Quaterniond()));
        }

        /** To full speed at once, as the helm would do in a long run-up. Then until it is over. */
        GameTestSequence run(GameTestHelper helper, GameTestSequence steps) {
            return steps
                .thenWaitUntil(() -> {
                    ShipFleet fleet = ServerShips.get().fleet(rammer.world);
                    helper.assertTrue(fleet.carries(rammer) && (parked || fleet.carries(rammed)), "still being read");
                })
                .thenIdle(5)
                .thenExecute(() -> {
                    started = true;
                    ShipFleet fleet = ServerShips.get().fleet(rammer.world);
                    Vec3 middle = Vec3.atLowerCornerOf(rammer.origin).add(new Vec3(
                        fleet.stateOf(rammer).centre().x(), fleet.stateOf(rammer).centre().y(), fleet.stateOf(rammer).centre().z()));
                    double impulse = speed * fleet.stateOf(rammer).mass();
                    int parts = (int) Math.ceil(impulse / EngineWorld.MAX_IMPULSE); // A flagship takes several.
                    for (int i = 0; i < parts; i++) {
                        helper.assertTrue(target(rammer).push(middle, new Vec3(impulse / parts, 0, 0)), "push");
                    }
                })
                .thenIdle(1)
                .thenWaitUntil(() -> helper.assertTrue(!ServerShips.get().fleet(rammer.world).hasPushes(rammer), "the push waits for the ground"))
                .thenIdle((int) (20 * gap / speed) + 40);
        }

        void end() {
            ServerShips.get().remove(rammer);
            ServerShips.get().remove(rammed);
        }
    }

    /** Armour into planks. Only planks break, and two players who watch are told of each one. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void ramBreaksTheWeakerHull(GameTestHelper helper) {
        Crash crash = new Crash(helper, 0, SIZE, 4, Blocks.IRON_BLOCK, Blocks.OAK_PLANKS, 20, 10);
        List<Packet<?>> first = new ArrayList<>();
        List<Packet<?>> second = new ArrayList<>();
        Set<BlockPos> before = hullInLevel(crash.rammed);
        crash.start(helper);
        GameTestSequence steps = helper.startSequence().thenExecute(() -> {
            for (List<Packet<?>> seen : List.of(first, second)) {
                ServerPlayer player = ShipInteractionGameTests.crew(helper, GameType.SPECTATOR, seen);
                player.setPos(crash.rammed.pose().position().add(0, 20, 0));
                crash.rammed.watchers.add(player);
            }
        });
        crash.run(helper, steps)
            .thenExecute(() -> {
                Set<BlockPos> lost = new HashSet<>(before);
                lost.removeAll(hullInLevel(crash.rammed));
                NeutronShips.LOGGER.info("RAM iron into planks: {} of {} planks broke", lost.size(), BLOCKS);
                helper.assertTrue(lost.size() >= 5, "planks must break, lost " + lost.size());
                agree(helper, crash.rammer, BLOCKS);
                agree(helper, crash.rammed, BLOCKS - lost.size());
                for (List<Packet<?>> seen : List.of(first, second)) {
                    Set<BlockPos> told = gone(crash.rammed, seen);
                    helper.assertTrue(told.containsAll(lost), "a player was told of " + told.size() + " of " + lost.size());
                }
                helper.assertTrue(lying(crash.rammed, Items.OAK_PLANKS) == 0, "broken hull drops nothing");
                crash.end();
            })
            .thenSucceed();
    }

    /** Places in the ship that these packets say are air now. */
    private static Set<BlockPos> gone(ServerShip ship, List<Packet<?>> packets) {
        Set<BlockPos> gone = new HashSet<>();
        for (Packet<?> packet : packets) {
            if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof ShipNetwork.ToClient aboard && aboard.id() == ship.id) {
                if (aboard.packet() instanceof ClientboundBlockUpdatePacket one && one.getBlockState().isAir()) {
                    gone.add(one.getPos().subtract(ship.origin));
                } else if (aboard.packet() instanceof ClientboundSectionBlocksUpdatePacket many) {
                    many.runUpdates((pos, state) -> {
                        if (state.isAir()) {
                            gone.add(pos.subtract(ship.origin));
                        }
                    });
                }
            }
        }
        return gone;
    }

    /** Alike against alike: both suffer. A chest in the way is broken, what it held lies there once, in few heaps. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void ramBetweenEqualsHurtsBoth(GameTestHelper helper) {
        Crash crash = new Crash(helper, 1, SIZE, 4, Blocks.STONE, Blocks.STONE, 30, 10);
        ServerShip ship = crash.rammed;
        for (int y = 0; y < 4; y++) {
            for (int z = 0; z < 8; z++) { // In the first row that is hit.
                ship.host.setBlockAndUpdate(ship.at(0, y, z), Blocks.BARREL.defaultBlockState());
                ((Container) ship.host.getBlockEntity(ship.at(0, y, z))).setItem(0, new ItemStack(Items.DIAMOND, 2));
            }
        }
        crash.start(helper);
        crash.run(helper, helper.startSequence())
            .thenExecute(() -> {
                int left = hullInLevel(ship).size();
                int own = hullInLevel(crash.rammer).size();
                NeutronShips.LOGGER.info("RAM stone into barrels and stone: {} and {} blocks broke", BLOCKS - own, BLOCKS - left);
                agree(helper, ship, left);
                agree(helper, crash.rammer, own);
                helper.assertTrue(own < BLOCKS && left < BLOCKS, "both must lose blocks, lost " + (BLOCKS - own) + " and " + (BLOCKS - left));
                int barrels = (int) hullInLevel(ship).stream().filter(pos -> ship.host.getBlockState(ship.origin.offset(pos)).is(Blocks.BARREL)).count();
                int diamonds = 2 * (32 - barrels);
                int found = everywhere(ship, Items.DIAMOND) + aboardOrWaiting(crash.rammer, Items.DIAMOND);
                helper.assertTrue(barrels < 32 && found == diamonds, (32 - barrels) + " barrels broke, so " + diamonds + " diamonds must be somewhere, there are " + found);
                crash.end();
            })
            .thenSucceed();
    }

    /** Bumping into each other at walking pace costs nothing. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void slowTouchBreaksNothing(GameTestHelper helper) {
        Crash crash = new Crash(helper, 2, SIZE, 4, Blocks.STONE, Blocks.STONE, 1, 1);
        crash.start(helper);
        crash.run(helper, helper.startSequence())
            .thenIdle(60)
            .thenExecute(() -> {
                agree(helper, crash.rammer, BLOCKS);
                agree(helper, crash.rammed, BLOCKS);
                double apart = crash.rammed.pose().position().x - crash.rammer.pose().position().x;
                helper.assertTrue(apart > 7.8 && apart < 8.6, "they must touch, and not go through each other, are " + apart + " apart");
                crash.end();
            })
            .thenSucceed();
    }

    /** It sleeps until the other comes, is hit like any ship, and sleeps again where it was pushed to. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void parkedShipCanBeRammed(GameTestHelper helper) {
        Crash crash = new Crash(helper, 4, SIZE, 4, Blocks.IRON_BLOCK, Blocks.OAK_PLANKS, 20, 250);
        crash.parked = true;
        ServerShips ships = ServerShips.get();
        ServerShip aside = ShipTargetGameTests.ship(helper, 0, SIZE);
        Vec3 there = crash.rammed.pose().position();
        aside.motion = ShipMotion.standing(new ShipPose(there.add(0, 250, 0), new Quaterniond(), aside.pose().pivot()));
        fill(aside, BlockPos.ZERO, new BlockPos(7, 3, 7), Blocks.STONE);
        crash.start(helper);
        boolean[] asideWoke = new boolean[1];
        helper.onEachTick(() -> asideWoke[0] |= ships.fleet(aside.world).carries(aside));
        GameTestSequence steps = helper.startSequence()
            .thenIdle(3)
            .thenExecute(() -> helper.assertTrue(!ships.fleet(aside.world).carries(crash.rammed), "nothing is near it yet"));
        crash.run(helper, steps)
            .thenExecute(() -> {
                int left = hullInLevel(crash.rammed).size();
                helper.assertTrue(left < BLOCKS && crash.rammed.pose().position().x > there.x + 0.5, "it must be hit and pushed, has " + left + " blocks at " + crash.rammed.pose().position());
                helper.assertTrue(!ships.steer(crash.rammed, Course.fly(Vec3.ZERO, new Quaterniond())), "it was not launched, so nobody steers it");
                ships.remove(crash.rammer);
            })
            .thenWaitUntil(() -> helper.assertTrue(!ships.fleet(aside.world).carries(crash.rammed), "it must go to sleep again"))
            .thenExecute(() -> {
                helper.assertTrue(!asideWoke[0], "a ship that nothing comes near must sleep on");
                launch(helper, crash.rammed, Course.fly(Vec3.ZERO, new Quaterniond()));
                ships.remove(crash.rammed);
                ships.remove(aside);
            })
            .thenSucceed();
    }

    // The next two shoot ships off at up to 1,000 m/s, which wakes whatever is parked within a second's flight. So each pair is
    // thousands of blocks away from everything else, also from the pair that it is compared with. They need so much land that
    // each runs alone, as a batch of its own.

    /** Faster in one tick than the way to the next ship. It must be hit all the same, whether it is parked or in flight. */
    @GameTest(batch = "ramByAPushIsNotTooFastForAParkedShip", template = "empty", timeoutTicks = 200)
    public static void ramByAPushIsNotTooFastForAParkedShip(GameTestHelper helper) {
        Vec3i size = new Vec3i(4, 4, 4);
        Crash parked = new Crash(helper, 120, size, 4, Blocks.STONE, Blocks.STONE, 0, 10);
        Crash flying = new Crash(helper, 140, size, 4, Blocks.STONE, Blocks.STONE, 0, 10);
        loadLand(helper, flying.rammed.pose().position(), 200); // So fast, it wants to know the ground far ahead.
        loadLand(helper, parked.rammed.pose().position(), 200);
        parked.parked = true;
        parked.start(helper);
        flying.start(helper);
        helper.startSequence()
            .thenIdle(10)
            .thenExecute(() -> {
                helper.assertTrue(!ServerShips.get().fleet(parked.rammed.world).carries(parked.rammed), "ten blocks away it sleeps");
                for (Crash crash : List.of(parked, flying)) {
                    double mass = ServerShips.get().fleet(crash.rammer.world).stateOf(crash.rammer).mass();
                    helper.assertTrue(target(crash.rammer).push(Vec3.atLowerCornerOf(crash.rammer.origin).add(2, 2, 2), new Vec3(900 * mass, 0, 0)), "push");
                }
            })
            .thenWaitUntil(() -> helper.assertTrue(hullInLevel(parked.rammed).size() < 64 && hullInLevel(flying.rammed).size() < 64, "both must be hit"))
            .thenIdle(5)
            .thenExecute(() -> {
                int left = hullInLevel(parked.rammed).size();
                helper.assertTrue(left < 64 && left == hullInLevel(flying.rammed).size(),
                    "both must lose the same, " + left + " blocks are left of the parked one and " + hullInLevel(flying.rammed).size() + " of the other");
                parked.end();
                flying.end();
            })
            .thenSucceed();
    }

    /** A shell takes nearly all of a ship away and pushes the rest in the same tick. What is left is light, and far too fast for a look at its old weight. */
    @GameTest(batch = "ramByWhatIsLeftOfAShipHitsAParkedOne", template = "empty", timeoutTicks = 200)
    public static void ramByWhatIsLeftOfAShipHitsAParkedOne(GameTestHelper helper) {
        Vec3i size = new Vec3i(4, 4, 4);
        List<Crash> crashes = List.of(new Crash(helper, 80, size, 4, Blocks.IRON_BLOCK, Blocks.WHITE_WOOL, 0, 24), new Crash(helper, 100, size, 4, Blocks.IRON_BLOCK, Blocks.WHITE_WOOL, 0, 24));
        crashes.getFirst().parked = true;
        List<BlockPos> shell = new ArrayList<>();
        BlockPos.betweenClosed(0, 0, 0, 3, 3, 3).forEach(pos -> shell.add(pos.immutable()));
        shell.removeIf(pos -> pos.getX() % 3 != 0 && pos.getY() % 3 != 0 && pos.getZ() % 3 != 0);
        for (Crash crash : crashes) {
            loadLand(helper, crash.rammed.pose().position(), 200);
            fill(crash.rammer, new BlockPos(1, 1, 1), new BlockPos(2, 2, 2), Blocks.WHITE_WOOL);
            crash.start(helper);
        }
        boolean[] awake = new boolean[1];
        helper.onEachTick(() -> awake[0] |= ServerShips.get().fleet(crashes.getFirst().rammed.world).carries(crashes.getFirst().rammed));
        helper.startSequence()
            .thenIdle(10)
            .thenExecute(() -> {
                helper.assertTrue(!awake[0], "24 blocks away it sleeps");
                for (Crash crash : crashes) {
                    target(crash.rammer).shootAway(shell.stream().map(crash.rammer.origin::offset).toList());
                    helper.assertTrue(target(crash.rammer).push(Vec3.atLowerCornerOf(crash.rammer.origin).add(2, 2, 2), new Vec3(2.0E6, 0, 0)), "push");
                }
            })
            .thenWaitUntil(() -> crashes.forEach(crash -> helper.assertTrue(hullInLevel(crash.rammed).size() < 64, "it must be hit, awake: " + awake[0])))
            .thenIdle(5)
            .thenExecute(() -> {
                int left = hullInLevel(crashes.getFirst().rammed).size();
                helper.assertTrue(left == hullInLevel(crashes.getLast().rammed).size(), "both must lose the same, " + left + " blocks are left of the parked one and " + hullInLevel(crashes.getLast().rammed).size() + " of the other");
                crashes.forEach(crash -> List.of(crash.rammer, crash.rammed).stream().filter(ship -> ship.removal == null).forEach(ServerShips.get()::remove));
            })
            .thenSucceed();
    }

    /** Whether something happens to be near a parked ship makes no difference to a weapon. Empty, it cannot be hit; once built, it can. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void parkedShipIsNotPushed(GameTestHelper helper) {
        Crash crash = new Crash(helper, 42, SIZE, 4, Blocks.STONE, Blocks.STONE, 0, 4);
        ServerShip built = ServerShips.get().create(helper.getLevel().dimension(), crash.rammer.pose().position().add(0, 0, 12), SIZE);
        ShipFleet[] fleet = new ShipFleet[1];
        Vec3 middle = Vec3.atLowerCornerOf(crash.rammed.origin).add(4, 2, 4);
        Vec3 before = crash.rammed.pose().position();
        crash.parked = true;
        helper.assertTrue(!target(crash.rammed).push(middle, new Vec3(1.0E6, 0, 0)), "asleep");
        crash.start(helper);
        helper.startSequence()
            .thenIdle(5)
            .thenExecute(() -> {
                fleet[0] = ServerShips.get().fleet(crash.rammed.world);
                helper.assertTrue(fleet[0].carries(crash.rammed) && !target(crash.rammed).push(middle, new Vec3(1.0E6, 0, 0)), "awake");
                helper.assertTrue(!fleet[0].carries(built), "there is nothing of it yet");
                fill(built, BlockPos.ZERO, new BlockPos(7, 3, 7), Blocks.STONE);
            })
            .thenIdle(3)
            .thenExecute(() -> {
                helper.assertTrue(fleet[0].carries(built), "now it can be hit");
                helper.assertTrue(crash.rammed.pose().position().distanceTo(before) < 0.01, "it must stay where it is");
                ServerShips.get().remove(crash.rammer);
            })
            .thenWaitUntil(() -> helper.assertTrue(!fleet[0].carries(crash.rammed), "it must go to sleep again"))
            .thenExecute(() -> {
                helper.assertTrue(!target(crash.rammed).push(middle, new Vec3(1.0E6, 0, 0)), "asleep again");
                ServerShips.get().remove(crash.rammed);
                ServerShips.get().remove(built);
            })
            .thenSucceed();
    }

    /** As many ships as there can be. A parked one that is awake is among them, so it needs no other place when it is launched. No other test may have ships meanwhile. */
    @GameTest(batch = "fleetIsFull", template = "empty", timeoutTicks = 400)
    public static void parkedShipCanBeLaunchedAmongTheMost(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        Vec3i size = new Vec3i(4, 4, 4);
        List<ServerShip> all = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            ServerShip ship = ships.create(Level.END, new Vec3(i == 1 ? 8 : 40 * i, 200, 0), size);
            fill(ship, BlockPos.ZERO, new BlockPos(3, 3, 3), Blocks.STONE);
            all.add(ship);
        }
        Course hover = Course.fly(Vec3.ZERO, new Quaterniond());
        launch(helper, all.getFirst(), hover);
        ShipFleet fleet = ships.fleet(Level.END);
        fleet.mostShips = 3;
        helper.startSequence()
            .thenIdle(2)
            .thenExecute(() -> {
                helper.assertTrue(fleet.carries(all.get(1)), "the ship beside it must be awake");
                launch(helper, all.get(2), hover);
                helper.assertTrue(ships.launch(all.getLast(), hover) != null, "there is no room for one more");
                launch(helper, all.get(1), hover);
                helper.assertTrue(ships.steer(all.get(1), hover), "it flies now");
                fleet.mostShips = EngineWorld.MAX_SHIPS;
                all.forEach(ships::remove);
            })
            .thenSucceed();
    }

    /** The server saves in each of the ticks in which a ship is removed, lands, loses its last block to a gun, or breaks in a ram. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void shipEndsWhileTheServerSaves(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        Course hover = Course.fly(Vec3.ZERO, new Quaterniond());
        ServerShip removed = ShipTargetGameTests.ship(helper, 60, SIZE);
        ServerShip landed = ShipTargetGameTests.ship(helper, 63, SIZE);
        ServerShip shot = ShipTargetGameTests.ship(helper, 66, SIZE);
        Crash crash = new Crash(helper, 44, new Vec3i(4, 4, 4), 4, Blocks.STONE, Blocks.STONE, 0, 10);
        loadLand(helper, crash.rammed.pose().position(), 200); // So fast, it wants to know the ground far ahead.
        for (ServerShip ship : List.of(removed, landed, shot)) {
            fill(ship, BlockPos.ZERO, new BlockPos(7, 3, 7), Blocks.STONE);
            launch(helper, ship, hover);
        }
        crash.start(helper);
        boolean[] saving = new boolean[1];
        Runnable save = () -> {
            ships.host().save(null, false, false);
            helper.getLevel().save(null, false, false);
            Set<Integer> known = new HashSet<>();
            ships.saveAndRead().forEach(saved -> helper.assertTrue(known.add(saved.id()), "ship " + saved.id() + " is saved twice"));
            Set<Integer> all = new HashSet<>();
            ships.all().forEach(ship -> all.add(ship.id));
            helper.assertTrue(known.equals(all), "exactly the ships there are must be saved, " + known + " but not " + all);
        };
        helper.onEachTick(() -> {
            if (saving[0]) {
                save.run();
            }
        });
        helper.startSequence()
            .thenIdle(10)
            .thenExecute(() -> {
                saving[0] = true;
                ships.remove(removed);
                ships.unload(landed);
                List<BlockPos> all = new ArrayList<>();
                BlockPos.betweenClosed(0, 0, 0, 7, 3, 7).forEach(pos -> all.add(shot.origin.offset(pos)));
                target(shot).shootAway(all);
                double mass = ships.fleet(crash.rammer.world).stateOf(crash.rammer).mass();
                helper.assertTrue(target(crash.rammer).push(Vec3.atLowerCornerOf(crash.rammer.origin).add(2, 2, 2), new Vec3(900 * mass, 0, 0)), "push");
                save.run(); // Once between the hit and the step of the engine that hears of it, then after each step.
            })
            .thenIdle(20)
            .thenWaitUntil(() -> helper.assertTrue(hullInLevel(crash.rammed).size() < 64, "the ram must hit"))
            .thenExecute(() -> {
                saving[0] = false;
                helper.assertTrue(!ships.fleet(landed.world).hasFailed(), "the engine must still run");
                helper.assertTrue(ships.byId(landed.id) == landed && landed.pose() != null, "the one that landed is still there");
                helper.assertTrue(shot.removal != null || ships.byId(shot.id) == null, "the one without blocks is on its way out");
                helper.assertTrue(hullInLevel(crash.rammed).size() < 64, "the ram must have hit");
                ships.load(landed);
                launch(helper, landed, hover); // It is whole and flies again.
            })
            .thenIdle(5)
            .thenExecute(() -> {
                agree(helper, landed, BLOCKS);
                ships.remove(landed);
                for (ServerShip ship : List.of(crash.rammer, crash.rammed)) {
                    if (ship.removal == null) {
                        ships.remove(ship);
                    }
                }
            })
            .thenWaitUntil(() -> helper.assertTrue(ships.byId(removed.id) == null && ships.byId(shot.id) == null, "both must be gone in the end"))
            .thenSucceed();
    }

    private static final Vec3i LARGE = new Vec3i(64, 32, 48);
    private static final int LARGE_BLOCKS = 64 * 24 * 48;

    private static ServerShip large(GameTestHelper helper, Vec3 at) {
        loadLand(helper, at, 80);
        loadLand(helper, at.add(-160, 0, 0), 80);
        ServerShip ship = ServerShips.get().create(helper.getLevel().dimension(), at, LARGE);
        fill(ship, BlockPos.ZERO, new BlockPos(63, 23, 47), Blocks.STONE);
        return ship;
    }

    /** It stands still until all is read. What it loses in the meantime is lost for the engine too, wherever that has been already. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void largeShipIsReadBitByBit(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        ServerShip ship = large(helper, Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 120, -10400));
        Vec3 before = ship.pose().position();
        Vec3 middle = Vec3.atLowerCornerOf(ship.origin).add(32, 5, 24);
        launch(helper, ship, Course.fly(Vec3.ZERO, new Quaterniond()));
        ShipFleet fleet = ships.fleet(ship.world);
        helper.assertTrue(!fleet.carries(ship) && !target(ship).push(middle, new Vec3(1.0E6, 0, 0)), "it cannot fly yet");
        helper.assertTrue(ships.launch(ship, Course.fly(Vec3.ZERO, new Quaterniond())) != null, "one launch is enough");
        helper.assertTrue(ships.steer(ship, Course.fly(new Vec3(4, 0, 0), new Quaterniond())), "it can be told another course");
        List<BlockPos> first = new ArrayList<>();
        List<BlockPos> last = new ArrayList<>();
        BlockPos.betweenClosed(0, 0, 0, 3, 3, 3).forEach(pos -> {
            first.add(ship.origin.offset(pos));
            last.add(ship.origin.offset(pos).offset(60, 6, 44));
        });
        int[] ticks = new int[1];
        helper.startSequence()
            .thenIdle(1)
            .thenExecute(() -> {
                helper.assertTrue(!fleet.carries(ship), "too large for two ticks");
                target(ship).shootAway(first);
                target(ship).shootAway(last);
            })
            .thenWaitUntil(() -> {
                ticks[0]++;
                helper.assertTrue(fleet.carries(ship), "still being read, at " + ship.pose().position());
            })
            .thenExecute(() -> {
                NeutronShips.LOGGER.info("A ship of {} blocks was read in {} ticks", LARGE_BLOCKS, 1 + ticks[0]);
                helper.assertTrue(ship.pose().position().distanceTo(before) < 0.1, "it must not have moved until then");
            })
            .thenIdle(20)
            .thenExecute(() -> {
                agree(helper, ship, LARGE_BLOCKS - 128);
                helper.assertTrue(ship.pose().position().x > before.x + 0.5, "it must fly by its last course");
                ships.remove(ship);
            })
            .thenSucceed();
    }

    /** What happens to a ship while its hull is built. One is shot at, one loses more than fits into a tick and is read again, and one is taken away. */
    @GameTest(batch = "largeShipIsHitOnTheSlipway", template = "empty", timeoutTicks = 600)
    public static void largeShipIsHitOnTheSlipway(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        Vec3 at = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 120, -11200);
        List<ServerShip> all = List.of(large(helper, at), large(helper, at.add(0, 0, -160)), large(helper, at.add(0, 0, -320)));
        all.forEach(ship -> launch(helper, ship, Course.fly(Vec3.ZERO, new Quaterniond())));
        ShipFleet fleet = ships.fleet(helper.getLevel().dimension());
        boolean[] seen = new boolean[3];
        boolean[] again = new boolean[1];
        helper.onEachTick(() -> {
            again[0] |= seen[1] && !fleet.isLaid(all.get(1)) && !fleet.carries(all.get(1));
            for (int i = 0; i < 3; i++) {
                ServerShip ship = all.get(i);
                if (seen[i] || !fleet.isLaid(ship)) {
                    continue;
                }
                seen[i] = true;
                if (i == 2) {
                    ships.remove(ship);
                    continue;
                }
                List<BlockPos> hit = new ArrayList<>();
                BlockPos.betweenClosed(0, 20, 0, i == 0 ? 3 : 63, 23, i == 0 ? 3 : 47).forEach(pos -> hit.add(ship.origin.offset(pos)));
                target(ship).shootAway(hit);
            }
        });
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(fleet.carries(all.get(0)) && fleet.carries(all.get(1)) && seen[2]
                && ships.byId(all.get(2).id) == null, "still on their way, or the third is not gone yet"))
            .thenIdle(5)
            .thenExecute(() -> {
                helper.assertTrue(seen[0] && seen[1] && again[0], "both must be hit on the slipway, and the second read again: " + Arrays.toString(seen) + ", " + again[0]);
                helper.assertTrue(!fleet.carries(all.get(2)), "the third is gone and must not join");
                agree(helper, all.get(0), LARGE_BLOCKS - 64);
                agree(helper, all.get(1), LARGE_BLOCKS - 64 * 4 * 48);
                ships.remove(all.get(0));
                ships.remove(all.get(1));
            })
            .thenSucceed();
    }

    /** With an engine and a slipway of its own, that close as when the server stops. The ship stands where it was, and can fly another time. */
    @GameTest(batch = "largeShipIsHitOnTheSlipway", template = "empty", timeoutTicks = 600)
    public static void serverStopsWithAShipOnTheSlipway(GameTestHelper helper) {
        ServerShip ship = large(helper, Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 120, -11700));
        ShipPose before = ship.pose();
        HullBlocks.Budget budget = new HullBlocks.Budget();
        Slipway slipway = new Slipway();
        ShipFleet stopping = new ShipFleet(budget, slipway, helper.getLevel());
        helper.assertTrue(stopping.launch(ship, Course.fly(Vec3.ZERO, new Quaterniond()), List.of(ship), 0) == null, "launch");
        for (int tick = 1; tick < 100 && !stopping.isLaid(ship); tick++) {
            budget.nextTick();
            helper.assertTrue(stopping.step(List.of(ship), tick) == null, "step");
        }
        helper.assertTrue(stopping.isLaid(ship), "it must be on the slipway");
        stopping.close();
        slipway.close();
        helper.assertTrue(!stopping.isLaid(ship) && !stopping.carries(ship) && ship.pose().equals(before), "it stands where it was");
        launch(helper, ship, Course.fly(Vec3.ZERO, new Quaterniond()));
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(ServerShips.get().fleet(ship.world).carries(ship), "it must fly another time"))
            .thenIdle(5)
            .thenExecute(() -> {
                agree(helper, ship, LARGE_BLOCKS);
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** A large parked ship is read before anything can touch it: a fast one from afar, one that starts beside it, and one that is shot at it. */
    @GameTest(batch = "largeParkedShipIsReadInTime", template = "empty", timeoutTicks = 600)
    public static void largeParkedShipIsReadInTime(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        Vec3 at = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 120, -10600);
        List<ServerShip> parked = new ArrayList<>();
        List<ServerShip> small = new ArrayList<>();
        double[] gaps = {150, 6, 40};
        for (int i = 0; i < 3; i++) {
            Vec3 place = at.add(0, 0, -160 * i);
            parked.add(large(helper, place));
            ServerShip ship = ships.create(helper.getLevel().dimension(), place.add(-32 - gaps[i] - 4, 3, 0), SIZE);
            fill(ship, BlockPos.ZERO, new BlockPos(7, 3, 7), Blocks.STONE);
            small.add(ship);
        }
        Course hover = Course.fly(Vec3.ZERO, new Quaterniond());
        launch(helper, small.get(0), hover);
        launch(helper, small.get(1), Course.fly(new Vec3(20, 0, 0), new Quaterniond()));
        launch(helper, small.get(2), hover);
        ShipFleet fleet = ships.fleet(parked.getFirst().world);
        helper.assertTrue(!fleet.carries(small.get(1)), "it must wait for the ship beside it");
        boolean[] late = new boolean[3];
        helper.onEachTick(() -> {
            for (int i = 0; i < 3; i++) {
                ServerShip ship = small.get(i);
                late[i] |= ship.removal == null && !fleet.carries(parked.get(i)) && (i == 1 ? fleet.carries(ship)
                    : ShipTargets.box(ship, ship.pose()).inflate(1).intersects(ShipTargets.box(parked.get(i), parked.get(i).pose())));
            }
        });
        helper.startSequence()
            .thenIdle(5)
            .thenExecute(() -> {
                helper.assertTrue(!fleet.carries(parked.get(0)) && !fleet.carries(parked.get(2)), "far from everything it sleeps");
                double mass = fleet.stateOf(small.get(0)).mass();
                Vec3 middle = new Vec3(4, 2, 4);
                helper.assertTrue(target(small.get(0)).push(middle.add(Vec3.atLowerCornerOf(small.get(0).origin)), new Vec3(60 * mass, 0, 0)), "push");
                helper.assertTrue(target(small.get(2)).push(middle.add(Vec3.atLowerCornerOf(small.get(2).origin)), new Vec3(900 * mass, 0, 0)), "push");
                small.forEach(ship -> ships.steer(ship, Course.fly(new Vec3(60, 0, 0), new Quaterniond())));
            })
            .thenIdle(200)
            .thenExecute(() -> {
                for (int i = 0; i < 3; i++) {
                    int left = hullInLevel(parked.get(i)).size();
                    helper.assertTrue(!late[i] && left < LARGE_BLOCKS, "ship " + i + " must be awake in time and be hit, late: " + late[i] + ", " + left + " blocks left, " + (small.get(i).removal == null ? fleet.howItFlies(small.get(i)) : "gone"));
                    ships.remove(parked.get(i));
                    if (small.get(i).removal == null) {
                        ships.remove(small.get(i));
                    }
                }
            })
            .thenSucceed();
    }

    /** The damage is there after a restart, and the ship flies on with what is left. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void ramIsSaved(GameTestHelper helper) {
        Crash crash = new Crash(helper, 3, SIZE, 4, Blocks.IRON_BLOCK, Blocks.OAK_PLANKS, 20, 10);
        ServerShips ships = ServerShips.get();
        ServerShip[] again = new ServerShip[1];
        Set<BlockPos> left = new HashSet<>();
        crash.start(helper);
        crash.run(helper, helper.startSequence())
            .thenExecute(() -> {
                left.addAll(hullInLevel(crash.rammed));
                helper.assertTrue(left.size() < BLOCKS, "it must be damaged");
                ServerShips.Saved saved = ships.saveAndRead().stream().filter(each -> each.id() == crash.rammed.id).findAny().orElseThrow();
                crash.rammed.host.getChunkSource().save(true);
                ships.drop(crash.rammed);
                ships.remove(crash.rammer); // It would hit the other again.
                stored[0] = saved;
            })
            .thenWaitUntil(() -> helper.assertTrue(crash.rammed.host.getChunkSource().getChunkNow(
                crash.rammed.chunks().getFirst().x, crash.rammed.chunks().getFirst().z) == null, "chunk still loaded"))
            .thenExecute(() -> {
                again[0] = ships.restore(stored[0]);
                helper.assertTrue(hullInLevel(again[0]).equals(left), "it must come back with " + left.size() + " blocks, has " + hullInLevel(again[0]).size());
                launch(helper, again[0], Course.fly(new Vec3(0, 0, 4), new Quaterniond()));
            })
            .thenIdle(20)
            .thenExecute(() -> {
                agree(helper, again[0], left.size());
                ships.remove(again[0]);
            })
            .thenSucceed();
    }

    private static final ServerShips.Saved[] stored = new ServerShips.Saved[1];

    /**
     * Not a test but a measurement, run with {@code --jvm=-Dneutron.ships.measure=true}: two small ships, and two of the size of
     * a flagship. Prints the worst ticks.
     */
    @GameTest(template = "empty", batch = "measure", timeoutTicks = 4800)
    public static void measureRams(GameTestHelper helper) {
        if (!Boolean.getBoolean("neutron.ships.measure")) {
            helper.succeed();
            return;
        }
        GameTestSequence steps = helper.startSequence();
        steps = measure(helper, steps, "two small ships, 20 m/s", new Crash(helper, 5, SIZE, 4, Blocks.STONE, Blocks.STONE, 20, 10));
        steps = measure(helper, steps, "two ships of 230,000 blocks, 20 m/s", new Crash(helper, 7, new Vec3i(120, 48, 40), 48, Blocks.STONE, Blocks.STONE, 20, 20));
        Crash second = new Crash(helper, 9, SIZE, 4, Blocks.STONE, Blocks.STONE, 20, 10);
        for (int i = 0; i < 20; i++) {
            ServerShip parked = ServerShips.get().create(helper.getLevel().dimension(), second.rammed.pose().position().add(-80 + 20 * (i % 10), 0, 40 + 20 * (i / 10)), SIZE);
            fill(parked, BlockPos.ZERO, new BlockPos(7, 3, 7), Blocks.STONE);
        }
        steps = measure(helper, steps, "two small ships beside 20 parked ones", second);
        Crash third = new Crash(helper, 11, new Vec3i(120, 48, 40), 48, Blocks.STONE, Blocks.STONE, 20, 60);
        third.parked = true;
        steps = measure(helper, steps, "a ship of 230,000 blocks into a parked one of that size", third);
        steps.thenSucceed();
    }

    private static GameTestSequence measure(GameTestHelper helper, GameTestSequence steps, String what, Crash crash) {
        List<String> ticks = new ArrayList<>();
        long[] worst = new long[6];
        long[] reading = new long[2];
        int[] last = new int[2];
        long[] engine = new long[2];
        boolean[] on = new boolean[1];
        // Until the ships fly their blocks are read, which is counted apart.
        int[] waited = new int[1];
        long[] launch = new long[1];
        int[] slow = new int[1];
        helper.onEachTick(() -> {
            if (!on[0]) {
                return;
            }
            var server = helper.getLevel().getServer();
            ServerShips.Spent spent = ServerShips.get().spent;
            long whole = server.getTickTimesNanos()[(server.getTickCount() - 1) % 100]; // The one before this one, which is not over yet.
            if (!crash.started) {
                waited[0]++;
                launch[0] = Math.max(launch[0], whole);
            } else if (whole > 50_000_000) {
                slow[0]++;
            }
            ShipFleet fleet = ServerShips.get().fleet(crash.rammer.world);
            int now = (int) ((fleet.carries(crash.rammer) ? fleet.stateOf(crash.rammer).blocks() : 0) + (fleet.carries(crash.rammed) ? fleet.stateOf(crash.rammed).blocks() : 0));
            int broke = Math.max(0, last[0] - now);
            last[0] = now;
            last[1] += broke;
            long[] all = {spent.step(), spent.crushed(), spent.loose(), crash.started ? whole : 0, spent.read() - spent.inserted(), spent.inserted()};
            if (spent.read() > 100_000) {
                reading[0]++;
                reading[1] += spent.read() - spent.inserted();
            }
            for (int i = 0; i < all.length; i++) {
                worst[i] = Math.max(worst[i], all[i]);
            }
            engine[0]++;
            engine[1] += spent.step();
            if (broke > 0 && ticks.size() < 12) {
                ticks.add(String.format("%d blocks: engine %.2f, taking out %.2f, cut off %.2f, tick before %.1f", broke, all[0] / 1e6, all[1] / 1e6, all[2] / 1e6, all[3] / 1e6));
            }
        });
        steps = steps.thenIdle(20).thenExecute(() -> {
            crash.start(helper);
            on[0] = true;
        });
        return crash.run(helper, steps)
            .thenIdle(60)
            .thenExecute(() -> {
                on[0] = false;
                NeutronShips.LOGGER.info("MEASURED {}: {} blocks broke. Worst in ms: engine {}, taking out {}, cut off {}, whole tick {} ({} ticks over 50), reading {} (on average {}), into the engine {}, whole tick while launching {} in {} ticks. Engine on average {}. First ticks: {}",
                    what, last[1], worst[0] / 1e6, worst[1] / 1e6, worst[2] / 1e6, worst[3] / 1e6, slow[0], worst[4] / 1e6, reading[1] / 1e6 / Math.max(1, reading[0]), worst[5] / 1e6, launch[0] / 1e6, waited[0], engine[1] / 1e6 / engine[0], ticks);
                agree(helper, crash.rammed, hullInLevel(crash.rammed).size());
                crash.end();
            });
    }
}
