package dev.projectneutron.neutron.block.line;

import com.simibubi.create.api.contraption.BlockMovementChecks;
import com.simibubi.create.api.contraption.BlockMovementChecks.CheckResult;

/** How Create's moving structures treat lines: one rides along with each block it lies on, and is taken off first and put back last. */
public final class LineMovement {
    private LineMovement() {}

    public static void register() {
        BlockMovementChecks.registerBrittleCheck(state -> state.getBlock() instanceof LineBlock ? CheckResult.SUCCESS : CheckResult.PASS);
        BlockMovementChecks.registerAttachedCheck((state, level, pos, direction) -> state.getBlock() instanceof LineBlock line
            ? CheckResult.of(line.strands(level, pos, state).stream().anyMatch(strand -> strand.face() == direction)) : CheckResult.PASS);
    }
}
