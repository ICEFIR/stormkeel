package dev.projectneutron.neutron.mixin;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Every save of the server goes through here: by itself, by command, when a player pauses, and when it stops. */
@Mixin(MinecraftServer.class)
abstract class MinecraftServerMixin {
    @Inject(method = "saveAllChunks", at = @At("HEAD"))
    private void neutron$clearLostShips(boolean quiet, boolean flush, boolean forced, CallbackInfoReturnable<Boolean> back) {
        ((MinecraftServer) (Object) this).getAllLevels().forEach(SubLevelAdapter::clearLostShips);
    }
}
