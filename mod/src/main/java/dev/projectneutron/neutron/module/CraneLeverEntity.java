package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.crane.CraneWork;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/** Orders the nearest crane aboard its own ship, or near it on the ground, and shows what that crane was told last, by whichever lever. */
public final class CraneLeverEntity extends BlockEntity {
    /** Blocks to the foot of the crane's machine. */
    static final int REACH = 96;
    /** Ticks after which it looks whether another lever has been turned. */
    private static final int LOOKS = 10;

    public CraneLeverEntity(BlockPos pos, BlockState state) {
        super(NeutronBlocks.CRANE_LEVER_ENTITY.get(), pos, state);
    }

    private @Nullable MachineFootEntity foot() {
        Ships.Spot here = isRemoved() ? null : Ships.get().spotOf((ServerLevel) level, this);
        MachineFootEntity out = null;
        double least = REACH * REACH;
        for (MachineFootEntity foot : here == null ? List.<MachineFootEntity>of() : MachineFeet.of(level)) {
            Ships.Spot there = foot.isRemoved() || foot.crane() == null ? null : Ships.get().spotOf((ServerLevel) level, foot);
            double far = there == null || there.ship() != here.ship() ? Double.POSITIVE_INFINITY : there.block().distSqr(here.block());
            if (far <= least && (out == null || far < least)) {
                least = far;
                out = foot;
            }
        }
        return out;
    }

    /** Server only. False if there is no crane. */
    public boolean order(CraneWork.Order order) {
        MachineFootEntity foot = foot();
        if (foot == null) {
            return false;
        }
        foot.order(order);
        show(order);
        return true;
    }

    void tick() {
        if (Math.floorMod(level.getGameTime() + worldPosition.asLong(), LOOKS) == 0) {
            MachineFootEntity foot = foot();
            if (foot != null) {
                show(foot.crane().order());
            }
        }
    }

    private void show(CraneWork.Order order) {
        BlockState now = getBlockState().setValue(CraneLeverBlock.PLACE, CraneLeverBlock.Place.of(order));
        if (now != getBlockState()) {
            level.setBlockAndUpdate(worldPosition, now);
        }
    }
}
