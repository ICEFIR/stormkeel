package dev.projectneutron.ships.mixin.client;

import dev.projectneutron.ships.client.ClientShips;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Lets the crosshair find ship blocks. */
@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
    @Inject(method = "pick(F)V", at = @At("TAIL"))
    private void neutron$pickShip(float partialTick, CallbackInfo ci) {
        ClientShips.pick(partialTick);
    }
}
