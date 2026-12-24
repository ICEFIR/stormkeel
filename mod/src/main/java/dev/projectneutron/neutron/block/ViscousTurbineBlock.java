package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Honey Viscous Turbine & Emergency Isolation Valve (`D-016`).
 *
 * Right-click cranks the block's own isolation valve and plays `diegetic.valve_crank` from the Rust sim.
 */
public final class ViscousTurbineBlock extends Block implements EntityBlock {
    public ViscousTurbineBlock(Properties properties) {
        super(properties);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ViscousTurbineBlockEntity(pos, state);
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
        if (!(level.getBlockEntity(pos) instanceof ViscousTurbineBlockEntity turbine)) {
            return InteractionResult.PASS;
        }
        Ships.Spot anchor = Ships.get().spotOf(serverLevel, turbine);
        if (anchor == null) {
            return InteractionResult.PASS;
        }
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.allowPlayerInteraction(player.getUUID(), NeutronSimManager.BLOCK_INTERACT_COOLDOWN_TICKS)) {
            return InteractionResult.CONSUME;
        }
        BlockPos local = anchor.block();
        boolean closed = turbine.toggleValve();

        if (mgr.isRunning()) {
            mgr.executeCommandBatch(
                serverLevel,
                anchor,
                b -> b.queueEmitAudioCue(
                    NativeSimBridge.SOUND_VALVE_CRANK,
                    NativeSimBridge.AUDIO_PRIORITY_P0_CRITICAL,
                    1,
                    anchor.ship(),
                    local.getX() + 0.5f, local.getY() + 0.5f, local.getZ() + 0.5f,
                    1.0f, closed ? 0.90f : 1.12f, 0.0f, 0
                )
            );
        }

        player.displayClientMessage(
            Component.literal("[Viscous Turbine] Emergency Isolation Valve: " + (closed ? "CLOSED (Isolated)" : "OPEN (Flow Active)")),
            true
        );
        return InteractionResult.CONSUME;
    }
}
