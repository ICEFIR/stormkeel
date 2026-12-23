package dev.projectneutron.ships.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.projectneutron.ships.ShipPlayer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Keeps a ship block's menu open: its reach check, and nothing else, measures from the player's place aboard. */
@Mixin({Player.class, ServerPlayer.class})
abstract class PlayerMenuMixin {
    @WrapOperation(
        method = "tick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;stillValid(Lnet/minecraft/world/entity/player/Player;)Z")
    )
    private boolean neutron$checkAboard(AbstractContainerMenu menu, Player player, Operation<Boolean> original) {
        return player instanceof ServerPlayer owner
            ? ShipPlayer.isMenuValid(owner, menu, () -> original.call(menu, player))
            : original.call(menu, player);
    }
}
