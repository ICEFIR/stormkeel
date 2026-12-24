package dev.projectneutron.neutron.client.module;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import dev.projectneutron.neutron.client.module.MachineFaces.Face;
import dev.projectneutron.neutron.compat.ShaderPacks;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.module.StillLimits;
import dev.projectneutron.neutron.module.StillModelEntity;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.AddSectionGeometryEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.slf4j.Logger;

/**
 * Still models: `assets/<namespace>/still/<file>.obj` and `.mtl`, read as those of machines are. All that one keeper names is one mesh on
 * the graphics card, drawn by its {@link StillModelRenderer}, however far it reaches and whatever lies in the chunk sections there. Each
 * face has the light of its own place. That is looked at again when the game makes one of these sections anew, as it does when light or
 * blocks change there, and when the light at some places round the keeper is another. The light in the blocks of a ship does not know where
 * she is; so in a hall no face of her models is brighter by the sky than its place in the hall.
 */
public final class StillModels extends SimplePreparableReloadListener<Map<ResourceLocation, Map<String, List<Face>>>> {
    private static final Logger LOG = LogUtils.getLogger();
    private static final FileToIdConverter FILES = new FileToIdConverter("still", ".obj");
    private static Map<ResourceLocation, Map<String, List<Face>>> all = Map.of();
    /** Ticks between two looks at the light: a mesh is not made anew more often, however much changes. */
    private static final int LOOK_AGAIN = 10;

    /** What a keeper shows, places counted from its corner. */
    static final class Lie {
        final List<Face> solid, clear;
        final AABB box;
        private final Set<Long> sections;
        private final BlockPos[] watched;
        /** Another one means that the mesh is made anew. */
        Object look = new Object();
        private int[] light;
        private boolean asked;

        private Lie(StillModelEntity keeper, List<Face> faces) {
            solid = faces.stream().filter(f -> !f.clear()).toList();
            clear = faces.stream().filter(Face::clear).toList();
            BlockPos home = keeper.getBlockPos();
            Vector3f low = new Vector3f(), high = new Vector3f(1);
            Set<Long> in = new HashSet<>();
            for (Face f : faces) {
                for (int i = 0; i < 12; i += 3) {
                    Vector3f v = new Vector3f(f.at()[i], f.at()[i + 1], f.at()[i + 2]);
                    low.min(v);
                    high.max(v);
                    in.add(SectionPos.asLong(home.offset((int) Math.floor(v.x), (int) Math.floor(v.y), (int) Math.floor(v.z))));
                }
            }
            sections = Set.copyOf(in);
            box = new AABB(low.x, low.y, low.z, high.x, high.y, high.z).move(home);
            watched = new BlockPos[27];
            for (int i = 0; i < 27; i++) {
                watched[i] = BlockPos.containing(box.minX + (box.maxX - box.minX) * (i % 3) / 2, box.minY + (box.maxY - box.minY) * (i / 3 % 3) / 2, box.minZ + (box.maxZ - box.minZ) * (i / 9) / 2);
            }
        }

        private void look(StillModelEntity keeper) {
            Level level = keeper.getLevel();
            Around around = Around.of(keeper);
            int[] now = Arrays.stream(watched).mapToInt(at -> around.dim(LevelRenderer.getLightColor(level, at), Vec3.atCenterOf(at))).toArray();
            if (asked || light != null && !Arrays.equals(light, now)) {
                look = new Object();
            }
            asked = false;
            light = now;
        }
    }

    /**
     * The world round a ship as her models meet it now. `ship` is null on the ground, where a place knows its own light, and with a shader
     * pack: that has its own light for the blocks of a ship and does not darken them in a hall, so her models would be darker than she is.
     * Shaders of our own are no pack, and with them the sky stays limited.
     */
    private record Around(Level level, BlockPos home, SubLevelAdapter.@Nullable View ship) {
        static Around of(StillModelEntity keeper) {
            Level level = keeper.getLevel();
            BlockPos home = keeper.getBlockPos();
            return new Around(level, home, ShaderPacks.inUse() || SubLevelAdapter.shipAt(level, home) == null ? null : SubLevelAdapter.viewOf(level, home));
        }

        /** The light of a place aboard, its sky no brighter than in the world there. */
        int dim(int light, Vec3 at) {
            if (ship == null) {
                return light;
            }
            Vector3d off = ship.turn().transform(new Vector3d(at.x - home.getX(), at.y - home.getY(), at.z - home.getZ()));
            BlockPos there = BlockPos.containing(ship.corner().x + off.x, ship.corner().y + off.y, ship.corner().z + off.z);
            return level.isLoaded(there) ? LightTexture.pack(LightTexture.block(light), Math.min(LightTexture.sky(light), level.getBrightness(LightLayer.SKY, there))) : light;
        }
    }

    /** Only the client's own thread asks. */
    private static final Map<StillModelEntity, Lie> LIES = new HashMap<>();
    private static final Map<Long, Set<Lie>> IN = new HashMap<>();

    static @Nullable Lie of(StillModelEntity keeper) {
        return LIES.get(keeper);
    }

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
            byte[] bytes = in.readNBytes(StillLimits.BYTES + 1);
            if (bytes.length > StillLimits.BYTES) {
                throw new IOException(file + " is larger than " + StillLimits.BYTES + " bytes");
            }
            return new String(bytes, StandardCharsets.UTF_8);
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
    }

    public static void onClientTick(ClientTickEvent.Post event) {
        Level level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        for (StillModelEntity keeper : List.copyOf(LIES.keySet())) {
            if (keeper.getLevel() != level) {   // a player who goes to another dimension leaves a world whole: nobody removes its blocks
                drop(keeper);
            } else if (Math.floorMod(level.getGameTime() + keeper.getBlockPos().hashCode(), LOOK_AGAIN) == 0) {   // not all of a ship in one tick
                LIES.get(keeper).look(keeper);
            }
        }
    }

    /** The game makes a section anew: a block or the light has changed there. */
    public static void section(AddSectionGeometryEvent event) {
        for (Lie lie : IN.getOrDefault(SectionPos.asLong(event.getSectionOrigin()), Set.of())) {
            lie.asked = true;
        }
    }

    private static void drop(StillModelEntity keeper) {
        Lie was = LIES.remove(keeper);
        if (was != null) {
            for (long section : was.sections) {
                IN.computeIfPresent(section, (k, some) -> some.remove(was) && some.isEmpty() ? null : some);
            }
        }
    }

    /** A keeper has come, changed or gone. */
    public static void changed(StillModelEntity keeper) {
        drop(keeper);
        if (!keeper.isRemoved()) {
            Lie lie = new Lie(keeper, faces(keeper));
            LIES.put(keeper, lie);
            lie.sections.forEach(section -> IN.computeIfAbsent(section, k -> new HashSet<>()).add(lie));
        }
    }

    private static List<Face> faces(StillModelEntity keeper) {
        List<Face> out = new ArrayList<>();
        BlockPos home = keeper.getBlockPos();
        if (!StillLimits.fit(keeper.models().stream().mapToInt(one -> all.getOrDefault(one.file(), Map.of()).getOrDefault(one.shape(), List.of()).size()))) {   // asked before any face is copied: a short list can name a large shape a thousand times
            LOG.error("the still models of the unseen block at {} have more than {} faces: none is shown", home.toShortString(), StillLimits.FACES);
            return out;
        }
        for (StillModelEntity.Placed one : keeper.models()) {
            List<Face> faces = all.getOrDefault(one.file(), Map.of()).get(one.shape());
            if (faces == null) {
                LOG.error("at {} there is no still model {} in {}", home.toShortString(), one.shape(), one.file());
                continue;
            }
            Matrix4f way = keeper.way(one);
            Matrix3f turn = way.normal(new Matrix3f());
            for (Face f : faces) {
                float[] at = new float[12];
                for (int i = 0; i < 12; i += 3) {
                    Vector3f v = way.transformPosition(new Vector3f(f.at()[i], f.at()[i + 1], f.at()[i + 2]));
                    at[i] = v.x;
                    at[i + 1] = v.y;
                    at[i + 2] = v.z;
                }
                out.add(new Face(f.texture(), f.light(), f.clear(), at, f.uv(), turn.transform(f.normal(), new Vector3f())));
            }
        }
        return out;
    }

    /** Writes faces with the light that is at their places now. */
    static void write(StillModelEntity keeper, List<Face> faces, PoseStack.Pose pose, VertexConsumer out) {
        Around around = Around.of(keeper);
        for (Face f : faces) {
            MachineRenderer.write(List.of(f), MachineRenderer::shade, light(around, f), pose, out, MachineRenderer::sprite);
        }
    }

    /** The brightest of three places before a face, as one of them may lie in a block. */
    private static int light(Around around, Face f) {
        float x = 0, y = 0, z = 0;
        for (int i = 0; i < 12; i += 3) {
            x += f.at()[i] / 4;
            y += f.at()[i + 1] / 4;
            z += f.at()[i + 2] / 4;
        }
        int block = 0, sky = 0;
        for (float way : new float[] {0.1f, 0.6f, 1.1f}) {
            int here = LevelRenderer.getLightColor(around.level, around.home.offset((int) Math.floor(x + way * f.normal().x), (int) Math.floor(y + way * f.normal().y), (int) Math.floor(z + way * f.normal().z)));
            block = Math.max(block, LightTexture.block(here));
            sky = Math.max(sky, LightTexture.sky(here));
        }
        return around.dim(LightTexture.pack(block, sky), Vec3.atLowerCornerOf(around.home).add(x + 0.6 * f.normal().x, y + 0.6 * f.normal().y, z + 0.6 * f.normal().z));
    }
}
