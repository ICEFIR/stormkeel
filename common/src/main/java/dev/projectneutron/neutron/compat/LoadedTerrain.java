package dev.projectneutron.neutron.compat;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * The terrain of a level as far as it is loaded, for whatever looks far: aiming and shells. Nothing asked here loads a
 * chunk, not even the shape of a block that depends on its neighbours; what is not loaded looks like {@code void_air}. Blocks
 * of ships are not in it. Use it at once and only within one tick.
 */
public final class LoadedTerrain implements BlockGetter {
    /** Is told of each block with a shape that a straight way meets, in the order in which it meets them. */
    @FunctionalInterface
    public interface Visitor {
        /**
         * @param share of the way after which it is met
         * @return whether to go on
         */
        boolean meets(BlockPos pos, BlockState state, BlockHitResult hit, double share);
    }

    private final ServerLevel level;
    private @Nullable LevelChunk chunk;
    private int chunkX;
    private int chunkZ;
    private boolean asked;
    private int walked;

    public LoadedTerrain(ServerLevel level) {
        this.level = level;
    }

    private @Nullable LevelChunk chunkAt(int x, int z) {
        int atX = SectionPos.blockToSectionCoord(x);
        int atZ = SectionPos.blockToSectionCoord(z);
        if (!asked || atX != chunkX || atZ != chunkZ) {
            asked = true;
            chunkX = atX;
            chunkZ = atZ;
            chunk = level.getChunkSource().getChunkNow(atX, atZ);
        }
        return chunk;
    }

    /** Through how many blocks all ways have led so far, air included. */
    public int walked() {
        return walked;
    }

    /**
     * Looks along a straight way.
     *
     * @return the share of it after which the loaded world ends, or 1 if it does not
     */
    public double look(Vec3 from, Vec3 to, Visitor visitor) {
        double length = to.distanceTo(from);
        double[] end = {1.0};
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        VoxelWalk.walk(from, to, (x, y, z, share) -> {
            walked++;
            LevelChunk here = chunkAt(x, z);
            if (here == null || y < level.getMinBuildHeight()) {
                end[0] = share;
                return false;
            }
            BlockState state = here.getBlockState(at.set(x, y, z));
            if (state.isAir()) {
                return true;
            }
            VoxelShape shape = state.getCollisionShape(this, at);
            BlockHitResult hit = shape.isEmpty() ? null : shape.clip(from, to, at);
            return hit == null || visitor.meets(at.immutable(), state, hit, Math.clamp(hit.getLocation().distanceTo(from) / length, 0.0, 1.0));
        });
        return end[0];
    }

    @Override
    public BlockState getBlockState(BlockPos pos) {
        LevelChunk here = chunkAt(pos.getX(), pos.getZ());
        return here == null ? Blocks.VOID_AIR.defaultBlockState() : here.getBlockState(pos);
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        LevelChunk here = chunkAt(pos.getX(), pos.getZ());
        return here == null ? Fluids.EMPTY.defaultFluidState() : here.getFluidState(pos);
    }

    @Override
    public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
        LevelChunk here = chunkAt(pos.getX(), pos.getZ());
        return here == null ? null : here.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
    }

    @Override
    public int getHeight() {
        return level.getHeight();
    }

    @Override
    public int getMinBuildHeight() {
        return level.getMinBuildHeight();
    }
}
