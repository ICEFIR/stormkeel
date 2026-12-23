package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import java.util.List;

/**
 * Modular Particle Accelerator / Big Cannon Breech (`D-016`).
 *
 * Right-click counts attached `accelerator_coil` rings via `SubLevelAdapter` (`D-001`),
 * solves a live ballistic intercept in Rust (`CMD_SOLVE_FIRE_CONTROL`), and plays `diegetic.breech_lock`.
 */
public final class AcceleratorBreechBlock extends Block {
    private static final int MAX_COIL_SCAN = 16;

    public AcceleratorBreechBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected InteractionResult useWithoutItem(
        BlockState state,
        Level level,
        BlockPos pos,
        Player player,
        BlockHitResult hitResult
    ) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.PASS;
        }
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.allowPlayerInteraction(player.getUUID(), NeutronSimManager.BLOCK_INTERACT_COOLDOWN_TICKS)) {
            return InteractionResult.CONSUME;
        }
        Ships.Spot anchor = Ships.get().spotOf(serverLevel, pos);
        BlockPos local = anchor.block();
        int coils = countAdjacentCoils(level, anchor);
        float muzzleVel = 95.0f + coils * 18.0f;

        if (!mgr.isRunning()) {
            player.displayClientMessage(
                Component.literal(String.format("[Accelerator Breech] Coils=%d | V0=%.0fm/s (sim offline)", coils, muzzleVel)),
                true
            );
            return InteractionResult.CONSUME;
        }

        int tag = mgr.nextTag();
        List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(
            serverLevel,
            anchor,
            b -> {
                b.queueEmitAudioCue(
                    NativeSimBridge.SOUND_BREECH_LOCK,
                    NativeSimBridge.AUDIO_PRIORITY_P1_COMBAT,
                    1,
                    anchor.ship(),
                    local.getX() + 0.5f, local.getY() + 0.5f, local.getZ() + 0.5f,
                    1.0f, 1.0f, 0.0f, 0
                );
                b.queueSolveFireControl(tag, 240.0f, 12.0f, 0.0f, 0.0f, 0.0f, 18.0f, muzzleVel, 9.81f, false);
            }
        );

        String solution = "no solution";
        for (NativeSimBridge.SimEvent ev : events) {
            if (ev.opcode() == NativeSimBridge.EVT_FIRE_CONTROL_SOLUTION && ev.tagOrBloc() == tag && ev.fireControlSolvable()) {
                solution = String.format(
                    "pitch=%.1fdeg lead=%.2fs",
                    Math.toDegrees(ev.fireControlPitchRad()),
                    ev.fireControlFlightTimeSec()
                );
                break;
            }
        }
        player.displayClientMessage(
            Component.literal(String.format("[Accelerator Breech] Coils=%d | V0=%.0fm/s | 240m Solution: %s", coils, muzzleVel, solution)),
            true
        );
        return InteractionResult.CONSUME;
    }

    private static int countAdjacentCoils(Level level, Ships.Spot breech) {
        int best = 0;
        for (Direction dir : Direction.values()) {
            int run = 0;
            for (int step = 1; step <= MAX_COIL_SCAN; step++) {
                BlockState neighbor = SubLevelAdapter.getBlockState(
                    level, breech.ship(), breech.block().relative(dir, step)
                );
                if (neighbor.is(NeutronBlocks.ACCELERATOR_COIL.get())) {
                    run++;
                } else {
                    break;
                }
            }
            if (run > best) {
                best = run;
            }
        }
        return best;
    }
}
