package dev.projectneutron.ships.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.projectneutron.ships.ShipPlayer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Vanilla also moves the server's copy of a player and then puts it back. For a rider that happens in the thin air of the
 * world, which clears "on the ground" and with it slows mining down five times.
 */
@Mixin(Player.class)
abstract class RiderTravelMixin {
    @WrapMethod(method = "travel")
    private void neutron$standOnDeck(Vec3 input, Operation<Void> original) {
        if (!((Object) this instanceof ServerPlayer player) || !ShipPlayer.isRiding(player)) {
            original.call(input);
        }
    }
}
