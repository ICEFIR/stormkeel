package dev.projectneutron.ships.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.projectneutron.ships.client.ClientShips;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Client twin of LivingEntityMixin: a brush used on a ship block keeps looking at the ship. */
@Mixin(LivingEntity.class)
abstract class LocalUseMixin {
    @Inject(method = "startUsingItem", at = @At("HEAD"))
    private void neutron$rememberShip(InteractionHand hand, CallbackInfo ci) {
        if ((Object) this instanceof LocalPlayer player && !player.isUsingItem()) {
            ClientShips.startUsing();
        }
    }

    @WrapMethod(method = "updatingUsingItem")
    private void neutron$useAboard(Operation<Void> original) {
        if ((Object) this instanceof LocalPlayer) {
            ClientShips.whileUsing(original::call);
        } else {
            original.call();
        }
    }

    @WrapMethod(method = "releaseUsingItem")
    private void neutron$releaseAboard(Operation<Void> original) {
        if ((Object) this instanceof LocalPlayer) {
            ClientShips.whileUsing(original::call);
        } else {
            original.call();
        }
    }
}
