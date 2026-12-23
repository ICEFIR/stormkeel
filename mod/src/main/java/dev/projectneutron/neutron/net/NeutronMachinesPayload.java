package dev.projectneutron.neutron.net;

import dev.projectneutron.neutron.NeutronMod;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/** One of the machines a server knows, as its file has it. All of them follow each other, to whoever joins and after a reload; `of` is 0 if there is none. */
public record NeutronMachinesPayload(int at, int of, ResourceLocation id, String json) implements CustomPacketPayload {
    public static final int MOST = 256;
    /** Of one file, without its blanks. */
    public static final int MOST_LETTERS = 200_000;

    public static final Type<NeutronMachinesPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "machines"));
    public static final StreamCodec<FriendlyByteBuf, NeutronMachinesPayload> STREAM_CODEC = StreamCodec.of((buf, one) -> {
        buf.writeVarInt(one.at);
        buf.writeVarInt(one.of);
        buf.writeResourceLocation(one.id);
        buf.writeUtf(one.json, MOST_LETTERS);
    }, buf -> new NeutronMachinesPayload(buf.readVarInt(), buf.readVarInt(), buf.readResourceLocation(), buf.readUtf(MOST_LETTERS)));

    public static List<NeutronMachinesPayload> all(Map<ResourceLocation, String> machines) {
        if (machines.isEmpty()) {
            return List.of(new NeutronMachinesPayload(0, 0, TYPE.id(), ""));
        }
        List<NeutronMachinesPayload> out = new ArrayList<>();
        machines.forEach((id, json) -> out.add(new NeutronMachinesPayload(out.size(), machines.size(), id, json)));
        return out;
    }

    @Override
    public Type<NeutronMachinesPayload> type() {
        return TYPE;
    }

    /** Puts together what arrives. */
    public static final class Arriving {
        private final Map<ResourceLocation, String> so = new HashMap<>();
        private int next, of;

        /** All machines once the last one has come, else null. What does not follow what came before is dropped. */
        public @Nullable Map<ResourceLocation, String> take(NeutronMachinesPayload one) {
            if (one.at == 0) {
                clear();
                of = one.of;
            }
            if (one.of != of || of < 0 || of > MOST || one.at != next || of > 0 && (one.at >= of || so.put(one.id, one.json) != null)) {
                clear();
                next = -1;   // until a new row begins
                return null;
            }
            if (of > 0 && ++next < of) {
                return null;
            }
            Map<ResourceLocation, String> all = Map.copyOf(so);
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
