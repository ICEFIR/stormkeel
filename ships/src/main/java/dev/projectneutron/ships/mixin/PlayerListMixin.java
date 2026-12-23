package dev.projectneutron.ships.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.projectneutron.ships.ShipPlayer;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The one way into a level that asks nobody: the dimension in a player's own save. */
@Mixin(PlayerList.class)
abstract class PlayerListMixin {
    @WrapOperation(
        method = "placeNewPlayer",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;load(Lnet/minecraft/server/level/ServerPlayer;)Ljava/util/Optional;")
    )
    private Optional<CompoundTag> neutron$admit(PlayerList list, ServerPlayer player, Operation<Optional<CompoundTag>> original) {
        return original.call(list, player).map(saved -> ShipPlayer.admit(player, saved));
    }
}
