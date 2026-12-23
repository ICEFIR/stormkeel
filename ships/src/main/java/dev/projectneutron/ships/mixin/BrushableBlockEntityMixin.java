package dev.projectneutron.ships.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.projectneutron.ships.ShipHostLevel;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import org.spongepowered.asm.mixin.Mixin;

/** A brush goes on for seconds and works on whatever it meets by then. Vanilla asks for permission only where it began. */
@Mixin(BrushableBlockEntity.class)
abstract class BrushableBlockEntityMixin {
    @WrapMethod(method = "brush")
    private boolean neutron$askEveryTime(long time, Player player, Direction side, Operation<Boolean> original) {
        BrushableBlockEntity brushed = (BrushableBlockEntity) (Object) this;
        boolean allowed = !(brushed.getLevel() instanceof ShipHostLevel host) || host.mayInteract(player, brushed.getBlockPos());
        return allowed && original.call(time, player, side);
    }
}
