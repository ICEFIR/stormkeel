package dev.projectneutron.neutron.mixin;

import dev.projectneutron.neutron.net.Delay;
import net.minecraft.Util;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hears how long a player's answer took, and changes nothing. See {@link Delay}. */
@Mixin(ServerCommonPacketListenerImpl.class)
abstract class PlayerConnectionMixin {
    @Shadow
    private long keepAliveTime;

    @Inject(method = "handleKeepAlive", at = @At(value = "FIELD", target = "Lnet/minecraft/server/network/ServerCommonPacketListenerImpl;latency:I", opcode = Opcodes.PUTFIELD))
    private void neutron$answered(ServerboundKeepAlivePacket packet, CallbackInfo info) {
        Delay.answered((ServerCommonPacketListenerImpl) (Object) this, (int) (Util.getMillis() - keepAliveTime));
    }
}
