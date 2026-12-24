package dev.projectneutron.neutron.module;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * What can be asked of a machine in more than one way, from `data/<namespace>/machine_orders/<name>.json`:
 * `{"load": ["load from deck", "load from below"]}`. The first sequence that nothing hinders runs. Only the server reads this.
 */
public record MachineOrders(Map<String, List<String>> ways) {
    static final MachineOrders NONE = new MachineOrders(Map.of());
    static final ServerFiles<MachineOrders> FILES = new ServerFiles<>("machine_orders", MachineOrders::read, NONE);

    static MachineOrders read(Machine machine, @Nullable MachineMoves moves, JsonObject json) {
        Map<String, List<String>> out = new HashMap<>();
        json.entrySet().forEach(e -> {
            List<String> ways = StreamSupport.stream(e.getValue().getAsJsonArray().spliterator(), false).map(JsonElement::getAsString).toList();
            if (ways.isEmpty()) {
                throw new JsonParseException("there is no way to " + e.getKey());
            }
            for (String way : ways) {
                if (moves == null || !moves.sequences().containsKey(way)) {
                    throw new JsonParseException(e.getKey() + " asks for " + way + ", and there is no such sequence");
                }
            }
            if (moves.sequences().containsKey(e.getKey())) {
                throw new JsonParseException(e.getKey() + " is a sequence already");
            }
            out.put(e.getKey(), ways);
        });
        return new MachineOrders(Map.copyOf(out));
    }

    /** The sequences to try, one after the other. What is no order is the name of a sequence. */
    List<String> ways(String asked) {
        return ways.getOrDefault(asked, List.of(asked));
    }

    /** For tests, see {@link ServerFiles#learn}. */
    public static void learn(ResourceLocation id, String json) {
        FILES.learn(id, json);
    }
}
