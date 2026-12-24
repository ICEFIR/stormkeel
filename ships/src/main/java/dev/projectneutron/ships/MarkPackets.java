package dev.projectneutron.ships;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;

/** What players aboard and the server tell each other about the ship's target. */
public final class MarkPackets {
    /** Instead of the number of a ship: the place is one of the world. */
    public static final int WORLD = -1;
    /** Instead of the number of a ship: nothing is marked. */
    public static final int NOTHING = -2;

    private MarkPackets() {}

    /**
     * A click: mark what I look at.
     *
     * @param poseTick the tick of the ship's pose that the player was shown, for whatever else flies was shown as late
     */
    public record Look(int ship, long poseTick, float yaw, float pitch) implements CustomPacketPayload {
        static final Type<Look> TYPE = new Type<>(ShipHostLevel.id("mark_look"));
        static final StreamCodec<FriendlyByteBuf, Look> CODEC = StreamCodec.of(
            (buf, look) -> buf.writeVarInt(look.ship).writeVarLong(look.poseTick).writeFloat(look.yaw).writeFloat(look.pitch),
            buf -> new Look(buf.readVarInt(), buf.readVarLong(), buf.readFloat(), buf.readFloat())
        );

        @Override
        public Type<Look> type() {
            return TYPE;
        }
    }

    /**
     * To everybody aboard, and only when it changes.
     *
     * @param atRing whether this player works the ring
     * @param target {@link #NOTHING}, {@link #WORLD}, or the ship that the place is aboard of and moves with. For a ship that this
     *     client is not shown it is {@link #WORLD}, said again and again as she moves
     */
    public record State(int ship, boolean atRing, int target, Vec3 place) implements CustomPacketPayload {
        static final Type<State> TYPE = new Type<>(ShipHostLevel.id("mark_state"));
        static final StreamCodec<FriendlyByteBuf, State> CODEC = StreamCodec.of(
            (buf, state) -> {
                buf.writeVarInt(state.ship).writeBoolean(state.atRing).writeInt(state.target);
                if (state.target != NOTHING) {
                    buf.writeVec3(state.place);
                }
            },
            buf -> {
                int ship = buf.readVarInt();
                boolean atRing = buf.readBoolean();
                int target = buf.readInt();
                return new State(ship, atRing, target, target == NOTHING ? Vec3.ZERO : buf.readVec3());
            }
        );

        static State nothing(int ship) {
            return new State(ship, false, NOTHING, Vec3.ZERO);
        }

        @Override
        public Type<State> type() {
            return TYPE;
        }
    }
}
