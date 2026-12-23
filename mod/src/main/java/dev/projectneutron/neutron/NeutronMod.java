package dev.projectneutron.neutron;

import com.mojang.logging.LogUtils;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.block.OrnamentBlock;
import dev.projectneutron.neutron.block.line.LineMovement;
import dev.projectneutron.neutron.command.NeutronCommands;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.gametest.NeutronGameTests;
import dev.projectneutron.neutron.item.NeutronItems;
import dev.projectneutron.neutron.module.BodyWork;
import dev.projectneutron.neutron.module.MachineFeet;
import dev.projectneutron.neutron.module.MachinePeople;
import dev.projectneutron.neutron.module.Machines;
import dev.projectneutron.neutron.module.Plates;
import dev.projectneutron.neutron.net.NeutronNetworking;
import dev.projectneutron.neutron.sim.Armour;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.projectneutron.neutron.sound.NeutronSounds;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.slf4j.Logger;

@Mod(NeutronMod.MOD_ID)
public final class NeutronMod {
    public static final String MOD_ID = "neutron";
    public static final Logger LOGGER = LogUtils.getLogger();

    public NeutronMod(IEventBus modEventBus, ModContainer container) {
        LOGGER.info(
            "Stormkeel initializing (1.21.1 NeoForge + Rust SIMD sim bridge ABI v{})",
            NativeSimBridge.ABI_VERSION
        );

        container.registerConfig(ModConfig.Type.SERVER, NeutronConfig.SERVER_SPEC);

        // Mod-lifecycle registrations: machines, building blocks, items + creative tabs, 32 SoundEvents & CustomPacketPayloads.
        NeutronBlocks.register(modEventBus);
        NeutronItems.register(modEventBus);
        NeutronSounds.register(modEventBus);
        LineMovement.register();
        OrnamentBlock.registerMovement();
        modEventBus.addListener(Armour::register);
        modEventBus.addListener(NeutronNetworking::registerPayloads);
        modEventBus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(NeutronBlocks::registerStress));
        modEventBus.addListener(NeutronGameTests::registerGameTests);

        // Server-authoritative simulation runtime & /neutron command tree.
        NeutronSimManager simManager = NeutronSimManager.getInstance();
        SubLevelAdapter.registerShipListener(simManager::releaseShip);
        NeoForge.EVENT_BUS.addListener(simManager::onServerAboutToStart);
        NeoForge.EVENT_BUS.addListener(simManager::onServerStarted);
        NeoForge.EVENT_BUS.addListener(simManager::onServerTickPre);
        NeoForge.EVENT_BUS.addListener(simManager::onServerTickPost);
        NeoForge.EVENT_BUS.addListener(simManager::onEntityJoin);
        NeoForge.EVENT_BUS.addListener(simManager::onEntityLeave);
        NeoForge.EVENT_BUS.addListener(simManager::onExplosion);
        NeoForge.EVENT_BUS.addListener(simManager::onEntityTickPre);
        NeoForge.EVENT_BUS.addListener(simManager::onEntityTickPost);
        NeoForge.EVENT_BUS.addListener(simManager::onProjectileImpact);
        NeoForge.EVENT_BUS.addListener(simManager::onChunkUnload);
        NeoForge.EVENT_BUS.addListener(simManager::onServerStopping);
        NeoForge.EVENT_BUS.addListener(simManager::onPlayerLoggedIn);
        NeoForge.EVENT_BUS.addListener(simManager::onPlayerLoggedOut);
        NeoForge.EVENT_BUS.addListener(simManager::onServerStopped);
        NeoForge.EVENT_BUS.addListener(NeutronCommands::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(BodyWork::onLevelTick);
        NeoForge.EVENT_BUS.addListener(MachinePeople::onLevelTick);
        NeoForge.EVENT_BUS.addListener(MachinePeople::onEntityTick);
        NeoForge.EVENT_BUS.addListener(MachinePeople::onEntityTicked);
        NeoForge.EVENT_BUS.addListener((AddReloadListenerEvent event) -> event.addListener(new Machines()));
        NeoForge.EVENT_BUS.addListener(Machines::onDatapackSync);
        NeoForge.EVENT_BUS.addListener(MachineFeet::onChunkUnload);
        NeoForge.EVENT_BUS.addListener(MachineFeet::onServerStopping);
        NeoForge.EVENT_BUS.addListener(MachineFeet::onLevelUnload);
        NeoForge.EVENT_BUS.addListener(MachinePeople::onLevelUnload);
        NeoForge.EVENT_BUS.addListener((BlockEvent.NeighborNotifyEvent event) -> {
            if (event.getLevel() instanceof ServerLevel level) {
                Plates.changed(level, event.getPos(), event.getState());
            }
        });
    }
}
