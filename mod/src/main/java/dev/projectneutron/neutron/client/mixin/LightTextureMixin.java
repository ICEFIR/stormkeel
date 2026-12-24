package dev.projectneutron.neutron.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.projectneutron.neutron.client.look.LampLight;
import dev.projectneutron.neutron.client.look.OwnShader;
import net.minecraft.client.renderer.LightTexture;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The table of the game's light, made anew in every tick. Only here lamps and daylight are still apart from each other and from what they fall on. */
@Mixin(LightTexture.class)
abstract class LightTextureMixin {
    @WrapOperation(method = "updateLightTexture", at = @At(value = "INVOKE", target = "Lorg/joml/Vector3f;set(FFF)Lorg/joml/Vector3f;"))
    private Vector3f neutron$whiteStaysWhite(Vector3f light, float red, float green, float blue, Operation<Vector3f> game) {
        return OwnShader.lightsLamps() ? LampLight.lamp(light, red) : game.call(light, red, green, blue);
    }

    @WrapOperation(method = "updateLightTexture", at = @At(value = "INVOKE", target = "Lorg/joml/Vector3f;mul(F)Lorg/joml/Vector3f;", ordinal = 0))
    private Vector3f neutron$daylightInARoom(Vector3f sky, float share, Operation<Vector3f> game) {
        return game.call(sky, OwnShader.lightsLamps() ? LampLight.daylight(share, OwnShader.indoors()) : share);
    }
}
