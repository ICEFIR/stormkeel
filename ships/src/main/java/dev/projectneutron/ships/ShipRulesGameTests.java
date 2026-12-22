package dev.projectneutron.ships;

import com.mojang.authlib.GameProfile;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.ThrownEnderpearl;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;

/** The rules every ship keeps: who may be where, who may touch what, what is saved, and what is left when a ship goes. */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipRulesGameTests {
    private ShipRulesGameTests() {}

    private static Vec3 host(ServerShip ship, double x, double y, double z) {
        return new Vec3(x, y, z).add(Vec3.atLowerCornerOf(ship.origin));
    }

    private static void floor(ServerShip ship, int y) {
        for (int x = 0; x < ship.size.getX(); x++) {
            for (int z = 0; z < ship.size.getZ(); z++) {
                ship.host.setBlockAndUpdate(ship.at(x, y, z), Blocks.STONE.defaultBlockState());
            }
        }
    }

    /** A bare deck that rolls on the spot, with a player in survival on it. */
    private static ServerPlayer aboard(GameTestHelper helper, ServerShip ship, Vec3 at) {
        floor(ship, 0);
        ServerPlayer player = ShipIsolationGameTests.member(helper);
        player.setGameMode(GameType.SURVIVAL);
        player.setInvulnerable(true);
        ServerShips.get().board(player, ship, at);
        return player;
    }

    private static boolean isTold(ServerShip ship, ServerPlayer player) {
        return ship.watchers.contains(player) && ShipPlayer.of(player).isTold();
    }

    // --- Movement. ---

    /** A clear cabin below is no way through its ceiling, nor a clear room beyond a wall, not even in creative. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void riderNeverPassesThroughFloorOrWall(GameTestHelper helper) {
        ServerShip ship = ShipIsolationGameTests.hover(helper);
        ServerPlayer player = aboard(helper, ship, host(ship, 5.5, 5, 5.5));
        floor(ship, 4);
        for (int y = 5; y < 8; y++) {
            for (int x = 0; x < 16; x++) {
                ship.host.setBlockAndUpdate(ship.at(x, y, 7), Blocks.STONE.defaultBlockState());
            }
        }
        ShipPlayer state = ShipPlayer.of(player);
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(isTold(ship, player), "waiting for the ship"))
            .thenIdle(12)
            .thenExecute(() -> {
                for (GameType mode : List.of(GameType.SURVIVAL, GameType.CREATIVE)) {
                    player.setGameMode(mode);
                    ShipIsolationGameTests.claim(player, ship, new Vec3(5.5, 1, 5.5));
                    helper.assertTrue(state.feet().distanceTo(host(ship, 5.5, 5, 5.5)) < 0.01, mode + ": through the floor to " + state.feet());
                    ShipIsolationGameTests.claim(player, ship, new Vec3(5.5, 5, 9.5));
                    helper.assertTrue(state.feet().z < ship.origin.getZ() + 7, mode + ": through the wall to " + state.feet());
                    ServerShips.get().board(player, ship, host(ship, 5.5, 5, 5.5));
                    state.tellClient();
                }
                ship.host.setBlockAndUpdate(ship.at(5, 5, 5), Blocks.STONE.defaultBlockState()); // Someone builds into them.
                ShipIsolationGameTests.claim(player, ship, new Vec3(5.5, 1, 5.5));
                helper.assertTrue(state.feet().distanceTo(host(ship, 5.5, 5, 5.5)) < 0.01, "stuck, and through the floor to " + state.feet());
                state.tellClient();
                ShipIsolationGameTests.claim(player, ship, new Vec3(5.5, 5, 4.6));
                helper.assertTrue(state.feet().distanceTo(host(ship, 5.5, 5, 4.6)) < 0.01, "who is stuck must get out, is at " + state.feet());
                ship.host.removeBlock(ship.at(5, 5, 5), false);
                ShipIsolationGameTests.claim(player, ship, new Vec3(5.5, 5, 5));
                helper.assertTrue(state.feet().distanceTo(host(ship, 5.5, 5, 5)) < 0.01, "an ordinary step must still be possible");
                ShipIsolationGameTests.leave(player);
            })
            .thenSucceed();
    }

    /** With the clock standing still nobody gets further by leaving and boarding, or by being corrected. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void riderCannotRefillTheAllowance(GameTestHelper helper) {
        ServerShip ship = ShipIsolationGameTests.hover(helper);
        ServerPlayer player = aboard(helper, ship, host(ship, 1.5, 1, 1.5));
        ShipPlayer state = ShipPlayer.of(player);
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(isTold(ship, player), "waiting for the ship"))
            .thenExecute(() -> {
                state.useClock(() -> 0);
                Vec3 from = state.feet();
                for (int i = 0; i < 12; i++) {
                    Vec3 next = ship.pose().toHost(player.position()).add(0, 0, 0.9);
                    state.handle(new ShipNetwork.Ride(ship.id, i % 2 == 0, next, ship.tick(), state.placement()));
                    state.tellClient();
                }
                double gained = ship.pose().toHost(player.position()).distanceTo(from);
                helper.assertTrue(gained > 0.5 && gained <= 3.01, "three blocks are allowed at once, got " + gained);
                state.useClock(() -> 0);
                ServerShips.get().board(player, ship, from);
                state.tellClient();
                for (int i = 1; i <= 60; i++) {
                    state.handle(new ShipNetwork.Ride(ship.id, true, from.add(0, 0, 0.01 * i), ship.tick(), state.placement()));
                }
                helper.assertTrue(state.feet().z - from.z < 0.05, "sixty requests in no time were all looked at");
                ShipIsolationGameTests.leave(player);
            })
            .thenSucceed();
    }

    // --- Nobody in the host level. ---

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void playersNeverEnterTheHostLevel(GameTestHelper helper) {
        ServerShip ship = ShipIsolationGameTests.hover(helper);
        GameProfile profile = new GameProfile(UUID.randomUUID(), "pearl");
        floor(ship, 0);
        ServerPlayer player = ShipIsolationGameTests.member(helper, profile);
        player.setGameMode(GameType.SURVIVAL);
        player.setInvulnerable(true);
        ServerShips.get().board(player, ship, host(ship, 2.5, 1, 2.5));
        ServerLevel world = helper.getLevel();
        ShipPlayer state = ShipPlayer.of(player);
        Vec3 inHost = host(ship, 12.5, 1, 12.5);
        helper.startSequence()
            .thenIdle(5)
            .thenExecute(() -> {
                ThrownEnderpearl pearl = new ThrownEnderpearl(ship.host, player);
                pearl.setPos(host(ship, 12.5, 3, 12.5));
                pearl.setDeltaMovement(0, -0.5, 0);
                ship.host.addFreshEntity(pearl);
            })
            .thenIdle(20)
            .thenExecute(() -> {
                helper.assertTrue(player.level() == world, "the pearl took its owner into " + player.level().dimension().location());
                helper.assertTrue(state.ridden() == ship && state.feet().distanceTo(inHost) < 1.5, "the pearl must bring them to its place on deck, not " + state.feet());
                player.teleportTo(ship.host, inHost.x, inHost.y, inHost.z, 0, 0);
                helper.assertTrue(player.level() == world, "a command led into the host level");
                player.setRespawnPosition(ship.host.dimension(), BlockPos.containing(inHost), 0, true, false);
                helper.assertTrue(player.getRespawnDimension() != ship.host.dimension(), "a spawn point among the ships' blocks");
                ShipIsolationGameTests.leave(player);
                pretendSavedAt(world, profile, ship.host, inHost);
                ServerPlayer back = ShipIsolationGameTests.member(helper, profile);
                helper.assertTrue(back.level() == world, "a save led into the host level");
                helper.assertTrue(ShipPlayer.of(back).ridden() == ship && ShipPlayer.of(back).feet().distanceTo(inHost) < 0.01, "but they were aboard");
                ShipIsolationGameTests.leave(back);
            })
            .thenSucceed();
    }

    private static void pretendSavedAt(ServerLevel world, GameProfile profile, Level level, Vec3 at) {
        Path file = world.getServer().getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(profile.getId() + ".dat");
        try {
            CompoundTag tag = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            ListTag pos = new ListTag();
            List.of(at.x, at.y, at.z).forEach(each -> pos.add(DoubleTag.valueOf(each)));
            tag.put("Pos", pos);
            tag.putString("Dimension", level.dimension().location().toString());
            tag.getCompound("NeoForgeData").remove("neutron_ride");
            NbtIo.writeCompressed(tag, file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // --- Who may touch what. ---

    /** Every packet the envelope lets through is about a block or a thing aboard, and is asked the same questions. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void everyPacketAboardIsChecked(GameTestHelper helper) {
        ShipInteractionGameTests.Crew crew = new ShipInteractionGameTests.Crew(helper, GameType.CREATIVE);
        Vec3i block = new Vec3i(12, 0, 4);
        BlockPos pos = crew.ship.origin.offset(block);
        helper.startSequence()
            .thenIdle(35)
            .thenExecute(() -> {
                Map<Class<?>, Packet<?>> samples = ShipInteractionGameTests.samples(crew, block);
                helper.assertTrue(samples.keySet().equals(ShipNetwork.ABOARD), "a kind of packet without a sample here: " + ShipNetwork.ABOARD);
                crew.ship.watchers.add(crew.player);
                samples.forEach((kind, packet) -> {
                    crew.standAt(block, 2);
                    helper.assertTrue(ShipNetwork.mayActAboard(crew.player, crew.ship, packet), kind.getSimpleName() + " must be possible from beside it");
                    crew.player.setPos(crew.ship.pose().position().add(0, 0, 60));
                    helper.assertTrue(!ShipNetwork.mayActAboard(crew.player, crew.ship, packet), kind.getSimpleName() + " must not be possible from 60 blocks away");
                });
                crew.standAt(block, 2);
                for (Packet<?> other : ShipInteractionGameTests.strangers(pos)) {
                    helper.assertTrue(!ShipNetwork.mayActAboard(crew.player, crew.ship, other), other.getClass().getSimpleName() + " has no business aboard");
                }
            })
            .thenSucceed();
    }

    /** Half of this ship lies beyond the world's border. The same question answers for protected land at the spawn. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void worldProtectionHoldsAboard(GameTestHelper helper) {
        ServerLevel world = helper.getLevel();
        double edge = world.getWorldBorder().getMaxX();
        ServerShip ship = ServerShips.get().create(world.dimension(), new Vec3(edge, 100, helper.absolutePos(BlockPos.ZERO).getZ()), DemoDeck.SIZE);
        ServerPlayer player = aboard(helper, ship, host(ship, 8, 1, 8.5));
        player.setGameMode(GameType.CREATIVE);
        BlockPos inside = ship.at(6, 0, 8);
        BlockPos outside = ship.at(9, 0, 8);
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(isTold(ship, player), "waiting for the ship"))
            .thenExecute(() -> {
                for (BlockPos pos : List.of(inside, outside)) {
                    ShipInteractionGameTests.overTheWire(player, new ShipNetwork.ToServer(ship.id, ship.tick(),
                        new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, pos, Direction.UP, 1)));
                }
                helper.assertTrue(ship.host.getBlockState(inside).isAir(), "within the border the block must break");
                helper.assertTrue(!ship.host.getBlockState(outside).isAir(), "beyond it nobody may break anything");
                helper.assertTrue(!ship.host.mayInteract(player, outside) && ship.host.mayInteract(player, inside.above()), "and whoever asks aboard is told so");
                ShipIsolationGameTests.leave(player);
            })
            .thenSucceed();
    }

    // --- Long ships. ---

    /** The end of a 600-block ship is further from its middle than ships can be seen. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void riderAtTheEndOfALongShip(GameTestHelper helper) {
        ServerShip ship = ServerShips.get().create(
            helper.getLevel().dimension(), Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(300, 100, 0), new Vec3i(600, 8, 8)
        );
        for (int x = 560; x < 600; x++) {
            for (int z = 0; z < 8; z++) {
                ship.host.setBlockAndUpdate(ship.at(x, 0, z), Blocks.STONE.defaultBlockState());
            }
        }
        GameProfile profile = new GameProfile(UUID.randomUUID(), "aft");
        ServerPlayer first = ShipIsolationGameTests.member(helper, profile);
        first.setGameMode(GameType.SURVIVAL);
        Vec3 aft = host(ship, 590.5, 1, 4.5);
        ServerPlayer[] second = new ServerPlayer[1];
        ServerShips.get().board(first, ship, aft);
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(isTold(ship, first), "the rider must get the ship and hear where they stand"))
            .thenIdle(5)
            .thenExecute(() -> {
                ShipIsolationGameTests.claim(first, ship, new Vec3(591, 1, 4.5));
                helper.assertTrue(ShipPlayer.of(first).feet().distanceTo(host(ship, 591, 1, 4.5)) < 0.01, "and walk there");
                ShipIsolationGameTests.leave(first);
            })
            .thenIdle(5)
            .thenExecute(() -> second[0] = ShipIsolationGameTests.member(helper, profile))
            .thenWaitUntil(() -> helper.assertTrue(isTold(ship, second[0]), "after coming back as well"))
            .thenExecute(() -> {
                helper.assertTrue(ShipPlayer.of(second[0]).ridden() == ship, "must be aboard again");
                helper.assertTrue(ship.distanceTo(ship.pose().toWorld(host(ship, 650, 4, 4))) - 50 < 0.01, "distance counts from the hull");
                ShipIsolationGameTests.leave(second[0]);
            })
            .thenSucceed();
    }

    // --- Saving. ---

    /** The second save must know of the way since the first, and a new start reads the ship where it is. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void everySaveKnowsWhereTheShipIs(GameTestHelper helper) {
        ServerShip ship = CreateShipGameTests.launch(helper);
        Supplier<ShipPose> saved = () -> ServerShips.get().saveAndRead().stream().filter(each -> each.id() == ship.id).findFirst().orElseThrow().pose();
        Vec3[] first = new Vec3[1];
        helper.startSequence()
            .thenIdle(5)
            .thenExecute(() -> first[0] = saved.get().position())
            .thenIdle(40)
            .thenExecute(() -> {
                helper.assertTrue(ServerShips.get().isSavedAfterAStep(ship), "a ship that has moved must be saved again");
                ShipPose second = saved.get();
                helper.assertTrue(second.position().distanceTo(first[0]) > 20, "the second save still has the first place");
                helper.assertTrue(second.position().equals(ship.pose().position()), "saved at " + second.position() + ", is at " + ship.pose().position());
                Quaterniond turn = second.rotation().conjugate(new Quaterniond()).mul(ship.pose().rotation());
                helper.assertTrue(turn.angle() < 1.0E-6 || Math.abs(turn.angle() - 2 * Math.PI) < 1.0E-6, "saved with another attitude");
            })
            .thenSucceed();
    }

    /** A mod is missing today: its ships must neither crash the server nor be lost. */
    @GameTest(template = "empty")
    public static void shipOfAMissingDimensionSleeps(GameTestHelper helper) {
        CompoundTag saved = ServerShips.get().save();
        ListTag ships = new ListTag();
        CompoundTag lost = new CompoundTag();
        lost.putInt("Id", 7);
        lost.putString("World", "gone:elsewhere");
        lost.putIntArray("Size", new int[] {3, 3, 3});
        for (String name : List.of("Position", "Rotation", "Pivot")) {
            ListTag numbers = new ListTag();
            for (int i = 0; i < (name.equals("Rotation") ? 4 : 3); i++) {
                numbers.add(DoubleTag.valueOf(i == 3 ? 1 : 0));
            }
            lost.put(name, numbers);
        }
        ships.add(lost);
        saved.put("Ships", ships);
        ServerShips other = new ServerShips(helper.getLevel().getServer());
        CompoundTag again = other.loadRegistry(saved, null).save(new CompoundTag(), null);
        helper.assertTrue(!other.any(), "it must not be loaded");
        helper.assertTrue(again.getList("Ships", 10).equals(ships), "it must be saved as it was: " + again);
        helper.succeed();
    }

    // --- Chests. ---

    @GameTest(template = "empty", timeoutTicks = 300)
    public static void trappedChestKnowsWhoLooks(GameTestHelper helper) {
        ServerShip ship = ShipIsolationGameTests.hover(helper);
        ServerPlayer one = aboard(helper, ship, host(ship, 5.5, 1, 5.5));
        ServerPlayer two = aboard(helper, ship, host(ship, 7.5, 1, 5.5));
        BlockPos chest = ship.at(6, 1, 7);
        ship.host.setBlockAndUpdate(chest, Blocks.TRAPPED_CHEST.defaultBlockState());
        Runnable oneOpens = () -> open(one, ship, chest);
        helper.startSequence()
            .thenIdle(5)
            .thenExecute(oneOpens)
            .thenExecute(() -> open(two, ship, chest))
            .thenIdle(25) // The chest counts again every five ticks.
            .thenExecute(() -> {
                helper.assertTrue(looking(ship, chest) == 2, "two look into it, it counts " + looking(ship, chest));
                one.closeContainer();
            })
            .thenIdle(12)
            .thenExecute(() -> {
                helper.assertTrue(looking(ship, chest) == 1, "one is left, it counts " + looking(ship, chest));
                ShipIsolationGameTests.leave(two);
            })
            .thenIdle(12)
            .thenExecute(() -> helper.assertTrue(looking(ship, chest) == 0, "nobody is left, it counts " + looking(ship, chest)))
            .thenExecute(oneOpens)
            .thenIdle(12)
            .thenExecute(() -> {
                helper.assertTrue(looking(ship, chest) == 1, "open again, it counts " + looking(ship, chest));
                ShipIsolationGameTests.leave(one);
            })
            .thenSucceed();
    }

    private static int looking(ServerShip ship, BlockPos chest) {
        int power = ship.host.getBlockState(chest).getSignal(ship.host, chest, Direction.UP);
        int count = ChestBlockEntity.getOpenCount(ship.host, chest);
        return power == count ? count : -100 - power;
    }

    private static void open(ServerPlayer player, ServerShip ship, BlockPos chest) {
        ShipFrame.run(player, ship, () -> player.openMenu((ChestBlockEntity) ship.host.getBlockEntity(chest)));
    }

    // --- What a joining player is sent. ---

    @GameTest(template = "empty", timeoutTicks = 600)
    public static void denseShipArrivesInPieces(GameTestHelper helper) {
        ServerShip ship = ServerShips.get().create(
            helper.getLevel().dimension(), Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 150, 0), new Vec3i(48, 8, 48)
        );
        SignText text = new SignText();
        for (int line = 0; line < 4; line++) {
            text = text.setMessage(line, net.minecraft.network.chat.Component.literal("a sign that has something to tell".repeat(2)));
        }
        for (int x = 0; x < 48; x++) {
            for (int z = 0; z < 48; z++) {
                ship.host.setBlockAndUpdate(ship.at(x, 0, z), Blocks.STONE.defaultBlockState());
                if ((x + z) % 2 == 0) {
                    ship.host.setBlockAndUpdate(ship.at(x, 1, z), Blocks.OAK_SIGN.defaultBlockState());
                    ((SignBlockEntity) ship.host.getBlockEntity(ship.at(x, 1, z))).setText(text, true);
                }
            }
        }
        for (int i = 0; i < 120; i++) {
            Entity pig = EntityType.PIG.create(ship.host);
            pig.setPos(host(ship, 2 + i % 12, 2, 2 + i / 12));
            ship.host.addFreshEntity(pig);
        }
        ServerPlayer[] player = new ServerPlayer[1];
        int[] ticks = new int[1];
        helper.onEachTick(() -> ticks[0]++);
        helper.startSequence()
            .thenIdle(80)
            .thenExecute(() -> {
                player[0] = ShipIsolationGameTests.member(helper);
                Vec3 near = ship.pose().position().add(0, 30, 0);
                player[0].setGameMode(GameType.SPECTATOR);
                player[0].teleportTo(near.x, near.y, near.z);
                ticks[0] = 0;
            })
            .thenWaitUntil(() -> helper.assertTrue(
                ship.watchers.contains(player[0]) && !ship.unsent.containsKey(player[0]) && !ship.unpaired.containsKey(player[0]), "still being sent"))
            .thenExecute(() -> {
                ServerShips ships = ServerShips.get();
                NeutronShips.LOGGER.info("A dense ship took {} ticks; most in one tick {} bytes, largest piece {} bytes", ticks[0], ships.mostSent, ships.largestPiece);
                helper.assertTrue(ships.mostSent <= ServerShips.BYTES_PER_TICK + ships.largestPiece, "too much in one tick: " + ships.mostSent);
                helper.assertTrue(ships.mostSent > ServerShips.BYTES_PER_TICK / 2, "too little for this test to say anything: " + ships.mostSent);
                ShipIsolationGameTests.leave(player[0]);
            })
            .thenSucceed();
    }

    // --- A ship goes. ---

    @GameTest(template = "empty", timeoutTicks = 600)
    public static void removedShipLeavesEverythingInTheWorld(GameTestHelper helper) {
        ServerShip ship = ShipEntityGameTests.lonelyDeck(helper, 2400);
        ship.motion = ShipMotion.standing(ship.pose());
        ServerLevel world = helper.getLevel();
        ServerPlayer player = aboard(helper, ship, host(ship, 5.5, 1, 5.5));
        player.setInvulnerable(false);
        BlockPos chest = ship.at(6, 1, 7);
        List<Integer> told = new ArrayList<>();
        ServerShips.get().onRemoved(told::add);
        helper.startSequence()
            .thenWaitUntil(() -> ShipEntityGameTests.waitForLand(helper, ship))
            .thenIdle(65) // New players are spared for the first 60 ticks.
            .thenExecute(() -> {
                fill(ship, chest, Blocks.CHEST, new ItemStack(Items.DIAMOND, 5));
                fill(ship, ship.at(9, 1, 7), Blocks.SHULKER_BOX, new ItemStack(Items.EMERALD, 3));
                ship.host.addFreshEntity(new ItemEntity(ship.host, ship.origin.getX() + 3, ship.origin.getY() + 1, ship.origin.getZ() + 3, new ItemStack(Items.GOLD_INGOT, 7)));
                Entity pig = EntityType.PIG.create(ship.host);
                pig.setPos(host(ship, 11.5, 1, 11.5));
                ship.host.addFreshEntity(pig);
                ship.host.addFreshEntity(new SuperGlueEntity(ship.host, new AABB(ship.at(1, 0, 1)).inflate(1)));
                open(player, ship, chest);
                player.setHealth(20);
                ServerShips.get().remove(ship);
                helper.assertTrue(player.containerMenu == player.inventoryMenu, "the chest is gone, its menu must close");
                helper.assertTrue(player.level() == world && ShipPlayer.of(player).ridden() == null, "nobody rides a ship that is gone");
                BlockPos ground = player.blockPosition().below();
                helper.assertTrue(world.getBlockState(ground).isFaceSturdy(world, ground, Direction.UP), "the rider must stand on firm ground, is at " + player.position());
                helper.assertTrue(ServerShips.get().byId(ship.id) == null && told.contains(ship.id), "it must be gone, and whoever listens must know");
                helper.assertTrue(ServerShips.get().saveAndRead().stream().noneMatch(each -> each.id() == ship.id), "it must not come back from disk");
                for (Entity left : ship.host.getAllEntities()) {
                    helper.assertTrue(!ship.hostBounds().inflate(20).contains(left.position()), "left behind: " + left);
                }
                AABB around = AABB.ofSize(ship.pose().position(), 60, 60, 60);
                Map<String, Integer> found = new HashMap<>();
                world.getEntitiesOfClass(ItemEntity.class, around).forEach(item -> {
                    found.merge(item.getItem().getItem().toString(), item.getItem().getCount(), Integer::sum);
                    var inside = item.getItem().get(net.minecraft.core.component.DataComponents.CONTAINER);
                    if (inside != null) {
                        inside.nonEmptyItems().forEach(each -> found.merge(each.getItem().toString(), each.getCount(), Integer::sum));
                    }
                });
                helper.assertTrue(
                    found.getOrDefault("minecraft:diamond", 0) == 5 && found.getOrDefault("minecraft:emerald", 0) == 3 && found.getOrDefault("minecraft:gold_ingot", 0) == 7,
                    "everything once, found " + found
                );
                helper.assertTrue(world.getEntities(EntityType.PIG, around, each -> true).size() == 1, "and the pig");
            })
            .thenIdle(40)
            .thenExecute(() -> {
                helper.assertTrue(player.getHealth() == 20, "nobody may be hurt by it");
                ShipIsolationGameTests.leave(player);
            })
            .thenSucceed();
    }

    private static void fill(ServerShip ship, BlockPos pos, net.minecraft.world.level.block.Block block, ItemStack stack) {
        ship.host.setBlockAndUpdate(pos, block.defaultBlockState());
        ((RandomizableContainerBlockEntity) ship.host.getBlockEntity(pos)).setItem(4, stack);
    }
}
