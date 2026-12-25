package dev.projectneutron.ships;

import com.mojang.authlib.GameProfile;
import dev.projectneutron.neutron.gametest.Awake;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.gametest.framework.GameTestTicker;
import net.minecraft.gametest.framework.RetryOptions;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.util.ObfuscationReflectionHelper;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/**
 * What must stay apart: ship and world, ship and ship, player and player. Each test reproduces a finding of the
 * review of c390517 and failed on that commit.
 */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipIsolationGameTests {
    private ShipIsolationGameTests() {}

    /**
     * Minecraft's own fault: a chunk dropped and wanted again while it loads kept a shutdown running for ever, once in
     * our runs with two clients. Unloading without a time limit must come to an end while such a chunk still loads.
     */
    @GameTest(template = "empty")
    public static void unloadingEndsWhileAChunkStillLoads(GameTestHelper helper) throws ReflectiveOperationException {
        ChunkMap map = helper.getLevel().getChunkSource().chunkMap;
        long pos = new ChunkPos(helper.absolutePos(BlockPos.ZERO)).toLong();
        Method find = ChunkMap.class.getDeclaredMethod("getUpdatingChunkIfPresent", long.class);
        Method drop = ChunkMap.class.getDeclaredMethod("scheduleUnload", long.class, ChunkHolder.class);
        Method unload = ChunkMap.class.getDeclaredMethod("processUnloads", BooleanSupplier.class);
        for (Method method : new Method[] {find, drop, unload}) {
            method.setAccessible(true);
        }
        ChunkHolder chunk = (ChunkHolder) find.invoke(map, pos);
        int[] turns = new int[1];
        int enough = 1_000_000;
        chunk.increaseGenerationRefCount(); // as if it were loading
        try {
            drop.invoke(map, pos, chunk);
            unload.invoke(map, (BooleanSupplier) () -> ++turns[0] < enough);
        } finally {
            chunk.decreaseGenerationRefCount();
        }
        helper.assertTrue(turns[0] < enough, "unloading went round and round on one loading chunk");
        helper.assertTrue(find.invoke(map, pos) == chunk, "the chunk is wanted again and must stay");
        helper.succeed();
    }

    // --- An action belongs to one level from its first tick to its last. ---

    /** The client reports "done" early, so the server finishes the block by itself some ticks later. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void crewDelayedMiningStaysAboard(GameTestHelper helper) {
        ShipInteractionGameTests.Crew crew = new ShipInteractionGameTests.Crew(helper, GameType.SURVIVAL);
        Vec3i planks = new Vec3i(13, 0, 4);
        BlockPos pos = crew.deck.at(planks);
        helper.getLevel().setBlockAndUpdate(pos, Blocks.GLASS.defaultBlockState()); // The world block at the same coordinates.
        boolean[] mining = new boolean[1];
        helper.onEachTick(() -> {
            if (mining[0]) {
                crew.standAt(planks, 2);
                crew.player.gameMode.tick();
            }
        });
        helper.startSequence()
            .thenIdle(35)
            .thenExecute(() -> {
                crew.standAt(planks, 2);
                crew.player.setOnGround(true);
                crew.dig(planks, Action.START_DESTROY_BLOCK);
                crew.dig(planks, Action.STOP_DESTROY_BLOCK);
                helper.assertTrue(!crew.ship.host.getBlockState(pos).isAir(), "mining by hand must take time");
                mining[0] = true;
            })
            .thenIdle(100)
            .thenExecute(() -> {
                helper.assertTrue(helper.getLevel().getBlockState(pos).is(Blocks.GLASS), "mining aboard broke a block of the world");
                helper.assertTrue(crew.ship.host.getBlockState(pos).isAir(), "the ship block must break");
            })
            .thenSucceed();
    }

    /** A brush works for seconds after the click, one ray cast per stroke. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void crewBrushingStaysAboard(GameTestHelper helper) {
        ShipInteractionGameTests.Crew crew = new ShipInteractionGameTests.Crew(helper, GameType.SURVIVAL);
        Vec3i sand = new Vec3i(12, 1, 4);
        boolean[] brushing = new boolean[1];
        helper.onEachTick(() -> {
            if (brushing[0]) {
                crew.standAt(sand, 2);
                crew.player.doTick();
            }
        });
        helper.startSequence()
            .thenIdle(35)
            .thenExecute(() -> {
                crew.ship.host.setBlockAndUpdate(crew.deck.at(sand), Blocks.SUSPICIOUS_SAND.defaultBlockState());
                crew.standAt(sand, 2);
                crew.use(sand, Direction.UP, new ItemStack(Items.BRUSH));
                helper.assertTrue(crew.player.isUsingItem(), "brushing must start");
                brushing[0] = true;
            })
            .thenIdle(150)
            .thenExecute(() -> {
                helper.assertTrue(crew.ship.host.getBlockState(crew.deck.at(sand)).is(Blocks.SAND), "brushing aboard must finish, is "
                    + crew.ship.host.getBlockState(crew.deck.at(sand)) + ", ticks of use left " + crew.player.getUseItemRemainingTicks());
                helper.assertTrue(crew.player.level() == helper.getLevel(), "player must be back in the world");
            })
            .thenSucceed();
    }

    // --- A plot is a closed box. ---

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void plotEdgeRefusesPlacement(GameTestHelper helper) {
        CreateShipGameTests.launch(helper); // The neighbour whose plot used to begin right at the next ship's hull.
        ShipInteractionGameTests.Crew crew = new ShipInteractionGameTests.Crew(helper, GameType.SURVIVAL);
        Vec3i edge = new Vec3i(0, 0, 13);
        BlockPos outside = crew.deck.at(edge).west();
        helper.startSequence()
            .thenIdle(35)
            .thenExecute(() -> {
                crew.standAt(edge, 2);
                crew.use(edge, Direction.WEST, new ItemStack(Items.GOLD_BLOCK));
                ServerShip owner = ServerShips.get().byHostPos(outside.getX(), outside.getZ());
                helper.assertTrue(owner == null || owner == crew.ship, "the space beside the hull belongs to ship " + (owner == null ? "" : owner.id));
                boolean placed = crew.ship.host.getChunkAt(outside).getBlockState(outside).is(Blocks.GOLD_BLOCK);
                helper.assertTrue(!placed || crew.ship.chunks().contains(new net.minecraft.world.level.ChunkPos(outside)), "placed where no client can see it");
                helper.assertTrue(crew.player.getMainHandItem().getCount() == (placed ? 0 : 1), "a refused block must stay in the hand");
                helper.assertTrue(!crew.ship.host.setBlockAndUpdate(outside, Blocks.GOLD_BLOCK.defaultBlockState()), "code must not build outside either");
            })
            .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void plotEdgeHoldsWaterAndPistons(GameTestHelper helper) {
        ServerShip ship = CreateShipGameTests.launch(helper);
        Awake.until(helper, ship.host, ship.chunks());
        DemoDeck deck = DemoDeck.on(ship).build();
        BlockPos water = deck.at(new Vec3i(15, 1, 7));
        BlockPos cargo = deck.at(new Vec3i(15, 1, 13));
        ship.host.setBlockAndUpdate(water, Blocks.WATER.defaultBlockState());
        ship.host.setBlockAndUpdate(cargo, Blocks.GOLD_BLOCK.defaultBlockState());
        ship.host.setBlockAndUpdate(cargo.west(), Blocks.PISTON.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.EAST));
        ship.host.setBlockAndUpdate(cargo.west().above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        helper.startSequence()
            .thenIdle(60)
            .thenExecute(() -> {
                Level host = ship.host;
                helper.assertTrue(host.getChunkAt(water.east()).getBlockState(water.east()).isAir(), "water ran out of the ship");
                helper.assertTrue(host.getBlockState(water.south()).is(Blocks.WATER), "water must still spread on the deck");
                helper.assertTrue(host.getBlockState(cargo).is(Blocks.GOLD_BLOCK), "a piston pushed cargo out of the ship");
                helper.assertTrue(host.getChunkAt(cargo.east()).getBlockState(cargo.east()).isAir(), "cargo left the ship");
            })
            .thenSucceed();
    }

    /** Two ships side by side: a sound must come from the block that made it, on the ship that carries it. */
    @GameTest(template = "empty", timeoutTicks = 100)
    public static void soundComesFromItsBlock(GameTestHelper helper) {
        ServerShip left = CreateShipGameTests.launch(helper);
        ServerShip right = FixedPath.launch(helper.getLevel().dimension(), left.pose().position().add(0, 0, 18), DemoDeck.SIZE);
        java.util.List<Vec3> heard = new java.util.ArrayList<>();
        Consumer<PlayLevelSoundEvent.AtPosition> ear = event -> {
            if (event.getLevel() == helper.getLevel() && event.getSound().value() == SoundEvents.BELL_BLOCK) {
                heard.add(event.getPosition());
            }
        };
        NeoForge.EVENT_BUS.addListener(PlayLevelSoundEvent.AtPosition.class, ear);
        Awake.whenOver(helper, () -> NeoForge.EVENT_BUS.unregister(ear));
        helper.startSequence()
            .thenIdle(35) // Both lean by now.
            .thenExecute(() -> {
                for (ServerShip ship : new ServerShip[] {left, right}) {
                    BlockPos bell = ship.at(3, 2, 11);
                    heard.clear();
                    ship.host.playSound(null, bell, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 1, 1);
                    helper.assertTrue(heard.size() == 1, "one bell, heard " + heard.size() + " times");
                    double off = heard.getFirst().distanceTo(ship.pose().toWorld(Vec3.atCenterOf(bell)));
                    helper.assertTrue(off < 0.001, "the bell of ship " + ship.id + " is heard " + off + " blocks away from it");
                }
                NeoForge.EVENT_BUS.unregister(ear);
            })
            .thenSucceed();
    }

    // --- Being aboard is per player, and the server decides it. ---

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void crewContextIsPerPlayer(GameTestHelper helper) {
        ShipInteractionGameTests.Crew crew = new ShipInteractionGameTests.Crew(helper, GameType.SURVIVAL);
        ShipInteractionGameTests.Crew other = new ShipInteractionGameTests.Crew(helper, GameType.SURVIVAL);
        ServerPlayer bystander = member(helper);
        ShipFrame.run(crew.player, crew.ship, () -> {
            helper.assertTrue(ShipFrame.current(crew.player) == crew.ship, "the acting player is aboard");
            helper.assertTrue(ShipFrame.current(other.player) == null, "another player inherited the acting player's ship");
            helper.assertTrue(ShipFrame.current(bystander) == null, "a joined player inherited the acting player's ship");
        });
        leave(bystander);
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void crewMenuDoesNotExtendReach(GameTestHelper helper) {
        ShipInteractionGameTests.Crew crew = new ShipInteractionGameTests.Crew(helper, GameType.SURVIVAL);
        helper.startSequence()
            .thenIdle(35)
            .thenExecute(() -> {
                crew.standAt(DemoDeck.INPUT_CHEST, 2);
                crew.use(DemoDeck.INPUT_CHEST, Direction.UP, ItemStack.EMPTY);
                helper.assertTrue(crew.player.containerMenu != crew.player.inventoryMenu, "menu must open");
                helper.assertTrue(
                    !crew.player.canInteractWithBlock(crew.deck.at(DemoDeck.INPUT_CHEST), 1),
                    "an open ship menu lets the player reach the world at the ship's host coordinates"
                );
            })
            .thenSucceed();
    }

    /** A client may not claim a place on a deck it is nowhere near. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void riderCannotBoardFromAfar(GameTestHelper helper) {
        ServerShip ship = hover(helper);
        ServerPlayer player = member(helper);
        Vec3 start = Vec3.atBottomCenterOf(helper.absolutePos(BlockPos.ZERO));
        player.teleportTo(start.x, start.y, start.z);
        helper.startSequence()
            .thenIdle(3)
            .thenExecute(() -> {
                helper.assertTrue(ship.watchers.contains(player), "the player must see the ship");
                claim(player, ship, new Vec3(8.5, 1, 8.5));
            })
            .thenIdle(3)
            .thenExecute(() -> {
                double far = player.position().distanceTo(start);
                leave(player);
                helper.assertTrue(far < 5, "a forged packet moved the player " + far + " blocks");
            })
            .thenSucceed();
    }

    /** Nor may it jump across the ship, or stand beside it, once it is aboard. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void riderCannotJumpAcrossDeck(GameTestHelper helper) {
        ServerShip ship = hover(helper);
        DemoDeck.on(ship).build();
        ServerPlayer player = member(helper);
        player.setGameMode(GameType.SURVIVAL);
        Vec3 spot = new Vec3(1.5, 1, 14.5);
        ServerShips.get().board(player, ship, spot.add(Vec3.atLowerCornerOf(ship.origin)));
        ShipPlayer state = ShipPlayer.of(player);
        Consumer<Vec3> refused = claimed -> {
            Vec3 at = ship.pose().toHost(player.position()).subtract(Vec3.atLowerCornerOf(ship.origin));
            helper.assertTrue(at.distanceTo(claimed) > 0.5, "a forged packet moved the rider to " + claimed);
            helper.assertTrue(state.ridden() == ship, "the rider must stay where they were");
        };
        Vec3 across = new Vec3(14.5, 1, 1.5);
        Vec3 inFloor = new Vec3(1.5, 0, 14.5);
        Vec3 step = new Vec3(1.8, 1, 14.4);
        Vec3 beside = new Vec3(-3, 1, 14.5);
        helper.startSequence()
            .thenIdle(3)
            .thenExecute(() -> claim(player, ship, across))
            .thenIdle(3)
            .thenExecute(() -> refused.accept(across))
            .thenExecute(() -> claim(player, ship, inFloor))
            .thenIdle(3)
            .thenExecute(() -> refused.accept(inFloor))
            .thenExecute(() -> claim(player, ship, step))
            .thenIdle(3)
            .thenExecute(() -> helper.assertTrue(
                distance(player, ship, step.add(Vec3.atLowerCornerOf(ship.origin))) < 0.01 && state.ridden() == ship, "an ordinary step must be accepted"))
            .thenExecute(() -> claim(player, ship, beside))
            .thenIdle(3)
            .thenExecute(() -> helper.assertTrue(state.ridden() == null, "a ship must not carry a player who stands beside it"))
            .thenExecute(() -> leave(player))
            .thenSucceed();
    }

    /** Dying, changing dimension and being teleported all end the ride. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void riderIsReleased(GameTestHelper helper) {
        ServerShip ship = hover(helper);
        DemoDeck.on(ship).build();
        ServerPlayer[] player = {member(helper)};
        ServerLevel world = helper.getLevel();
        Vec3 feet = new Vec3(12.5, 1, 12.5).add(Vec3.atLowerCornerOf(ship.origin));
        Vec3 ground = Vec3.atBottomCenterOf(helper.absolutePos(BlockPos.ZERO));
        Consumer<String> aboard = when -> helper.assertTrue(distance(player[0], ship, feet) < 2, when + ": must ride");
        Consumer<String> ashore = when -> helper.assertTrue(distance(player[0], ship, feet) > 10, when + ": still carried by the ship");
        helper.startSequence()
            .thenExecute(() -> ServerShips.get().board(player[0], ship, feet))
            .thenIdle(3)
            .thenExecute(() -> aboard.accept("before the teleport"))
            .thenExecute(() -> player[0].teleportTo(world, ground.x, ground.y, ground.z, 0, 0))
            .thenIdle(3)
            .thenExecute(() -> ashore.accept("teleport"))
            .thenExecute(() -> ServerShips.get().board(player[0], ship, feet))
            .thenIdle(3)
            .thenExecute(() -> aboard.accept("before the dimension change"))
            .thenExecute(() -> player[0].teleportTo(world.getServer().getLevel(Level.END), 600, 100, 600, 0, 0))
            .thenIdle(3)
            .thenExecute(() -> ashore.accept("dimension change"))
            .thenExecute(() -> player[0].teleportTo(world, ground.x, ground.y, ground.z, 0, 0))
            .thenExecute(() -> ServerShips.get().board(player[0], ship, feet))
            .thenIdle(3)
            .thenExecute(() -> aboard.accept("before death"))
            .thenExecute(() -> player[0].kill())
            .thenExecute(() -> player[0] = world.getServer().getPlayerList().respawn(player[0], false, Entity.RemovalReason.KILLED))
            .thenIdle(3)
            .thenExecute(() -> ashore.accept("respawn"))
            .thenExecute(() -> leave(player[0]))
            .thenSucceed();
    }

    /** Chunks are saved, sent and lit whole, so no chunk may touch two hulls, and one empty column must lie between them. */
    @GameTest(template = "empty")
    public static void widestHullsStayAChunkApart(GameTestHelper helper) {
        int widest = ServerShips.PLOT_BLOCKS - 2 * ServerShips.PLOT_MARGIN;
        int lastOfOne = SectionPos.blockToSectionCoord(ServerShips.originOf(7).getX() + widest - 1);
        int firstOfNext = SectionPos.blockToSectionCoord(ServerShips.originOf(8).getX());
        helper.assertTrue(firstOfNext - lastOfOne > 1, "hulls end in chunk column " + lastOfOne + " and begin in " + firstOfNext);
        helper.succeed();
    }

    /** Each chunk that is held costs memory, also an empty one. A ship holds its hull, where entities tick around it and one more, and gives all back. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void smallShipHoldsLittleLand(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        ServerShip ship = ships.create(helper.getLevel().dimension(), helper.absoluteVec(Vec3.ZERO), new Vec3i(5, 5, 5));
        ship.host.setBlockAndUpdate(ship.at(2, 2, 2), Blocks.STONE.defaultBlockState());
        Awake.until(helper, ship.host, ship.chunks());
        helper.assertValueEqual(chunksHeldNear(ship), ShipMixins.hasOwnChunks() ? 9 * 9 : 29 * 29, "chunks held for a ship in one of them");
        ships.unload(ship);
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertValueEqual(chunksHeldNear(ship), 0, "chunks held for a ship that sleeps"))
            .thenExecute(() -> {
                ships.load(ship);
                Awake.until(helper, ship.host, ship.chunks());
                helper.assertTrue(ship.host.getBlockState(ship.at(2, 2, 2)).is(Blocks.STONE), "its block must come back from disk");
                ships.remove(ship);
            })
            .thenWaitUntil(() -> helper.assertTrue(ships.byId(ship.id) == null, "it must go"))
            .thenWaitUntil(() -> helper.assertValueEqual(chunksHeldNear(ship), 0, "chunks held for a ship that is gone"))
            .thenSucceed();
    }

    /** A half-made chunk far from every ship, asked for by both ways that other mods have. It comes, whole or not, and goes again. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void halfMadeChunkCanBeAskedFor(GameTestHelper helper) {
        ShipHostLevel host = ServerShips.get().host();
        ChunkPos one = new ChunkPos(-300, 900);
        ChunkPos other = new ChunkPos(-300, 960);
        helper.assertTrue(held(host, one, 20) + held(host, other, 20) == 0, "nothing may be loaded there before");
        helper.assertTrue(host.getChunkSource().getChunk(one.x, one.z, ChunkStatus.EMPTY, false) == null, "who only looks makes nothing");
        helper.assertTrue(host.getChunkSource().getChunk(one.x, one.z, ChunkStatus.EMPTY, true) != null, "it must be made");
        helper.assertTrue(host.getChunkSource().getChunkFuture(other.x, other.z, ChunkStatus.STRUCTURE_STARTS, true).join().isSuccess(), "it must be made that way, too");
        helper.succeedWhen(() -> helper.assertValueEqual(held(host, one, 20) + held(host, other, 20), 0, "chunks still held"));
    }

    /** Two holds side by side, the second one chunk beyond what the first needs. They change places in one tick, again and again. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void neighbouringHoldsChangePlaces(GameTestHelper helper) {
        ShipHostLevel host = ServerShips.get().host();
        ChunkPos left = new ChunkPos(-300, 1020);
        ChunkPos right = new ChunkPos(left.x + 2, left.z);
        TicketType<ChunkPos> hold = TicketType.create("neutron_test_hold", (a, b) -> Long.compare(a.toLong(), b.toLong()));
        int alone = ShipMixins.hasOwnChunks() ? 3 * 3 : 23 * 23;
        Awake.whenOver(helper, () -> List.of(left, right).forEach(each -> host.getChunkSource().removeRegionTicket(hold, each, 0, each)));
        host.getChunkSource().addRegionTicket(hold, left, 0, left);
        GameTestSequence steps = helper.startSequence().thenWaitUntil(() -> helper.assertTrue(host.getChunkSource().getChunkNow(left.x, left.z) != null, "the first must come"));
        for (int turn = 0; turn < 6; turn++) {
            ChunkPos from = turn % 2 == 0 ? left : right;
            ChunkPos to = turn % 2 == 0 ? right : left;
            steps.thenExecute(() -> {
                host.getChunkSource().removeRegionTicket(hold, from, 0, from);
                host.getChunkSource().addRegionTicket(hold, to, 0, to);
            }).thenWaitUntil(() -> {
                helper.assertTrue(host.getChunkSource().getChunkNow(to.x, to.z) != null, "the next must come");
                helper.assertValueEqual(held(host, left, 20), alone, "one chunk with its ring");
            });
        }
        steps.thenExecute(() -> host.getChunkSource().removeRegionTicket(hold, left, 0, left))
            .thenWaitUntil(() -> helper.assertValueEqual(held(host, left, 20), 0, "chunks still held"))
            .thenSucceed();
    }

    /** Somebody stops all tests: one that has made a ship before, and one that makes one before and one after, in the very tick that stops it. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void stoppedTestTakesItsShipsAlong(GameTestHelper helper) throws ReflectiveOperationException {
        ServerShips ships = ServerShips.get();
        Vec3i size = new Vec3i(5, 5, 5);
        ServerShip unrelated = ships.create(helper.getLevel().dimension(), helper.absoluteVec(Vec3.ZERO), size);
        BlockPos far = helper.absolutePos(BlockPos.ZERO).offset(0, 0, 20000);
        Awake.land(helper, far, 0);
        Constructor<GameTestTicker> make = GameTestTicker.class.getDeclaredConstructor();
        make.setAccessible(true);
        GameTestTicker ticker = make.newInstance();
        List<ServerShip> made = new ArrayList<>();
        Consumer<GameTestHelper> builds = test -> made.add(ships.create(test.getLevel().dimension(), test.absoluteVec(Vec3.ZERO), size));
        GameTestInfo running = inRoomOf(helper, builds);
        GameTestInfo stopping = inRoomOf(helper, builds.andThen(test -> ticker.clear()).andThen(builds));
        GameTestRunner runner = ObfuscationReflectionHelper.getPrivateValue(GameTestTicker.class, GameTestTicker.SINGLETON, "runner");
        ticker.add(running);
        ticker.add(stopping);
        running.tick(runner);
        helper.assertTrue(running.getError() == null, "the inner test failed: " + running.getError());
        helper.assertTrue(made.size() == 1 && made.getFirst().removal == null, "the ship of a test that runs stays");
        stopping.tick(runner);
        helper.assertTrue(made.size() == 3 && made.stream().allMatch(ship -> ship.removal != null), "all three must be on their way out");
        helper.assertTrue(isHeldByATest(helper.getLevel(), far), "the land of a test that goes on must stay");
        BlockPos farther = far.offset(0, 0, 2000);
        GameTestInfo ending = inRoomOf(helper, test -> {
            Awake.land(test, farther, 0);
            helper.assertTrue(isHeldByATest(helper.getLevel(), farther), "a test holds its land while it runs");
            test.succeed();
        });
        ending.tick(runner);
        helper.assertTrue(ending.hasSucceeded() && !isHeldByATest(helper.getLevel(), farther), "and lets go of it when it ends");
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(made.stream().allMatch(ship -> ships.byId(ship.id) == null), "all three must go"))
            .thenExecute(() -> helper.assertTrue(ships.byId(unrelated.id) == unrelated && unrelated.removal == null, "nobody else's ship may go"))
            .thenSucceed();
    }

    private static boolean isHeldByATest(ServerLevel level, BlockPos pos) {
        var tickets = level.getChunkSource().chunkMap.getDistanceManager().tickets.get(new ChunkPos(pos).toLong());
        return tickets != null && tickets.stream().anyMatch(ticket -> ticket.getType().toString().equals("neutron_game_test"));
    }

    /** Another test that runs where this one does. */
    private static GameTestInfo inRoomOf(GameTestHelper helper, Consumer<GameTestHelper> does) {
        GameTestInfo test = new GameTestInfo(new TestFunction("inner", "inner", "empty", 100, 0, true, does), Rotation.NONE, helper.getLevel(), RetryOptions.noRetries());
        ObfuscationReflectionHelper.setPrivateValue(GameTestInfo.class, test, helper.testInfo.getStructureBlockEntity(), "structureBlockEntity");
        ObfuscationReflectionHelper.setPrivateValue(GameTestInfo.class, test, helper.testInfo.getStructureBlockPos(), "structureBlockPos");
        ObfuscationReflectionHelper.setPrivateValue(GameTestInfo.class, test, true, "placedStructure");
        ObfuscationReflectionHelper.setPrivateValue(GameTestInfo.class, test, true, "chunksLoaded");
        return test.startExecution(0);
    }

    /** Nothing has been written yet when the ship is dropped, as if another mod wrote late. All its blocks must reach the disk nevertheless. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void droppedShipStillReachesTheDisk(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        backFromDisk(helper, ships::drop);
    }

    /** The same if it was on its way to sleep already. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void shipDroppedInItsSleepStillReachesTheDisk(GameTestHelper helper) {
        ServerShips ships = ServerShips.get();
        backFromDisk(helper, ship -> {
            ships.unload(ship);
            ships.drop(ship);
        });
    }

    private static void backFromDisk(GameTestHelper helper, Consumer<ServerShip> dropped) {
        ServerShips ships = ServerShips.get();
        ServerShip ship = ships.create(helper.getLevel().dimension(), helper.absoluteVec(Vec3.ZERO), new Vec3i(20, 5, 5));
        for (int x = 0; x < 20; x++) {
            ship.host.setBlockAndUpdate(ship.at(x, 2, 2), Blocks.STONE.defaultBlockState());
        }
        Awake.until(helper, ship.host, ship.chunks());
        ChunkMap map = ship.host.getChunkSource().chunkMap;
        Map<Long, ChunkHolder> leaving = ObfuscationReflectionHelper.getPrivateValue(ChunkMap.class, map, "pendingUnloads");
        ServerShips.Saved saved = ships.saveAndRead().stream().filter(each -> each.id() == ship.id).findAny().orElseThrow();
        dropped.accept(ship);
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(chunksHeldNear(ship) == 0 && ship.chunks().stream().noneMatch(chunk -> leaving.containsKey(chunk.toLong())), "its chunks have not left yet"))
            .thenExecute(() -> {
                ship.chunks().forEach(chunk -> helper.assertTrue(map.read(chunk).join().isPresent(), "chunk " + chunk + " is not on disk"));
                ServerShip again = ships.restore(saved);
                for (int x = 0; x < 20; x++) {
                    helper.assertTrue(again.host.getBlockState(again.at(x, 2, 2)).is(Blocks.STONE), "block " + x + " is lost");
                }
                ships.remove(again);
            })
            .thenSucceed();
    }

    /** As far as Minecraft's own ring would reach, and further. */
    private static int chunksHeldNear(ServerShip ship) {
        return held(ship.host, new ChunkPos(ship.origin), 20);
    }

    private static int held(ServerLevel level, ChunkPos middle, int reach) {
        ChunkMap map = level.getChunkSource().chunkMap;
        try {
            Method find = ChunkMap.class.getDeclaredMethod("getUpdatingChunkIfPresent", long.class);
            find.setAccessible(true);
            int held = 0;
            for (ChunkPos chunk : ChunkPos.rangeClosed(middle, reach).toList()) {
                held += find.invoke(map, chunk.toLong()) != null ? 1 : 0;
            }
            return held;
        } catch (ReflectiveOperationException changed) {
            throw new IllegalStateException(changed);
        }
    }

    /** A ship that rolls on the spot. A joined player on a moving one drags freshly generated chunks through the world. */
    static ServerShip hover(GameTestHelper helper) {
        ServerShip ship = CreateShipGameTests.launch(helper);
        FixedPath path = (FixedPath) ship.motion;
        ship.motion = new FixedPath(path.start(), path.startTick(), path.pivot(), 0, FixedPath.MAX_ANGLE);
        return ship;
    }

    private static double distance(ServerPlayer player, ServerShip ship, Vec3 hostFeet) {
        return player.position().distanceTo(ship.pose().toWorld(hostFeet));
    }

    /** A player who has really joined, so joining, dying and leaving run vanilla's code. */
    static ServerPlayer member(GameTestHelper helper) {
        return member(helper, new GameProfile(UUID.randomUUID(), "member"));
    }

    static ServerPlayer member(GameTestHelper helper, GameProfile profile) {
        helper.getLevel().getServer().getPlayerList().setViewDistance(3); // These players fly far; ten chunks around each take minutes to save.
        return member(helper.getLevel(), profile);
    }

    static ServerPlayer member(ServerLevel level, GameProfile profile) {
        var server = level.getServer();
        var cookie = new CommonListenerCookie(
            profile, 0, ClientInformation.createDefault(), false, ConnectionType.NEOFORGE
        );
        ServerPlayer player = new ServerPlayer(server, level, cookie.gameProfile(), cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        NetworkRegistry.configureMockConnection(connection);
        server.getPlayerList().placeNewPlayer(connection, player, cookie);
        return player;
    }

    static void leave(ServerPlayer player) {
        player.server.getPlayerList().remove(player);
    }

    /** What a hostile client would send. */
    static void claim(ServerPlayer player, ServerShip ship, Vec3 local) {
        ShipPlayer state = ShipPlayer.of(player);
        Vec3 feet = local.add(Vec3.atLowerCornerOf(ship.origin));
        state.handle(new ShipNetwork.Ride(ship.id, true, feet, player.level().getGameTime(), state.placement()));
    }
}
