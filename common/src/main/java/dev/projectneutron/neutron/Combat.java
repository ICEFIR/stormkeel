package dev.projectneutron.neutron;

import dev.projectneutron.neutron.block.CombatBlocks;
import dev.projectneutron.neutron.command.CombatCommands;
import dev.projectneutron.neutron.item.CombatItems;
import dev.projectneutron.neutron.life.ServerLives;
import dev.projectneutron.neutron.net.CombatNetworking;
import dev.projectneutron.neutron.sim.Armour;
import dev.projectneutron.neutron.sim.BlockChanges;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.projectneutron.neutron.sound.NeutronSounds;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Gun and shield, and the simulation behind them, with all they register. The mod they run in only has to call this. */
public final class Combat {
    private Combat() {}

    public static void register(IEventBus modEventBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, NeutronConfig.SERVER_SPEC);
        CombatBlocks.register(modEventBus);
        CombatItems.register(modEventBus);
        NeutronSounds.register(modEventBus);
        modEventBus.addListener(Armour::register);
        modEventBus.addListener(CombatNetworking::registerPayloads);
        modEventBus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(CombatBlocks::registerStress));

        NeutronSimManager simManager = NeutronSimManager.getInstance();
        BlockChanges.listen(simManager::onBlockReplaced);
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
        NeoForge.EVENT_BUS.addListener(simManager::onLevelUnload);
        NeoForge.EVENT_BUS.addListener(simManager::onServerStopping);
        NeoForge.EVENT_BUS.addListener(simManager::onPlayerLoggedIn);
        NeoForge.EVENT_BUS.addListener(simManager::onPlayerLoggedOut);
        NeoForge.EVENT_BUS.addListener(simManager::onPlayerChangedDimension);
        NeoForge.EVENT_BUS.addListener(simManager::onServerStopped);
        NeoForge.EVENT_BUS.addListener(CombatCommands::onRegisterCommands);
        ServerLives.register();
    }
}
