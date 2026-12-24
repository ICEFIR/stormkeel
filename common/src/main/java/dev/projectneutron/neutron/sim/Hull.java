package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.compat.VoxelWalk;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.HashSet;
import java.util.Set;
import org.jetbrains.annotations.Nullable;

/**
 * A ship as a round meets her in this tick.
 *
 * @param space the number that Rust knows her by
 */
record Hull(Ships.Ship ship, ShipMotion motion, int space) {
    @FunctionalInterface
    interface Visitor {
        /**
         * @param side  of the block that is met, along the axes of the world
         * @param share of the whole way
         * @return whether to go on
         */
        boolean meets(BlockPos pos, BlockState state, Vec3 side, double share);
    }

    static Hull of(Ships.Ship ship, int space) {
        return new Hull(ship, new ShipMotion(ship.before(), ship.now()), space);
    }

    ServerLevel host() {
        return ship.host();
    }

    /**
     * What a round may see of her: her own blocks and nothing else. She is loaded as a whole or not at all, so nothing is loaded for
     * this; a block that asks for one beside her, or for a keeper far away, finds air.
     */
    BlockGetter view() {
        ServerLevel host = host();
        return new BlockGetter() {
            @Override
            public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
                return ship.contains(pos) ? host.getBlockEntity(pos) : null;
            }

            @Override
            public BlockState getBlockState(BlockPos pos) {
                return ship.contains(pos) ? host.getBlockState(pos) : Blocks.AIR.defaultBlockState();
            }

            @Override
            public FluidState getFluidState(BlockPos pos) {
                return getBlockState(pos).getFluidState();
            }

            @Override
            public int getHeight() {
                return host.getHeight();
            }

            @Override
            public int getMinBuildHeight() {
                return host.getMinBuildHeight();
            }
        };
    }

    /** Where the middle of a block is in the world. */
    Vec3 middleOf(BlockPos pos, double time) {
        return motion.worldAt(Vec3.atCenterOf(pos), time);
    }

    /**
     * Looks along a straight way through the world, which bends as seen from a ship that turns: there it is cut into short straight
     * pieces.
     *
     * @param view from {@link #view}
     * @return through how many of her cells it went
     */
    int look(Vec3 from, Vec3 to, BlockGetter view, Visitor visitor) {
        int pieces = motion.pieces(from, to);
        Set<BlockPos> met = new HashSet<>();
        int[] walked = new int[1];
        boolean[] goesOn = {true};
        Vec3 start = motion.onShipAt(from, 0.0);
        for (int i = 0; i < pieces && goesOn[0]; i++) {
            Vec3 begin = start;
            Vec3 end = motion.onShipAt(from.lerp(to, (i + 1.0) / pieces), (i + 1.0) / pieces);
            double length = end.distanceTo(begin);
            double done = i;
            BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
            VoxelWalk.walk(begin, end, (x, y, z, entered) -> {
                if (!ship.contains(at.set(x, y, z))) {
                    return true;
                }
                walked[0]++;
                BlockState state = view.getBlockState(at);
                VoxelShape shape = state.isAir() ? null : state.getCollisionShape(view, at);
                BlockHitResult hit = shape == null || shape.isEmpty() ? null : shape.clip(begin, end, at);
                if (hit == null || !met.add(at.immutable())) {
                    return true; // or it was met at the end of the piece before
                }
                double share = (done + (length == 0.0 ? 0.0 : Math.clamp(hit.getLocation().distanceTo(begin) / length, 0.0, 1.0))) / pieces;
                return goesOn[0] = visitor.meets(at.immutable(), state, motion.worldWay(Vec3.atLowerCornerOf(hit.getDirection().getNormal()), share), share);
            });
            start = end;
        }
        return walked[0];
    }
}
