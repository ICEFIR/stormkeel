package dev.projectneutron.ships;

import com.mojang.logging.LogUtils;
import dev.projectneutron.neutron.Building;
import dev.projectneutron.neutron.client.BuildingClient;
import dev.projectneutron.neutron.client.ClientLives;
import dev.projectneutron.neutron.compat.Surroundings;
import dev.projectneutron.neutron.gametest.Leftovers;
import dev.projectneutron.neutron.life.ServerLives;
import dev.projectneutron.ships.client.ClientShips;
import dev.projectneutron.ships.client.HelmControls;
import dev.projectneutron.ships.client.MarkControls;
import java.util.List;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.datamaps.RegisterDataMapTypesEvent;
import org.slf4j.Logger;

/** Ships moved by our own engine, kept apart from the mod until they replace Sable there. */
@Mod(NeutronShips.MOD_ID)
public final class NeutronShips {
    public static final String MOD_ID = "neutron_ships";
    public static final Logger LOGGER = LogUtils.getLogger();

    public NeutronShips(IEventBus modBus) {
        ServerLives.register();
        ServerShips.register();
        ShipBlocks.register(modBus);
        Surroundings.use(new ShipSurroundings());
        Building.register(modBus);
        if (FMLEnvironment.dist.isClient()) {
            ClientLives.register(modBus);
            BuildingClient.register(modBus);
            ClientShips.register();
            HelmControls.register(modBus);
            MarkControls.register(modBus);
        }
        modBus.addListener(ShipNetwork::registerPayloads);
        modBus.addListener((RegisterDataMapTypesEvent event) -> event.register(HullMaterial.DATA));
        modBus.addListener((RegisterGameTestsEvent event) -> {
            Leftovers.ask(() -> ServerShips.get().all().stream().map(ship -> "ship " + ship.id + " at " + ship.pose().position()).toList());
            List.of(
                ModuleGameTests.class, CreateShipGameTests.class, ShipCargoGameTests.class, ShipEntityGameTests.class, ShipFlightGameTests.class,
                ShipInteractionGameTests.class, ShipIsolationGameTests.class, ShipLightGameTests.class, ShipRiderGameTests.class, ShipRulesGameTests.class
            ).forEach(event::register);
        });
    }
}
