package dev.projectneutron.neutron.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.projectneutron.neutron.module.MachinePeople;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

/** The parts of machines are solid for whoever walks. Not at the call in `move`: Sable has that one, and must ask only once. */
@Mixin(Entity.class)
abstract class EntityMixin {
    @WrapMethod(method = "collide")
    private Vec3 neutron$machines(Vec3 way, Operation<Vec3> blocks) {
        return MachinePeople.walk((Entity) (Object) this, way, blocks::call);
    }
}
