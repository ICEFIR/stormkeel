package dev.projectneutron.neutron.client.mixin;

import dev.projectneutron.neutron.module.MachineRiders;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** The server hears where on somebody a click was, as on an armour stand, and not where in the world. */
@Mixin(MultiPlayerGameMode.class)
abstract class MultiPlayerGameModeMixin {
    @ModifyVariable(method = "interactAt", at = @At("HEAD"), argsOnly = true)
    private EntityHitResult neutron$onThem(EntityHitResult hit) {
        return MachineRiders.onThem(hit);
    }
}
