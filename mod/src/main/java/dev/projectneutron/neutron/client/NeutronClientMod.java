package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.client.line.LineModel;
import dev.projectneutron.neutron.client.mesh.KeptFaces;
import dev.projectneutron.neutron.client.mesh.SolidMesh;
import dev.projectneutron.neutron.client.module.MachineModels;
import dev.projectneutron.neutron.client.module.MachineRenderer;
import dev.projectneutron.neutron.client.module.WingGhost;
import dev.projectneutron.neutron.client.module.WingRenderer;
import dev.projectneutron.neutron.client.plate.PlateClicks;
import dev.projectneutron.neutron.client.plate.PlateLook;
import dev.projectneutron.neutron.module.MachinePeople;
import dev.projectneutron.neutron.module.Machines;
import dev.projectneutron.neutron.net.NeutronNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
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
            event.register(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "tank"), TankModel.Loader.INSTANCE);
            event.register(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "sash"), SashModel.Loader.INSTANCE);
        });
        modEventBus.addListener(KeptFaces::onTextures);
        modEventBus.addListener((RegisterClientReloadListenersEvent event) -> event.registerReloadListener(new MachineModels()));
        modEventBus.addListener((EntityRenderersEvent.RegisterRenderers event) -> event.registerBlockEntityRenderer(NeutronBlocks.MACHINE_FOOT_ENTITY.get(), context -> new MachineRenderer()));
        modEventBus.addListener((EntityRenderersEvent.RegisterRenderers event) -> event.registerBlockEntityRenderer(NeutronBlocks.MODULE_FOOT_ENTITY.get(), context -> new WingRenderer()));
        NeutronNetworking.registerClientHandler(NeutronClientEventDispatcher::dispatch);
        NeutronNetworking.registerSnapshotHandler(NeutronClientRenderer::applyBattleSnapshot);
        NeutronNetworking.registerShieldsHandler(NeutronClientRenderer::applyShields);
        NeutronNetworking.registerOpenLabHandler(NeutronLabScreen::openFromPayload);
        DeckGunRenderer.register(modEventBus);
        NeoForge.EVENT_BUS.addListener(DeckGunRenderer::onAttackKey);
        ShellRenderer.register(modEventBus);
        NeutronNetworking.registerFlightsHandler(ShellRenderer::accept);
        NeoForge.EVENT_BUS.addListener(ShellRenderer::onTick);
        NeoForge.EVENT_BUS.addListener(ShellRenderer::onRenderLevelStage);
        NeoForge.EVENT_BUS.addListener(ShellRenderer::onClientLoggingOut);
        NeoForge.EVENT_BUS.addListener(NeutronClientRenderer::onRenderLevelStage);
        NeoForge.EVENT_BUS.addListener(WingGhost::onRenderLevelStage);
        NeoForge.EVENT_BUS.addListener(WingGhost::onClientLoggingOut);
        NeoForge.EVENT_BUS.addListener(SolidMesh::onFrame);
        NeoForge.EVENT_BUS.addListener(KeptFaces::onClientTick);
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Pre event) -> {
            Minecraft game = Minecraft.getInstance();
            if (game.level != null && !game.isPaused()) {
                MachinePeople.onClientTick(game.level);
            }
        });
        NeutronNetworking.registerMachinesHandler(one -> {
            if (Machines.accept(one)) {
                MachineModels.join();
            }
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
            Machines.forget();
            MachineModels.join();
        });
        NeoForge.EVENT_BUS.addListener(NeutronClientRenderer::onClientLoggingOut);
        NeoForge.EVENT_BUS.addListener(NeutronLabHudOverlay::onRenderGuiPost);
        NeoForge.EVENT_BUS.addListener(PlateLook::section);
        NeoForge.EVENT_BUS.addListener(PlateClicks::click);
        NeoForge.EVENT_BUS.addListener(PlateClicks::wheel);
        NeoForge.EVENT_BUS.addListener(PlateClicks::tick);
    }
}
