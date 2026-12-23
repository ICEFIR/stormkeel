package dev.projectneutron.ships.mixin;

import dev.projectneutron.ships.ServerShip;
import dev.projectneutron.ships.ShipFrame;
import dev.projectneutron.ships.ShipNetwork;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** A reply sent while a player acts aboard is about the ship: put it in the ship's envelope. */
@Mixin(ServerCommonPacketListenerImpl.class)
abstract class ServerCommonPacketListenerImplMixin {
    @ModifyVariable(
        method = "send(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketSendListener;)V",
        at = @At("HEAD"), argsOnly = true
    )
    private Packet<?> neutron$addressToShip(Packet<?> packet) {
        if (!((Object) this instanceof ServerGamePacketListenerImpl listener)) {
            return packet;
        }
        ServerShip ship = ShipFrame.current(listener.player);
        if (ship == null || packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof ShipNetwork.ToClient) {
            return packet;
        }
        return new ClientboundCustomPayloadPacket(new ShipNetwork.ToClient(ship.id, packet));
    }
}
