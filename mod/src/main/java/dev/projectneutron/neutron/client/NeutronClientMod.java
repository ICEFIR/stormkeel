package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.client.line.LineModel;
import dev.projectneutron.neutron.client.plate.PlateClicks;
import dev.projectneutron.neutron.client.plate.PlateLook;
import dev.projectneutron.neutron.net.NeutronNetworking;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ModelEvent;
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
        JoinedBlocks.register();
        modEventBus.addListener((ModelEvent.RegisterGeometryLoaders event) -> {
            event.register(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "line"), LineModel.Loader.INSTANCE);
            event.register(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "stream"), StreamModel.Loader.INSTANCE);
            event.register(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "picture"), PictureModel.Loader.INSTANCE);
            event.register(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "sash"), SashModel.Loader.INSTANCE);
        });
        NeutronNetworking.registerClientHandler(NeutronClientEventDispatcher::dispatch);
        NeutronNetworking.registerSnapshotHandler(NeutronClientRenderer::applyBattleSnapshot);
        NeutronNetworking.registerShieldsHandler(ShieldDomes::accept);
        NeutronNetworking.registerOpenLabHandler(NeutronLabScreen::openFromPayload);
        NeoForge.EVENT_BUS.addListener(ShieldDomes::onRenderLevelStage);
        NeoForge.EVENT_BUS.addListener(ShieldDomes::onClientLoggingOut);
        NeoForge.EVENT_BUS.addListener(NeutronClientRenderer::onRenderLevelStage);
        NeoForge.EVENT_BUS.addListener(NeutronClientRenderer::onClientLoggingOut);
        NeoForge.EVENT_BUS.addListener(NeutronLabHudOverlay::onRenderGuiPost);
        NeoForge.EVENT_BUS.addListener(PlateLook::section);
        NeoForge.EVENT_BUS.addListener(PlateClicks::click);
        NeoForge.EVENT_BUS.addListener(PlateClicks::wheel);
        NeoForge.EVENT_BUS.addListener(PlateClicks::tick);
    }
}
