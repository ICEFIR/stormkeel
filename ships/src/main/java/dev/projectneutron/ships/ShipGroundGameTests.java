package dev.projectneutron.ships;

import dev.projectneutron.neutron.gametest.Awake;
import static dev.projectneutron.ships.ShipTargetGameTests.fill;
import static dev.projectneutron.ships.ShipTargetGameTests.hullInLevel;
import static dev.projectneutron.ships.ShipTargetGameTests.launch;
import static dev.projectneutron.ships.ShipTargetGameTests.loadLand;
import static dev.projectneutron.ships.ShipTargetGameTests.target;

import dev.projectneutron.neutron.ship.EngineFault;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;

/** Ships and the blocks of the world. */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipGroundGameTests {
    private static final Vec3i SIZE = new Vec3i(8, 4, 8);
    private static final int BLOCKS = 8 * 4 * 8;
    private static final Course DOWN = Course.fly(new Vec3(0, -4, 0), new Quaterniond());

    private ShipGroundGameTests() {}

    /** The middle of a place in the air of its own. */
    private static BlockPos place(GameTestHelper helper, int lane) {
        BlockPos middle = helper.absolutePos(BlockPos.ZERO).offset(0, 60, -13000 - 160 * lane);
        loadLand(helper, Vec3.atCenterOf(middle), 64);
        return middle;
    }

    /** Twelve by twelve blocks. */
    private static void floor(ServerLevel level, BlockPos middle, int layers, Block block) {
        BlockPos.betweenClosed(middle.offset(-6, 1 - layers, -6), middle.offset(5, 0, 5)).forEach(pos -> level.setBlockAndUpdate(pos, block.defaultBlockState()));
    }

    /** Its lowest blocks lie this high above the block. */
    private static ServerShip above(GameTestHelper helper, BlockPos middle, double height, Block block) {
        ServerShip ship = ServerShips.get().create(helper.getLevel().dimension(), Vec3.atLowerCornerOf(middle).add(0, 1 + height, 0), SIZE);
        fill(ship, BlockPos.ZERO, new BlockPos(7, 3, 7), block);
        return ship;
    }

    private static Set<BlockPos> cells(ServerShip ship) {
        try {
            return ServerShips.get().fleet(ship.world).cellsOf(ship);
        } catch (EngineFault fault) {
            throw new IllegalStateException(fault);
        }
    }

    /** Asks the chunks themselves: where no ship is any more, the level says barrier everywhere. */
    private static long shown(ServerShip ship) {
        return BlockPos.betweenClosedStream(BlockPos.ZERO, new BlockPos(ship.size).offset(-1, -1, -1))
            .map(ship.origin::offset).filter(pos -> !ship.host.getChunkAt(pos).getBlockState(pos).isAir()).count();
    }

    private static Map<Integer, Long> layers(Set<BlockPos> blocks) {
        return blocks.stream().collect(Collectors.groupingBy(BlockPos::getY, TreeMap::new, Collectors.counting()));
    }

    private static void lies(GameTestHelper helper, ServerShip ship, double top) {
        double height = ship.pose().position().y - top;
        helper.assertTrue(Math.abs(height) < 0.1, "it must lie on the ground, is " + height + " above it");
        helper.assertTrue(hullInLevel(ship).size() == BLOCKS, "it must be whole");
    }

    /** One comes down on ground that was there, one on ground that was built under it, and one where some code wrote into the section. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void groundCarriesShips(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos[] middles = {place(helper, 0), place(helper, 1), place(helper, 2)};
        ServerShip[] ships = new ServerShip[3];
        for (int i = 0; i < 3; i++) {
            ships[i] = above(helper, middles[i], 10, Blocks.STONE);
        }
        floor(level, middles[0], 1, Blocks.STONE);
        for (ServerShip ship : ships) {
            launch(helper, ship, Course.fly(Vec3.ZERO, new Quaterniond()));
        }
        helper.startSequence()
            .thenIdle(40)
            .thenExecute(() -> {
                floor(level, middles[1], 1, Blocks.STONE);
                BlockPos.betweenClosed(middles[2].offset(-6, 0, -6), middles[2].offset(5, 0, 5)).forEach(pos -> {
                    LevelChunk chunk = level.getChunkAt(pos);
                    chunk.getSection(chunk.getSectionIndex(pos.getY())).setBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, Blocks.STONE.defaultBlockState());
                });
            })
            .thenIdle(60)
            .thenExecute(() -> {
                for (ServerShip ship : ships) {
                    helper.assertTrue(ServerShips.get().steer(ship, DOWN), "steer");
                }
            })
            .thenIdle(120)
            .thenExecute(() -> {
                for (int i = 0; i < 3; i++) {
                    lies(helper, ships[i], middles[i].getY() + 1);
                }
                // The ground goes, and the ship goes on.
                BlockPos.betweenClosed(middles[0].offset(-6, 0, -6), middles[0].offset(5, 0, 5)).forEach(pos -> level.removeBlock(pos, false));
            })
            .thenIdle(40)
            .thenExecute(() -> {
                helper.assertTrue(ships[0].pose().position().y < middles[0].getY() - 1, "nothing holds it any more");
                for (ServerShip ship : ships) {
                    ServerShips.get().remove(ship);
                }
            })
            .thenSucceed();
    }

    /** Iron comes down hard on planks. What the broken barrels held lies there once, and nothing else drops. Bedrock below holds. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void groundIsCrushed(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos middle = place(helper, 3);
        floor(level, middle.below(2), 1, Blocks.BEDROCK);
        floor(level, middle, 2, Blocks.OAK_PLANKS);
        for (int x = -2; x < 2; x++) {
            level.setBlockAndUpdate(middle.offset(x, 0, 0), Blocks.BARREL.defaultBlockState());
            ((Container) level.getBlockEntity(middle.offset(x, 0, 0))).setItem(0, new ItemStack(Items.DIAMOND, 5));
        }
        ServerShip ship = above(helper, middle, 10, Blocks.IRON_BLOCK);
        launch(helper, ship, Course.fly(Vec3.ZERO, new Quaterniond()));
        helper.startSequence()
            .thenIdle(40)
            .thenExecute(() -> helper.assertTrue(
                target(ship).push(Vec3.atLowerCornerOf(ship.origin).add(4, 2, 4), new Vec3(0, -25 * ServerShips.get().fleet(ship.world).stateOf(ship).mass(), 0)), "push"))
            .thenIdle(40)
            .thenExecute(() -> helper.assertTrue(ServerShips.get().steer(ship, DOWN), "a blow that this hull can bear must leave a ship"))
            .thenIdle(40)
            .thenExecute(() -> {
                int planks = 0;
                int barrels = 0;
                for (BlockPos pos : BlockPos.betweenClosed(middle.offset(-6, -1, -6), middle.offset(5, 0, 5))) {
                    planks += level.getBlockState(pos).is(Blocks.OAK_PLANKS) ? 1 : 0;
                    barrels += level.getBlockState(pos).is(Blocks.BARREL) ? 1 : 0;
                }
                NeutronShips.LOGGER.info("A ship crushed {} of 284 planks and {} of 4 barrels", 284 - planks, 4 - barrels);
                helper.assertTrue(planks < 284 && barrels < 4, "planks and barrels must break");
                // What touches the hull comes aboard, so some may lie there.
                var found = ShipRulesGameTests.around(level, Vec3.atCenterOf(middle));
                var aboard = ShipRulesGameTests.around(ship.host, ship.hostBounds().getCenter());
                helper.assertTrue(found.getOrDefault("minecraft:diamond", 0) + aboard.getOrDefault("minecraft:diamond", 0) == 5 * (4 - barrels),
                    (4 - barrels) + " barrels with five diamonds broke, found " + found + " and aboard " + aboard);
                helper.assertTrue(!found.containsKey("minecraft:oak_planks") && !found.containsKey("minecraft:barrel"), "blocks drop nothing, found " + found);
                for (BlockPos pos : BlockPos.betweenClosed(middle.offset(-6, -2, -6), middle.offset(5, -2, 5))) {
                    helper.assertTrue(level.getBlockState(pos).is(Blocks.BEDROCK), "bedrock never breaks");
                }
                // It may have lost its own lowest blocks on it.
                helper.assertTrue(ServerShips.get().fleet(ship.world).carries(ship), "a blow that this hull can bear must leave a ship");
                helper.assertTrue(hullInLevel(ship).equals(cells(ship)), "level and engine must have the same blocks, by layer in the level: "
                    + layers(hullInLevel(ship)) + ", in the engine: " + layers(cells(ship)));
                int lowest = hullInLevel(ship).stream().mapToInt(BlockPos::getY).min().orElseThrow();
                double under = ship.pose().position().y + lowest - (middle.getY() - 1);
                helper.assertTrue(Math.abs(under) < 0.3, "the ship must lie on the bedrock, its block in layer " + lowest + " is " + under + " above it; blocks by layer in the level: "
                    + layers(hullInLevel(ship)) + ", in the engine: " + layers(cells(ship)));
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** Far too fast for iron on bedrock: nothing is left of the ship, in the engine or in the level. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void groundCrushesAShipWhole(GameTestHelper helper) {
        BlockPos middle = place(helper, 4);
        floor(helper.getLevel(), middle, 1, Blocks.BEDROCK);
        ServerShip ship = above(helper, middle, 10, Blocks.IRON_BLOCK);
        launch(helper, ship, Course.fly(Vec3.ZERO, new Quaterniond()));
        helper.startSequence()
            .thenIdle(40)
            .thenExecute(() -> helper.assertTrue(
                target(ship).push(Vec3.atLowerCornerOf(ship.origin).add(4, 2, 4), new Vec3(0, -80 * ServerShips.get().fleet(ship.world).stateOf(ship).mass(), 0)), "push"))
            .thenWaitUntil(() -> helper.assertTrue(ServerShips.get().byId(ship.id) == null, "the ship must be gone"))
            .thenExecute(() -> helper.assertTrue(shown(ship) == 0, "blocks still show in " + shown(ship) + " places"))
            .thenSucceed();
    }

    /** Nobody has ever been there. The ship waits for the land, and then comes down on it. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void groundIsLoadedForAShip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos far = helper.absolutePos(BlockPos.ZERO).offset(9000, 24, -9000);
        helper.assertTrue(!level.hasChunkAt(far), "nothing may be loaded there");
        ServerShip ship = above(helper, far, 0, Blocks.STONE);
        launch(helper, ship, DOWN);
        double[] last = {ship.pose().position().y};
        int[] still = new int[1];
        helper.startSequence()
            .thenWaitUntil(() -> {
                double now = ship.pose().position().y;
                still[0] = now < far.getY() - 1 && Math.abs(now - last[0]) < 0.001 ? still[0] + 1 : 0;
                last[0] = now;
                helper.assertTrue(still[0] > 20, "it must come to rest, is at " + now);
            })
            .thenExecute(() -> {
                lies(helper, ship, level.getHeight(Heightmap.Types.MOTION_BLOCKING, far.getX(), far.getZ()));
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** The land around is not even loaded when the ship is hit. The push comes later, but it comes, and only once. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void groundUnknownKeepsAPush(GameTestHelper helper) {
        BlockPos far = helper.absolutePos(BlockPos.ZERO).offset(9000, 60, -14000);
        helper.assertTrue(!helper.getLevel().hasChunkAt(far), "nothing may be loaded there");
        ServerShip ship = above(helper, far, 0, Blocks.STONE);
        Vec3 before = ship.pose().position();
        launch(helper, ship, Course.fly(Vec3.ZERO, new Quaterniond()));
        double[] fastest = new double[1];
        helper.onEachTick(() -> fastest[0] = Math.max(fastest[0], ship.velocityAt(Vec3.atLowerCornerOf(ship.origin)).length() * 20));
        helper.startSequence()
            .thenIdle(1)
            .thenExecute(() -> helper.assertTrue(target(ship).push(
                Vec3.atLowerCornerOf(ship.origin).add(4, 2, 4), new Vec3(10 * ServerShips.get().fleet(ship.world).stateOf(ship).mass(), 0, 0)), "push"))
            .thenWaitUntil(() -> helper.assertTrue(ship.pose().position().x > before.x + 5, "it must fly off, is at " + ship.pose().position()))
            .thenExecute(() -> {
                helper.assertTrue(fastest[0] < 11, "one push of 10 m/s makes it no faster, but it flew at " + fastest[0]);
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** In a dimension of its own, so that no other ship keeps land there. Once the last one has gone, nothing may stay loaded. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void groundIsLetGoWithTheLastShip(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        ServerShip ship = ships.create(Level.END, new Vec3(3000, 200, 3000), SIZE);
        fill(ship, BlockPos.ZERO, new BlockPos(7, 3, 7), Blocks.STONE);
        helper.startSequence()
            .thenIdle(40) // Another test counts the ships of this dimension at its beginning.
            .thenExecute(() -> launch(helper, ship, Course.fly(Vec3.ZERO, new Quaterniond())))
            .thenIdle(2)
            .thenExecute(() -> {
                helper.assertTrue(!ships.fleet(Level.END).ground.isIdle(), "it needs the land around it");
                ships.remove(ship);
            })
            .thenWaitUntil(() -> helper.assertTrue(ships.fleet(Level.END).ground.isIdle(), "the land must be let go"))
            .thenSucceed();
    }

    /**
     * A player rides at 60 m/s over land that nobody has seen, and the disk needs two seconds for every chunk. Then it brings
     * nothing at all for ten seconds. The ship slows down gently, rests before the edge, and goes on when the land comes. The
     * server never waits, the player is never left behind, and the engine never has to stop the ship.
     */
    @GameTest(batch = "groundRider", template = "empty", timeoutTicks = 3600)
    public static void groundIsThereBeforeARider(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerShips ships = ServerShips.get();
        BlockPos start = helper.absolutePos(BlockPos.ZERO).offset(-20000, 100, -9000);
        ServerShip ship = above(helper, start, 0, Blocks.STONE);
        ServerPlayer rider = ShipIsolationGameTests.member(helper);
        ships.board(rider, ship, Vec3.atLowerCornerOf(ship.origin).add(4, 4, 4));
        launch(helper, ship, Course.fly(Vec3.ZERO, new Quaterniond()));
        ShipFleet fleet = ships.fleet(level.dimension());
        Map<Long, Integer> asked = new HashMap<>();
        Set<Long> came = new HashSet<>();
        Awake.whenOver(helper, () -> fleet.ground.missing = null);
        int[] tick = new int[1];
        boolean[] dead = new boolean[1];
        double[] from = new double[2]; // where and when the land ends to come
        boolean[] watching = new boolean[1];
        double[] slowest = {Double.MAX_VALUE};
        double[] hardest = new double[1];
        Vec3[] before = new Vec3[1];
        List<String> faults = new ArrayList<>();
        helper.onEachTick(() -> {
            tick[0]++;
            if (!watching[0]) {
                return;
            }
            Vec3 now = new Vec3(fleet.stateOf(ship).velocity().x(), fleet.stateOf(ship).velocity().y(), fleet.stateOf(ship).velocity().z());
            if (before[0] != null) {
                hardest[0] = Math.max(hardest[0], now.distanceTo(before[0]) * 20);
            }
            before[0] = now;
            slowest[0] = Math.min(slowest[0], now.length());
            if (fleet.isHeld(ship) && faults.size() < 5) {
                faults.add("held by the engine in tick " + tick[0] + " at " + now.length() + " m/s");
            }
            if (rider.position().distanceTo(ship.pose().toWorld(ShipPlayer.of(rider).feet())) > 0.01 && faults.size() < 5) {
                faults.add("the rider is not aboard in tick " + tick[0]);
            }
        });
        int left = ShipPlayer.leftBehind;
        helper.startSequence()
            .thenIdle(2) // Whether it has to wait is known after its first step.
            .thenWaitUntil(() -> helper.assertTrue(fleet.carries(ship) && !fleet.isHeld(ship), "still waiting for the first land"))
            .thenExecute(() -> {
                // Only from here on, so that the beginning is quick.
                fleet.ground.missing = chunk -> {
                    if (level.getChunkSource().getChunkNow(ChunkPos.getX(chunk), ChunkPos.getZ(chunk)) == null) {
                        return true;
                    }
                    if (Math.abs(ChunkPos.getX(chunk) * 16 - start.getX()) <= 200 || came.contains(chunk)) {
                        return false;
                    }
                    if (dead[0] || tick[0] < asked.computeIfAbsent(chunk, key -> tick[0]) + 40) {
                        return true;
                    }
                    came.add(chunk);
                    return false;
                };
                helper.assertTrue(ships.steer(ship, Course.fly(new Vec3(60, 0, 0), new Quaterniond())), "steer");
                watching[0] = true;
            })
            .thenWaitUntil(() -> helper.assertTrue(before[0] != null && before[0].length() > 57, "it must get to its speed: " + fleet.howItFlies(ship)))
            .thenIdle(60)
            .thenExecute(() -> {
                helper.assertTrue(before[0].length() > 57, "a disk that slow does not hold it up: " + fleet.howItFlies(ship));
                asked.clear();
                dead[0] = true;
                from[0] = ship.pose().position().x;
                from[1] = tick[0];
                slowest[0] = Double.MAX_VALUE;
            })
            // At most 512 blocks lie before it, and it needs ten seconds to stop.
            .thenWaitUntil(() -> helper.assertTrue(slowest[0] < 0.5, "it must come to rest: " + fleet.howItFlies(ship)))
            .thenIdle(100)
            .thenExecute(() -> {
                NeutronShips.LOGGER.info("Before land that does not come a ship came to rest after {} blocks and {} ticks, by at most {} m/s in a second",
                    ship.pose().position().x - from[0], tick[0] - 100 - from[1], hardest[0]);
                helper.assertTrue(ship.pose().position().x - from[0] < 600, "it must rest before the land that is missing, but flew on for " + (ship.pose().position().x - from[0]));
                dead[0] = false;
            })
            .thenWaitUntil(() -> helper.assertTrue(before[0].length() > 30, "it must go on, has " + before[0]))
            .thenExecute(() -> {
                fleet.ground.missing = null;
                watching[0] = false;
                helper.assertTrue(faults.isEmpty(), String.join("; ", faults));
                helper.assertTrue(ShipPlayer.leftBehind == left, "no rider may ever have waited for land, but " + (ShipPlayer.leftBehind - left) + " times");
                helper.assertTrue(hardest[0] < ShipFleet.BRAKE * 1.1, "no jolt, but its speed changed by " + hardest[0] + " m/s in a second");
                ShipIsolationGameTests.leave(rider);
                ships.remove(ship);
            })
            .thenSucceed();
    }
}
