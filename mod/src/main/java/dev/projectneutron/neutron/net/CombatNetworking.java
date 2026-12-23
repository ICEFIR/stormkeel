package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.block.DeckGunBlockEntity;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.function.Consumer;

/** The messages of gun and shield, and of the sounds and sparks of the simulation. A client sets what it does with them when it starts. */
public final class CombatNetworking {
    public static final String PROTOCOL_VERSION = "10";

    private static volatile Consumer<NeutronSimEventsPayload> clientHandler = payload -> {};
    private static volatile Consumer<NeutronShieldsPayload> shieldsHandler = payload -> {};
    private static volatile Consumer<NeutronFlightsPayload> flightsHandler = payload -> {};

    private CombatNetworking() {}

    public static void registerClientHandler(Consumer<NeutronSimEventsPayload> handler) {
        if (handler != null) {
            clientHandler = handler;
        }
    }

    public static void registerShieldsHandler(Consumer<NeutronShieldsPayload> handler) {
        if (handler != null) {
            shieldsHandler = handler;
        }
    }

    public static void registerFlightsHandler(Consumer<NeutronFlightsPayload> handler) {
        if (handler != null) {
            flightsHandler = handler;
        }
    }

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(PROTOCOL_VERSION);
        registrar.playToClient(
            NeutronSimEventsPayload.TYPE,
            NeutronSimEventsPayload.STREAM_CODEC,
            CombatNetworking::handleSimEventsOnClient
        );
        registrar.playToClient(
            NeutronShieldsPayload.TYPE,
            NeutronShieldsPayload.STREAM_CODEC,
            (payload, context) -> context.enqueueWork(() -> shieldsHandler.accept(payload))
        );
        registrar.playToClient(
            NeutronFlightsPayload.TYPE,
            NeutronFlightsPayload.STREAM_CODEC,
            (payload, context) -> context.enqueueWork(() -> flightsHandler.accept(payload))
        );
        registrar.playToServer(
            NeutronPullTriggerPayload.TYPE,
            NeutronPullTriggerPayload.STREAM_CODEC,
            (payload, context) -> context.enqueueWork(() -> DeckGunBlockEntity.pullTrigger(context.player()))
        );
    }

    private static void handleSimEventsOnClient(NeutronSimEventsPayload payload, IPayloadContext context) {
        Consumer<NeutronSimEventsPayload> handler = clientHandler;
        context.enqueueWork(() -> handler.accept(payload));
    }
}
