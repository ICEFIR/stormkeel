package dev.projectneutron.neutron.client.effect;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import dev.projectneutron.neutron.Neutron;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

import java.util.HashMap;
import java.util.Map;

/** All effects of the resource packs. They are read again with F3+T, so one can tune them in the running game. */
final class Recipes extends SimpleJsonResourceReloadListener {
    Recipes() {
        super(new Gson(), "effects");
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> files, ResourceManager manager, ProfilerFiller profiler) {
        Map<ResourceLocation, Recipe> read = new HashMap<>();
        files.forEach((id, file) -> {
            try {
                read.put(id, Recipe.read(file.getAsJsonObject()));
            } catch (RuntimeException e) {
                Neutron.LOGGER.error("the effect {} cannot be read: {}", id, e.getMessage());
            }
        });
        Effects.cook(read);
    }
}
