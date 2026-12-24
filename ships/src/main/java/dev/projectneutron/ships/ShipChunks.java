package dev.projectneutron.ships;

import dev.projectneutron.ships.mixin.ChunkMapAccessor;
import java.util.EnumSet;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.GeneratingChunkMap;
import net.minecraft.world.level.chunk.status.ChunkPyramid;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * How the chunks of the {@link ShipHostLevel} come to be. For a finished chunk Minecraft begins all others within eleven, for structures
 * and trees that reach over, and keeps them as long as that one: hundreds round each ship. Nothing grows in an empty level, so here a chunk needs no
 * more than its direct neighbours, for the light.
 */
public final class ShipChunks {
    private static final int RING = 1;
    private static final int OUTERMOST = 33 + RING; // A finished chunk has the level 33, and each step further out one more.

    private static final ChunkPyramid PYRAMID = new ChunkPyramid.Builder()
        .step(ChunkStatus.EMPTY, step -> step)
        .step(ChunkStatus.STRUCTURE_STARTS, step -> step)
        .step(ChunkStatus.STRUCTURE_REFERENCES, step -> step)
        .step(ChunkStatus.BIOMES, step -> step.setTask(ChunkPyramid.GENERATION_PYRAMID.getStepTo(ChunkStatus.BIOMES).task()))
        .step(ChunkStatus.NOISE, step -> step)
        .step(ChunkStatus.SURFACE, step -> step)
        .step(ChunkStatus.CARVERS, step -> step)
        .step(ChunkStatus.FEATURES, step -> step.setTask((context, same, around, chunk) -> {
            Heightmap.primeHeightmaps(chunk, EnumSet.of(
                Heightmap.Types.MOTION_BLOCKING, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Heightmap.Types.OCEAN_FLOOR, Heightmap.Types.WORLD_SURFACE
            ));
            return CompletableFuture.completedFuture(chunk);
        }))
        .step(ChunkStatus.INITIALIZE_LIGHT, step -> step.setTask(ChunkPyramid.GENERATION_PYRAMID.getStepTo(ChunkStatus.INITIALIZE_LIGHT).task()))
        .step(ChunkStatus.LIGHT, step -> step.addRequirement(ChunkStatus.INITIALIZE_LIGHT, RING)
            .setTask(ChunkPyramid.GENERATION_PYRAMID.getStepTo(ChunkStatus.LIGHT).task()))
        .step(ChunkStatus.SPAWN, step -> step)
        .step(ChunkStatus.FULL, step -> step.setTask(ChunkPyramid.GENERATION_PYRAMID.getStepTo(ChunkStatus.FULL).task()))
        .build();

    private ShipChunks() {}

    /** The steps by which a new chunk is made, for this map of chunks. */
    public static ChunkPyramid stepsFor(GeneratingChunkMap chunks, ChunkPyramid usual) {
        return ((ChunkMapAccessor) chunks).neutron$level() instanceof ShipHostLevel ? PYRAMID : usual;
    }

    /** The level that a chunk of the ships gets: as good as none beyond the ring. */
    public static int level(int wanted) {
        return wanted > OUTERMOST ? ChunkLevel.MAX_LEVEL + 1 : wanted;
    }
}
