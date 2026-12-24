package dev.projectneutron.ships.mixin;

import dev.projectneutron.ships.ShipChunks;
import dev.projectneutron.ships.ShipHostLevel;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** What is further from a ship than {@link ShipChunks} needs is not there at all. */
@Mixin(ChunkMap.class)
abstract class ChunkRingMixin {
    @Shadow
    @Final
    ServerLevel level;

    @ModifyVariable(method = "updateChunkScheduling", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private int neutron$noWideRing(int wanted) {
        return level instanceof ShipHostLevel ? ShipChunks.level(wanted) : wanted;
    }
}
