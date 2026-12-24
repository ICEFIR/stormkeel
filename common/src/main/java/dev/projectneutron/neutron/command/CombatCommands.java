package dev.projectneutron.neutron.command;

import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** `/neutron status` and `/neutron perf`: how the simulation behind gun and shield is doing. */
public final class CombatCommands {
    private CombatCommands() {}

    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(
            Commands.literal("neutron")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("status").executes(ctx -> cmdStatus(ctx.getSource())))
                .then(Commands.literal("perf").executes(ctx -> cmdPerf(ctx.getSource())))
        );
    }

    private static int cmdStatus(CommandSourceStack src) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.isRunning()) {
            src.sendFailure(Component.literal("[Stormkeel] Native Rust SIMD bridge is offline."));
            return 0;
        }
        NativeSimBridge.StepSummary s = mgr.lastSummary();
        src.sendSuccess(
            () -> Component.literal(String.format(
                "[Stormkeel] ABI v%d | tick=%d | step=%dus | missiles=%d shields=%d fluids=%d | hash=0x%016x | shed=%d",
                s.abiVersion(),
                mgr.currentTick(),
                s.stepMicros(),
                s.activeMissiles(),
                s.activeShields(),
                s.activeFluidVessels(),
                s.stateHash(),
                mgr.totalDroppedCosmeticPackets()
            )),
            false
        );
        return 1;
    }

    private static int cmdPerf(CommandSourceStack src) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.isRunning()) {
            src.sendFailure(Component.literal("[Stormkeel Perf] Native Rust SIMD bridge is offline."));
            return 0;
        }
        NativeSimBridge.StepSummary s = mgr.lastSummary();
        src.sendSuccess(
            () -> Component.literal(String.format(
                "[Stormkeel Perf] ABI v%d | serverTick=%d simSteps=%d | lastStep=%dus | shieldsTracked=%d | blastsAtShields=%d shields=%dus (longest blast %dus) | shedCues=%d | nanSanitized=%d",
                s.abiVersion(),
                mgr.currentTick(),
                mgr.totalSimSteps(),
                s.stepMicros(),
                mgr.trackedShieldCount(),
                mgr.lastBlasts(),
                mgr.lastShieldMicros(),
                mgr.lastLongestBlastMicros(),
                mgr.totalDroppedCosmeticPackets(),
                s.nanSanitizedCount()
            )),
            false
        );
        return 1;
    }
}
