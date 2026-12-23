package dev.projectneutron.ships.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.projectneutron.ships.client.ClientShips;
import dev.projectneutron.ships.client.ShipClientLevel;
import java.util.UUID;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import org.spongepowered.asm.mixin.Mixin;

/** The screen for writing on a sign asks this every tick and closes itself. The one who writes is always the player here. */
@Mixin(SignBlockEntity.class)
abstract class SignBlockEntityClientMixin {
    @WrapMethod(method = "playerIsTooFarAwayToEdit")
    private boolean neutron$measureAboard(UUID writer, Operation<Boolean> original) {
        SignBlockEntity sign = (SignBlockEntity) (Object) this;
        return sign.getLevel() instanceof ShipClientLevel level ? !ClientShips.reaches(level, sign.getBlockPos(), 4) : original.call(writer);
    }
}
