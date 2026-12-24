package dev.projectneutron.neutron.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.projectneutron.neutron.module.MachinePeople;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Both the picture and what the crosshair points at ask here. */
@Mixin(LocalPlayer.class)
abstract class LocalPlayerMixin {
    @ModifyReturnValue(method = "getViewYRot", at = @At("RETURN"))
    private float neutron$turnsWithAMachine(float yaw, float partial) {
        LocalPlayer player = (LocalPlayer) (Object) this;
        return player.isPassenger() ? yaw : yaw - MachinePeople.yetToTurn(player, partial);
    }
}
