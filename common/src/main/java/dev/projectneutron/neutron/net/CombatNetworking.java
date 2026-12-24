package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.block.DeckGunBlockEntity;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.function.Consumer;

/** The messages of gun and shield, and of the sounds and sparks of the simulation. A client sets what it does with them when it starts. */
public final class CombatNetworking {
    public static final String PROTOCOL_VERSION = "20";

    private static volatile Consumer<NeutronSimEventsPayload> clientHandler = payload -> {};
    private static volatile Consumer<NeutronShieldsPayload> shieldsHandler = payload -> {};
    private static volatile FlightsHandler flightsHandler = new FlightsHandler(payload -> {}, payload -> {});

    /** What comes of guns and missiles: the news of each tick, and smoke that hangs there already. */
    private record FlightsHandler(Consumer<NeutronFlightsPayload> news, Consumer<NeutronCloudsPayload> clouds) {}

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

    public static void registerFlightsHandler(Consumer<NeutronFlightsPayload> news, Consumer<NeutronCloudsPayload> clouds) {
        flightsHandler = new FlightsHandler(news, clouds);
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
            (payload, context) -> context.enqueueWork(() -> flightsHandler.news.accept(payload))
        );
        registrar.playToClient(
            NeutronCloudsPayload.TYPE,
            NeutronCloudsPayload.STREAM_CODEC,
            (payload, context) -> context.enqueueWork(() -> flightsHandler.clouds.accept(payload))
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
