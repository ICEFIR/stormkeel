package dev.projectneutron.neutron.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.projectneutron.neutron.module.MachineRiders;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Whoever is drawn on their part is looked for there at the rim of the screen, too. */
@Mixin(EntityRenderer.class)
abstract class EntityRendererMixin {
    @ModifyExpressionValue(method = "shouldRender", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getBoundingBoxForCulling()Lnet/minecraft/world/phys/AABB;", ordinal = 0))
    private AABB neutron$onTheirPart(AABB box, @Local(argsOnly = true) Entity one) {
        return box.minmax(box.move(MachineRiders.off(one, 1)));
    }
}
