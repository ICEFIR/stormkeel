package dev.projectneutron.ships;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** The server's side of riding when the client's word arrives late, or is not to be trusted. */
@GameTestHolder(NeutronShips.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ShipRiderGameTests {
    private ShipRiderGameTests() {}

    private static Vec3 host(ServerShip ship, double x, double y, double z) {
        return Vec3.atLowerCornerOf(ship.origin).add(x, y, z);
    }

    private static ServerPlayer rider(GameTestHelper helper, ServerShip ship, Vec3 feet) {
        ServerPlayer player = ShipIsolationGameTests.member(helper);
        player.setGameMode(GameType.SURVIVAL);
        ServerShips.get().board(player, ship, feet);
        return player;
    }

    private static void claim(ServerPlayer player, ServerShip ship, Vec3 feet, long poseTick, int placement) {
        ShipPlayer.of(player).handle(new ShipNetwork.Ride(ship.id, true, feet, poseTick, placement));
    }

    private static void claim(ServerPlayer player, ServerShip ship, Vec3 feet) {
        claim(player, ship, feet, ship.tick(), ShipPlayer.of(player).placement());
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void riderInTheAirIsLetDown(GameTestHelper helper) {
        ServerShip ship = ShipIsolationGameTests.hover(helper);
        DemoDeck.on(ship).build();
        Vec3 deck = host(ship, 13.5, 1, 13.5);
        ServerPlayer player = rider(helper, ship, deck);
        boolean[] cheating = new boolean[1];
        double[] rise = new double[1];
        helper.onEachTick(() -> {
            if (cheating[0]) {
                rise[0] = Math.min(1.5, rise[0] + 0.4);
                claim(player, ship, deck.add(0, rise[0], 0));
            }
        });
        helper.startSequence()
            .thenIdle(3)
            .thenExecute(() -> cheating[0] = true)
            .thenIdle(20)
            .thenExecute(() -> helper.assertTrue(!player.onGround(), "nobody stands on air"))
            .thenExecute(() -> helper.assertTrue(ShipPlayer.of(player).feet().y > deck.y + 1, "a jump must be allowed to begin with"))
            .thenIdle(18)
            .thenWaitUntil(() -> helper.assertTrue(ShipPlayer.of(player).feet().distanceTo(deck) < 0.01, "must be put down on the deck"))
            .thenExecute(() -> cheating[0] = false)
            .thenExecute(() -> claim(player, ship, deck))
            .thenIdle(3)
            .thenExecute(player::doTick)
            .thenExecute(() -> helper.assertTrue(player.onGround(), "the server's own tick must not lift the rider off the deck"))
            .thenExecute(() -> ShipIsolationGameTests.leave(player))
            .thenSucceed();
    }

    /** The client says nothing about standing or falling here; the server has to see both. */
    @GameTest(template = "empty", timeoutTicks = 100)
    public static void riderFallHurts(GameTestHelper helper) {
        ServerShip ship = ShipIsolationGameTests.hover(helper);
        DemoDeck.on(ship).build();
        ServerPlayer player = rider(helper, ship, host(ship, 13.5, 1, 13.5));
        helper.startSequence()
            .thenIdle(65) // Vanilla spares new players for the first 60 ticks.
            .thenExecute(() -> ServerShips.get().board(player, ship, host(ship, 13.5, 7.5, 13.5)))
            .thenIdle(3)
            .thenExecute(() -> {
                player.setHealth(20);
                for (double y = 7; y >= 1; y -= 0.5) {
                    claim(player, ship, host(ship, 13.5, y, 13.5));
                }
                helper.assertTrue(Math.abs(ShipPlayer.of(player).feet().y - ship.origin.getY() - 1) < 0.01, "must arrive on the deck");
                helper.assertTrue(player.onGround(), "the server must see the deck under the feet");
                helper.assertTrue(player.getHealth() < 20, "a fall of six blocks must hurt");
            })
            .thenExecute(() -> ShipIsolationGameTests.leave(player))
            .thenSucceed();
    }

    /** Two seconds of walking that arrive at once are cheating, unless the server itself stood still for two seconds. */
    @GameTest(template = "empty", timeoutTicks = 100)
    public static void riderIsNotPunishedForAStallOfTheServer(GameTestHelper helper) {
        ServerShip ship = ShipIsolationGameTests.hover(helper);
        DemoDeck.on(ship).build();
        ServerPlayer player = rider(helper, ship, host(ship, 1.5, 1, 13.5));
        ShipPlayer state = ShipPlayer.of(player);
        long[] now = new long[1];
        helper.onEachTick(() -> now[0] += 50_000_000);
        state.clock = () -> now[0];
        ServerShips.get().board(player, ship, host(ship, 1.5, 1, 13.5)); // Starts counting by the new clock.
        Runnable fortySteps = () -> {
            for (int i = 1; i <= 40; i++) {
                claim(player, ship, host(ship, 1.5 + 0.3 * i, 1, 13.5));
            }
        };
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(
                ship.watchers.contains(player) && !ship.unsent.containsKey(player), "waiting for the whole ship to be sent"))
            .thenIdle(3)
            .thenExecute(() -> {
                fortySteps.run();
                helper.assertTrue(state.feet().x > ship.origin.getX() + 2, "the first steps must be accepted");
                helper.assertTrue(state.feet().x <= ship.origin.getX() + 12, "twelve blocks in no time must be refused");
                ServerShips.get().board(player, ship, host(ship, 1.5, 1, 13.5));
            })
            .thenIdle(3)
            .thenExecute(() -> {
                now[0] += 2_000_000_000L;
                fortySteps.run();
                helper.assertTrue(Math.abs(state.feet().x - ship.origin.getX() - 13.5) < 0.01, "honest steps were refused after a stall");
                now[0] += 2_000_000_000L;
                claim(player, ship, host(ship, 1.5, 1, 13.5));
                helper.assertTrue(Math.abs(state.feet().x - ship.origin.getX() - 13.5) < 0.01, "a stall must not pay for one leap of 12 blocks");
            })
            .thenExecute(() -> ShipIsolationGameTests.leave(player))
            .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void riderStepsFromBeforeACorrectionAreIgnored(GameTestHelper helper) {
        ServerShip ship = CreateShipGameTests.launch(helper);
        DemoDeck.on(ship).build();
        ServerPlayer player = rider(helper, ship, host(ship, 13.5, 1, 13.5));
        ShipPlayer state = ShipPlayer.of(player);
        int[] old = new int[1];
        helper.startSequence()
            .thenIdle(3)
            .thenExecute(() -> {
                old[0] = state.placement();
                ServerShips.get().board(player, ship, host(ship, 13.5, 1, 14.5));
            })
            .thenIdle(3)
            .thenExecute(() -> {
                claim(player, ship, host(ship, 13.4, 1, 14.4), ship.tick(), old[0]);
                helper.assertTrue(state.feet().equals(host(ship, 13.5, 1, 14.5)), "an old step moved the rider");
                player.teleportTo(player.getX(), player.getY() - 1, player.getZ());
                helper.assertTrue(state.ridden() == null, "a teleport must end the ride");
                claim(player, ship, host(ship, 13.5, 1, 14.5), ship.tick(), old[0]);
                helper.assertTrue(state.ridden() == null, "an old step must not bring the rider back aboard");
            })
            .thenExecute(() -> ShipIsolationGameTests.leave(player))
            .thenSucceed();
    }

    /** The client boards against the pose it draws, which is a few ticks old when the request arrives. */
    @GameTest(template = "empty", timeoutTicks = 100)
    public static void riderBoardsAFlyingShipByItsOldPose(GameTestHelper helper) {
        ServerShip ship = CreateShipGameTests.launch(helper);
        DemoDeck.on(ship).build();
        ServerPlayer player = ShipIsolationGameTests.member(helper);
        player.setGameMode(GameType.SURVIVAL);
        ShipPlayer state = ShipPlayer.of(player);
        Vec3 spot = host(ship, 13.5, 1, 13.5);
        long[] shown = new long[1];
        helper.startSequence()
            .thenExecute(() -> { // Joining puts players at the world's spawn, which may be out of sight of the ship.
                Vec3 near = ship.pose().position().add(20, -20, 0);
                player.teleportTo(near.x, near.y, near.z);
            })
            .thenIdle(12)
            .thenWaitUntil(() -> helper.assertTrue(
                ship.watchers.contains(player) && !ship.unsent.containsKey(player), "waiting for the whole ship to be sent"))
            .thenExecute(() -> {
                shown[0] = ship.tick() - 8; // 200 ms there and back, and the playback delay.
                Vec3 world = ship.poseAt(shown[0]).toWorld(spot);
                player.teleportTo(world.x, world.y, world.z);
            })
            .thenIdle(2)
            .thenExecute(() -> {
                claim(player, ship, spot, ship.tick(), state.placement());
                helper.assertTrue(state.ridden() == null, "the ship is no longer there, so this must be refused");
            })
            .thenIdle(2)
            .thenExecute(() -> {
                claim(player, ship, spot, shown[0], state.placement());
                helper.assertTrue(state.ridden() == ship, "at the pose the client was showing the player stood on the deck");
                claim(player, ship, spot.add(0.2, 0, 0), ship.tick() - 100, state.placement());
                helper.assertTrue(state.ridden() == ship, "a very late step is still a step");
            })
            .thenExecute(() -> ShipIsolationGameTests.leave(player))
            .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void riderComesBackToTheShipThatFlewOn(GameTestHelper helper) {
        ServerShip ship = CreateShipGameTests.launch(helper);
        DemoDeck.on(ship).build();
        GameProfile profile = new GameProfile(UUID.randomUUID(), "traveller");
        ServerPlayer first = ShipIsolationGameTests.member(helper, profile);
        Vec3 spot = host(ship, 13.5, 1, 13.5);
        Vec3[] left = new Vec3[1];
        helper.startSequence()
            .thenExecute(() -> ServerShips.get().board(first, ship, spot))
            .thenIdle(3)
            .thenExecute(() -> {
                left[0] = first.position();
                ShipIsolationGameTests.leave(first);
            })
            .thenIdle(60)
            .thenExecute(() -> {
                helper.assertTrue(ServerShips.get().riders(ship).isEmpty() && !ship.watchers.contains(first), "nothing may be left of the player");
                ship.host.setBlockAndUpdate(BlockPos.containing(spot), Blocks.STONE.defaultBlockState()); // Someone built there meanwhile.
                ServerPlayer second = ShipIsolationGameTests.member(helper, profile);
                ShipPlayer state = ShipPlayer.of(second);
                helper.assertTrue(state.ridden() == ship, "must be aboard again");
                helper.assertTrue(state.feet().distanceTo(spot.add(0, 1, 0)) < 0.01, "must stand on the new block, is at " + state.feet());
                helper.assertTrue(second.position().distanceTo(left[0]) > 40, "the ship has flown on");
                ShipIsolationGameTests.leave(second);
            })
            .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void envelopeInAnEnvelopeIsRefused(GameTestHelper helper) {
        var dig = new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, BlockPos.ZERO, Direction.UP, 1);
        var inner = new ShipNetwork.ToServer(1, 0, dig);
        helper.assertTrue(roundTrip(helper, inner).id() == 1, "one envelope must arrive");
        try {
            roundTrip(helper, new ShipNetwork.ToServer(1, 0, new ServerboundCustomPayloadPacket(inner)));
        } catch (DecoderException expected) {
            helper.assertTrue(roundTrip(helper, inner).id() == 1, "the next envelope must arrive again");
            helper.succeed();
            return;
        }
        helper.fail("nested envelopes must be refused");
    }

    private static ShipNetwork.ToServer roundTrip(GameTestHelper helper, ShipNetwork.ToServer payload) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess(), ConnectionType.NEOFORGE);
        try {
            ShipNetwork.ToServer.CODEC.encode(buffer, payload);
            return ShipNetwork.ToServer.CODEC.decode(buffer);
        } finally {
            buffer.release();
        }
    }
}
