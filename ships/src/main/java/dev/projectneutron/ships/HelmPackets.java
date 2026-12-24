package dev.projectneutron.ships;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/** What the one at the helm and the server tell each other. */
public final class HelmPackets {
    public static final int AHEAD = 1;
    public static final int ASTERN = 2;
    public static final int PORT = 4;
    public static final int STARBOARD = 8;
    public static final int UP = 16;
    public static final int DOWN = 32;
    public static final int LEAVE = 64;
    /** Not a key but a choice: drive by the levers, whatever control there is. */
    public static final int BY_HAND = 128;
    /** The client repeats itself this often, in ticks, also when nothing changes. */
    public static final int REPEAT = 10;

    private HelmPackets() {}

    /** Which keys are down. The server alone works out what that means for the ship. */
    public record Keys(int ship, byte down) implements CustomPacketPayload {
        static final Type<Keys> TYPE = new Type<>(ShipHostLevel.id("helm_keys"));
        static final StreamCodec<ByteBuf, Keys> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Keys::ship, ByteBufCodecs.BYTE, Keys::down, Keys::new);

        @Override
        public Type<Keys> type() {
            return TYPE;
        }
    }

    /** What the thrusters do: shares from 0 to 1 of what they can lift, push and turn, what they can lift next to the ship's weight, and the power for it. */
    public record Drive(float lift, float push, float turn, float reserve, float kilowatts) {
        static Optional<Drive> of(@Nullable ShipDrive drive) {
            return drive == null ? Optional.empty()
                : Optional.of(new Drive((float) drive.lift, (float) drive.push, (float) drive.turn, (float) drive.reserve, (float) drive.kilowatts));
        }

        static final StreamCodec<ByteBuf, Drive> CODEC = StreamCodec.composite(
            ByteBufCodecs.FLOAT, Drive::lift, ByteBufCodecs.FLOAT, Drive::push, ByteBufCodecs.FLOAT, Drive::turn,
            ByteBufCodecs.FLOAT, Drive::reserve, ByteBufCodecs.FLOAT, Drive::kilowatts, Drive::new
        );
    }

    /**
     * To the one at the helm only.
     *
     * @param yours  false once: from now on the keys are the player's own again
     * @param byHand whether the levers count, by choice or for want of a control that can do more
     * @param ahead  the levers or the wish, each from -1 to 1
     * @param speed  metres per second
     * @param drive  empty for a ship without thrusters
     */
    public record State(int ship, boolean yours, boolean byHand, byte generation, float ahead, float turn, float climb, float speed, Optional<Drive> drive) implements CustomPacketPayload {
        private static final StreamCodec<ByteBuf, Optional<Drive>> DRIVE = ByteBufCodecs.optional(Drive.CODEC);
        static final Type<State> TYPE = new Type<>(ShipHostLevel.id("helm_state"));
        static final StreamCodec<ByteBuf, State> CODEC = StreamCodec.of(
            (buf, state) -> {
                ByteBufCodecs.VAR_INT.encode(buf, state.ship);
                buf.writeBoolean(state.yours).writeBoolean(state.byHand).writeByte(state.generation);
                buf.writeFloat(state.ahead).writeFloat(state.turn).writeFloat(state.climb).writeFloat(state.speed);
                DRIVE.encode(buf, state.drive);
            },
            buf -> new State(ByteBufCodecs.VAR_INT.decode(buf), buf.readBoolean(), buf.readBoolean(), buf.readByte(), buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat(), DRIVE.decode(buf))
        );

        @Override
        public Type<State> type() {
            return TYPE;
        }
    }
}
