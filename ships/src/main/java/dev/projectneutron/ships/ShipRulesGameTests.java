package dev.projectneutron.ships;

import com.mojang.authlib.GameProfile;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import dev.projectneutron.neutron.gametest.Awake;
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

    static Vec3 host(ServerShip ship, double x, double y, double z) {
        return new Vec3(x, y, z).add(Vec3.atLowerCornerOf(ship.origin));
    }

    static void floor(ServerShip ship, int y) {
        for (int x = 0; x < ship.size.getX(); x++) {
            for (int z = 0; z < ship.size.getZ(); z++) {
                ship.host.setBlockAndUpdate(ship.at(x, y, z), Blocks.STONE.defaultBlockState());
            }
        }
    }

    /** A bare deck that rolls on the spot, with a player in survival on it. */
    static ServerPlayer aboard(GameTestHelper helper, ServerShip ship, Vec3 at) {
        floor(ship, 0);
        ServerPlayer player = ShipIsolationGameTests.member(helper);
        player.setGameMode(GameType.SURVIVAL);
        player.setInvulnerable(true);
        // Until a client has confirmed where it was put when it joined, vanilla ignores its clicks. Wrong numbers are ignored.
        for (int teleport = 0; teleport < 10; teleport++) {
            player.connection.handleAcceptTeleportPacket(new net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket(teleport));
        }
        ServerShips.get().board(player, ship, at);
        return player;
    }

    static boolean isTold(ServerShip ship, ServerPlayer player) {
        return ship.watchers.contains(player) && ShipPlayer.of(player).isTold();
    }

    // --- Movement. ---

    /** The game would put all tests anywhere within 15 million blocks. Far out, ships may fall through the ground, by chance from run to run. */
    @GameTest(template = "empty")
    public static void testsStandNearTheMiddleOfTheWorld(GameTestHelper helper) {
        BlockPos at = helper.absolutePos(BlockPos.ZERO);
        helper.assertTrue(Math.max(Math.abs(at.getX()), Math.abs(at.getZ())) < 10_000, "tests must stand near the middle of the world, not at " + at);
        helper.succeed();
    }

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
                    state.useClock(() -> 0); // Enough for three blocks, for each of the two that follow.
                    state.tellClient(); // The client has heard of the refusal. Before that no request counts.
                    ShipIsolationGameTests.claim(player, ship, new Vec3(5.5, 5, 8.4));
                    helper.assertTrue(state.feet().z < ship.origin.getZ() + 7, mode + ": through the wall to " + state.feet());
                    state.useClock(() -> 0);
                    state.tellClient();
                    ShipIsolationGameTests.claim(player, ship, new Vec3(8.4, 5, 5.5));
                    helper.assertTrue(state.feet().distanceTo(host(ship, 8.4, 5, 5.5)) < 0.01, mode + ": as far along the wall must be possible, is at " + state.feet());
                    ServerShips.get().board(player, ship, host(ship, 5.5, 5, 5.5));
                    state.useClock(System::nanoTime);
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

    /** A request just before the server's tick and one just after: the same time must not be credited twice. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void riderIsCreditedEachMomentOnce(GameTestHelper helper) {
        ServerShip ship = ShipIsolationGameTests.hover(helper);
        ServerPlayer player = aboard(helper, ship, host(ship, 8, 1, 8));
        ShipPlayer state = ShipPlayer.of(player);
        long[] now = new long[1];
        double[] walked = new double[1];
        boolean[] running = new boolean[1];
        helper.onEachTick(() -> {
            if (running[0]) {
                now[0] += 49_000_000;
                state.tellClient();
                Vec3 before = state.feet();
                double z = before.z - ship.origin.getZ() > 8 ? 7.25 : 8.75;
                ShipIsolationGameTests.claim(player, ship, new Vec3(8, 1, z));
                walked[0] += state.feet().distanceTo(before);
                now[0] += 1_000_000;
            }
        });
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(isTold(ship, player), "waiting for the ship"))
            .thenExecute(() -> {
                state.useClock(() -> now[0]);
                running[0] = true;
            })
            .thenIdle(100)
            .thenExecute(() -> {
                running[0] = false;
                helper.assertTrue(walked[0] <= 105 && walked[0] > 60, "100 ticks pay for 100 blocks and the 3 at first, walked " + walked[0]);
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

    /** The ship carries an open chest beyond the border: it must close there, at once and at the next click. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void worldProtectionHoldsWhileSomethingGoesOn(GameTestHelper helper) {
        ServerLevel world = helper.getLevel();
        double edge = world.getWorldBorder().getMaxX();
        Vec3 inside = new Vec3(edge - 20, 130, helper.absolutePos(BlockPos.ZERO).getZ());
        ServerShip ship = ServerShips.get().create(world.dimension(), inside, DemoDeck.SIZE);
        ServerPlayer player = aboard(helper, ship, host(ship, 8.5, 1, 8.5));
        BlockPos chest = ship.at(8, 1, 10);
        ShipMotion[] motions = {ShipMotion.standing(ship.pose()), ShipMotion.standing(new ShipPose(inside.add(40, 0, 0), ship.pose().rotation(), ship.pose().pivot()))};
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(isTold(ship, player), "waiting for the ship"))
            .thenExecute(() -> {
                ship.host.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
                ShipInteractionGameTests.useOn(player, ship, chest);
                helper.assertTrue(player.containerMenu != player.inventoryMenu, "within the border the chest must open");
            })
            .thenIdle(5)
            .thenExecute(() -> {
                helper.assertTrue(player.containerMenu != player.inventoryMenu, "and stay open");
                ship.motion = motions[1];
            })
            .thenIdle(1)
            .thenExecute(() -> helper.assertTrue(!ShipPlayer.isMenuValid(player, player.containerMenu, () -> true) || player.containerMenu == player.inventoryMenu, "a click beyond the border must be refused"))
            .thenIdle(2)
            .thenExecute(() -> {
                helper.assertTrue(player.containerMenu == player.inventoryMenu, "beyond the border the chest must close");
                ShipIsolationGameTests.leave(player);
            })
            .thenSucceed();
    }

    /** A torch within the border stands before sand beyond it. The outline of the torch is hit first, but a brush goes through it. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void brushIsAskedForWhatItBrushes(GameTestHelper helper) {
        ServerLevel world = helper.getLevel();
        double edge = world.getWorldBorder().getMaxX();
        // The border runs through the ship, between its tenth and its eleventh row of blocks.
        Vec3 across = new Vec3(edge - 10 + DemoDeck.SIZE.getX() / 2.0, 170, helper.absolutePos(BlockPos.ZERO).getZ());
        ServerShip ship = ServerShips.get().create(world.dimension(), across, DemoDeck.SIZE);
        ShipMotion within = ShipMotion.standing(new ShipPose(across.subtract(20, 0, 0), ship.pose().rotation(), ship.pose().pivot()));
        ServerPlayer player = aboard(helper, ship, host(ship, 7, 1, 8.5));
        BlockPos torch = ship.at(9, 2, 8);
        BlockPos sand = ship.at(10, 2, 8);
        boolean[] brushing = new boolean[1];
        helper.onEachTick(() -> {
            if (brushing[0]) {
                player.doTick(); // Vanilla does it from the connection, which is not a real one here.
            }
        });
        Supplier<Direction> brushed = () -> ((net.minecraft.world.level.block.entity.BrushableBlockEntity) ship.host.getBlockEntity(sand)).getHitDirection();
        Runnable brush = () -> {
            player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, ship.pose().toWorld(host(ship, 10, 2.2, 8.5)));
            player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.BRUSH));
            ShipInteractionGameTests.useOn(player, ship, torch);
            helper.assertTrue(player.isUsingItem(), "the brush must start");
            brushing[0] = true;
        };
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(isTold(ship, player), "waiting for the ship"))
            .thenExecute(() -> {
                ship.host.setBlockAndUpdate(torch.below(), Blocks.STONE.defaultBlockState());
                ship.host.setBlockAndUpdate(sand.below(), Blocks.STONE.defaultBlockState());
                ship.host.setBlockAndUpdate(torch, Blocks.TORCH.defaultBlockState());
                ship.host.setBlockAndUpdate(sand, Blocks.SUSPICIOUS_SAND.defaultBlockState());
                helper.assertTrue(ShipPlayer.of(player).mayTouch(ship, torch) && !ShipPlayer.of(player).mayTouch(ship, sand), "the border must run between the two");
                brush.run();
            })
            .thenIdle(25)
            .thenExecute(() -> {
                helper.assertTrue(brushed.get() == null, "sand beyond the border must stay untouched");
                brushing[0] = false;
                player.stopUsingItem();
                ship.motion = within;
            })
            .thenIdle(3)
            .thenExecute(brush)
            .thenIdle(25)
            .thenExecute(() -> {
                helper.assertTrue(brushed.get() != null, "the same must work within the border, or this test says nothing");
                brushing[0] = false;
                ShipIsolationGameTests.leave(player);
            })
            .thenSucceed();
    }

    /** A bed aboard is no bomb, and a sign takes its text. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void bedsAndSignsAboard(GameTestHelper helper) {
        ServerShip ship = ShipIsolationGameTests.hover(helper);
        ServerPlayer player = aboard(helper, ship, host(ship, 5.5, 1, 5.5));
        BlockPos bed = ship.at(5, 1, 7);
        BlockPos anchor = ship.at(7, 1, 5);
        BlockPos sign = ship.at(3, 1, 5);
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(isTold(ship, player), "waiting for the ship"))
            .thenExecute(() -> {
                var head = Blocks.RED_BED.defaultBlockState().setValue(net.minecraft.world.level.block.BedBlock.PART, net.minecraft.world.level.block.state.properties.BedPart.HEAD);
                ship.host.setBlock(bed, head, 2);
                ship.host.setBlock(bed.relative(Direction.SOUTH), Blocks.RED_BED.defaultBlockState(), 2);
                ship.host.setBlockAndUpdate(anchor, Blocks.RESPAWN_ANCHOR.defaultBlockState().setValue(net.minecraft.world.level.block.RespawnAnchorBlock.CHARGE, 1));
                ship.host.setBlockAndUpdate(sign, Blocks.OAK_SIGN.defaultBlockState());
                ShipInteractionGameTests.useOn(player, ship, bed);
                ShipInteractionGameTests.useOn(player, ship, anchor);
                ShipInteractionGameTests.useOn(player, ship, sign);
            })
            .thenIdle(10) // Writing takes longer than a tick.
            .thenExecute(() -> {
                ShipInteractionGameTests.overTheWire(player, new ShipNetwork.ToServer(ship.id, ship.tick(),
                    new net.minecraft.network.protocol.game.ServerboundSignUpdatePacket(sign, true, "Stormkeel", "", "", "")));
            })
            .thenIdle(5)
            .thenExecute(() -> {
                helper.assertTrue(ship.host.getBlockState(bed).is(Blocks.RED_BED) && ship.host.getBlockState(anchor).is(Blocks.RESPAWN_ANCHOR), "neither may explode");
                helper.assertTrue(!player.isSleeping() && player.level() == helper.getLevel(), "and nobody sleeps among the ships' blocks");
                String text = ((SignBlockEntity) ship.host.getBlockEntity(sign)).getFrontText().getMessage(0, false).getString();
                helper.assertTrue(text.equals("Stormkeel"), "the sign says '" + text + "'");
                ShipIsolationGameTests.leave(player);
            })
            .thenSucceed();
    }

    // --- Long ships. ---

    /** The end of a 600-block ship is further from its middle than ships can be seen. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void riderAtTheEndOfALongShip(GameTestHelper helper) {
        ServerShip ship = ServerShips.get().create(
            helper.getLevel().dimension(), Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(300, 100, -1300), new Vec3i(600, 8, 8) // Away from the lanes of the smaller ships.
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
            helper.getLevel().dimension(), Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 150, -900), new Vec3i(48, 8, 48) // Away from the lanes of the smaller ships.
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
        Runnable herd = () -> {
            for (int i = 0; i < 250; i++) {
                Entity pig = EntityType.PIG.create(ship.host);
                pig.setPos(host(ship, 2 + i % 20, 2, 2 + i / 20));
                ship.host.addFreshEntity(pig);
            }
        };
        herd.run();
        ServerPlayer[] player = new ServerPlayer[2];
        int[] ticks = new int[1];
        int[] whileLoud = new int[1];
        helper.onEachTick(() -> {
            ticks[0]++;
            if (player[0] != null && ship.unpaired.containsKey(player[0])) { // A lot happens aboard while the animals are being sent.
                whileLoud[0]++;
                var chunk = ship.chunks().getFirst();
                for (int i = 0; i < 2; i++) {
                    ship.broadcast(new net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket(
                        ship.host.getChunk(chunk.x, chunk.z), ship.host.getLightEngine(), null, null), null);
                }
            }
        });
        helper.startSequence()
            .thenIdle(80)
            .thenExecute(() -> {
                player[0] = ShipIsolationGameTests.member(helper);
                Vec3 near = ship.pose().position().add(0, 30, 0);
                player[0].setGameMode(GameType.SPECTATOR);
                player[0].teleportTo(near.x, near.y, near.z);
                ticks[0] = 0;
            })
            .thenIdle(3)
            .thenExecute(herd) // While the ship is still on its way to the player.
            .thenWaitUntil(() -> helper.assertTrue(
                ship.watchers.contains(player[0]) && !ship.unsent.containsKey(player[0]) && !ship.unpaired.containsKey(player[0]), "still being sent"))
            .thenExecute(() -> {
                ShipFeed feed = ServerShips.get().feed;
                int most = feed.most.get(player[0]);
                NeutronShips.LOGGER.info("A dense ship took {} ticks; most in one tick {} bytes, largest piece {} bytes, {} ticks for the animals", ticks[0], most, feed.largestPiece, whileLoud[0]);
                helper.assertTrue(feed.furthestBeyond <= feed.largestPiece, "what waits took more than was left for it, and by more than one piece: " + feed.furthestBeyond);
                helper.assertTrue(whileLoud[0] >= 4, "what happens now must leave less for what waits, took " + whileLoud[0]);
                helper.assertTrue(most > ShipFeed.BYTES_PER_TICK / 2, "too little for this test to say anything: " + most);
                player[1] = player[0].server.getPlayerList().respawn(player[0], false, Entity.RemovalReason.KILLED);
            })
            .thenIdle(2)
            .thenExecute(() -> {
                helper.assertTrue(!ServerShips.get().feed.most.containsKey(player[0]), "nothing may be kept of a life that is over");
                ShipIsolationGameTests.leave(player[1]);
            })
            .thenSucceed();
    }

    // --- A ship goes. ---

    /** Counts what lies, stands and is stored in the world around a place. */
    static Map<String, Integer> around(ServerLevel world, Vec3 at) {
        Map<String, Integer> found = new HashMap<>();
        for (Entity entity : world.getEntities((Entity) null, AABB.ofSize(at, 80, 200, 80))) {
            found.merge(EntityType.getKey(entity.getType()).getPath(), 1, Integer::sum);
            if (entity instanceof ItemEntity item) {
                count(found, item.getItem());
            } else if (entity instanceof net.minecraft.world.entity.vehicle.ContainerEntity cart) {
                cart.getItemStacks().forEach(stack -> count(found, stack));
            }
        }
        return found;
    }

    private static void count(Map<String, Integer> found, ItemStack stack) {
        if (!stack.isEmpty()) {
            found.merge(stack.getItem().toString(), stack.getCount(), Integer::sum);
            var inside = stack.get(net.minecraft.core.component.DataComponents.CONTAINER);
            if (inside != null) {
                inside.nonEmptyItems().forEach(each -> count(found, each));
            }
        }
    }

    private static boolean onGround(ServerPlayer player) {
        BlockPos ground = BlockPos.containing(player.position().subtract(0, 0.2, 0));
        return !player.level().getBlockState(ground).getCollisionShape(player.level(), ground).isEmpty();
    }

    @GameTest(template = "empty", timeoutTicks = 800)
    public static void removedShipLeavesEverythingInTheWorld(GameTestHelper helper) {
        ServerShip ship = ShipEntityGameTests.lonelyDeck(helper, 2400);
        ship.motion = ShipMotion.standing(ship.pose());
        ServerLevel world = helper.getLevel();
        ServerPlayer player = aboard(helper, ship, host(ship, 5.5, 1, 5.5));
        GameProfile away = new GameProfile(UUID.randomUUID(), "away");
        ServerPlayer gone = ShipIsolationGameTests.member(helper, away);
        ServerShips.get().board(gone, ship, host(ship, 9.5, 1, 5.5));
        player.setInvulnerable(false);
        BlockPos chest = ship.at(6, 1, 7);
        List<Integer> told = new ArrayList<>();
        ServerShips.get().onRemoved(told::add);
        helper.startSequence()
            .thenWaitUntil(() -> ShipEntityGameTests.waitForLand(helper, ship))
            .thenIdle(65) // New players are spared for the first 60 ticks.
            .thenExecute(() -> {
                ShipIsolationGameTests.leave(gone);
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
                helper.assertTrue(player.level() == world && ShipPlayer.of(player).ridden() == null && onGround(player), "the rider must stand on firm ground, is at " + player.position());
                helper.assertTrue(told.contains(ship.id) && ship.watchers.isEmpty(), "nobody may see it, and whoever listens must know");
            })
            .thenWaitUntil(() -> helper.assertTrue(ServerShips.get().byId(ship.id) == null, "still being emptied"))
            .thenExecute(() -> {
                helper.assertTrue(ServerShips.get().saveAndRead().stream().noneMatch(each -> each.id() == ship.id), "it must not come back from disk");
                Map<String, Integer> found = around(world, ship.pose().position());
                helper.assertTrue(found.getOrDefault("minecraft:diamond", 0) == 5 && found.getOrDefault("minecraft:emerald", 0) == 3
                    && found.getOrDefault("minecraft:gold_ingot", 0) == 7 && found.getOrDefault("pig", 0) == 1, "everything once, found " + found);
                ServerPlayer back = ShipIsolationGameTests.member(helper, away);
                helper.assertTrue(back.level() == world && onGround(back), "who was away must come back to firm ground, is at " + back.position());
                ShipIsolationGameTests.leave(back);
            })
            .thenIdle(40)
            .thenExecute(() -> {
                helper.assertTrue(player.getHealth() == 20, "nobody may be hurt by it");
                ShipIsolationGameTests.leave(player);
            })
            .thenSucceed();
    }

    /** The spawn is a lake of lava over somebody's chest, and at first nobody may build there. */
    @GameTest(template = "empty", batch = "spawn", timeoutTicks = 600)
    public static void nothingIsClearedForTheWayHome(GameTestHelper helper) {
        ServerLevel home = helper.getLevel().getServer().overworld();
        ServerLevel end = helper.getLevel().getServer().getLevel(Level.END);
        BlockPos spawn = home.getSharedSpawnPos();
        BlockPos lake = helper.absolutePos(BlockPos.ZERO).offset(0, 0, -5000).atY(100);
        BlockPos.betweenClosed(lake.offset(-19, 0, -19), lake.offset(19, 0, 19)).forEach(pos -> {
            home.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 2);
            home.setBlock(pos, Blocks.LAVA.defaultBlockState(), 2);
        });
        BlockPos chest = lake.below();
        home.setBlock(chest, Blocks.CHEST.defaultBlockState(), 2);
        ((ChestBlockEntity) home.getBlockEntity(chest)).setItem(0, new ItemStack(Items.DIAMOND, 5));
        ServerShip ship = ServerShips.get().create(end.dimension(), new Vec3(500, 100, -500), DemoDeck.SIZE);
        floor(ship, 0);
        GameProfile profile = new GameProfile(UUID.randomUUID(), "homeless");
        ServerPlayer[] player = {ShipIsolationGameTests.member(helper, profile)};
        player[0].setGameMode(GameType.SURVIVAL);
        player[0].teleportTo(end, 500, 102, -500, 0, 0);
        ServerShips.get().board(player[0], ship, host(ship, 5.5, 1, 5.5));
        boolean[] forbidden = {true};
        java.util.function.Consumer<net.neoforged.neoforge.event.level.BlockEvent.EntityPlaceEvent> claim = event -> {
            if (forbidden[0] && event.getEntity() != null && event.getEntity().getUUID().equals(profile.getId())) {
                event.setCanceled(true);
            }
        };
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.level.BlockEvent.EntityPlaceEvent.class, claim);
        Awake.whenOver(helper, () -> net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(claim));
        Vec3[] stood = new Vec3[1];
        Runnable stays = () -> {
            helper.assertTrue(ShipPlayer.of(player[0]).isHeld() && player[0].isNoGravity() && player[0].isAlive(), "must be kept from falling");
            helper.assertTrue(player[0].level() == end && player[0].position().closerThan(stood[0], 0.2), "must stay at " + stood[0] + ", is at " + player[0].position());
        };
        helper.startSequence()
            .thenIdle(5)
            .thenExecute(() -> {
                home.setDefaultSpawnPos(lake, 0);
                helper.assertTrue(ShipPlayer.of(player[0]).ridden() == ship, "must ride first");
                ServerShips.get().remove(ship);
                stood[0] = player[0].position();
                stays.run();
            })
            .thenIdle(45)
            .thenExecute(() -> {
                stays.run();
                ShipIsolationGameTests.leave(player[0]);
                player[0] = ShipIsolationGameTests.member(helper, profile); // Leaving is no way out, and no way down.
            })
            .thenIdle(45)
            .thenExecute(() -> {
                stays.run();
                forbidden[0] = false;
            })
            .thenWaitUntil(() -> helper.assertTrue(!ShipPlayer.of(player[0]).isHeld(), "may go home now"))
            .thenExecute(() -> {
                helper.assertTrue(player[0].level() == home && onGround(player[0]) && !player[0].isNoGravity(), "must stand on firm ground, is at " + player[0].position());
                helper.assertTrue(home.getBlockState(player[0].blockPosition().below()).is(Blocks.OBSIDIAN) && player[0].getY() > lake.getY(), "above the lake");
                BlockPos.betweenClosed(lake.offset(-19, 0, -19), lake.offset(19, 0, 19)).forEach(pos ->
                    helper.assertTrue(home.getBlockState(pos).is(Blocks.LAVA), "the lake must be untouched at " + pos));
                helper.assertTrue(((ChestBlockEntity) home.getBlockEntity(chest)).getItem(0).getCount() == 5, "and so must the chest");
                home.setDefaultSpawnPos(spawn, 0);
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(claim);
                ShipIsolationGameTests.leave(player[0]);
            })
            .thenSucceed();
    }

    /** Their own place to respawn is in a dimension they may not enter. The world's spawn is as good. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void refusedRespawnLeadsToTheNextPlace(GameTestHelper helper) {
        ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
        BlockPos bed = new BlockPos(40, 64, 40);
        BlockPos.betweenClosed(bed.offset(-2, -1, -2), bed.offset(2, 2, 2)).forEach(pos ->
            nether.setBlock(pos, (pos.getY() < bed.getY() ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 2));
        ServerLevel end = helper.getLevel().getServer().getLevel(Level.END);
        ServerShip ship = ServerShips.get().create(end.dimension(), new Vec3(-500, 100, 500), DemoDeck.SIZE);
        ServerPlayer player = inTheEnd(helper, ship, new GameProfile(UUID.randomUUID(), "exile"));
        player.setRespawnPosition(Level.NETHER, bed, 0, true, false);
        List<Object> asked = new ArrayList<>();
        java.util.function.Consumer<net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent> closed = event -> {
            if (event.getEntity() == player && event.getDimension() == Level.NETHER) {
                asked.add(event.getDimension());
                event.setCanceled(true);
            }
        };
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent.class, closed);
        Awake.whenOver(helper, () -> net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(closed));
        helper.startSequence()
            .thenIdle(5)
            .thenExecute(() -> {
                ServerShips.get().remove(ship);
                helper.assertTrue(!asked.isEmpty(), "their own place must have been tried first");
                helper.assertTrue(player.level().dimension() == Level.OVERWORLD && onGround(player), "must stand at the world's spawn, is at " + player.position());
                helper.assertTrue(!ShipPlayer.of(player).isHeld() && !player.isNoGravity(), "nobody needs to be held");
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(closed);
                ShipIsolationGameTests.leave(player);
            })
            .thenSucceed();
    }

    private static ServerPlayer inTheEnd(GameTestHelper helper, ServerShip ship, GameProfile profile) {
        floor(ship, 0);
        ServerPlayer player = ShipIsolationGameTests.member(helper, profile);
        player.setGameMode(GameType.SURVIVAL);
        Vec3 at = ship.pose().position();
        player.teleportTo(ship.worldLevel(), at.x, at.y + 2, at.z, 0, 0);
        ServerShips.get().board(player, ship, host(ship, 5.5, 1, 5.5));
        return player;
    }

    private static void clear(ServerLevel level, BlockPos centre, int around) {
        BlockPos.betweenClosed(centre.offset(-around, 0, -around), centre.offset(around, 0, around)).forEach(column -> {
            for (int y = level.getMinBuildHeight(); y < level.getMinBuildHeight() + 8; y++) {
                level.setBlock(column.atY(y), Blocks.AIR.defaultBlockState(), 2);
            }
        });
    }

    /** Players who may go nowhere today, build nowhere, or only now and then. In the end everybody stands on firm ground. */
    @GameTest(template = "empty", batch = "spawn2", timeoutTicks = 900)
    public static void randomRefusalsStrandNobody(GameTestHelper helper) {
        long seed = System.nanoTime();
        java.util.Random random = new java.util.Random(seed);
        ServerLevel home = helper.getLevel().getServer().overworld();
        BlockPos spawn = home.getSharedSpawnPos();
        BlockPos nowhere = helper.absolutePos(BlockPos.ZERO).offset(0, 0, -6000).atY(150); // High above the ground, which goes on further out.
        clear(home, nowhere, 19);
        ServerLevel end = helper.getLevel().getServer().getLevel(Level.END);
        ServerShip ship = ServerShips.get().create(end.dimension(), new Vec3(-500, 100, -500), DemoDeck.SIZE);
        List<GameProfile> profiles = new ArrayList<>();
        List<ServerPlayer> players = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            profiles.add(new GameProfile(UUID.randomUUID(), "stray" + i));
            players.add(inTheEnd(helper, ship, profiles.get(i)));
        }
        players.get(0).setGameMode(GameType.ADVENTURE);
        boolean[] moody = {true};
        java.util.function.Predicate<Entity> refuse = entity -> moody[0] && entity != null
            && profiles.stream().anyMatch(each -> each.getId().equals(entity.getUUID())) && random.nextInt(4) != 0;
        java.util.function.Consumer<net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent> travel = event -> {
            if (refuse.test(event.getEntity())) {
                event.setCanceled(true);
            }
        };
        java.util.function.Consumer<net.neoforged.neoforge.event.level.BlockEvent.EntityPlaceEvent> place = event -> {
            if (refuse.test(event.getEntity())) {
                event.setCanceled(true);
            }
        };
        Runnable safe = () -> {
            for (ServerPlayer player : players) {
                boolean held = ShipPlayer.of(player).isHeld();
                helper.assertTrue(held == player.isNoGravity() && (held || onGround(player)), "with seed " + seed + " neither held nor on firm ground: " + player);
            }
        };
        helper.startSequence()
            .thenIdle(5)
            .thenExecute(() -> {
                home.setDefaultSpawnPos(nowhere, 0);
                // Alone in the empty world, whoever may not build finds no place, and leaves none behind.
                players.subList(1, 6).forEach(ShipIsolationGameTests::leave);
                moody[0] = false;
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent.class, travel);
                Awake.whenOver(helper, () -> net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(travel));
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.level.BlockEvent.EntityPlaceEvent.class, place);
                Awake.whenOver(helper, () -> net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(place));
                ServerShips.get().remove(ship);
                helper.assertTrue(ShipPlayer.of(players.get(0)).isHeld(), "in adventure mode nobody builds");
                BlockPos.betweenClosed(nowhere.offset(-3, -1, -3), nowhere.offset(3, 3, 3)).forEach(pos ->
                    helper.assertTrue(home.isEmptyBlock(pos), "something was built at " + pos));
                moody[0] = true;
                for (int i = 1; i < 6; i++) {
                    players.set(i, ShipIsolationGameTests.member(helper, profiles.get(i)));
                }
                safe.run();
            })
            .thenIdle(50)
            .thenExecute(() -> {
                safe.run();
                for (int i = 0; i < 6; i += 2) {
                    ShipIsolationGameTests.leave(players.get(i));
                    players.set(i, ShipIsolationGameTests.member(helper, profiles.get(i)));
                }
                safe.run();
            })
            .thenIdle(50)
            .thenExecute(() -> {
                safe.run();
                moody[0] = false;
                if (players.stream().allMatch(player -> ShipPlayer.of(player).isHeld())) {
                    players.get(0).setGameMode(GameType.SURVIVAL); // Someone has to be able to build.
                }
            })
            .thenIdle(45)
            .thenExecute(() -> {
                for (ServerPlayer player : players) {
                    helper.assertTrue(!ShipPlayer.of(player).isHeld() && !player.isNoGravity() && onGround(player) && player.level() == home,
                        "with seed " + seed + " still not home: " + player);
                }
                home.setDefaultSpawnPos(spawn, 0);
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(travel);
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(place);
                players.forEach(ShipIsolationGameTests::leave);
            })
            .thenSucceed();
    }

    /** Nothing but void below: the way home leads to another dimension. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void removedShipOverTheVoid(GameTestHelper helper) {
        ServerLevel end = helper.getLevel().getServer().getLevel(Level.END);
        ServerShip ship = ServerShips.get().create(end.dimension(), new Vec3(500, 100, 500), DemoDeck.SIZE);
        floor(ship, 0);
        ServerPlayer player = ShipIsolationGameTests.member(helper);
        player.setGameMode(GameType.SURVIVAL);
        player.teleportTo(end, 500, 102, 500, 0, 0);
        ServerShips.get().board(player, ship, host(ship, 5.5, 1, 5.5));
        GameProfile away = new GameProfile(UUID.randomUUID(), "away");
        ServerPlayer gone = ShipIsolationGameTests.member(helper, away);
        gone.teleportTo(end, 500, 102, 500, 0, 0);
        ServerShips.get().board(gone, ship, host(ship, 9.5, 1, 5.5));
        // As in a world without ground: nothing at all around its spawn.
        ServerLevel home = helper.getLevel().getServer().overworld();
        BlockPos spawn = home.getSharedSpawnPos();
        BlockPos nowhere = helper.absolutePos(BlockPos.ZERO).offset(0, 0, -4000);
        BlockPos.betweenClosed(nowhere.offset(-19, 0, -19), nowhere.offset(19, 0, 19)).forEach(column -> {
            for (int y = home.getMinBuildHeight(); y < home.getMinBuildHeight() + 8; y++) {
                home.setBlock(column.atY(y), Blocks.AIR.defaultBlockState(), 2);
            }
        });
        helper.startSequence()
            .thenIdle(5)
            .thenExecute(() -> {
                helper.assertTrue(ShipPlayer.of(player).ridden() == ship && ShipPlayer.of(gone).ridden() == ship, "both must ride first");
                ShipIsolationGameTests.leave(gone);
                home.setDefaultSpawnPos(nowhere, 0);
                ServerShips.get().remove(ship);
                helper.assertTrue(player.level() == home && player.position().closerThan(Vec3.atBottomCenterOf(nowhere), 24) && onGround(player),
                    "must be home on firm ground, is at " + player.position() + " in " + player.level().dimension().location());
                BlockPos.betweenClosed(nowhere.offset(-3, -3, -3), nowhere.offset(3, 3, 3)).forEach(pos -> home.setBlock(pos, Blocks.AIR.defaultBlockState(), 2));
                ServerPlayer back = ShipIsolationGameTests.member(helper, away);
                helper.assertTrue(back.level() == home && back.position().closerThan(Vec3.atBottomCenterOf(nowhere), 24) && onGround(back),
                    "the one who comes back as well, is at " + back.position() + " in " + back.level().dimension().location());
                home.setDefaultSpawnPos(spawn, 0);
                ShipIsolationGameTests.leave(player);
                ShipIsolationGameTests.leave(back);
            })
            .thenSucceed();
    }

    static void fill(ServerShip ship, BlockPos pos, net.minecraft.world.level.block.Block block, ItemStack stack) {
        ship.host.setBlockAndUpdate(pos, block.defaultBlockState());
        ((RandomizableContainerBlockEntity) ship.host.getBlockEntity(pos)).setItem(4, stack);
    }
}
