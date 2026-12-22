package dev.projectneutron.ships.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.projectneutron.ships.client.ClientShips;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;

/** Addresses block actions made aboard, or from a ship block's screen, to the ship. Those for a ship that is gone end here. */
@Mixin(ClientCommonPacketListenerImpl.class)
abstract class ClientCommonPacketListenerImplMixin {
    @WrapMethod(method = "send(Lnet/minecraft/network/protocol/Packet;)V")
    private void neutron$addressToShip(Packet<?> packet, Operation<Void> original) {
        Packet<?> addressed = ClientShips.address(packet);
        if (addressed != null) {
            original.call(addressed);
        }
    }
}
