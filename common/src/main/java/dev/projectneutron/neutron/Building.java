package dev.projectneutron.neutron;

import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.DeepLava;
import dev.projectneutron.neutron.block.OrnamentBlock;
import dev.projectneutron.neutron.block.StillWater;
import dev.projectneutron.neutron.block.line.LineMovement;
import dev.projectneutron.neutron.dwarven.DwarvenFurniture;
import dev.projectneutron.neutron.flora.FaeCherry;
import dev.projectneutron.neutron.flora.FaeDecor;
import dev.projectneutron.neutron.flora.FaeFlora;
import dev.projectneutron.neutron.reading.FaeReading;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Everything that ships and houses are built of, with all it registers. The mod it runs in only has to call this. */
public final class Building {
    private Building() {}

    public static void register(IEventBus modEventBus) {
        BuildingBlocks.register(modEventBus);
        FaeFlora.register(modEventBus);
        FaeDecor.register(modEventBus);
        FaeCherry.register(modEventBus);
        FaeReading.register(modEventBus);
        DwarvenFurniture.register(modEventBus);
        LineMovement.register();
        OrnamentBlock.registerMovement();
        modEventBus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(DeepLava::meetWater));
        NeoForge.EVENT_BUS.addListener(StillWater::onFall);
    }
}
