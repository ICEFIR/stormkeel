package dev.projectneutron.ships.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.projectneutron.ships.ShipChunks;
import net.minecraft.server.level.ChunkGenerationTask;
import net.minecraft.server.level.GeneratingChunkMap;
import net.minecraft.world.level.chunk.status.ChunkPyramid;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Chunks of the level that holds the ships are made by {@link ShipChunks its own steps}. */
@Mixin(ChunkGenerationTask.class)
abstract class ChunkGenerationTaskMixin {
    private static final String USUAL = "Lnet/minecraft/world/level/chunk/status/ChunkPyramid;GENERATION_PYRAMID:Lnet/minecraft/world/level/chunk/status/ChunkPyramid;";

    @Shadow
    @Final
    private GeneratingChunkMap chunkMap;

    @ModifyExpressionValue(method = "create", at = @At(value = "FIELD", target = USUAL))
    private static ChunkPyramid neutron$around(ChunkPyramid usual, @Local(argsOnly = true) GeneratingChunkMap chunks) {
        return ShipChunks.stepsFor(chunks, usual);
    }

    @ModifyExpressionValue(method = {"getRadiusForLayer", "scheduleChunkInLayer"}, at = @At(value = "FIELD", target = USUAL), require = 2)
    private ChunkPyramid neutron$steps(ChunkPyramid usual) {
        return ShipChunks.stepsFor(chunkMap, usual);
    }
}
