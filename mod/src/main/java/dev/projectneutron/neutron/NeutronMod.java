package dev.projectneutron.neutron;

import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.block.OrnamentBlock;
import dev.projectneutron.neutron.block.DeepLava;
import dev.projectneutron.neutron.block.StillWater;
import dev.projectneutron.neutron.block.Turbines;
import dev.projectneutron.neutron.block.line.LineMovement;
import dev.projectneutron.neutron.command.NeutronCommands;
import dev.projectneutron.neutron.compat.SableShips;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.flora.FaeCherry;
import dev.projectneutron.neutron.flora.FaeDecor;
import dev.projectneutron.neutron.flora.FaeFlora;
import dev.projectneutron.neutron.gametest.NeutronGameTests;
import dev.projectneutron.neutron.item.NeutronItems;
import dev.projectneutron.neutron.life.ServerLives;
import dev.projectneutron.neutron.module.BodyWork;
import dev.projectneutron.neutron.module.Drives;
import dev.projectneutron.neutron.module.MachineFeet;
import dev.projectneutron.neutron.module.MachineManners;
import dev.projectneutron.neutron.module.MachinePeople;
import dev.projectneutron.neutron.module.MachineRiders;
import dev.projectneutron.neutron.module.Machines;
import dev.projectneutron.neutron.module.Plates;
import dev.projectneutron.neutron.net.NeutronNetworking;
import dev.projectneutron.neutron.reading.FaeReading;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

@Mod(Neutron.MOD_ID)
public final class NeutronMod {
    public NeutronMod(IEventBus modEventBus, ModContainer container) {
        Neutron.LOGGER.info(
            "Stormkeel initializing (1.21.1 NeoForge + Rust SIMD sim bridge ABI v{})",
            NativeSimBridge.ABI_VERSION
        );

        // Mod-lifecycle registrations: gun and shield, machines, building blocks, items + creative tabs & CustomPacketPayloads.
        Ships.use(new SableShips());
        Combat.register(modEventBus, container);
        NeutronBlocks.register(modEventBus);
        NeutronItems.register(modEventBus);
        FaeFlora.register(modEventBus);
        FaeDecor.register(modEventBus);
        FaeCherry.register(modEventBus);
        FaeReading.register(modEventBus);
        LineMovement.register();
        OrnamentBlock.registerMovement();
        modEventBus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(DeepLava::meetWater));
        modEventBus.addListener(NeutronNetworking::registerPayloads);
        modEventBus.addListener(NeutronGameTests::registerGameTests);

        // Server-authoritative simulation runtime & /neutron command tree.
        NeutronSimManager simManager = NeutronSimManager.getInstance();
        // One listener for both: once the first has been told that a ship is gone, its id means nothing to a second one.
        SubLevelAdapter.registerShipListener(ship -> {
            simManager.releaseShip(ship);
            Turbines.releaseShip(ship);
            ServerLives.endShip(ship);
        });
        simManager.tellPlayersToo(Turbines::tell);
        simManager.tellPlayersToo(MachineRiders::tell);
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> Turbines.clear());
        NeoForge.EVENT_BUS.addListener(NeutronCommands::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(BodyWork::onLevelTick);
        NeoForge.EVENT_BUS.addListener(MachineManners::onLevelTick);
        NeoForge.EVENT_BUS.addListener(MachinePeople::onEntityTick);
        NeoForge.EVENT_BUS.addListener(MachinePeople::onEntityTicked);
        NeoForge.EVENT_BUS.addListener(MachineRiders::onEntityTicked);
        NeoForge.EVENT_BUS.addListener(MachineRiders::onStartTracking);
        NeoForge.EVENT_BUS.addListener(MachineRiders::onStopTracking);
        NeoForge.EVENT_BUS.addListener(StillWater::onFall);
        NeoForge.EVENT_BUS.addListener((AddReloadListenerEvent event) -> {
            Machines.listeners().forEach(event::addListener);
        });
        NeoForge.EVENT_BUS.addListener(Machines::onDatapackSync);
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> Machines.forgetServer());
        NeoForge.EVENT_BUS.addListener(MachineFeet::onChunkUnload);
        NeoForge.EVENT_BUS.addListener(MachineFeet::onServerStopping);
        NeoForge.EVENT_BUS.addListener(MachineFeet::onLevelUnload);
        NeoForge.EVENT_BUS.addListener(MachinePeople::onLevelUnload);
        NeoForge.EVENT_BUS.addListener(MachineRiders::onLevelUnload);
        NeoForge.EVENT_BUS.addListener(Drives::onLevelUnload);
        NeoForge.EVENT_BUS.addListener((BlockEvent.NeighborNotifyEvent event) -> {
            if (event.getLevel() instanceof ServerLevel level) {
                Plates.changed(level, event.getPos(), event.getState());
            }
        });
    }
}
