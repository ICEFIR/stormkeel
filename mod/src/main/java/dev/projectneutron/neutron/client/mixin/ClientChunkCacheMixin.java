package dev.projectneutron.neutron.client.mixin;

import dev.projectneutron.neutron.client.look.OwnShader;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The game tells its own pictures of the land here where light has changed, and there is no event for it. */
@Mixin(ClientChunkCache.class)
abstract class ClientChunkCacheMixin {
    @Inject(method = "onLightUpdate", at = @At("TAIL"))
    private void neutron$tellsOurLamps(LightLayer kind, SectionPos part, CallbackInfo info) {
        OwnShader.onLightChanged(part.x(), part.y(), part.z());
    }
}
