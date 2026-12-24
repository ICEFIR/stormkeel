package dev.projectneutron.neutron.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.projectneutron.neutron.module.MachinePeople;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Nobody stands up into a part of a machine, as nobody stands up into a block. */
@Mixin(Player.class)
abstract class PlayerMixin {
    @ModifyReturnValue(method = "canPlayerFitWithinBlocksAndEntitiesWhen", at = @At("RETURN"))
    private boolean neutron$underAMachine(boolean fits, Pose pose) {
        Player player = (Player) (Object) this;
        return fits && !MachinePeople.over(player, player.getDimensions(pose).height());
    }
}
