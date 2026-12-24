package dev.projectneutron.neutron.module;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * What a kind of machine means for the game, one small file for each in a folder of its own beside `machines`. Only the server knows them:
 * players and films need none of it. {@link Machines} reads them together with the machines.
 */
final class ServerFiles<T> {
    /** Refuses, by name, what could never work with this machine. */
    interface Form<T> {
        T read(Machine machine, @Nullable MachineMoves moves, JsonObject json);
    }

    /** What came of reading all of them. `refused` are the machines that have such a file, but one that cannot be used. */
    record Checked<T>(Map<ResourceLocation, T> all, Set<ResourceLocation> refused, List<String> faults) {
        static <T> Checked<T> nothing() {
            return new Checked<>(Map.of(), Set.of(), List.of());
        }
    }

    private static final Logger LOG = LogUtils.getLogger();

    private final String folder;
    private final Form<T> form;
    private final T none;
    private volatile Checked<T> now = Checked.nothing();

    ServerFiles(String folder, Form<T> form, T none) {
        this.folder = folder;
        this.form = form;
        this.none = none;
    }

    String folder() {
        return folder;
    }

    T of(@Nullable ResourceLocation machine) {
        return machine == null ? none : now.all.getOrDefault(machine, none);
    }

    /** Whether this machine has such a file, but one that cannot be used. That is not the same as having none. */
    boolean refuses(@Nullable ResourceLocation machine) {
        return machine != null && now.refused.contains(machine);
    }

    /** Reads all of them for these machines, and changes nothing. A machine whose file is no good keeps its moves, and it is remembered that the file was refused. */
    Checked<T> check(Machines.Texts texts, Map<ResourceLocation, Machine> machines, Map<ResourceLocation, MachineMoves> moves) {
        Map<ResourceLocation, T> all = new HashMap<>();
        Set<ResourceLocation> refused = new HashSet<>(texts.bad().keySet());
        List<String> faults = new ArrayList<>(texts.bad().values());
        texts.good().forEach((id, text) -> {
            try {
                Machine machine = machines.get(id);
                if (machine == null) {
                    throw new JsonParseException("there is no such machine");
                }
                all.put(id, read(machine, moves.get(id), JsonParser.parseString(text)));
            } catch (JsonParseException e) {
                faults.add(folder + " of " + id + " cannot be used: " + e.getMessage());
                refused.add(id);
            }
        });
        return new Checked<>(Map.copyOf(all), Set.copyOf(refused), List.copyOf(faults));
    }

    Checked<T> now() {
        return now;
    }

    void take(Checked<T> next) {
        now = next;
    }

    /** One more until the next reload, for tests; its machine must be known. A bad one is refused, as when a world is opened. */
    void learn(ResourceLocation id, String json) {
        Machine machine = Machines.ofServer(id);
        MachineMoves moves = Machines.movesOfServer(id);
        Checked<T> one = check(new Machines.Texts(Map.of(id, json), Map.of()), machine == null ? Map.of() : Map.of(id, machine), moves == null ? Map.of() : Map.of(id, moves));
        one.faults.forEach(LOG::error);
        Map<ResourceLocation, T> all = new HashMap<>(now.all);
        Set<ResourceLocation> refused = new HashSet<>(now.refused);
        all.remove(id);
        refused.remove(id);
        all.putAll(one.all);
        refused.addAll(one.refused);
        now = new Checked<>(Map.copyOf(all), Set.copyOf(refused), List.of());
    }

    /** Whatever is wrong with the file comes out as a {@link JsonParseException}, so that it cannot stop the others. */
    T read(Machine machine, @Nullable MachineMoves moves, JsonElement json) {
        try {
            return form.read(machine, moves, json.getAsJsonObject());
        } catch (IllegalStateException | ClassCastException | NumberFormatException | ArithmeticException | UnsupportedOperationException e) {
            throw new JsonParseException(e.getMessage(), e);
        }
    }
}
