package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.DeepLava;
import dev.projectneutron.neutron.block.HeatGlassRiserBlock;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;
import org.jetbrains.annotations.Nullable;

/**
 * The pictures of {@link DeepLava}. The game draws the liquid itself; this says which picture lies on which block, so that a
 * pool shows sixteen different ones and a stream goes on from block to block for eight. `scripts/ship_parts/forge_lava.py` draws them.
 */
final class DeepLavaLook implements IClientFluidTypeExtensions {
    private static final int POOL = 4, PLACES = 8;
    private static final ResourceLocation[][] STILL = new ResourceLocation[POOL][POOL];
    private static final ResourceLocation[] RUN = new ResourceLocation[PLACES], FALL = new ResourceLocation[PLACES], BRINK = new ResourceLocation[PLACES];

    static {
        for (int x = 0; x < POOL; x++) {
            for (int z = 0; z < POOL; z++) {
                STILL[x][z] = picture("pool_" + x + "_" + z);
            }
        }
        for (int k = 0; k < PLACES; k++) {
            RUN[k] = picture("run_" + k);
            FALL[k] = picture("fall_" + k);
            BRINK[k] = picture("brink_" + k);
        }
    }

    private static ResourceLocation picture(String name) {
        return ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "block/deep_lava_" + name);
    }

    /** How far down its stream a block lies, for a flow that goes mostly this way. */
    static int along(BlockPos pos, Vec3 flow) {
        Direction way = Direction.getNearest(flow.x, 0, flow.z);
        return Math.floorMod(way.getStepX() * pos.getX() + way.getStepZ() * pos.getZ(), PLACES);
    }

    /** A single stream has its place in the picture by where it stands, so that two pipes do not show the same at once; a broad fall is one picture. */
    private static boolean alone(BlockAndTintGetter level, BlockPos pos) {
        for (Direction side : Direction.Plane.HORIZONTAL) {
            FluidState beside = SubLevelAdapter.getNeighborState(level, pos, pos.relative(side)).getFluidState();
            if (beside.getType() instanceof DeepLava && beside.getValue(FlowingFluid.FALLING)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The place in the picture of the front of a block that pours over an edge behind a riser, or -1 for any other. On a stair the stream goes two blocks on
     * with every step, one along and one down, so it runs through from top to bottom; streams side by side each have their own places.
     */
    private static int step(BlockAndTintGetter level, BlockPos pos) {
        for (Direction side : Direction.Plane.HORIZONTAL) {
            if (HeatGlassRiserBlock.stands(SubLevelAdapter.getNeighborState(level, pos, pos.relative(side)), side.getOpposite())) {
                return Math.floorMod(-2 * pos.getY() + 5 * (side.getAxis() == Direction.Axis.X ? pos.getZ() : pos.getX()), PLACES);
            }
        }
        return -1;
    }

    /** The front behind a riser, which the game asks for by itself; the top of the same block is `BRINK`. */
    @Override
    public @Nullable ResourceLocation getOverlayTexture(FluidState state, BlockAndTintGetter level, BlockPos pos) {
        int step = step(level, pos);
        return step < 0 ? null : FALL[step];
    }

    @Override
    public ResourceLocation getStillTexture() {
        return STILL[0][0];
    }

    @Override
    public ResourceLocation getFlowingTexture() {
        return RUN[0];
    }

    @Override
    public ResourceLocation getStillTexture(FluidState state, BlockAndTintGetter level, BlockPos pos) {
        return STILL[Math.floorMod(pos.getX(), POOL)][Math.floorMod(pos.getZ(), POOL)];
    }

    @Override
    public ResourceLocation getFlowingTexture(FluidState state, BlockAndTintGetter level, BlockPos pos) {
        int step = step(level, pos);
        if (step >= 0) {
            return BRINK[step];
        }
        boolean falls = state.getValue(FlowingFluid.FALLING) || SubLevelAdapter.getNeighborState(level, pos, pos.below()).getFluidState().getType() instanceof DeepLava;   // or pours over an edge
        return falls ? FALL[Math.floorMod(-pos.getY() + (alone(level, pos) ? 3 * pos.getX() + 5 * pos.getZ() : 0), PLACES)] : RUN[along(pos, state.getFlow(level, pos))];
    }
}
