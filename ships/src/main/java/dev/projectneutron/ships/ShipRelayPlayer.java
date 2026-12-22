package dev.projectneutron.ships;

import com.mojang.authlib.GameProfile;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.neoforged.neoforge.common.util.FakePlayer;
import org.jetbrains.annotations.Nullable;

/**
 * The only "player" the host level's chunks are tracked by. Whatever vanilla, NeoForge or Create broadcasts to a host
 * chunk reaches this connection, which forwards it to the real players near the ship.
 */
final class ShipRelayPlayer extends FakePlayer {
    /** While an entity is introduced to the relay itself. The players are introduced one by one, see {@link ShipFeed}. */
    boolean deaf;

    ShipRelayPlayer(ServerShip ship) {
        super(ship.host, new GameProfile(UUID.nameUUIDFromBytes(("ship-relay-" + ship.id).getBytes(StandardCharsets.UTF_8)), "[ShipRelay]"));
        // The base constructor stores the new listener in this.connection.
        new ServerGamePacketListenerImpl(
            ship.host.getServer(), new Connection(PacketFlow.SERVERBOUND), this, CommonListenerCookie.createInitial(getGameProfile(), false)
        ) {
            @Override
            public void tick() {}

            @Override
            public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
                if (deaf) {
                    return;
                }
                if (packet instanceof ClientboundBundlePacket bundle) {
                    bundle.subPackets().forEach(part -> ship.broadcast(part, null)); // A bundle cannot travel inside the envelope.
                } else {
                    ship.broadcast(packet, null);
                }
            }
        };
    }
}
