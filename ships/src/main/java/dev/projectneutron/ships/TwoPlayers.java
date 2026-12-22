package dev.projectneutron.ships;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.BooleanSupplier;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;

/**
 * The server's part of the test with two real clients, see {@code scripts/two_players.py}: both board, the ship flies
 * while Bob walks on it, Alice leaves, Bob loses his connection and comes back. Then the server stops with both aboard and
 * starts again. Judged only by what the server knows.
 */
public final class TwoPlayers {
    /** The line that tells Bob's client to drop its connection and join again. */
    public static final String RECONNECT = "#reconnect";
    private static final int PATIENCE = 20 * 60;
    private static final double SPEED = 8;

    private record Step(String what, BooleanSupplier done) {}

    private final MinecraftServer server;
    private final Deque<Step> steps = new ArrayDeque<>();
    private int ticks;
    private ServerShip ship;
    private Vec3 start;
    private Vec3 aliceSpot;
    private Vec3 bobBefore;
    private double walked;
    private int bobPlacement;
    private ServerPlayer bobGone;
    private boolean over;
    private boolean failed;

    /** What must be the same after a restart. */
    public record Left(int ship, ShipPose pose, Vec3 alice) {}

    /** After the restart. */
    public TwoPlayers(MinecraftServer server, Left left) {
        this.server = server;
        step("both players are back after the restart", () -> player("Alice") != null && player("Bob") != null);
        after(60, "the ship and its riders are where they were", () -> {
            ship = ServerShips.get().byId(left.ship);
            expect(ship != null, "the ship is gone");
            double off = ship.pose().position().distanceTo(left.pose.position());
            expect(off < 1.0E-6, "the ship is " + off + " blocks from where it was");
            expect(aboard("Alice") && local("Alice").distanceTo(left.alice) < 0.05, "Alice must be aboard at her place");
            expect(aboard("Bob"), "Bob must be aboard");
            bobPlacement = state("Bob").placement();
            start = ship.pose().position();
            String refused = ServerShips.get().launch(ship, Course.fly(new Vec3(0, 0, -SPEED), new Quaterniond()));
            expect(refused == null, "the engine refused the ship after the restart: " + refused);
        });
        after(100, "it flies again with both", () -> {
            expect(ship.pose().position().distanceTo(start) > 10, "it must fly");
            expect(aboard("Alice") && aboard("Bob") && state("Bob").placement() == bobPlacement, "both must ride on undisturbed");
        });
    }

    public TwoPlayers(MinecraftServer server) {
        this.server = server;
        step("both players join", () -> player("Alice") != null && player("Bob") != null);
        after(100, "both board and the engine takes the ship", this::board);
        after(300, "both ride for fifteen seconds while Bob walks", () -> {
            expect(aboard("Alice") && aboard("Bob"), "both must still be aboard");
            double off = local("Alice").distanceTo(aliceSpot);
            expect(off < 0.05, "Alice must stand where she stood, is off by " + off);
            expect(walked > 20, "Bob must have walked, but came only " + walked + " blocks far");
            expect(state("Bob").placement() == bobPlacement, "Bob must never have been corrected");
            double flown = ship.pose().position().distanceTo(start);
            expect(flown > SPEED * 10, "the ship must have flown, came " + flown + " blocks far");
            state("Alice").endRide();
            player("Alice").teleportTo(start.x, start.y, start.z);
        });
        after(60, "Alice has left and Bob rides on", () -> {
            expect(!aboard("Alice") && aboard("Bob"), "only Bob must be aboard");
            expect(state("Bob").placement() == bobPlacement, "nothing may have moved Bob");
            bobGone = player("Bob");
            bobGone.sendSystemMessage(Component.literal(RECONNECT));
        });
        step("Bob's connection ends", () -> player("Bob") == null);
        step("Bob is back", () -> player("Bob") != null && player("Bob") != bobGone);
        after(100, "Bob is aboard again and walks", () -> {
            expect(aboard("Bob"), "Bob must be aboard the ship he left the game on");
            walked = 0;
            bobPlacement = state("Bob").placement();
        });
        after(100, "Bob still walks", () -> {
            expect(aboard("Bob") && walked > 5, "Bob must walk aboard, came " + walked + " blocks far");
            expect(state("Bob").placement() == bobPlacement, "Bob must not have been corrected after his return");
            ServerShips.get().board(player("Alice"), ship, Vec3.atLowerCornerOf(ship.origin).add(aliceSpot));
        });
        after(60, "Alice is aboard again", () -> expect(aboard("Alice"), "Alice must be aboard"));
    }

    private void board() {
        ServerPlayer alice = player("Alice");
        start = alice.position().add(0, 60, 0);
        ship = Gunboat.build(alice.serverLevel(), start);
        aliceSpot = new Vec3(1.5, 2, 6.5);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.setGameMode(GameType.SURVIVAL);
            player.setInvulnerable(true);
            ServerShips.get().board(player, ship, Vec3.atLowerCornerOf(ship.origin).add(player == alice ? aliceSpot : Gunboat.DECK));
        }
        bobPlacement = state("Bob").placement();
        String refused = ServerShips.get().launch(ship, Course.fly(new Vec3(0, 0, -SPEED), new Quaterniond()));
        expect(refused == null, "the engine refused the ship: " + refused);
    }

    /** Once per server tick. True when the test has ended, either way. */
    public boolean tick() {
        if (over) {
            return true;
        }
        measureWalk();
        Step step = steps.peek();
        try {
            if (step.done.getAsBoolean()) {
                NeutronShips.LOGGER.info("TWO PLAYERS ok: {}", step.what);
                steps.remove();
                ticks = 0;
            } else {
                expect(++ticks < PATIENCE, "it took more than a minute");
            }
        } catch (IllegalStateException failed) {
            NeutronShips.LOGGER.error("TWO PLAYERS FAILED: {}: {}", step.what, failed.getMessage());
            this.failed = true;
            over = true;
        }
        over |= steps.isEmpty();
        return over;
    }

    public boolean hasFailed() {
        return failed;
    }

    /** Asked when the server has stopped: the last it knew. */
    public Left left() {
        return new Left(ship.id, ship.pose(), aliceSpot);
    }

    private void measureWalk() {
        Vec3 now = ship != null && player("Bob") != null && aboard("Bob") ? local("Bob") : null;
        if (now != null && bobBefore != null) {
            walked += now.subtract(bobBefore).horizontalDistance();
        }
        bobBefore = now;
    }

    private void step(String what, BooleanSupplier done) {
        steps.add(new Step(what, done));
    }

    private void after(int wait, String what, Runnable action) {
        step(what, () -> {
            if (ticks < wait) {
                return false;
            }
            action.run();
            return true;
        });
    }

    private static void expect(boolean right, String otherwise) {
        if (!right) {
            throw new IllegalStateException(otherwise);
        }
    }

    private ServerPlayer player(String name) {
        return server.getPlayerList().getPlayerByName(name);
    }

    private ShipPlayer state(String name) {
        return ServerShips.get().stateOf(player(name));
    }

    private boolean aboard(String name) {
        return state(name).ridden() == ship;
    }

    private Vec3 local(String name) {
        return state(name).feet().subtract(Vec3.atLowerCornerOf(ship.origin));
    }
}
