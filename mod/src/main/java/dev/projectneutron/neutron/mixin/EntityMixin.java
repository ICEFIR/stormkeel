package dev.projectneutron.neutron.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.projectneutron.neutron.module.MachinePeople;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * The parts of machines are solid for whoever walks. Not at the call in `move`: Sable has that one, and must ask only once. The game itself
 * asks from `move` alone; any other call is a ship that takes somebody along, and then its parts go with them and are in nobody's way. Who
 * stands on a part has gone along with it already, and nobody is taken twice.
 */
@Mixin(Entity.class)
abstract class EntityMixin {
    @Unique
    private boolean neutron$ownStep;

    @WrapMethod(method = "move")
    private void neutron$ownStep(MoverType type, Vec3 way, Operation<Void> move) {
        boolean before = neutron$ownStep;
        neutron$ownStep = true;
        try {
            move.call(type, way);
        } finally {
            neutron$ownStep = before;
        }
    }

    @WrapMethod(method = "collide")
    private Vec3 neutron$machines(Vec3 way, Operation<Vec3> blocks) {
        return neutron$ownStep ? MachinePeople.walk((Entity) (Object) this, way, blocks::call) : MachinePeople.taken((Entity) (Object) this) ? Vec3.ZERO : blocks.call(way);
    }
}
