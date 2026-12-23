package dev.projectneutron.neutron.client.plate;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.module.Plate;
import dev.projectneutron.neutron.module.PlateMesh;
import dev.projectneutron.neutron.module.Plates;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.client.event.AddSectionGeometryEvent;
import org.joml.Vector3d;

/** Draws standing plates into the chunk sections they lie in, so they cost nothing while nothing changes. */
public final class PlateLook {
    private PlateLook() {}

    public static void section(AddSectionGeometryEvent event) {
        BlockPos origin = event.getSectionOrigin();
        Level level = event.getLevel();
        if (!level.hasChunkAt(origin) || level.isOutsideBuildHeight(origin) || !level.getChunkAt(origin).getSection(level.getSectionIndex(origin.getY())).maybeHas(s -> s.is(NeutronBlocks.MODULE_BODY.get()))) {
            return;   // each piece of a plate lies in a space that it fills, or beside one
        }
        AABB room = new AABB(origin.getX(), origin.getY(), origin.getZ(), origin.getX() + 16, origin.getY() + 16, origin.getZ() + 16);
        List<Plate> here = Plates.near(level, room.deflate(0.01)).stream().map(Plates.Kept::plate).toList();
        Map<Plate, Set<BlockPos>> bodies = new HashMap<>();   // asked here, for other threads draw
        here.forEach(plate -> bodies.put(plate, plate.fills().keySet().stream().filter(at -> !level.isLoaded(at) || level.getBlockState(at).is(NeutronBlocks.MODULE_BODY.get())).collect(Collectors.toSet())));
        if (!here.isEmpty()) {
            event.addRenderer(context -> {
                VertexConsumer out = context.getOrCreateChunkBuffer(RenderType.solid());
                here.forEach(plate -> draw(plate, here, bodies.get(plate), room, context.getRegion(), context.getPoseStack(), out));
            });
        }
    }

    private static void draw(Plate plate, List<Plate> others, Set<BlockPos> bodies, AABB room, BlockAndTintGetter level, PoseStack pose, VertexConsumer out) {
        boolean gilded = plate.look.is(BuildingBlocks.GILDED_CERAMIC.get());   // white in the middle, with a band of gold round it
        TextureAtlasSprite face = sprite(gilded ? BuildingBlocks.WHITE_CERAMIC.get().defaultBlockState() : plate.look), edge = gilded ? sprite(BuildingBlocks.GOLD_TRIM.get().defaultBlockState()) : face;
        for (PlateMesh.Face each : PlateMesh.of(plate, others, gilded)) {
            Vector3d middle = new Vector3d();
            for (Vector3d p : each.at()) {
                middle.add(p);
            }
            middle.div(each.at().length);
            Vector3d n = each.normal();
            BlockPos home = PlateMesh.home(bodies, middle, n);
            if (home == null || !room.contains(home.getCenter())) {
                continue;   // another section draws it
            }
            float shade = (float) Math.min(1, n.x * n.x * 0.6 + n.y * n.y * (3 + n.y) / 4 + n.z * n.z * 0.8);   // the game's brightness, between its values for the six directions
            int light = light(level, middle, n), count = each.at().length;
            TextureAtlasSprite sprite = each.skin() == PlateMesh.Skin.EDGE ? edge : face;
            for (int k = 1; k + 1 < count; k += 2) {
                for (int i : new int[] {0, k, k + 1, Math.min(k + 2, count - 1)}) {
                    Vector3d at = each.at()[i];
                    out.addVertex(pose.last(), near(at.x - room.minX), near(at.y - room.minY), near(at.z - room.minZ)).setColor(shade, shade, shade, 1)
                        .setUv(sprite.getU(inside(each.uv()[i][0])), sprite.getV(inside(each.uv()[i][1]))).setLight(light).setNormal(pose.last(), (float) n.x, (float) n.y, (float) n.z);
                }
            }
        }
    }

    private static TextureAtlasSprite sprite(BlockState look) {
        var model = Minecraft.getInstance().getBlockRenderer().getBlockModel(look);
        List<BakedQuad> side = model.getQuads(look, Direction.NORTH, RandomSource.create(42));
        return side.isEmpty() ? model.getParticleIcon() : side.getFirst().getSprite();
    }

    /** Pieces that meet have to share the very same corners, or specks show between them. */
    private static float near(double x) {
        return (float) (Math.rint(x * 65536) / 65536);
    }

    /** A hair inside the picture: at its very border the next one in the atlas shows as specks. */
    private static float inside(float x) {
        return Math.clamp(x, 0.004f, 0.996f);
    }

    /** The brightest of three places before a face: one of them may lie inside a block that the plate runs into. */
    private static int light(BlockAndTintGetter level, Vector3d middle, Vector3d normal) {
        int block = 0, sky = 0;
        for (double off : new double[] {0.1, 0.6, 1.1}) {
            int here = LevelRenderer.getLightColor(level, BlockPos.containing(middle.x + off * normal.x, middle.y + off * normal.y, middle.z + off * normal.z));
            block = Math.max(block, LightTexture.block(here));
            sky = Math.max(sky, LightTexture.sky(here));
        }
        return LightTexture.pack(block, sky);
    }
}
