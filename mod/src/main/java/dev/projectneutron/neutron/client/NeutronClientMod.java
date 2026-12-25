package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.client.look.LookOption;
import dev.projectneutron.neutron.client.look.OwnShader;
import dev.projectneutron.neutron.client.mesh.KeptFaces;
import dev.projectneutron.neutron.client.mesh.SolidMesh;
import dev.projectneutron.neutron.client.module.MachineModels;
import dev.projectneutron.neutron.client.module.MachineRenderer;
import dev.projectneutron.neutron.client.module.StillModelRenderer;
import dev.projectneutron.neutron.client.module.StillModels;
import dev.projectneutron.neutron.client.module.WingGhost;
import dev.projectneutron.neutron.client.module.WingRenderer;
import dev.projectneutron.neutron.client.plate.PlateClicks;
import dev.projectneutron.neutron.client.plate.PlateLook;
import dev.projectneutron.neutron.module.MachinePeople;
import dev.projectneutron.neutron.module.Machines;
import dev.projectneutron.neutron.module.StillModelEntity;
import dev.projectneutron.neutron.net.NeutronNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Client-only mod entrypoint (`Dist.CLIENT`).
 *
 * Registers `NeutronClientEventDispatcher` and `NeutronClientRenderer` so dedicated servers
 * never reference or class-load `net.minecraft.client.*` classes.
 */
@Mod(value = Neutron.MOD_ID, dist = Dist.CLIENT)
public final class NeutronClientMod {
    public NeutronClientMod(IEventBus modEventBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, LookOption.SPEC);
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        NeoForge.EVENT_BUS.addListener(OwnShader::onRenderLevelStage);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, OwnShader::onFog);
        NeoForge.EVENT_BUS.addListener(OwnShader::onClientLoggingOut);
        CombatClient.register(modEventBus);
        BuildingClient.register(modEventBus);
        modEventBus.addListener(KeptFaces::onTextures);
        modEventBus.addListener((RegisterClientReloadListenersEvent event) -> event.registerReloadListener(new MachineModels()));
        modEventBus.addListener((RegisterClientReloadListenersEvent event) -> event.registerReloadListener(new StillModels()));
        modEventBus.addListener((RegisterClientReloadListenersEvent event) -> event.registerReloadListener((ResourceManagerReloadListener) OwnShader::onReload));   // after both, as they come in this order
        StillModelEntity.changed = StillModels::changed;
        modEventBus.addListener((EntityRenderersEvent.RegisterRenderers event) -> event.registerBlockEntityRenderer(NeutronBlocks.MACHINE_FOOT_ENTITY.get(), context -> new MachineRenderer()));
        modEventBus.addListener((EntityRenderersEvent.RegisterRenderers event) -> event.registerBlockEntityRenderer(NeutronBlocks.STILL_MODEL_ENTITY.get(), context -> new StillModelRenderer()));
        modEventBus.addListener((EntityRenderersEvent.RegisterRenderers event) -> event.registerBlockEntityRenderer(NeutronBlocks.MODULE_FOOT_ENTITY.get(), context -> new WingRenderer()));
        NeutronNetworking.registerSnapshotHandler(NeutronClientRenderer::applyBattleSnapshot);
        NeutronNetworking.registerOpenLabHandler(NeutronLabScreen::openFromPayload);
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
            StillModels.forget();
            MachineModels.join();
        });
        NeoForge.EVENT_BUS.addListener(NeutronClientRenderer::onClientLoggingOut);
        NeoForge.EVENT_BUS.addListener(NeutronLabHudOverlay::onRenderGuiPost);
        NeoForge.EVENT_BUS.addListener(PlateLook::section);
        NeoForge.EVENT_BUS.addListener(StillModels::onClientTick);
        NeoForge.EVENT_BUS.addListener(PlateClicks::click);
        NeoForge.EVENT_BUS.addListener(PlateClicks::wheel);
        NeoForge.EVENT_BUS.addListener(PlateClicks::tick);
        NeoForge.EVENT_BUS.addListener(LavaSound::onClientTick);
        NeoForge.EVENT_BUS.addListener(LavaSound::onLoggingOut);
    }
}
