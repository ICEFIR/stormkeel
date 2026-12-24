package dev.projectneutron.neutron.client.mixin;

import dev.projectneutron.neutron.module.MachineRiders;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * The game lets legs run by how far somebody gets in the world. Whoever is carried by a part of a machine stands still. It is asked here, where the
 * way arrives, and not where the game reckons it: there another mod puts in its own, for those who stand on a ship.
 */
@Mixin(LivingEntity.class)
abstract class LivingEntityMixin {
    @ModifyVariable(method = "updateWalkAnimation", at = @At("HEAD"), argsOnly = true)
    private float neutron$onTheirOwnLegs(float way) {
        return MachineRiders.stride((LivingEntity) (Object) this, way);
    }
}
