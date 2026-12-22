package dev.projectneutron.neutron.item;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * Neutron Airship Blueprint (`D-016`).
 *
 * Right-click projects an animated Drydock Repair pass (`CMD_DRYDOCK_REPAIR_STEP`) on the active
 * canonical ship graph and broadcasts empire-styled welding VFX + repair SFX.
 */
public final class NeutronBlueprintItem extends Item {
    private static final int COOLDOWN_TICKS = 10;

    public NeutronBlueprintItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand usedHand) {
        ItemStack stack = player.getItemInHand(usedHand);
        if (level.isClientSide) {
            return InteractionResultHolder.success(stack);
        }
        if (!(level instanceof ServerLevel serverLevel)) {
            return InteractionResultHolder.pass(stack);
        }

        player.getCooldowns().addCooldown(this, COOLDOWN_TICKS);
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.isRunning()) {
            player.displayClientMessage(Component.literal("[Neutron Blueprint] Drydock offline"), true);
            return InteractionResultHolder.consume(stack);
        }

        int tag = mgr.nextTag();
        List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(
            serverLevel,
            SubLevelAdapter.anchorOf(serverLevel, player.blockPosition()),
            b -> b.queueDrydockRepairStep(tag, 0, 4)
        );

        for (NativeSimBridge.SimEvent ev : events) {
            if (ev.opcode() == NativeSimBridge.EVT_DRYDOCK_PROGRESS && ev.tagOrBloc() == tag) {
                player.displayClientMessage(
                    Component.literal(String.format(
                        "[Neutron Blueprint] Drydock Progress: %.0f%% (complete=%s)",
                        ev.repairProgress() * 100.0f,
                        ev.repairCompleted()
                    )),
                    true
                );
                break;
            }
        }
        return InteractionResultHolder.consume(stack);
    }
}
