package dev.projectneutron.ships;

import dev.projectneutron.neutron.gametest.Awake;
import static dev.projectneutron.ships.ShipTargetGameTests.fill;
import static dev.projectneutron.ships.ShipTargetGameTests.hullInLevel;
import static dev.projectneutron.ships.ShipTargetGameTests.launch;
import static dev.projectneutron.ships.ShipTargetGameTests.loadLand;
import static dev.projectneutron.ships.ShipTargetGameTests.target;

import dev.projectneutron.neutron.ship.EngineFault;
import dev.projectneutron.neutron.ship.EngineWorld;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Ships and the blocks of the world. */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipGroundGameTests {
    private static final Vec3i SIZE = new Vec3i(8, 4, 8);
    private static final int BLOCKS = 8 * 4 * 8;
    private static final Course DOWN = Course.fly(new Vec3(0, -4, 0), new Quaterniond());

    /** Holds land for a test that must not depend on how fast it comes from the real disk. */
    private static final TicketType<ChunkPos> STRIP = TicketType.create("neutron_test_strip", (a, b) -> Long.compare(a.toLong(), b.toLong()));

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

    /** Writes a whole section without telling anyone. */
    private static void write(ServerLevel level, int x, int y, int z, Block block, boolean hole) {
        LevelChunk chunk = level.getChunk(x, z);
        LevelChunkSection section = chunk.getSection(chunk.getSectionIndexFromSectionY(y));
        for (int cell = hole ? 1 : 0; cell < 4096; cell++) {
            section.setBlockState(cell & 15, cell >> 8, cell >> 4 & 15, block.defaultBlockState());
        }
    }

    /** Iron blocks weigh four tonnes each. */
    private static void throwDown(GameTestHelper helper, ServerShip ship, double speed) {
        helper.assertTrue(target(ship).push(Vec3.atLowerCornerOf(ship.origin).add(4, 2, 4), new Vec3(0, -speed * BLOCKS * 4000, 0)), "push");
    }

    private static void hasHit(GameTestHelper helper, ServerShip ship, double top) {
        helper.assertTrue(ServerShips.get().byId(ship.id) == null || ship.pose().position().y < top + 0.6, "it must come down, is at " + ship.pose().position().y);
    }

    /**
     * Twenty-five sections of bedrock with one hole in each: far more than the engine can be told in one tick. A ship is thrown
     * onto them in the very tick of its launch, and not one block may break.
     */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void bedrockHoldsFromTheFirstTick(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ChunkPos middle = new ChunkPos(place(helper, 5));
        for (int x = middle.x - 2; x <= middle.x + 2; x++) {
            for (int z = middle.z - 2; z <= middle.z + 2; z++) {
                write(level, x, -1, z, Blocks.BEDROCK, true);
            }
        }
        ServerShip ship = above(helper, new BlockPos(middle.getMiddleBlockX(), -1, middle.getMiddleBlockZ()), 3, Blocks.IRON_BLOCK);
        launch(helper, ship, Course.fly(Vec3.ZERO, new Quaterniond()));
        throwDown(helper, ship, 25);
        helper.startSequence()
            .thenWaitUntil(() -> hasHit(helper, ship, 0))
            .thenIdle(20)
            .thenExecute(() -> {
                long left = BlockPos.betweenClosedStream(middle.getMinBlockX() - 32, -16, middle.getMinBlockZ() - 32, middle.getMaxBlockX() + 32, -1, middle.getMaxBlockZ() + 32)
                    .filter(pos -> level.getBlockState(pos).is(Blocks.BEDROCK)).count();
                helper.assertTrue(left == 25 * 4095, "bedrock never breaks, but " + (25 * 4095 - left) + " blocks are gone");
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** Some code makes bedrock out of stone and tells nobody. The place was solid before and still is, but now nothing may break it. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void groundThatHasBecomeBedrockHolds(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos middle = place(helper, 6);
        floor(level, middle, 1, Blocks.STONE);
        ServerShip ship = above(helper, middle, 10, Blocks.IRON_BLOCK);
        launch(helper, ship, Course.fly(Vec3.ZERO, new Quaterniond()));
        List<BlockPos> floor = BlockPos.betweenClosedStream(middle.offset(-6, 0, -6), middle.offset(5, 0, 5)).map(BlockPos::immutable).toList();
        ShipGround ground = ServerShips.get().fleet(ship.world).ground;
        helper.startSequence()
            .thenIdle(40)
            .thenExecute(() -> floor.forEach(pos -> {
                LevelChunk chunk = level.getChunkAt(pos);
                chunk.getSection(chunk.getSectionIndex(pos.getY())).setBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, Blocks.BEDROCK.defaultBlockState());
            }))
            .thenWaitUntil(() -> helper.assertTrue(floor.stream().allMatch(ground::isHard), "the engine must hear of it"))
            .thenExecute(() -> throwDown(helper, ship, 25))
            .thenWaitUntil(() -> hasHit(helper, ship, middle.getY() + 1))
            .thenIdle(20)
            .thenExecute(() -> {
                helper.assertTrue(floor.stream().allMatch(pos -> level.getBlockState(pos).is(Blocks.BEDROCK)), "bedrock never breaks");
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /** As soon as the first of many crushed blocks goes, another mod makes bedrock out of all the others. Only that first one may be gone. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void crushedGroundThatHasBecomeBedrockStays(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos middle = place(helper, 7);
        floor(level, middle, 1, Blocks.OAK_PLANKS);
        List<BlockPos> floor = BlockPos.betweenClosedStream(middle.offset(-6, 0, -6), middle.offset(5, 0, 5)).map(BlockPos::immutable).toList();
        ServerShip ship = above(helper, middle, 10, Blocks.IRON_BLOCK);
        launch(helper, ship, Course.fly(Vec3.ZERO, new Quaterniond()));
        boolean[] done = new boolean[1];
        int[] together = new int[1];
        ShipGround ground = ServerShips.get().fleet(ship.world).ground;
        Consumer<BlockEvent.NeighborNotifyEvent> mod = event -> {
            if (!done[0] && event.getLevel() == level && floor.contains(event.getPos()) && event.getState().isAir()) {
                done[0] = true;
                together[0] = ground.dugNow();
                floor.stream().filter(pos -> !pos.equals(event.getPos())).forEach(pos -> level.setBlockAndUpdate(pos, Blocks.BEDROCK.defaultBlockState()));
            }
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.NeighborNotifyEvent.class, mod);
        Awake.whenOver(helper, () -> NeoForge.EVENT_BUS.unregister(mod));
        helper.startSequence()
            .thenIdle(40)
            .thenExecute(() -> throwDown(helper, ship, 25))
            .thenWaitUntil(() -> helper.assertTrue(done[0], "it must crush some planks"))
            .thenIdle(20)
            .thenExecute(() -> {
                helper.assertTrue(together[0] > 1, "this proves nothing if only one block breaks at a time");
                long bedrock = floor.stream().filter(pos -> level.getBlockState(pos).is(Blocks.BEDROCK)).count();
                helper.assertTrue(bedrock == floor.size() - 1, "bedrock never breaks, but " + (floor.size() - 1 - bedrock) + " blocks are gone");
                ServerShips.get().remove(ship);
            })
            .thenSucceed();
    }

    /**
     * One ship needs a section of which nearly every cell has to be told one by one, a little away. Two others appear and
     * vanish in turn, so that in every tick much land is sent and forgotten. The first may not wait for ever.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void hardGroundIsToldWhileMuchElseChanges(GameTestHelper helper) throws EngineFault {
        ServerLevel level = helper.getLevel();
        BlockPos middle = place(helper, 8);
        ChunkPos chunk = new ChunkPos(middle);
        write(level, chunk.x, -1, chunk.z, Blocks.BEDROCK, true);
        level.setBlockAndUpdate(new BlockPos(chunk.getMinBlockX(), -16, chunk.getMinBlockZ()), Blocks.STONE.defaultBlockState());
        AABB box = new AABB(chunk.getMinBlockX() + 4, 6, chunk.getMinBlockZ() + 4, chunk.getMinBlockX() + 12, 10, chunk.getMinBlockZ() + 12);
        ShipGround.Need first = new ShipGround.Need(box, 0);
        List<ShipGround.Need> others = new ArrayList<>();
        for (int i = 1; i < 3; i++) {
            loadLand(helper, Vec3.atCenterOf(middle.offset(200 * i, 0, 0)), 64);
            others.add(new ShipGround.Need(box.move(200 * i, 100, 0), 0));
        }
        try (EngineWorld engine = EngineWorld.open(1, level.getMinSection(), level.getMaxSection(), true)) {
            ShipGround ground = new ShipGround(level, engine);
            // Both have been there, so that there is something to forget from the first tick on.
            ground.tell(others);
            engine.tick();
            int ticks = 0;
            while (ticks < 20 && !ground.isKnown(first)) {
                ground.tell(List.of(first, others.get(ticks++ % 2)));
                engine.tick();
            }
            ground.close();
            helper.assertTrue(ticks < 20, "it waits for ever");
            NeutronShips.LOGGER.info("Hard ground was told after {} ticks", ticks);
        }
        helper.succeed();
    }

    /** One ship is at a field of bedrock that takes many ticks to tell. Another one comes later, far away in the air, and must not wait for that. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void bedrockElsewhereHoldsNobodyUp(GameTestHelper helper) throws EngineFault {
        ServerLevel level = helper.getLevel();
        ChunkPos chunk = new ChunkPos(place(helper, 9));
        for (int x = chunk.x - 2; x <= chunk.x + 2; x++) {
            for (int z = chunk.z - 2; z <= chunk.z + 2; z++) {
                write(level, x, -1, z, Blocks.BEDROCK, true);
            }
        }
        loadLand(helper, Vec3.atCenterOf(chunk.getMiddleBlockPosition(0)).add(300, 0, 0), 64);
        AABB box = new AABB(chunk.getMinBlockX() + 4, 1, chunk.getMinBlockZ() + 4, chunk.getMinBlockX() + 12, 5, chunk.getMinBlockZ() + 12);
        ShipGround.Need low = new ShipGround.Need(box, 40);
        ShipGround.Need high = new ShipGround.Need(box.move(300, 100, 0), 40);
        try (EngineWorld engine = EngineWorld.open(1, level.getMinSection(), level.getMaxSection(), true)) {
            ShipGround ground = new ShipGround(level, engine);
            int[] known = {0, 0};
            int comes = 4; // By then the bedrock takes all the room of each tick.
            for (int tick = 1; tick <= 60 && (known[0] == 0 || known[1] == 0); tick++) {
                ground.tell(tick < comes ? List.of(low) : List.of(low, high));
                engine.tick();
                known[0] = known[0] == 0 && ground.isKnown(low) ? tick : known[0];
                known[1] = known[1] == 0 && ground.isKnown(high) ? tick - comes + 1 : known[1];
            }
            ground.close();
            NeutronShips.LOGGER.info("A field of bedrock was told after {} ticks, the air elsewhere after {}", known[0], known[1]);
            helper.assertTrue(known[0] > 10, "this proves nothing if the bedrock takes no time, but it took " + known[0] + " ticks");
            helper.assertTrue(known[1] > 0 && known[1] <= 2, "the ship in the air had to wait for " + known[1] + " ticks");
        }
        helper.succeed();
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

    /**
     * A push far from the centre makes a small ship spin wildly, and so it needs far more land than its speed says. For one of
     * two ships that land is missing. It gets its push when the land is there, once, and exactly as the other one.
     */
    @GameTest(batch = "groundPush", template = "empty", timeoutTicks = 1200)
    public static void groundUnknownKeepsATurningPush(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerShip> ships = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            BlockPos middle = helper.absolutePos(BlockPos.ZERO).offset(9000, 60, -18000 - 1600 * i);
            loadLand(helper, Vec3.atCenterOf(middle), i == 0 ? 88 : 64);
            ships.add(above(helper, middle, 0, Blocks.STONE));
            launch(helper, ships.get(i), Course.fly(Vec3.ZERO, new Quaterniond()));
        }
        ShipFleet fleet = ServerShips.get().fleet(level.dimension());
        Vec3 late = ships.get(1).pose().position();
        fleet.ground.missing = chunk -> {
            double x = Math.max(ChunkPos.getX(chunk) * 16 - late.x, late.x - ChunkPos.getX(chunk) * 16 - 16);
            double z = Math.max(ChunkPos.getZ(chunk) * 16 - late.z, late.z - ChunkPos.getZ(chunk) * 16 - 16);
            return Math.max(x, z) > 48 && Math.max(x, z) < 400;
        };
        Awake.whenOver(helper, () -> fleet.ground.missing = null);
        EngineWorld.State[] first = new EngineWorld.State[2];
        double[] fastest = new double[2];
        helper.onEachTick(() -> {
            for (int i = 0; i < 2; i++) {
                if (!fleet.carries(ships.get(i)) || helper.getTick() < 5) {
                    continue;
                }
                EngineWorld.State now = fleet.stateOf(ships.get(i));
                fastest[i] = Math.max(fastest[i], new Vector3d(now.velocity()).length());
                if (first[i] == null && fastest[i] > 10) {
                    first[i] = now;
                }
            }
        });
        helper.startSequence()
            .thenIdle(40)
            .thenExecute(() -> ships.forEach(ship -> helper.assertTrue(
                target(ship).push(Vec3.atLowerCornerOf(ship.origin).add(4, 2, 8), new Vec3(50.0 * BLOCKS * 2000, 0, 0)), "push")))
            .thenWaitUntil(() -> helper.assertTrue(first[0] != null, "nothing holds the first one"))
            .thenWaitUntil(() -> helper.assertTrue(fleet.keepsAPush(ships.get(1)), "the engine must see that this land is not enough"))
            .thenIdle(20)
            .thenExecute(() -> {
                helper.assertTrue(fastest[1] < 0.1 && fleet.keepsAPush(ships.get(1)), "it must wait for the land, but moved at " + fastest[1]);
                helper.assertTrue(!fleet.isHeld(ships.get(1)), "it must not be held up while the land is loaded");
                fleet.ground.missing = null;
            })
            .thenWaitUntil(() -> helper.assertTrue(first[1] != null, "the push must come now: " + fleet.howItFlies(ships.get(1))))
            .thenIdle(20)
            .thenExecute(() -> {
                double velocity = new Vector3d(first[0].velocity()).distance(first[1].velocity());
                double spin = new Vector3d(first[0].spin()).distance(first[1].spin());
                NeutronShips.LOGGER.info("A push makes {} m/s and {} rad/s, a late one differs by {} and {}", first[0].velocity(), first[0].spin(), velocity, spin);
                helper.assertTrue(first[0].spin().length() > 5, "it must turn");
                helper.assertTrue(velocity < 0.001 && spin < 0.001, "a late push must do the same, but differs by " + velocity + " m/s and " + spin + " rad/s");
                helper.assertTrue(fastest[1] < fastest[0] + 0.1, "it must come only once, but made " + fastest[1] + " and not " + fastest[0] + " m/s");
                ships.forEach(ServerShips.get()::remove);
            })
            .thenSucceed();
    }

    /** One that the engine could never take is refused as soon as that shows. Another ship flies on, and nothing is left waiting. */
    @GameTest(batch = "groundTooLarge", template = "empty", timeoutTicks = 1200)
    public static void tooLargeAShipHurtsNoOther(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        ServerShip small = ships.create(Level.END, new Vec3(3000, 200, 3000), SIZE);
        fill(small, BlockPos.ZERO, new BlockPos(7, 3, 7), Blocks.STONE);
        ServerShip large = ships.create(Level.END, new Vec3(3200, 200, 3000), new Vec3i(32, 8, 32));
        fill(large, BlockPos.ZERO, new BlockPos(31, 7, 31), Blocks.STONE);
        launch(helper, small, Course.fly(new Vec3(0, 0, 3), new Quaterniond()));
        ShipFleet fleet = ships.fleet(Level.END);
        fleet.mostBlocks = 32 * 8 * 32 - 1;
        Awake.whenOver(helper, () -> fleet.mostBlocks = EngineWorld.MAX_BLOCKS);
        String said = ships.launch(large, Course.fly(Vec3.ZERO, new Quaterniond()));
        double[] before = new double[1];
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(!fleet.isReading(large), "it must be refused, was told " + said))
            .thenExecute(() -> {
                helper.assertTrue(!fleet.carries(large) && large.unfitUntil > 0, "the engine cannot have it");
                before[0] = small.pose().position().z;
            })
            .thenWaitUntil(() -> helper.assertTrue(small.pose().position().z > before[0] + 5, "the other one must fly on"))
            .thenExecute(() -> {
                fleet.mostBlocks++;
                helper.assertTrue(ships.launch(large, Course.fly(Vec3.ZERO, new Quaterniond())) == null, "one block less would do");
            })
            .thenWaitUntil(() -> helper.assertTrue(fleet.carries(large), "this one the engine can have"))
            .thenExecute(() -> {
                ships.remove(small);
                ships.remove(large);
            })
            .thenSucceed();
    }

    /** A dimension is closed while one ship flies there and another is still read. Both stand, and can be launched when it is back. */
    @GameTest(batch = "groundLevelGoes", template = "empty", timeoutTicks = 1200)
    public static void shipsStandWhenTheirLevelGoes(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        ServerShip small = ships.create(Level.END, new Vec3(3000, 200, 3000), SIZE);
        fill(small, BlockPos.ZERO, new BlockPos(7, 3, 7), Blocks.STONE);
        ServerShip large = ships.create(Level.END, new Vec3(3200, 200, 3000), new Vec3i(32, 8, 32));
        fill(large, BlockPos.ZERO, new BlockPos(31, 7, 31), Blocks.STONE);
        Course course = Course.fly(new Vec3(0, 0, 3), new Quaterniond());
        Awake.land(helper, helper.getLevel().getServer().getLevel(Level.END), new BlockPos(2900, 0, 2900), new BlockPos(3330, 0, 3130)); // both wait for it, and it comes in seconds, not in ticks
        launch(helper, small, course);
        Vec3[] at = new Vec3[1];
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(small.pose().position().z > 3005, "it must fly"))
            .thenExecute(() -> {
                launch(helper, large, course);
                ShipFleet old = ships.fleet(Level.END);
                helper.assertTrue(old.isReading(large), "it must still be read");
                ships.closeFleet(helper.getLevel().getServer().getLevel(Level.END));
                helper.assertTrue(ships.fleet(Level.END) == null && old.ground.isIdle(), "nothing may be left of the engine");
                helper.assertTrue(small.motion instanceof ShipMotion.Standing && large.motion instanceof ShipMotion.Standing, "both must stand");
                at[0] = small.pose().position();
            })
            .thenIdle(20)
            .thenExecute(() -> {
                helper.assertTrue(small.pose().position().distanceTo(at[0]) < 0.5, "it must stand where it was");
                at[0] = small.pose().position();
                launch(helper, small, course);
                launch(helper, large, course);
            })
            .thenWaitUntil(() -> helper.assertTrue(small.pose().position().z > at[0].z + 5 && large.pose().position().z > 3005, "both must fly again"))
            .thenExecute(() -> {
                ships.remove(small);
                ships.remove(large);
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
     * A player rides at 60 m/s over land that comes from a disk that needs two seconds for every chunk. The test plays that
     * disk: the real one has brought all of it before. Then the disk brings nothing at all for a while. The ship slows down gently, rests before the edge, and goes on when the land comes. The
     * server never waits, the player is never left behind, and the engine never has to stop the ship.
     */
    @GameTest(batch = "groundRider", template = "empty", timeoutTicks = 3600)
    public static void groundIsThereBeforeARider(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerShips ships = ServerShips.get();
        BlockPos start = helper.absolutePos(BlockPos.ZERO).offset(-20000, 100, -9000);
        List<ChunkPos> strip = ChunkPos.rangeClosed(new ChunkPos(start.offset(-64, 0, -64)), new ChunkPos(start.offset(2400, 0, 64))).toList();
        strip.forEach(chunk -> level.getChunkSource().addRegionTicket(STRIP, chunk, 0, chunk));
        Awake.whenOver(helper, () -> strip.forEach(chunk -> level.getChunkSource().removeRegionTicket(STRIP, chunk, 0, chunk)));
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
            .thenWaitUntil(() -> helper.assertTrue(strip.stream().allMatch(chunk -> level.getChunkSource().getChunkNow(chunk.x, chunk.z) != null), "the real disk is not done"))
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
                helper.assertTrue(fleet.whatHolds(ship) != null, "the rider must be told why it rests");
                dead[0] = false;
            })
            .thenWaitUntil(() -> helper.assertTrue(before[0].length() > 30, "it must go on, has " + before[0]))
            .thenExecute(() -> {
                helper.assertTrue(fleet.whatHolds(ship) == null, "nothing holds it any more");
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
