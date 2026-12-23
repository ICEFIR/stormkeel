package dev.projectneutron.ships.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.projectneutron.ships.ServerShips;
import dev.projectneutron.ships.ShipHostLevel;
import java.util.UUID;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import org.spongepowered.asm.mixin.Mixin;

/** Each tick a sign looks for its writer in its own level and gives them up if they are not there. On a ship they stand in the world. */
@Mixin(SignBlockEntity.class)
abstract class SignBlockEntityMixin {
    @WrapMethod(method = "playerIsTooFarAwayToEdit")
    private boolean neutron$findWriter(UUID writer, Operation<Boolean> original) {
        SignBlockEntity sign = (SignBlockEntity) (Object) this;
        return sign.getLevel() instanceof ShipHostLevel ? !ServerShips.get().mayWrite(writer, sign.getBlockPos()) : original.call(writer);
    }
}
