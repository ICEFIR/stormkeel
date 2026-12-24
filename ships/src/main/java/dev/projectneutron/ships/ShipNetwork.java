package dev.projectneutron.ships;

import dev.projectneutron.ships.mixin.BlockEntityConfigurationPacketAccessor;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufAllocator;
import io.netty.handler.codec.DecoderException;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Stream;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerGamePacketListener;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSignUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;

/** Ship packets. Ordinary packets about ship blocks travel unchanged inside an envelope that names the ship. */
public final class ShipNetwork {
    /** Set by the client half; receives every clientbound payload on the client's main thread. */
    public static BiConsumer<CustomPacketPayload, IPayloadContext> clientHandler = (payload, context) -> {};

    private ShipNetwork() {}

    /**
     * The start of a ship on a client. Ids are handed out once per world and never used again, so an id also names the
     * generation: a late packet for a removed ship finds no ship instead of the wrong one.
     */
    public record AddShip(int id, BlockPos origin, Vec3i size, ShipPose pose, long tick) implements CustomPacketPayload {
        static final Type<AddShip> TYPE = new Type<>(ShipHostLevel.id("ship_add"));
        static final StreamCodec<RegistryFriendlyByteBuf, AddShip> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, AddShip::id, BlockPos.STREAM_CODEC, AddShip::origin,
            BlockPos.STREAM_CODEC.map(pos -> new Vec3i(pos.getX(), pos.getY(), pos.getZ()), BlockPos::new), AddShip::size,
            ShipPose.STREAM_CODEC, AddShip::pose, ByteBufCodecs.VAR_LONG, AddShip::tick, AddShip::new
        );

        @Override
        public Type<AddShip> type() {
            return TYPE;
        }
    }

    /** A rider's place on the deck, counted from the ship's origin. */
    public record CrewMember(int entityId, float x, float y, float z) {
        static final StreamCodec<ByteBuf, CrewMember> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, CrewMember::entityId, ByteBufCodecs.FLOAT, CrewMember::x,
            ByteBufCodecs.FLOAT, CrewMember::y, ByteBufCodecs.FLOAT, CrewMember::z, CrewMember::new
        );
    }

    /** Sent every tick to everyone who sees the ship. The pivot never changes, so it travels only in {@link AddShip}. */
    public record MoveShip(int id, long tick, Vec3 position, Quaternionf rotation, List<CrewMember> crew) implements CustomPacketPayload {
        static final Type<MoveShip> TYPE = new Type<>(ShipHostLevel.id("ship_move"));
        static final StreamCodec<RegistryFriendlyByteBuf, MoveShip> CODEC = StreamCodec.of(
            (buf, move) -> {
                buf.writeVarInt(move.id).writeVarLong(move.tick).writeVec3(move.position);
                buf.writeQuaternion(move.rotation);
                CrewMember.CODEC.apply(ByteBufCodecs.list()).encode(buf, move.crew);
            },
            buf -> new MoveShip(
                buf.readVarInt(), buf.readVarLong(), buf.readVec3(), buf.readQuaternion(), CrewMember.CODEC.apply(ByteBufCodecs.list()).decode(buf)
            )
        );

        @Override
        public Type<MoveShip> type() {
            return TYPE;
        }
    }

    public record RemoveShip(int id) implements CustomPacketPayload {
        static final Type<RemoveShip> TYPE = new Type<>(ShipHostLevel.id("ship_remove"));
        static final StreamCodec<ByteBuf, RemoveShip> CODEC = ByteBufCodecs.VAR_INT.map(RemoveShip::new, RemoveShip::id);

        @Override
        public Type<RemoveShip> type() {
            return TYPE;
        }
    }

    /** A clientbound packet to be handled in the ship's level. */
    public record ToClient(int id, Packet<?> packet) implements CustomPacketPayload {
        static final Type<ToClient> TYPE = new Type<>(ShipHostLevel.id("ship_to_client"));
        static final StreamCodec<RegistryFriendlyByteBuf, ToClient> CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeVarInt(payload.id);
                clientbound(buf).encode(buf, uncheck(payload.packet));
            },
            buf -> new ToClient(buf.readVarInt(), clientbound(buf).decode(buf))
        );

        private static StreamCodec<ByteBuf, Packet<?>> clientbound(RegistryFriendlyByteBuf buf) {
            return uncheck(GameProtocols.CLIENTBOUND_TEMPLATE.bind(rebind(buf)).codec());
        }

        @Override
        public Type<ToClient> type() {
            return TYPE;
        }
    }

    /** A serverbound packet to be handled in the ship's level. {@code poseTick} names the pose the client was showing. */
    public record ToServer(int id, long poseTick, Packet<?> packet) implements CustomPacketPayload {
        private static final ThreadLocal<Boolean> DECODING = ThreadLocal.withInitial(() -> false);
        static final Type<ToServer> TYPE = new Type<>(ShipHostLevel.id("ship_to_server"));
        static final StreamCodec<RegistryFriendlyByteBuf, ToServer> CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeVarInt(payload.id).writeVarLong(payload.poseTick);
                serverbound(buf).encode(buf, uncheck(payload.packet));
            },
            buf -> {
                if (DECODING.get()) {
                    throw new DecoderException("A ship packet may not hold another one"); // Or a few bytes could nest forever.
                }
                DECODING.set(true);
                try {
                    return new ToServer(buf.readVarInt(), buf.readVarLong(), serverbound(buf).decode(buf));
                } finally {
                    DECODING.set(false);
                }
            }
        );

        private static StreamCodec<ByteBuf, Packet<?>> serverbound(RegistryFriendlyByteBuf buf) {
            return uncheck(GameProtocols.SERVERBOUND_TEMPLATE.bind(rebind(buf)).codec());
        }

        @Override
        public Type<ToServer> type() {
            return TYPE;
        }
    }

    /**
     * Client to server: a request to board, to walk to a place on the deck, or to leave it; {@code poseTick} names the
     * pose the client was showing. Server to client: stand there, or, when not aboard, you are on no ship.
     *
     * @param placement counts the server's own decisions about this player. A request that does not carry the newest
     *                  one was made before the client heard of it, and is ignored
     */
    public record Ride(int id, boolean aboard, Vec3 hostFeet, long poseTick, int placement) implements CustomPacketPayload {
        static final int NO_SHIP = -1;
        static final Type<Ride> TYPE = new Type<>(ShipHostLevel.id("ship_ride"));
        static final StreamCodec<RegistryFriendlyByteBuf, Ride> CODEC = StreamCodec.of(
            (buf, ride) -> {
                buf.writeVarInt(ride.id).writeBoolean(ride.aboard).writeVec3(ride.hostFeet);
                buf.writeVarLong(ride.poseTick).writeVarInt(ride.placement);
            },
            buf -> new Ride(buf.readVarInt(), buf.readBoolean(), buf.readVec3(), buf.readVarLong(), buf.readVarInt())
        );

        @Override
        public Type<Ride> type() {
            return TYPE;
        }
    }

    private static java.util.function.Function<ByteBuf, RegistryFriendlyByteBuf> rebind(RegistryFriendlyByteBuf outer) {
        return inner -> new RegistryFriendlyByteBuf(inner, outer.registryAccess(), outer.getConnectionType());
    }

    @SuppressWarnings("unchecked")
    private static <T> T uncheck(Object value) {
        return (T) value;
    }

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToClient(AddShip.TYPE, AddShip.CODEC, (payload, context) -> clientHandler.accept(payload, context));
        registrar.playToClient(MoveShip.TYPE, MoveShip.CODEC, (payload, context) -> clientHandler.accept(payload, context));
        registrar.playToClient(RemoveShip.TYPE, RemoveShip.CODEC, (payload, context) -> clientHandler.accept(payload, context));
        registrar.playToClient(ToClient.TYPE, ToClient.CODEC, (payload, context) -> clientHandler.accept(payload, context));
        registrar.playToClient(HelmPackets.State.TYPE, HelmPackets.State.CODEC, (payload, context) -> clientHandler.accept(payload, context));
        registrar.playToClient(MarkPackets.State.TYPE, MarkPackets.State.CODEC, (payload, context) -> clientHandler.accept(payload, context));
        registrar.playToServer(MarkPackets.Look.TYPE, MarkPackets.Look.CODEC, (payload, context) -> {
            ServerShip ship = ServerShips.get().byId(payload.ship());
            if (ship != null) {
                ship.mark.look((ServerPlayer) context.player(), payload);
            }
        });
        registrar.playToServer(HelmPackets.Keys.TYPE, HelmPackets.Keys.CODEC, (payload, context) -> {
            ServerShip ship = ServerShips.get().byId(payload.ship());
            if (ship != null) {
                ship.helm.keys((ServerPlayer) context.player(), payload.down() & 0xff);
            }
        });
        registrar.playToServer(ToServer.TYPE, ToServer.CODEC, (payload, context) -> handleInShip((ServerPlayer) context.player(), payload));
        registrar.playBidirectional(Ride.TYPE, Ride.CODEC, (payload, context) -> {
            if (context.flow().isServerbound()) {
                ShipPlayer.of((ServerPlayer) context.player()).handle(payload);
            } else {
                clientHandler.accept(payload, context);
            }
        });
    }

    static void send(ServerPlayer player, CustomPacketPayload payload) {
        player.connection.send(new ClientboundCustomPayloadPacket(payload));
    }

    static void sendInShip(ServerPlayer player, int shipId, Packet<?> packet) {
        send(player, new ToClient(shipId, packet));
    }

    /** How many bytes it is on its way to this player, before compression. */
    static int sizeOf(ServerPlayer player, CustomPacketPayload payload) {
        ByteBuf bytes = ByteBufAllocator.DEFAULT.buffer();
        try {
            ClientboundCustomPayloadPacket.GAMEPLAY_STREAM_CODEC.encode(
                new RegistryFriendlyByteBuf(bytes, player.registryAccess(), player.connection.getConnectionType()), new ClientboundCustomPayloadPacket(payload));
            return bytes.readableBytes();
        } finally {
            bytes.release();
        }
    }

    /** The block a packet acts on, for the few packets that may be addressed to a ship. */
    @Nullable
    public static BlockPos targetOf(Packet<?> packet) {
        return switch (packet) {
            case ServerboundUseItemOnPacket use -> use.getHitResult().getBlockPos();
            case ServerboundPlayerActionPacket action -> switch (action.getAction()) {
                case START_DESTROY_BLOCK, ABORT_DESTROY_BLOCK, STOP_DESTROY_BLOCK -> action.getPos();
                default -> null; // Dropping or releasing an item is not about a block.
            };
            case ServerboundSignUpdatePacket sign -> sign.getPos();
            // Create's value boxes, filters and machine screens. Other payloads name no block that could be checked.
            case ServerboundCustomPayloadPacket custom when custom.payload() instanceof BlockEntityConfigurationPacketAccessor machine ->
                machine.neutron$pos();
            default -> null;
        };
    }

    /** The only packets the envelope may carry. All others are refused, whatever they say. */
    static final Set<Class<?>> ABOARD = Set.of(
        ServerboundUseItemOnPacket.class, ServerboundUseItemPacket.class, ServerboundPlayerActionPacket.class, ServerboundInteractPacket.class,
        ServerboundSignUpdatePacket.class, ServerboundCustomPayloadPacket.class
    );

    /**
     * The server alone decides whether a packet may act aboard: right ship, right world, right block, within reach, and
     * allowed at that place in the world. Whoever handles the packet later may measure more generously.
     */
    static boolean mayActAboard(ServerPlayer player, ServerShip ship, Packet<?> packet) {
        if (!ABOARD.contains(packet.getClass()) || !ship.watchers.contains(player) || !ShipPlayer.of(player).canActOn(ship)) {
            return false;
        }
        if (packet instanceof ServerboundUseItemPacket) {
            // Names no block: the item finds its own target, so it is enough to be beside the ship.
            return ShipPlayer.of(player).isBeside(ship);
        }
        if (packet instanceof ServerboundInteractPacket interact) {
            Entity target = interact.getTarget(ship.host);
            return target != null && ShipPlayer.of(player).mayTouch(ship, target);
        }
        if (packet instanceof ServerboundSignUpdatePacket sign) {
            return ShipPlayer.of(player).mayWrite(ship, sign.getPos());
        }
        BlockPos target = targetOf(packet);
        return target != null && ShipPlayer.of(player).mayTouch(ship, target);
    }

    /** The client has already drawn the result of its click; an answer without a change makes it take that back. */
    private static void refuse(ServerPlayer player, ServerShip ship, Packet<?> packet) {
        int sequence = switch (packet) {
            case ServerboundUseItemOnPacket use -> use.getSequence();
            case ServerboundUseItemPacket use -> use.getSequence();
            case ServerboundPlayerActionPacket action -> action.getSequence();
            default -> -1;
        };
        if (sequence >= 0 && ship.watchers.contains(player)) {
            sendInShip(player, ship.id, new ClientboundBlockChangedAckPacket(sequence));
        }
    }

    /** Vanilla looks through the text first and writes it later, when the frame of the packet has closed. */
    private static void writeSign(ServerPlayer player, ServerShip ship, ServerboundSignUpdatePacket packet) {
        List<String> lines = Stream.of(packet.getLines()).map(ChatFormatting::stripFormatting).toList();
        player.getTextFilter().processMessageBundle(lines).thenAcceptAsync(filtered -> {
            if (ShipPlayer.of(player).mayWrite(ship, packet.getPos()) && ship.host.getBlockEntity(packet.getPos()) instanceof SignBlockEntity sign) {
                ShipFrame.run(player, ship, () -> sign.updateSignText(player, packet.isFrontText(), filtered));
            }
        }, player.server);
    }

    public static void handleInShip(ServerPlayer player, ToServer payload) {
        ServerShip ship = ServerShips.get().byId(payload.id);
        if (ship == null) {
            return;
        }
        if (!ShipPlayer.of(player).noticePose(ship, payload.poseTick) || !mayActAboard(player, ship, payload.packet)) {
            refuse(player, ship, payload.packet);
            return;
        }
        if (payload.packet instanceof ServerboundSignUpdatePacket sign) {
            writeSign(player, ship, sign);
            return;
        }
        Packet<ServerGamePacketListener> packet = uncheck(payload.packet);
        int worldSequence = player.connection.ackBlockChangesUpTo;
        player.connection.ackBlockChangesUpTo = -1;
        try {
            ShipPlayer.of(player).actOn(targetOf(payload.packet), payload.packet instanceof ServerboundInteractPacket interact ? interact.getTarget(ship.host) : null);
            ShipFrame.run(player, ship, () -> {
                packet.handle(player.connection);
                if (player.connection.ackBlockChangesUpTo > -1) {
                    player.connection.send(new ClientboundBlockChangedAckPacket(player.connection.ackBlockChangesUpTo));
                }
            });
        } finally {
            player.connection.ackBlockChangesUpTo = worldSequence;
        }
    }
}
