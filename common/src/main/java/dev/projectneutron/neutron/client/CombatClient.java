package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.client.effect.Effects;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.net.CombatNetworking;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.NeoForge;

/** What a client shows and hears of gun and shield. The other half of {@link dev.projectneutron.neutron.Combat}. */
public final class CombatClient {
    private CombatClient() {}

    /** What a player can set about guns and shields. A mod has one file for the settings of a player, so it asks for them there. */
    public static void defineOptions(ModConfigSpec.Builder options) {
        ShieldOptions.define(options);
    }

    public static void register(IEventBus modEventBus) {
        ClientLives.register(modEventBus);
        CombatNetworking.registerClientHandler(NeutronClientEventDispatcher::dispatch);
        CombatNetworking.registerShieldsHandler(ShieldDomes::accept);
        NeoForge.EVENT_BUS.addListener(ShieldDomes::onRenderLevelStage);
        NeoForge.EVENT_BUS.addListener(ShieldDomes::onClientLoggingOut);
        NeoForge.EVENT_BUS.addListener(ShieldBlows::onTick);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> Ships.get().forgetAll());
        DeckGunRenderer.register(modEventBus);
        NeoForge.EVENT_BUS.addListener(DeckGunRenderer::onAttackKey);
        ShellRenderer.register(modEventBus);
        Effects.register(modEventBus);
        NeoForge.EVENT_BUS.addListener(CameraShake::onAngles);
        CombatNetworking.registerFlightsHandler(ShellRenderer::accept, MuzzleBlast::showOld);
        NeoForge.EVENT_BUS.addListener(ShellRenderer::onTick);
        NeoForge.EVENT_BUS.addListener(CameraShake::onTick);      // behind it, because it forgets worlds that are gone
        NeoForge.EVENT_BUS.addListener(ShellRenderer::onRenderLevelStage);
        NeoForge.EVENT_BUS.addListener(ShellRenderer::onClientLoggingOut);
    }
}
