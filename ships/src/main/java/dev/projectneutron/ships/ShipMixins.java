package dev.projectneutron.ships;

import java.util.List;
import java.util.Set;
import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** Leaves out {@link ShipChunks} beside a mod that makes chunks in its own way. Ships then keep Minecraft's wide ring of chunks: more memory, nothing else. */
public final class ShipMixins implements IMixinConfigPlugin {
    private static final String OTHER = "c2me";
    private static final Set<String> OWN_CHUNKS = Set.of("ChunkGenerationTaskMixin", "ChunkRequestMixin", "ChunkRingMixin");

    static boolean hasOwnChunks() {
        return LoadingModList.get().getModFileById(OTHER) == null;
    }

    @Override
    public void onLoad(String mixinPackage) {
        if (!hasOwnChunks()) {
            LoggerFactory.getLogger(ShipMixins.class).info("{} makes the chunks here, so each ship holds more of them than it needs", OTHER);
        }
    }

    @Override
    public boolean shouldApplyMixin(String target, String mixin) {
        return hasOwnChunks() || !OWN_CHUNKS.contains(mixin.substring(mixin.lastIndexOf('.') + 1));
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public void acceptTargets(Set<String> ours, Set<String> others) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {}

    @Override
    public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
}
