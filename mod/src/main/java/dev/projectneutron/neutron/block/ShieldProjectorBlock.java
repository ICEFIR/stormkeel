package dev.projectneutron.neutron.block;

import com.simibubi.create.content.kinetics.base.KineticBlock;
import com.simibubi.create.foundation.block.IBE;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.net.NeutronBattleSnapshotPayload;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Diegetic Energy Shield Projector (`D-016`).
 *
 * Right-click cycles the crystal field frequency (`Balanced Hex` -> `Kinetic Deflector` ->
 * `Prism Refractor` -> `Blast Dampener` -> `Faraday Ward`) and emits `diegetic.crystal_socket` SFX. A Create shaft
 * from below feeds it: without rotation a shield does not recharge and slowly fades.
 */
public final class ShieldProjectorBlock extends KineticBlock implements IBE<ShieldProjectorBlockEntity> {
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
    public Class<ShieldProjectorBlockEntity> getBlockEntityClass() {
        return ShieldProjectorBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends ShieldProjectorBlockEntity> getBlockEntityType() {
        return NeutronBlocks.SHIELD_PROJECTOR_ENTITY.get();
    }

    @Override
    public Direction.Axis getRotationAxis(BlockState state) {
        return Direction.Axis.Y;
    }

    @Override
    public boolean hasShaftTowards(LevelReader level, BlockPos pos, BlockState state, Direction face) {
        return face == Direction.DOWN;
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
        SubLevelAdapter.Anchor anchor = SubLevelAdapter.anchorOf(serverLevel, pos);
        if (!(SubLevelAdapter.getBlockEntity(serverLevel, anchor) instanceof ShieldProjectorBlockEntity projector)) {
            return InteractionResult.PASS;
        }
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.allowPlayerInteraction(player.getUUID(), NeutronSimManager.BLOCK_INTERACT_COOLDOWN_TICKS)) {
            return InteractionResult.CONSUME;
        }
        BlockPos local = anchor.localPos();
        int shieldType = projector.cycleShieldType();
        String name = SHIELD_NAMES[shieldType];

        if (!mgr.isRunning()) {
            player.displayClientMessage(Component.literal("[Shield Projector] Tuned: " + name + " (sim offline)"), true);
            return InteractionResult.CONSUME;
        }

        mgr.executeCommandBatch(serverLevel, anchor, b -> b.queueEmitAudioCue(
            NativeSimBridge.SOUND_CRYSTAL_SOCKET,
            NativeSimBridge.AUDIO_PRIORITY_P1_COMBAT,
            2,
            anchor.subLevelId(),
            local.getX() + 0.5f, local.getY() + 0.5f, local.getZ() + 0.5f,
            1.0f, 1.0f + shieldType * 0.06f, 0.0f, 0
        ));

        Component message = Component.literal("[Shield Projector] " + name);
        if (mgr.isShieldRefused(projector)) {
            message = Component.translatable("neutron.shield.no_room", NeutronBattleSnapshotPayload.MAX_SHIELD_DOMES);
        } else if (projector.power() == 0.0f) {
            message = Component.translatable("neutron.shield.no_power", name);
        }
        player.displayClientMessage(message, true);
        return InteractionResult.CONSUME;
    }
}
