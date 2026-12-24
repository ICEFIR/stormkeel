package dev.projectneutron.neutron.client.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.projectneutron.neutron.client.look.OwnShader;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Our light comes from a tilted path, and the sun, the moon and the stars have to stand where it comes from, in front of our own sky. NeoForge can only replace the whole sky. */
@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
    @Shadow
    private ClientLevel level;

    // The first time of day here is for the glow of the sunset, the second turns the sky: the game's dome is drawn, sun and stars are not.
    @Inject(method = "renderSky", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;getTimeOfDay(F)F", ordinal = 1))
    private void neutron$ownSky(Matrix4f view, Matrix4f lens, float partial, Camera camera, boolean isFoggy, Runnable fog, CallbackInfo info, @Local PoseStack sky) {
        OwnShader.paintSky(level, camera, view, lens, partial, false);
        OwnShader.tilt(sky, level, partial);
    }

    // The game asks this right after the stars.
    @Inject(method = "renderSky", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel$ClientLevelData;getHorizonHeight(Lnet/minecraft/world/level/LevelHeightAccessor;)D"))
    private void neutron$hidesWhatHasSet(Matrix4f view, Matrix4f lens, float partial, Camera camera, boolean isFoggy, Runnable fog, CallbackInfo info) {
        OwnShader.paintSky(level, camera, view, lens, partial, true);
    }
}
