package dev.projectneutron.neutron.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.projectneutron.neutron.module.MachineRiders;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Draws whoever rides on a machine on their part. The game has its own way to draw somebody beside their place, for those who sneak. */
@Mixin(EntityRenderDispatcher.class)
abstract class EntityRenderDispatcherMixin {
    @ModifyExpressionValue(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/EntityRenderer;getRenderOffset(Lnet/minecraft/world/entity/Entity;F)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 neutron$onTheirPart(Vec3 offset, @Local(argsOnly = true) Entity one, @Local(argsOnly = true, ordinal = 1) float partial) {
        return offset.add(MachineRiders.off(one, partial));
    }
}
