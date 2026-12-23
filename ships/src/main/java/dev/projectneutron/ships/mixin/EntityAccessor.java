package dev.projectneutron.ships.mixin;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Entity.class)
public interface EntityAccessor {
    /** What vanilla does to the one that stays behind: gone, without dropping anything, and without what the copy now holds. */
    @Invoker("removeAfterChangingDimensions")
    void neutron$leaveLevel();
}
