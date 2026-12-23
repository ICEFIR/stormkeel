package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.net.CombatNetworking;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;

/** What a client shows and hears of gun and shield. The other half of {@link dev.projectneutron.neutron.Combat}. */
public final class CombatClient {
    private CombatClient() {}

    public static void register(IEventBus modEventBus) {
        CombatNetworking.registerClientHandler(NeutronClientEventDispatcher::dispatch);
        CombatNetworking.registerShieldsHandler(ShieldDomes::accept);
        NeoForge.EVENT_BUS.addListener(ShieldDomes::onRenderLevelStage);
        NeoForge.EVENT_BUS.addListener(ShieldDomes::onClientLoggingOut);
        DeckGunRenderer.register(modEventBus);
        NeoForge.EVENT_BUS.addListener(DeckGunRenderer::onAttackKey);
        ShellRenderer.register(modEventBus);
        CombatNetworking.registerFlightsHandler(ShellRenderer::accept);
        NeoForge.EVENT_BUS.addListener(ShellRenderer::onTick);
        NeoForge.EVENT_BUS.addListener(ShellRenderer::onRenderLevelStage);
        NeoForge.EVENT_BUS.addListener(ShellRenderer::onClientLoggingOut);
    }
}
