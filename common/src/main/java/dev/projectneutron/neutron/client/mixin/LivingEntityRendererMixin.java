package dev.projectneutron.neutron.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.projectneutron.neutron.compat.Surroundings;
import dev.projectneutron.neutron.dwarven.BunkBedBlock;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The game lays every sleeper on a bed of its own height; in our low beds they are drawn that much lower, so that nobody hovers.
 * That happens where the renderer has just laid them along the bed: within its own pose, and along the bed's own upright, also when the bed is on a ship that leans.
 */
@Mixin(LivingEntityRenderer.class)
abstract class LivingEntityRendererMixin {
    @Inject(method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;getScale()F"))
    private void neutron$intoTheLowBed(LivingEntity one, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light, CallbackInfo info) {
        if (one.getSleepingPos().filter(at -> Surroundings.state(one.level(), at, at).getBlock() instanceof BunkBedBlock).isPresent()) {
            pose.translate(0, -BunkBedBlock.LOWER, 0);
        }
    }
}
