package dev.projectneutron.ships.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.projectneutron.ships.client.ShipRiding;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

/** Moves the local player in the ship's level while they are aboard. */
@Mixin(Player.class)
abstract class PlayerTravelMixin {
    @WrapMethod(method = "travel")
    private void neutron$travelOnDeck(Vec3 input, Operation<Void> original) {
        if ((Object) this instanceof LocalPlayer player) {
            ShipRiding.travel(player, () -> original.call(input));
        } else {
            original.call(input);
        }
    }
}
