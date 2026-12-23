package dev.projectneutron.ships.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.projectneutron.ships.ShipPlayer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** An item that is used over time keeps working in the level where its use began. */
@Mixin(LivingEntity.class)
abstract class LivingEntityMixin {
    @Inject(method = "startUsingItem", at = @At("HEAD"))
    private void neutron$rememberShip(InteractionHand hand, CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayer player && !player.isUsingItem()) {
            ShipPlayer.startUsing(player);
        }
    }

    @WrapMethod(method = "updatingUsingItem")
    private void neutron$useAboard(Operation<Void> original) {
        if ((Object) this instanceof ServerPlayer player) {
            ShipPlayer.whileUsing(player, original::call);
        } else {
            original.call();
        }
    }

    @WrapMethod(method = "releaseUsingItem")
    private void neutron$releaseAboard(Operation<Void> original) {
        if ((Object) this instanceof ServerPlayer player) {
            ShipPlayer.whileUsing(player, original::call);
        } else {
            original.call();
        }
    }
}
