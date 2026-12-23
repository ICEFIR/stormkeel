package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.block.DeckGunBlockEntity;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.lab.NeutronLabService;
import dev.projectneutron.neutron.module.PlatePlacement;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.function.Consumer;

/**
 * NeoForge 1.21.1 CustomPacketPayload registration for Stormkeel.
 *
 * Strictly free of any `net.minecraft.client.*` imports or class references; `NeutronClientMod`
 * (`Dist.CLIENT`) registers the concrete client handlers at client startup.
 */
public final class NeutronNetworking {
    public static final String PROTOCOL_VERSION = "7";

    private static volatile Consumer<NeutronSimEventsPayload> clientHandler = payload -> {};
    private static volatile Consumer<NeutronBattleSnapshotPayload> snapshotHandler = payload -> {};
    private static volatile Consumer<NeutronShieldsPayload> shieldsHandler = payload -> {};
    private static volatile Consumer<NeutronFlightsPayload> flightsHandler = payload -> {};
    private static volatile Consumer<NeutronOpenLabPayload> openLabHandler = payload -> {};
    private static volatile Consumer<NeutronMachinesPayload> machinesHandler = payload -> {};

    private NeutronNetworking() {}

    public static void registerClientHandler(Consumer<NeutronSimEventsPayload> handler) {
        if (handler != null) {
            clientHandler = handler;
        }
    }

    public static void registerSnapshotHandler(Consumer<NeutronBattleSnapshotPayload> handler) {
        if (handler != null) {
            snapshotHandler = handler;
        }
    }

    public static void registerShieldsHandler(Consumer<NeutronShieldsPayload> handler) {
        if (handler != null) {
            shieldsHandler = handler;
        }
    }

    public static void registerMachinesHandler(Consumer<NeutronMachinesPayload> handler) {
        machinesHandler = handler;
    }

    public static void registerFlightsHandler(Consumer<NeutronFlightsPayload> handler) {
        if (handler != null) {
            flightsHandler = handler;
        }
    }

    public static void registerOpenLabHandler(Consumer<NeutronOpenLabPayload> handler) {
        if (handler != null) {
            openLabHandler = handler;
        }
    }

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(PROTOCOL_VERSION);
        registrar.playToClient(
            NeutronSimEventsPayload.TYPE,
            NeutronSimEventsPayload.STREAM_CODEC,
            NeutronNetworking::handleSimEventsOnClient
        );
        registrar.playToClient(
            NeutronShipIdsPayload.TYPE,
            NeutronShipIdsPayload.STREAM_CODEC,
            (payload, context) -> context.enqueueWork(() -> SubLevelAdapter.acceptShipIds(payload))
        );
        registrar.playToClient(
            NeutronBattleSnapshotPayload.TYPE,
            NeutronBattleSnapshotPayload.STREAM_CODEC,
            NeutronNetworking::handleBattleSnapshotOnClient
        );
        registrar.playToClient(
            NeutronShieldsPayload.TYPE,
            NeutronShieldsPayload.STREAM_CODEC,
            (payload, context) -> context.enqueueWork(() -> shieldsHandler.accept(payload))
        );
        registrar.playToClient(NeutronMachinesPayload.TYPE, NeutronMachinesPayload.STREAM_CODEC, (payload, context) -> context.enqueueWork(() -> machinesHandler.accept(payload)));
        registrar.playToClient(
            NeutronFlightsPayload.TYPE,
            NeutronFlightsPayload.STREAM_CODEC,
            (payload, context) -> context.enqueueWork(() -> flightsHandler.accept(payload))
        );
        registrar.playToClient(
            NeutronOpenLabPayload.TYPE,
            NeutronOpenLabPayload.STREAM_CODEC,
            NeutronNetworking::handleOpenLabOnClient
        );
        registrar.playToServer(
            NeutronLabActionPayload.TYPE,
            NeutronLabActionPayload.STREAM_CODEC,
            NeutronNetworking::handleLabActionOnServer
        );
        registrar.playToServer(
            NeutronPullTriggerPayload.TYPE,
            NeutronPullTriggerPayload.STREAM_CODEC,
            (payload, context) -> context.enqueueWork(() -> DeckGunBlockEntity.pullTrigger(context.player()))
        );
        registrar.playToServer(PlatePlacement.TYPE, PlatePlacement.CODEC, (payload, context) -> context.enqueueWork(() -> payload.handle(context.player())));
    }

    private static void handleSimEventsOnClient(NeutronSimEventsPayload payload, IPayloadContext context) {
        Consumer<NeutronSimEventsPayload> handler = clientHandler;
        context.enqueueWork(() -> handler.accept(payload));
    }

    private static void handleBattleSnapshotOnClient(NeutronBattleSnapshotPayload payload, IPayloadContext context) {
        Consumer<NeutronBattleSnapshotPayload> handler = snapshotHandler;
        context.enqueueWork(() -> handler.accept(payload));
    }

    private static void handleOpenLabOnClient(NeutronOpenLabPayload payload, IPayloadContext context) {
        Consumer<NeutronOpenLabPayload> handler = openLabHandler;
        context.enqueueWork(() -> handler.accept(payload));
    }

    private static void handleLabActionOnServer(NeutronLabActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer serverPlayer) {
                NeutronLabService.handlePlayerAction(serverPlayer, payload);
            }
        });
    }
}
