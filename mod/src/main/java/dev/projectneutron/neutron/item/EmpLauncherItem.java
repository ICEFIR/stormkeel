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
 * Handheld Walk-Up EMP / AA Flak Pulse Launcher (`D-016`).
 *
 * Right-click fires a shoulder-launched EMP Arc-Flak pulse resolved authoritatively in Rust
 * (`CMD_EVAL_AA_ENGAGEMENT` with `AA_EMP_ARC_FLAK`) and emits `shield.emp_discharge` audio.
 */
public final class EmpLauncherItem extends Item {
    private static final int COOLDOWN_TICKS = 20;

    public EmpLauncherItem(Properties properties) {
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
            player.displayClientMessage(Component.literal("[EMP Launcher] Discharged (sim offline)"), true);
            return InteractionResultHolder.consume(stack);
        }

        int tag = mgr.nextTag();
        List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(
            serverLevel,
            SubLevelAdapter.anchorOf(serverLevel, player.blockPosition()),
            b -> {
                b.queueEmitAudioCue(
                    NativeSimBridge.SOUND_SHIELD_EMP_DISCHARGE,
                    NativeSimBridge.AUDIO_PRIORITY_P0_CRITICAL,
                    0,
                    0L,
                    (float) player.getX(), (float) player.getEyeY(), (float) player.getZ(),
                    1.15f, 1.0f, 0.0f, 0
                );
                b.queueEvalAaEngagement(
                    tag,
                    NativeSimBridge.CRAFT_INTERCEPTOR,
                    NativeSimBridge.AA_EMP_ARC_FLAK,
                    4,
                    150.0f,
                    3.0f,
                    0.15f,
                    380.0f,
                    NativeSimBridge.NO_SHIP
                );
            }
        );

        for (NativeSimBridge.SimEvent ev : events) {
            if (ev.opcode() == NativeSimBridge.EVT_AA_ENGAGEMENT_RESULT && ev.tagOrBloc() == tag) {
                player.displayClientMessage(
                    Component.literal(String.format(
                        "[EMP Launcher] Pulse Fired -> %d/4 enemy craft disabled intact",
                        ev.aaCraftDestroyed()
                    )),
                    true
                );
                break;
            }
        }
        return InteractionResultHolder.consume(stack);
    }
}
