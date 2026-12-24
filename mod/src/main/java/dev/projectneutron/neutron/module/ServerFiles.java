package dev.projectneutron.neutron.module;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * What a kind of machine means for the game, one small file for each in a folder of its own beside `machines`. Only the server reads them:
 * players and films need none of it. A listener must be added behind {@link Machines}, which it asks; what is added first is ready first.
 */
final class ServerFiles<T> extends SimplePreparableReloadListener<Map<ResourceLocation, String>> {
    /** Refuses, by name, what could never work with this machine. */
    interface Form<T> {
        T read(Machine machine, @Nullable MachineMoves moves, JsonObject json);
    }

    private static final Logger LOG = LogUtils.getLogger();

    private final String folder;
    private final FileToIdConverter files;
    private final Form<T> form;
    private final T none;
    private volatile Map<ResourceLocation, T> all = Map.of();

    ServerFiles(String folder, Form<T> form, T none) {
        this.folder = folder;
        this.files = FileToIdConverter.json(folder);
        this.form = form;
        this.none = none;
    }

    String folder() {
        return folder;
    }

    T of(@Nullable ResourceLocation machine) {
        return machine == null ? none : all.getOrDefault(machine, none);
    }

    /** One more until the next reload, for tests; its machine must be known. */
    void learn(ResourceLocation id, String json) {
        Map<ResourceLocation, T> more = new HashMap<>(all);
        more.put(id, read(id, json));
        all = Map.copyOf(more);
    }

    private T read(ResourceLocation id, String json) {
        Machine machine = Machines.ofServer(id);
        if (machine == null) {
            throw new JsonParseException("there is no such machine");
        }
        return read(machine, Machines.movesOfServer(id), JsonParser.parseString(json));
    }

    /** Whatever is wrong with the file comes out as a {@link JsonParseException}, so that it cannot stop the others. */
    T read(Machine machine, @Nullable MachineMoves moves, JsonElement json) {
        try {
            return form.read(machine, moves, json.getAsJsonObject());
        } catch (IllegalStateException | ClassCastException | NumberFormatException | ArithmeticException | UnsupportedOperationException e) {
            throw new JsonParseException(e.getMessage(), e);
        }
    }

    @Override
    protected Map<ResourceLocation, String> prepare(ResourceManager from, ProfilerFiller profiler) {
        Map<ResourceLocation, String> out = new TreeMap<>();
        files.listMatchingResources(from).forEach((file, resource) -> {
            try (var in = resource.openAsReader()) {
                out.put(files.fileToId(file), in.lines().collect(Collectors.joining("\n")));
            } catch (IOException e) {
                LOG.error("{} cannot be read: {}", file, e.getMessage());
            }
        });
        return out;
    }

    /** A machine whose file is no good keeps its moves and is here without the rest. */
    @Override
    protected void apply(Map<ResourceLocation, String> read, ResourceManager from, ProfilerFiller profiler) {
        Map<ResourceLocation, T> known = new HashMap<>();
        read.forEach((id, json) -> {
            try {
                known.put(id, read(id, json));
            } catch (JsonParseException e) {
                LOG.error("{} of {} cannot be used: {}", folder, id, e.getMessage());
            }
        });
        all = Map.copyOf(known);
    }
}
