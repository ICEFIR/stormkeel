package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingParts;
import dev.projectneutron.neutron.client.line.LineModel;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;

/** What the client draws of the building blocks. The mod it runs in only has to call this. */
public final class BuildingClient {
    private BuildingClient() {}

    public static void register(IEventBus modEventBus) {
        JoinedBlocks.register();
        modEventBus.addListener((RegisterClientExtensionsEvent event) -> event.registerFluidType(StillWaterModel.LIQUID, BuildingParts.STILL_WATER_TYPE.get()));
        modEventBus.addListener((RegisterClientExtensionsEvent event) -> event.registerFluidType(new DeepLavaLook(), BuildingParts.DEEP_LAVA_TYPE.get()));
        modEventBus.addListener((ModelEvent.RegisterGeometryLoaders event) -> {
            event.register(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "line"), LineModel.Loader.INSTANCE);
            event.register(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "stream"), StreamModel.Loader.INSTANCE);
            event.register(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "picture"), PictureModel.Loader.INSTANCE);
            event.register(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "rimmed"), RimModel.Loader.INSTANCE);
            event.register(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "tank"), TankModel.Loader.INSTANCE);
            event.register(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "still_water"), StillWaterModel.Loader.INSTANCE);
            event.register(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "sash"), SashModel.Loader.INSTANCE);
            event.register(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "heat_glass"), HeatGlassModel.Loader.INSTANCE);
            event.register(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "thin_window"), PaneModel.Loader.INSTANCE);
            event.register(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "veil"), VeilModel.Loader.INSTANCE);
        });
        modEventBus.addListener(HolderModel::ask);
        modEventBus.addListener(HolderModel::wrap);
        modEventBus.addListener(CrownModel::wrap);
        modEventBus.addListener(PetalParticle::register);
    }
}
