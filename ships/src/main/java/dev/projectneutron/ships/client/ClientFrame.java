package dev.projectneutron.ships.client;

import dev.projectneutron.ships.ShipFrame;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.HitResult;
import org.jetbrains.annotations.Nullable;

/**
 * Client twin of {@link ShipFrame}: for one call, "the level" is the ship's and the player stands at their host
 * position. Packets sent meanwhile are addressed to the ship.
 */
public final class ClientFrame {
    @Nullable
    private static ClientShip current;

    private ClientFrame() {}

    @Nullable
    public static ClientShip current() {
        return current;
    }

    public static <T> T call(ClientShip ship, @Nullable HitResult hit, Supplier<T> action) {
        Minecraft minecraft = Minecraft.getInstance();
        if (current != null) {
            return action.get(); // Already aboard, for example a screen opened by a ship packet.
        }
        LocalPlayer player = minecraft.player;
        ClientPacketListener listener = player.connection;
        ClientLevel world = minecraft.level;
        HitResult worldHit = minecraft.hitResult;
        current = ship;
        minecraft.level = ship.level;
        listener.level = ship.level;
        player.clientLevel = ship.level;
        minecraft.hitResult = hit == null ? worldHit : hit;
        try (ShipFrame.Placement ignored = ShipFrame.Placement.atEye(player, ship.level, ship.pose())) {
            return action.get();
        } finally {
            minecraft.level = world;
            listener.level = world;
            player.clientLevel = world;
            minecraft.hitResult = worldHit;
            current = null;
        }
    }

    public static void run(ClientShip ship, @Nullable HitResult hit, Runnable action) {
        call(ship, hit, () -> {
            action.run();
            return null;
        });
    }
}
