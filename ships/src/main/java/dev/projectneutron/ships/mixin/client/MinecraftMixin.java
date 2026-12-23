package dev.projectneutron.ships.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.projectneutron.ships.client.ClientShips;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;

/** Left, right and middle click act on the ship block under the crosshair. */
@Mixin(Minecraft.class)
abstract class MinecraftMixin {
    @WrapMethod(method = "startAttack")
    private boolean neutron$attack(Operation<Boolean> original) {
        return ClientShips.mine(original::call);
    }

    @WrapMethod(method = "continueAttack")
    private void neutron$keepAttacking(boolean leftClick, Operation<Void> original) {
        ClientShips.mine(() -> original.call(leftClick));
    }

    @WrapMethod(method = "startUseItem")
    private void neutron$use(Operation<Void> original) {
        ClientShips.aimed(original::call);
    }

    @WrapMethod(method = "pickBlock")
    private void neutron$pickBlock(Operation<Void> original) {
        ClientShips.aimed(original::call);
    }
}
