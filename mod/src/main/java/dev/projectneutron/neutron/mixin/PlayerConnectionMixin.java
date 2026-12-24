package dev.projectneutron.neutron.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.projectneutron.neutron.net.Delay;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** See {@link Delay}. */
@Mixin(ServerCommonPacketListenerImpl.class)
abstract class PlayerConnectionMixin {
    @Unique
    private int neutron$measured;

    @WrapOperation(method = "handleKeepAlive", at = @At(value = "FIELD", target = "Lnet/minecraft/server/network/ServerCommonPacketListenerImpl;latency:I", opcode = Opcodes.PUTFIELD))
    private void neutron$knowItSooner(ServerCommonPacketListenerImpl connection, int games, Operation<Void> put) {
        put.call(connection, Delay.after(neutron$measured, connection.latency(), games));
        neutron$measured = Math.min(neutron$measured + 1, Delay.GAMES);
    }
}
