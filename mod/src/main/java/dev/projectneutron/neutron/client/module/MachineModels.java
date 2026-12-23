package dev.projectneutron.neutron.client.module;

import com.google.gson.JsonParseException;
import com.mojang.logging.LogUtils;
import dev.projectneutron.neutron.module.Machine;
import dev.projectneutron.neutron.module.MachineMoves;
import dev.projectneutron.neutron.module.Machines;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.ResourceLocationException;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * How machines look: `assets/<namespace>/machines/<name>.obj` and `.mtl` of the resource packs, joined with what the server says of them.
 * Either may come first or anew, and then all faces are made anew. A machine without both halves, or whose halves do not fit, is not drawn.
 */
public final class MachineModels extends SimplePreparableReloadListener<Map<ResourceLocation, MachineModels.Files>> {
    record Files(String obj, String mtl) {}

    private static final Logger LOG = LogUtils.getLogger();
    private static final FileToIdConverter FILES = new FileToIdConverter("machines", ".obj");
    private static Map<ResourceLocation, Files> looks = Map.of();
    private static Map<ResourceLocation, MachineFaces> all = Map.of();

    static @Nullable MachineFaces get(ResourceLocation id) {
        return all.get(id);
    }

    @Override
    protected Map<ResourceLocation, Files> prepare(ResourceManager files, ProfilerFiller profiler) {
        Map<ResourceLocation, Files> read = new HashMap<>();
        for (ResourceLocation file : FILES.listMatchingResources(files).keySet()) {
            try {
                read.put(FILES.fileToId(file), new Files(text(files, file), text(files, file.withPath(p -> p.replaceFirst("obj$", "mtl")))));
            } catch (IOException e) {
                LOG.error("the look of machine {} cannot be read: {}", FILES.fileToId(file), e.getMessage());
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
    protected void apply(Map<ResourceLocation, Files> read, ResourceManager files, ProfilerFiller profiler) {
        looks = read;
        join();
    }

    /** Call when the machines of the server have changed. */
    public static void join() {
        all = join(Machines.ofClient(), Machines.movesOfClient(), looks);
    }

    static Map<ResourceLocation, MachineFaces> join(Map<ResourceLocation, Machine> machines, Map<ResourceLocation, MachineMoves> moves, Map<ResourceLocation, Files> looks) {
        Map<ResourceLocation, MachineFaces> out = new HashMap<>();
        machines.forEach((id, machine) -> {
            Files look = looks.get(id);
            if (look == null) {
                LOG.error("machine {} has no look in the resource packs", id);
                return;
            }
            try {
                out.put(id, MachineFaces.of(machine, moves.get(id), look.obj, look.mtl));
            } catch (JsonParseException | ResourceLocationException e) {
                LOG.error("machine {} cannot be drawn: {}", id, e.getMessage());
            }
        });
        return Map.copyOf(out);
    }
}
