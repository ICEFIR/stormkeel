package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.Neutron;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/** One of the machines a server knows, as its files have it. All of them follow each other, to whoever joins and after a reload; `of` is 0 if there is none. */
public record NeutronMachinesPayload(int at, int of, ResourceLocation id, Files files) implements CustomPacketPayload {
    public static final int MOST = 256;
    /** Of one file, without its blanks. */
    public static final int MOST_LETTERS = 200_000, MOST_LETTERS_OF_MOVES = 100_000, MOST_LETTERS_OF_CRANE = 20_000;

    /** `moves` is empty if the machine does nothing by itself, `crane` if it has none. */
    public record Files(String machine, String moves, String crane) {}

    public static final Type<NeutronMachinesPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "machines"));
    public static final StreamCodec<FriendlyByteBuf, NeutronMachinesPayload> STREAM_CODEC = StreamCodec.of((buf, one) -> {
        buf.writeVarInt(one.at);
        buf.writeVarInt(one.of);
        buf.writeResourceLocation(one.id);
        buf.writeUtf(one.files.machine, MOST_LETTERS);
        buf.writeUtf(one.files.moves, MOST_LETTERS_OF_MOVES);
        buf.writeUtf(one.files.crane, MOST_LETTERS_OF_CRANE);
    }, buf -> new NeutronMachinesPayload(buf.readVarInt(), buf.readVarInt(), buf.readResourceLocation(), new Files(buf.readUtf(MOST_LETTERS), buf.readUtf(MOST_LETTERS_OF_MOVES), buf.readUtf(MOST_LETTERS_OF_CRANE))));

    public static List<NeutronMachinesPayload> all(Map<ResourceLocation, Files> machines) {
        if (machines.isEmpty()) {
            return List.of(new NeutronMachinesPayload(0, 0, TYPE.id(), new Files("", "", "")));
        }
        List<NeutronMachinesPayload> out = new ArrayList<>();
        machines.forEach((id, files) -> out.add(new NeutronMachinesPayload(out.size(), machines.size(), id, files)));
        return out;
    }

    @Override
    public Type<NeutronMachinesPayload> type() {
        return TYPE;
    }

    /** Puts together what arrives. */
    public static final class Arriving {
        private final Map<ResourceLocation, Files> so = new HashMap<>();
        private int next, of;

        /** All machines once the last one has come, else null. What does not follow what came before is dropped. */
        public @Nullable Map<ResourceLocation, Files> take(NeutronMachinesPayload one) {
            if (one.at == 0) {
                clear();
                of = one.of;
            }
            if (one.of != of || of < 0 || of > MOST || one.at != next || of > 0 && (one.at >= of || so.put(one.id, one.files) != null)) {
                clear();
                next = -1;   // until a new row begins
                return null;
            }
            if (of > 0 && ++next < of) {
                return null;
            }
            Map<ResourceLocation, Files> all = Map.copyOf(so);
            clear();
            next = -1;
            return all;
        }

        public void clear() {
            so.clear();
            next = 0;
        }
    }
}
