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

/**
 * Honey Viscous Turbine & Emergency Isolation Valve (`D-016`).
 *
 * Right-click cranks the emergency coolant isolation valve live in the Rust `ShipSubsystemGraph`
 * (`CMD_SHIP_TOGGLE_VALVE`) and plays `diegetic.valve_crank`.
 */
public final class ViscousTurbineBlock extends Block {
    private static final int CANONICAL_VALVE_NODE_IDX = 3;

    public ViscousTurbineBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!level.isClientSide && !state.is(newState.getBlock())) {
            SubLevelAdapter.Anchor anchor = SubLevelAdapter.anchorOf(level, pos);
            boolean removedDrydockHolo = NeutronSimManager.getInstance().removeTurbineValve(
                level.dimension(), anchor.subLevelId(), anchor.localPos()
            );
            if (removedDrydockHolo && level instanceof ServerLevel serverLevel) {
                NeutronSimManager.getInstance().broadcastDimensionSnapshot(serverLevel);
            }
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
        boolean closed = mgr.toggleValveClosed(serverLevel.dimension(), anchor.subLevelId(), local);

        if (mgr.isRunning()) {
            int tag = mgr.nextTag();
            mgr.executeCommandBatch(
                serverLevel,
                b -> {
                    b.queueShipToggleValve(tag, 0, CANONICAL_VALVE_NODE_IDX, closed);
                    b.queueEmitAudioCue(
                        NativeSimBridge.SOUND_VALVE_CRANK,
                        NativeSimBridge.AUDIO_PRIORITY_P0_CRITICAL,
                        1,
                        anchor.subLevelId(),
                        local.getX() + 0.5f, local.getY() + 0.5f, local.getZ() + 0.5f,
                        1.0f, closed ? 0.90f : 1.12f, 0.0f, 0
                    );
                }
            );
        }

        player.displayClientMessage(
            Component.literal("[Viscous Turbine] Emergency Isolation Valve: " + (closed ? "CLOSED (Isolated)" : "OPEN (Flow Active)")),
            true
        );
        return InteractionResult.CONSUME;
    }
}
