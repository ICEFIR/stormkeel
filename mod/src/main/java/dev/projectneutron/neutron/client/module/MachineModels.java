package dev.projectneutron.neutron.client.module;

import com.google.gson.JsonParseException;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/** All machines of the resource packs, from `assets/<namespace>/machines/<name>.json` with its `.obj` and `.mtl`. A damaged one is left out and named. */
public final class MachineModels extends SimplePreparableReloadListener<Map<ResourceLocation, MachineFaces>> {
    private static final Logger LOG = LogUtils.getLogger();
    private static final FileToIdConverter FILES = FileToIdConverter.json("machines");
    private static Map<ResourceLocation, MachineFaces> all = Map.of();

    static @Nullable MachineFaces get(ResourceLocation id) {
        return all.get(id);
    }

    @Override
    protected Map<ResourceLocation, MachineFaces> prepare(ResourceManager files, ProfilerFiller profiler) {
        Map<ResourceLocation, MachineFaces> read = new HashMap<>();
        for (ResourceLocation file : FILES.listMatchingResources(files).keySet()) {
            ResourceLocation id = FILES.fileToId(file);
            try {
                read.put(id, MachineFaces.read(id.toString(), text(files, file), text(files, file.withPath(p -> p.replaceFirst("json$", "obj"))), text(files, file.withPath(p -> p.replaceFirst("json$", "mtl")))));
            } catch (IOException | JsonParseException | IllegalStateException e) {
                LOG.error("machine {} cannot be used: {}", id, e.getMessage());
            }
        }
        return read;
    }

    private static String text(ResourceManager files, ResourceLocation file) throws IOException {
        try (var in = files.open(file)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Override
    protected void apply(Map<ResourceLocation, MachineFaces> read, ResourceManager files, ProfilerFiller profiler) {
        all = read;
    }
}
