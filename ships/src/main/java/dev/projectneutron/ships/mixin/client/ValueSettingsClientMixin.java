package dev.projectneutron.ships.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsClient;
import dev.projectneutron.ships.client.ClientShips;
import org.spongepowered.asm.mixin.Mixin;

/** Holding right click on a value box (motor speed, filters) re-checks the crosshair target every tick. */
@Mixin(value = ValueSettingsClient.class, remap = false)
abstract class ValueSettingsClientMixin {
    @WrapMethod(method = "tick")
    private void neutron$tickAimed(Operation<Void> original) {
        ClientShips.aimed(original::call);
    }
}
