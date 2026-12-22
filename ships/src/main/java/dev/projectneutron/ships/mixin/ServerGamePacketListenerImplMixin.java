package dev.projectneutron.ships.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.projectneutron.ships.ShipPlayer;
import java.util.Set;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.MerchantMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Where vanilla decides where a player is, a rider's place on the deck comes first. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerGamePacketListenerImplMixin {
    @Shadow
    public ServerPlayer player;

    @WrapMethod(method = "handleMovePlayer")
    private void neutron$turnRider(ServerboundMovePlayerPacket packet, Operation<Void> original) {
        if (!player.server.isSameThread()
            || !ShipPlayer.turnRider(player, packet.getYRot(player.getYRot()), packet.getXRot(player.getXRot()))) {
            original.call(packet);
        }
    }

    @WrapMethod(method = "teleport(DDDFFLjava/util/Set;)V")
    private void neutron$endRide(double x, double y, double z, float yaw, float pitch, Set<RelativeMovement> relative, Operation<Void> original) {
        if (!ShipPlayer.teleported(player, x, y, z)) {
            original.call(x, y, z, yaw, pitch, relative);
        }
    }

    @WrapOperation(
        method = {"handleContainerClick", "handlePlaceRecipe", "handleContainerButtonClick", "handleSetBeaconPacket"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;stillValid(Lnet/minecraft/world/entity/player/Player;)Z")
    )
    private boolean neutron$checkAboard(AbstractContainerMenu menu, Player user, Operation<Boolean> original) {
        return ShipPlayer.isMenuValid(player, menu, () -> original.call(menu, user));
    }

    @WrapOperation(
        method = "handleSelectTrade",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/MerchantMenu;stillValid(Lnet/minecraft/world/entity/player/Player;)Z")
    )
    private boolean neutron$checkTradeAboard(MerchantMenu menu, Player user, Operation<Boolean> original) {
        return ShipPlayer.isMenuValid(player, menu, () -> original.call(menu, user));
    }

    @WrapOperation(
        method = "handleRenameItem",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/AnvilMenu;stillValid(Lnet/minecraft/world/entity/player/Player;)Z")
    )
    private boolean neutron$checkAnvilAboard(AnvilMenu menu, Player user, Operation<Boolean> original) {
        return ShipPlayer.isMenuValid(player, menu, () -> original.call(menu, user));
    }
}
