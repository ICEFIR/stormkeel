package dev.projectneutron.neutron.client.module;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import dev.projectneutron.neutron.client.module.MachineFaces.Face;
import dev.projectneutron.neutron.module.StillModelEntity;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.client.event.AddSectionGeometryEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.slf4j.Logger;

/**
 * Still models: `assets/<namespace>/still/<file>.obj` and `.mtl`, read as those of machines are. Their faces are written into the chunk
 * sections they lie in, like those of armor plates, so they cost nothing while nothing changes.
 *
 * Aboard a ship, and anywhere with Sodium, nothing is drawn of a section without a block. What reaches into such a one, like a gun barrel before the hull, goes with
 * the section of its keeper, which is never without one.
 */
public final class StillModels extends SimplePreparableReloadListener<Map<ResourceLocation, Map<String, List<Face>>>> {
    private static final Logger LOG = LogUtils.getLogger();
    private static final FileToIdConverter FILES = new FileToIdConverter("still", ".obj");
    private static Map<ResourceLocation, Map<String, List<Face>>> all = Map.of();
    /** The faces of each keeper by the section they lie in, places counted from the keeper's corner. Only the client's own thread asks. */
    private static final Map<StillModelEntity, Map<Long, List<Face>>> LIES = new HashMap<>();
    private static final Map<Long, Set<StillModelEntity>> IN = new HashMap<>();
    /** Those of these sections that have no block, as it was when they were last looked at. */
    private static final Set<Long> BARE = new HashSet<>();
    private static final int LOOK_AGAIN = 10;   // ticks

    @Override
    protected Map<ResourceLocation, Map<String, List<Face>>> prepare(ResourceManager files, ProfilerFiller profiler) {
        Map<ResourceLocation, Map<String, List<Face>>> read = new HashMap<>();
        for (ResourceLocation file : FILES.listMatchingResources(files).keySet()) {
            ResourceLocation id = FILES.fileToId(file);
            try {
                read.put(id, MachineFaces.meshes(text(files, file), MachineFaces.skins(text(files, file.withPath(p -> p.replaceFirst("obj$", "mtl"))), List.of())));
            } catch (IOException | RuntimeException e) {
                LOG.error("the still models {} cannot be read: {}", id, e.getMessage());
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
    protected void apply(Map<ResourceLocation, Map<String, List<Face>>> read, ResourceManager files, ProfilerFiller profiler) {
        all = read;
        List.copyOf(LIES.keySet()).forEach(StillModels::changed);
    }

    public static void forget() {
        LIES.clear();
        IN.clear();
        BARE.clear();
    }

    /** A section that has got its first block, or lost its last one, draws its faces itself from now on, or its keepers' sections do. */
    public static void onClientTick(ClientTickEvent.Post event) {
        Level level = Minecraft.getInstance().level;
        if (level == null || level.getGameTime() % LOOK_AGAIN != 0) {
            return;
        }
        if (LIES.keySet().removeIf(keeper -> keeper.getLevel() != level)) {   // a player who goes to another dimension leaves a world whole: nobody removes its blocks
            IN.values().forEach(keepers -> keepers.removeIf(keeper -> keeper.getLevel() != level));
            IN.values().removeIf(Set::isEmpty);
            BARE.retainAll(IN.keySet());
        }
        for (long section : List.copyOf(IN.keySet())) {
            if (bare(level, section) ? BARE.add(section) : BARE.remove(section)) {
                again(level, section);
                IN.get(section).forEach(keeper -> again(level, SectionPos.asLong(keeper.getBlockPos())));
            }
        }
    }

    private static boolean bare(Level level, long section) {
        SectionPos at = SectionPos.of(section);
        return !level.hasChunk(at.x(), at.z()) || level.isOutsideBuildHeight(at.minBlockY()) || level.getChunk(at.x(), at.z()).getSection(level.getSectionIndex(at.minBlockY())).hasOnlyAir();
    }

    private static void again(Level level, long section) {
        BlockPos middle = SectionPos.of(section).center();
        level.sendBlockUpdated(middle, level.getBlockState(middle), level.getBlockState(middle), Block.UPDATE_IMMEDIATE);
    }

    /** A keeper has come, changed or gone: the sections it was in and those it is in are made anew. */
    public static void changed(StillModelEntity keeper) {
        Level level = keeper.getLevel();
        Set<Long> touched = new HashSet<>(Set.of(SectionPos.asLong(keeper.getBlockPos())));
        Map<Long, List<Face>> was = LIES.remove(keeper);
        if (was != null) {
            for (long section : was.keySet()) {
                touched.add(section);
                IN.computeIfPresent(section, (k, set) -> set.remove(keeper) && set.isEmpty() ? null : set);
                if (!IN.containsKey(section)) {
                    BARE.remove(section);
                }
            }
        }
        if (!keeper.isRemoved()) {
            Map<Long, List<Face>> is = lie(keeper);
            LIES.put(keeper, is);
            for (long section : is.keySet()) {
                touched.add(section);
                IN.computeIfAbsent(section, k -> new HashSet<>()).add(keeper);
                if (bare(level, section)) {
                    BARE.add(section);
                }
            }
        }
        touched.forEach(section -> again(level, section));
    }

    private static Map<Long, List<Face>> lie(StillModelEntity keeper) {
        Map<Long, List<Face>> out = new HashMap<>();
        BlockPos home = keeper.getBlockPos();
        for (StillModelEntity.Placed one : keeper.models()) {
            List<Face> faces = all.getOrDefault(one.file(), Map.of()).get(one.shape());
            if (faces == null) {
                LOG.error("at {} there is no still model {} in {}", home.toShortString(), one.shape(), one.file());
                continue;
            }
            Matrix4f way = keeper.way(one);
            Matrix3f turn = way.normal(new Matrix3f());
            for (Face f : faces) {
                Vector3f middle = new Vector3f(), n = turn.transform(f.normal(), new Vector3f());
                float[] at = new float[12];
                for (int i = 0; i < 12; i += 3) {
                    Vector3f v = way.transformPosition(new Vector3f(f.at()[i], f.at()[i + 1], f.at()[i + 2]));
                    at[i] = v.x;
                    at[i + 1] = v.y;
                    at[i + 2] = v.z;
                    middle.add(v.mul(0.25f));
                }
                middle.sub(n.x * 0.01f, n.y * 0.01f, n.z * 0.01f);
                out.computeIfAbsent(SectionPos.asLong(home.offset((int) Math.floor(middle.x), (int) Math.floor(middle.y), (int) Math.floor(middle.z))), k -> new ArrayList<>())
                    .add(new Face(f.texture(), f.light(), f.clear(), at, f.uv(), n));
            }
        }
        return out;
    }

    public static void section(AddSectionGeometryEvent event) {
        BlockPos origin = event.getSectionOrigin();
        long section = SectionPos.asLong(origin);
        Map<BlockPos, List<Face>> faces = new HashMap<>();
        if (!BARE.contains(section)) {
            IN.getOrDefault(section, Set.of()).stream().filter(k -> k.getLevel() == event.getLevel()).forEach(k -> faces.put(k.getBlockPos(), new ArrayList<>(LIES.get(k).get(section))));
        }
        LIES.forEach((keeper, lies) -> {
            if (SectionPos.asLong(keeper.getBlockPos()) == section && keeper.getLevel() == event.getLevel()) {
                lies.forEach((other, some) -> {
                    if (BARE.contains(other)) {
                        faces.computeIfAbsent(keeper.getBlockPos(), k -> new ArrayList<>()).addAll(some);
                    }
                });
            }
        });
        if (faces.isEmpty()) {
            return;
        }
        event.addRenderer(context -> faces.forEach((home, all) -> draw(all, home, origin, context.getRegion(), context.getPoseStack().last(), context::getOrCreateChunkBuffer)));
    }

    private static void draw(List<Face> faces, BlockPos home, BlockPos origin, BlockAndTintGetter level, PoseStack.Pose pose, java.util.function.Function<RenderType, VertexConsumer> buffers) {
        var atlas = Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
        Map<ResourceLocation, TextureAtlasSprite> sprites = new HashMap<>();
        BlockPos off = home.subtract(origin);
        for (Face f : faces) {
            TextureAtlasSprite sprite = sprites.computeIfAbsent(f.texture(), atlas);
            VertexConsumer out = buffers.apply(f.clear() ? RenderType.translucent() : RenderType.solid());
            Vector3f n = f.normal();
            float bright = f.light() > 0 ? 1 : MachineRenderer.shade(n);
            int light = light(level, home, origin, f);
            for (int i = 0; i < 4; i++) {
                out.addVertex(pose, f.at()[3 * i] + off.getX(), f.at()[3 * i + 1] + off.getY(), f.at()[3 * i + 2] + off.getZ()).setColor(bright, bright, bright, 1)
                    .setUv(sprite.getU(f.uv()[2 * i]), sprite.getV(f.uv()[2 * i + 1])).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, n.x, n.y, n.z);
            }
        }
    }

    /** The brightest of three places before a face, as one of them may lie in a block; and never less than its own light. A section knows only those round it: beyond them the light at their edge counts. */
    private static int light(BlockAndTintGetter level, BlockPos home, BlockPos origin, Face f) {
        float x = 0, y = 0, z = 0;
        for (int i = 0; i < 12; i += 3) {
            x += f.at()[i] / 4;
            y += f.at()[i + 1] / 4;
            z += f.at()[i + 2] / 4;
        }
        int block = f.light(), sky = 0;
        for (float way : new float[] {0.1f, 0.6f, 1.1f}) {
            BlockPos at = home.offset((int) Math.floor(x + way * f.normal().x), (int) Math.floor(y + way * f.normal().y), (int) Math.floor(z + way * f.normal().z));
            int here = LevelRenderer.getLightColor(level, new BlockPos(near(at.getX(), origin.getX()), near(at.getY(), origin.getY()), near(at.getZ(), origin.getZ())));
            block = Math.max(block, LightTexture.block(here));
            sky = Math.max(sky, LightTexture.sky(here));
        }
        return LightTexture.pack(block, sky);
    }

    private static int near(int at, int origin) {
        return Math.clamp(at, origin - 16, origin + 31);
    }
}
