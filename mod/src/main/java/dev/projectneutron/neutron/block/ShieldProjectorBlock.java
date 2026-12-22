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
 * Diegetic Energy Shield Projector (`D-016`).
 *
 * Right-click cycles the crystal field frequency (`Balanced Hex` -> `Kinetic Deflector` ->
 * `Prism Refractor` -> `Blast Dampener` -> `Faraday Ward`), tests the tuned field live in the
 * Rust `neutron-sim` solver (`CMD_EVAL_TYPED_SHIELD_HIT`), and emits `diegetic.crystal_socket` SFX.
 */
public final class ShieldProjectorBlock extends Block {
    private static final String[] SHIELD_NAMES = {
        "Balanced Hex",
        "Kinetic Deflector (AP Ricochet)",
        "Prism Refractor (Beam Reflect)",
        "Blast Dampener (HE Resist)",
        "Faraday Ward (EMP Cage)"
    };

    public ShieldProjectorBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!level.isClientSide && !state.is(newState.getBlock()) && level instanceof ServerLevel serverLevel) {
            NeutronSimManager mgr = NeutronSimManager.getInstance();
            SubLevelAdapter.Anchor anchor = SubLevelAdapter.anchorOf(level, pos);
            mgr.removeShieldProjector(serverLevel.dimension(), anchor.subLevelId(), anchor.localPos());
            mgr.broadcastDimensionSnapshot(serverLevel);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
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
        SubLevelAdapter.Anchor anchor = SubLevelAdapter.anchorOf(level, pos);
        BlockPos local = anchor.localPos();
        int shieldType = mgr.cycleShieldType(serverLevel.dimension(), anchor.subLevelId(), local);
        mgr.broadcastDimensionSnapshot(serverLevel);
        String name = SHIELD_NAMES[Math.floorMod(shieldType, SHIELD_NAMES.length)];

        if (!mgr.isRunning()) {
            player.displayClientMessage(Component.literal("[Shield Projector] Tuned: " + name + " (sim offline)"), true);
            return InteractionResult.CONSUME;
        }

        int tag = mgr.nextTag();
        List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(
            serverLevel,
            b -> {
                b.queueEmitAudioCue(
                    NativeSimBridge.SOUND_CRYSTAL_SOCKET,
                    NativeSimBridge.AUDIO_PRIORITY_P1_COMBAT,
                    2,
                    anchor.subLevelId(),
                    local.getX() + 0.5f, local.getY() + 0.5f, local.getZ() + 0.5f,
                    1.0f, 1.0f + shieldType * 0.06f, 0.0f, 0
                );
                b.queueEvalTypedShieldHit(
                    tag, shieldType, NativeSimBridge.DMG_KINETIC_AP, 2,
                    2000.0f, 2000.0f, 60.0f, 150.0f, 0
                );
            }
        );

        String extra = "";
        for (NativeSimBridge.SimEvent ev : events) {
            if (ev.opcode() == NativeSimBridge.EVT_SHIELD_HIT_RESULT && ev.tagOrBloc() == tag) {
                extra = ev.shieldDeflected()
                    ? " | 60deg AP Test: DEFLECTED"
                    : String.format(" | 60deg AP Test: %.0f dmg absorbed", ev.shieldDamageApplied());
                break;
            }
        }
        player.displayClientMessage(Component.literal("[Shield Projector] " + name + extra), true);
        return InteractionResult.CONSUME;
    }
}
