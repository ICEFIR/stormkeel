package dev.projectneutron.neutron.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.projectneutron.neutron.module.MachinePeople;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The parts of machines are solid for whoever walks. */
@Mixin(Entity.class)
abstract class EntityMixin {
    @WrapOperation(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;collide(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 neutron$machines(Entity self, Vec3 way, Operation<Vec3> blocks) {
        return MachinePeople.walk(self, way, to -> blocks.call(self, to));
    }
}
