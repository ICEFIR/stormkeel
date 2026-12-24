package dev.projectneutron.neutron.mixin;

import dev.projectneutron.neutron.net.Delay;
import net.minecraft.Util;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hears how long a player's answers take, and changes nothing for the game. */
@Mixin(ServerCommonPacketListenerImpl.class)
abstract class PlayerConnectionMixin implements Delay.Kept {
    @Shadow
    private long keepAliveTime;
    @Unique
    private volatile Delay neutron$delay = Delay.UNKNOWN;   // answers come in the network's own thread

    @Inject(method = "handleKeepAlive", at = @At(value = "FIELD", target = "Lnet/minecraft/server/network/ServerCommonPacketListenerImpl;latency:I", opcode = Opcodes.PUTFIELD))
    private void neutron$answered(ServerboundKeepAlivePacket packet, CallbackInfo info) {
        neutron$delay = neutron$delay.and((int) (Util.getMillis() - keepAliveTime));
    }

    @Override
    public Delay neutron$delay() {
        return neutron$delay;
    }
}
