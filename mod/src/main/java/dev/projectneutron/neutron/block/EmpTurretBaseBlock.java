package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.core.BlockPos;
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
 * EMP & AA Flak Turret Base (`D-016`).
 *
 * Right-click fires a radar-guided AA / EMP Arc-Flak diagnostic pulse through `CMD_EVAL_AA_ENGAGEMENT`
 * and emits `diegetic.radar_ping` + `weapon.aa_flak_airburst` audio cues.
 */
public final class EmpTurretBaseBlock extends Block {
    public EmpTurretBaseBlock(Properties properties) {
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
        if (!mgr.isRunning()) {
            player.displayClientMessage(Component.literal("[EMP/AA Turret] Radar ready (sim offline)"), true);
            return InteractionResult.CONSUME;
        }

        SubLevelAdapter.Anchor anchor = SubLevelAdapter.anchorOf(serverLevel, pos);
        BlockPos local = anchor.localPos();
        int tag = mgr.nextTag();
        List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(
            serverLevel,
            anchor,
            b -> {
                b.queueEmitAudioCue(
                    NativeSimBridge.SOUND_RADAR_PING,
                    NativeSimBridge.AUDIO_PRIORITY_P1_COMBAT,
                    0,
                    anchor.subLevelId(),
                    local.getX() + 0.5f, local.getY() + 1.0f, local.getZ() + 0.5f,
                    0.95f, 1.0f, 0.0f, 0
                );
                b.queueEvalAaEngagement(
                    tag,
                    NativeSimBridge.CRAFT_TORPEDO_BOMBER,
                    NativeSimBridge.AA_EMP_ARC_FLAK,
                    6,
                    185.0f,
                    4.0f,
                    0.10f,
                    450.0f,
                    NativeSimBridge.NO_SHIP
                );
            }
        );

        for (NativeSimBridge.SimEvent ev : events) {
            if (ev.opcode() == NativeSimBridge.EVT_AA_ENGAGEMENT_RESULT && ev.tagOrBloc() == tag) {
                player.displayClientMessage(
                    Component.literal(String.format(
                        "[EMP/AA Turret] Arc-Flak Test: %d/6 bombers downed | Lock=%.0f%%",
                        ev.aaCraftDestroyed(),
                        ev.aaRadarLockQuality() * 100.0f
                    )),
                    true
                );
                return InteractionResult.CONSUME;
            }
        }
        return InteractionResult.CONSUME;
    }
}
