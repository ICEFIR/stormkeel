package dev.projectneutron.ships.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.projectneutron.ships.ShipHostLevel;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** There is no half-made chunk to be had among the ships, see {@link dev.projectneutron.ships.ShipChunks}. Whoever wants one made gets it whole. */
@Mixin(ServerChunkCache.class)
abstract class ChunkRequestMixin {
    @Shadow
    @Final
    ServerLevel level;

    @ModifyVariable(method = "getChunkFutureMainThread", at = @At("HEAD"), argsOnly = true)
    private ChunkStatus neutron$whole(ChunkStatus wanted, @Local(argsOnly = true) boolean make) {
        return make && level instanceof ShipHostLevel ? ChunkStatus.FULL : wanted;
    }
}
