package dev.projectneutron.ships.mixin.client;

import dev.projectneutron.ships.client.ClientShips;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Addresses block actions made aboard, or from a ship block's screen, to the ship. */
@Mixin(ClientCommonPacketListenerImpl.class)
abstract class ClientCommonPacketListenerImplMixin {
    @ModifyVariable(method = "send(Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"), argsOnly = true)
    private Packet<?> neutron$addressToShip(Packet<?> packet) {
        return ClientShips.address(packet);
    }
}
