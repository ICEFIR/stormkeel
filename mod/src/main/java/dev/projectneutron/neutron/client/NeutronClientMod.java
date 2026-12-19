package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.net.NeutronNetworking;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Client-only mod entrypoint (`Dist.CLIENT`).
 *
 * Registers `NeutronClientEventDispatcher` and `NeutronClientRenderer` so dedicated servers
 * never reference or class-load `net.minecraft.client.*` classes.
 */
@Mod(value = NeutronMod.MOD_ID, dist = Dist.CLIENT)
public final class NeutronClientMod {
    public NeutronClientMod(IEventBus modEventBus) {
        NeutronNetworking.registerClientHandler(NeutronClientEventDispatcher::dispatch);
        NeutronNetworking.registerSnapshotHandler(NeutronClientRenderer::applyBattleSnapshot);
        NeutronNetworking.registerOpenLabHandler(NeutronLabScreen::openFromPayload);
        NeoForge.EVENT_BUS.addListener(NeutronClientRenderer::onRenderLevelStage);
        NeoForge.EVENT_BUS.addListener(NeutronClientRenderer::onClientLoggingOut);
        NeoForge.EVENT_BUS.addListener(NeutronLabHudOverlay::onRenderGuiPost);
    }
}
