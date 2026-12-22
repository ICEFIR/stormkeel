package dev.projectneutron.ships;

import dev.projectneutron.ships.gametest.ModuleGameTests;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

/** Ships moved by our own engine, kept apart from the mod until they replace Sable there. */
@Mod(NeutronShips.MOD_ID)
public final class NeutronShips {
    public static final String MOD_ID = "neutron_ships";

    public NeutronShips(IEventBus modBus) {
        modBus.addListener((RegisterGameTestsEvent event) -> event.register(ModuleGameTests.class));
    }
}
