package dev.projectneutron.neutron.client.module;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.client.module.WingPattern.Stuff;
import dev.projectneutron.neutron.module.ModuleFootEntity;
import dev.projectneutron.neutron.module.Wing;
import dev.projectneutron.neutron.module.WingShape;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

/** Draws a Fiorwing: the drum where it stands, each blade turned on its hinge. The panes shine by themselves, brighter once the wing is open. */
public final class WingRenderer implements BlockEntityRenderer<ModuleFootEntity> {
    private static final int LONGEST = Wing.MOST_ROWS + 1;
    private static final float[] PLAIN = {1, 1, 1, 1};
    /** The added light of open panes fades out between these distances: farther away it would only shine through the haze. */
    private static final int NEAR = 32, FAR = 48;
    private static final float ADDED = 0.12f;
    /** By the number of rows, then without and with a tip. */
    private static final WingMesh[][] BLADES = new WingMesh[LONGEST + 1][2];
    private static final WingMesh[][] LAST = new WingMesh[LONGEST + 1][2];
    static final WingMesh DRUM = WingMesh.of(WingPattern.drum(), 0, 0, -0.5f).plate(Stuff.PALE, -1, -0.125f, 1, 0.125f, 3.505f);
    private static final Map<Stuff, ResourceLocation> TEXTURES = new EnumMap<>(Map.of(Stuff.GOLD, texture("gold_trim"), Stuff.WHITE, texture("white_ceramic"), Stuff.DARK, texture("dusk_plate"),
        Stuff.RIB, texture("dusk_rib"), Stuff.PANE, texture("fiorwing_pane"), Stuff.PALE, texture("fiorwing_pale")));

    static WingMesh blade(int rows, boolean tip) {
        WingMesh[] known = BLADES[rows];
        int i = tip ? 1 : 0;
        if (known[i] == null) {
            known[i] = hinged(WingMesh.of(WingPattern.blade(rows, tip), 0, 0.5f, -0.75f));
        }
        return known[i];
    }

    private static WingMesh hinged(WingMesh blade) {
        return blade.roll(-2.45f, -1.56f, 0.44f).roll(-1.5f, -0.6f, 0.44f).roll(0.6f, 1.5f, 0.44f).roll(1.56f, 2.45f, 0.44f);
    }

    /** Only what the next row, or the tip, adds to a blade of so many rows. */
    static WingMesh lastRow(int rows, boolean tip) {
        WingMesh[] known = LAST[rows];
        int i = tip ? 1 : 0;
        if (known[i] == null) {
            Map<BlockPos, Stuff> cells = WingPattern.blade(rows + (tip ? 0 : 1), tip);
            cells.keySet().removeIf(at -> at.getY() < 2 * rows && (rows > 0 || at.getY() < -1));
            WingMesh last = WingMesh.of(cells, 0, 0.5f, -0.75f);
            known[i] = rows == 0 ? hinged(last) : last;
        }
        return known[i];
    }

    private static ResourceLocation texture(String name) {
        return ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "block/" + name);
    }

    static TextureAtlasSprite sprite(Stuff stuff) {
        return Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS).apply(TEXTURES.get(stuff));
    }

    /** The game's brightness of a side, between its fixed values for the six directions. */
    private static float shade(Vector3f n) {
        return Math.min(1, n.x * n.x * 0.6f + n.y * n.y * (3 + n.y) / 4 + n.z * n.z * 0.8f);
    }

    /** The brightest light in some places around a piece: its own places may lie in shade or in a solid block. */
    private static int light(ModuleFootEntity foot, Quaternionf turn, Vector3d from, float reach) {
        int block = 0, sky = 0;
        for (float along = 1; along <= Math.max(1, reach); along += 3) {
            for (int side = -2; side <= 2; side += 4) {
                Vector3f at = turn.transform(new Vector3f(0, along, side));
                int here = LevelRenderer.getLightColor(foot.getLevel(), BlockPos.containing(from.x + at.x, from.y + at.y, from.z + at.z));
                block = Math.max(block, LightTexture.block(here));
                sky = Math.max(sky, LightTexture.sky(here));
            }
        }
        return LightTexture.pack(block, sky);
    }

    @Override
    public void render(ModuleFootEntity foot, float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        double opened = foot.wing().opened(partial);
        float glow = glow(opened);
        boolean still = WingStill.isInSections(foot);
        if (!still) {
            WingStill.offer(foot);
        }
        float added = ADDED * lit(opened) * Mth.clamp((FAR - pose.last().pose().getTranslation(new Vector3f()).length()) / (FAR - NEAR), 0, 1);
        if (still && added == 0) {
            return;   // all of it is in the sections
        }
        Vector3d corner = new Vector3d(foot.getBlockPos().getX(), foot.getBlockPos().getY(), foot.getBlockPos().getZ());
        Quaternionf turnOut = new Quaternionf(WingShape.frame(foot.wing().out(), foot.wing().pose().roll()));
        piece(DRUM, still, added, turnOut, new Vector3f(0.5f, 0.5f, 0.5f), glow, still ? 0 : light(foot, new Quaternionf(turnOut).rotateX((float) Math.PI / 2), new Vector3d(corner).add(0.5, 0.5, 0.5), 4), pose, buffers);
        for (boolean lower : new boolean[] {false, true}) {
            int rows = foot.wing().rows(lower);
            if (rows > 0) {
                Quaternionf turn = new Quaternionf(WingShape.turn(foot.wing().out(), foot.wing().pose(), lower, opened));
                Vector3d hinge = WingShape.hinge(foot.wing().out(), foot.wing().pose(), lower).add(corner).add(0.5, 0.5, 0.5);
                piece(blade(rows, foot.wing().tip(lower)), still, added, turn, new Vector3f((float) (hinge.x - corner.x), (float) (hinge.y - corner.y), (float) (hinge.z - corner.z)), glow, still ? 0 : light(foot, turn, hinge, rows), pose, buffers);
            }
        }
        if (foot.wing().stuck() != null) {
            float beat = 0.5f + 0.5f * Mth.sin((foot.getLevel().getGameTime() % 1000 + partial) * 0.6f);
            LevelRenderer.renderLineBox(pose, buffers.getBuffer(RenderType.lines()), new AABB(foot.wing().stuck()).inflate(0.02), 1, 0.25f + 0.5f * beat, 0.1f, 1);
        }
    }

    private static void piece(WingMesh mesh, boolean onlyLight, float added, Quaternionf turn, Vector3f at, float glow, int light, PoseStack pose, MultiBufferSource buffers) {
        pose.pushPose();
        pose.translate(at.x, at.y, at.z);
        pose.mulPose(turn);
        if (!onlyLight) {
            draw(mesh, turn, glow, light, pose, buffers.getBuffer(RenderType.solid()), false, PLAIN, WingRenderer::sprite);
        }
        if (added > 0) {
            draw(mesh, turn, added, LightTexture.FULL_BRIGHT, pose, buffers.getBuffer(RenderType.eyes(TextureAtlas.LOCATION_BLOCKS)), true, PLAIN, WingRenderer::sprite);   // shader packs let this layer glow
        }
        pose.popPose();
    }

    /** The light comes up as the movement ends: 0 on the way, 1 open. */
    private static float lit(double opened) {
        return (float) Mth.smoothstep(Mth.clamp((opened - 0.8) / 0.2, 0, 1));
    }

    static float glow(double opened) {
        return Mth.lerp(lit(opened), 0.7f, 1);
    }

    /** One face of a wing at rest in a chunk section, lit by the brightest of three places before it: one may lie inside of what it touches. `at` and the pose count from the section's corner. */
    static void still(WingMesh.Face face, Vector3f normal, Quaternionf turn, Vector3f at, float glow, BlockAndTintGetter level, BlockPos section, Matrix4f pose, VertexConsumer out) {
        boolean shines = shines(face);
        float bright = shines ? glow : shade(normal);
        TextureAtlasSprite sprite = sprite(face.stuff());
        float[] c = face.corners();
        Vector3f[] corners = new Vector3f[4];
        Vector3f middle = new Vector3f();
        for (int i = 0; i < 4; i++) {
            corners[i] = turn.transform(new Vector3f(c[5 * i], c[5 * i + 1], c[5 * i + 2])).add(at);
            middle.add(corners[i].x / 4, corners[i].y / 4, corners[i].z / 4);
        }
        int block = 0, sky = 0;
        for (float off = 0.1f; !shines && off < 1.2f; off += 0.5f) {
            int here = LevelRenderer.getLightColor(level, BlockPos.containing(section.getX() + middle.x + off * normal.x, section.getY() + middle.y + off * normal.y, section.getZ() + middle.z + off * normal.z));
            block = Math.max(block, LightTexture.block(here));
            sky = Math.max(sky, LightTexture.sky(here));
        }
        int light = shines ? LightTexture.FULL_BRIGHT : LightTexture.pack(block, sky);
        for (int i = 0; i < 4; i++) {
            out.addVertex(pose, corners[i].x, corners[i].y, corners[i].z).setColor(bright, bright, bright, 1).setUv(sprite.getU(c[5 * i + 3]), sprite.getV(c[5 * i + 4])).setLight(light).setNormal(normal.x, normal.y, normal.z);
        }
    }

    private static boolean shines(WingMesh.Face face) {
        return face.stuff() == Stuff.PANE || face.stuff() == Stuff.PALE;
    }

    /** All faces, or `lit` only those that shine. */
    static void draw(WingMesh mesh, Quaternionf turn, float glow, int light, PoseStack pose, VertexConsumer out, boolean lit, float[] tint, Function<Stuff, TextureAtlasSprite> sprites) {
        Stuff last = null;
        TextureAtlasSprite sprite = null;
        Vector3f normal = new Vector3f();
        for (WingMesh.Face face : mesh.faces) {
            boolean shines = shines(face);
            if (lit && !shines) {
                continue;
            }
            if (face.stuff() != last) {
                last = face.stuff();
                sprite = sprites.apply(last);
            }
            float bright = shines ? glow : shade(turn.transform(face.normal(), normal));
            float[] c = face.corners();
            for (int i = 0; i < 20; i += 5) {
                out.addVertex(pose.last(), c[i], c[i + 1], c[i + 2]).setColor(bright * tint[0], bright * tint[1], bright * tint[2], tint[3]).setUv(sprite.getU(c[i + 3]), sprite.getV(c[i + 4]))
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(shines ? LightTexture.FULL_BRIGHT : light).setNormal(pose.last(), face.normal().x, face.normal().y, face.normal().z);
            }
        }
    }

    @Override
    public boolean shouldRenderOffScreen(ModuleFootEntity foot) {
        return true;
    }

    @Override
    public int getViewDistance() {
        return 256;
    }

    @Override
    public AABB getRenderBoundingBox(ModuleFootEntity foot) {
        return new AABB(foot.getBlockPos()).inflate(LONGEST + 5);
    }
}
