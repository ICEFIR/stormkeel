package dev.projectneutron.neutron.client.module;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.client.mesh.KeptFaces;
import dev.projectneutron.neutron.client.module.WingPattern.Stuff;
import dev.projectneutron.neutron.compat.ShaderPacks;
import dev.projectneutron.neutron.module.ModuleFootEntity;
import dev.projectneutron.neutron.module.Wing;
import dev.projectneutron.neutron.module.WingShape;
import dev.projectneutron.neutron.module.WingShape.Pose;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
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
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

/** Draws a Fiorwing: the drum where it stands, each blade turned on its hinge. The panes shine by themselves, brighter once the wing is open. */
public final class WingRenderer implements BlockEntityRenderer<ModuleFootEntity> {
    private static final int LONGEST = Wing.MOST_ROWS + 1;
    private static final float[] PLAIN = {1, 1, 1, 1};
    /** From here on the added light would only shine through the haze. */
    private static final int FAR = 64;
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
        return ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "block/" + name);
    }

    static TextureAtlasSprite sprite(Stuff stuff) {
        return Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS).apply(TEXTURES.get(stuff));
    }

    /** The game's brightness of a side, between its fixed values for the six directions. */
    private static float shade(Vector3f n) {
        return Math.min(1, n.x * n.x * 0.6f + n.y * n.y * (3 + n.y) / 4 + n.z * n.z * 0.8f);
    }

    /** The places around a piece whose light counts. In doubles, as a ship's blocks lie millions of blocks out. */
    static List<BlockPos> around(Quaternionf turn, Vector3d from, float reach) {
        List<BlockPos> places = new ArrayList<>(6);
        for (float along = 1; along <= Math.max(1, reach); along += 3) {
            for (int side = -2; side <= 2; side += 4) {
                Vector3f at = turn.transform(new Vector3f(0, along, side));
                places.add(BlockPos.containing(from.x + at.x, from.y + at.y, from.z + at.z));
            }
        }
        return places;
    }

    /** The brightest of these places: a single one may lie in shade or in a solid block. */
    private static int light(ModuleFootEntity foot, Quaternionf turn, Vector3d from, float reach) {
        int block = 0, sky = 0;
        for (BlockPos at : around(turn, from, reach)) {
            int here = LevelRenderer.getLightColor(foot.getLevel(), at);
            block = Math.max(block, LightTexture.block(here));
            sky = Math.max(sky, LightTexture.sky(here));
        }
        return LightTexture.pack(block, sky);
    }

    /** One stiff piece of a wing: how it is turned, where it turns from the foot's corner, and the light on it. */
    private record Piece(WingMesh mesh, Quaternionf turn, Vector3f at, int light) {}

    /** All that the finished faces of a wing at rest depend on. */
    private record Look(int heard, Direction out, Pose pose, double opened, List<Integer> light) {}

    /** A stiff piece without its light: its faces, and the way from the foot's corner to them. */
    record Solid(WingMesh mesh, Matrix4f place) {}

    /** The pieces as they stand in this tick, for those who do not draw them. */
    static List<Solid> solids(ModuleFootEntity foot) {
        List<Solid> solids = new ArrayList<>(3);
        solids.add(new Solid(DRUM, new Matrix4f().translation(0.5f, 0.5f, 0.5f).rotate(new Quaternionf(WingShape.frame(foot.wing().out(), foot.wing().pose().roll())))));
        for (boolean lower : new boolean[] {false, true}) {
            int rows = foot.wing().rows(lower);
            if (rows > 0) {
                Vector3d hinge = WingShape.hinge(foot.wing().out(), foot.wing().pose(), lower).add(0.5, 0.5, 0.5);
                solids.add(new Solid(blade(rows, foot.wing().tip(lower)), new Matrix4f().translation((float) hinge.x, (float) hinge.y, (float) hinge.z)
                    .rotate(new Quaternionf(WingShape.turn(foot.wing().out(), foot.wing().pose(), lower, foot.wing().opened(0))))));
            }
        }
        return solids;
    }

    private static List<Piece> pieces(ModuleFootEntity foot, double opened) {
        Vector3d corner = new Vector3d(foot.getBlockPos().getX(), foot.getBlockPos().getY(), foot.getBlockPos().getZ());
        Quaternionf still = new Quaternionf(WingShape.frame(foot.wing().out(), foot.wing().pose().roll()));
        List<Piece> pieces = new ArrayList<>(3);
        pieces.add(new Piece(DRUM, still, new Vector3f(0.5f, 0.5f, 0.5f), light(foot, new Quaternionf(still).rotateX((float) Math.PI / 2), new Vector3d(corner).add(0.5, 0.5, 0.5), 4)));
        for (boolean lower : new boolean[] {false, true}) {
            int rows = foot.wing().rows(lower);
            if (rows > 0) {
                Quaternionf turn = new Quaternionf(WingShape.turn(foot.wing().out(), foot.wing().pose(), lower, opened));
                Vector3d hinge = WingShape.hinge(foot.wing().out(), foot.wing().pose(), lower).add(0.5, 0.5, 0.5);
                pieces.add(new Piece(blade(rows, foot.wing().tip(lower)), turn, new Vector3f((float) hinge.x, (float) hinge.y, (float) hinge.z), light(foot, turn, hinge.add(corner), rows)));
            }
        }
        return pieces;
    }

    @Override
    public void render(ModuleFootEntity foot, float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        double opened = foot.wing().opened(partial);
        List<Piece> pieces = pieces(foot, opened);
        boolean near = pose.last().pose().getTranslation(new Vector3f()).lengthSquared() < FAR * FAR;
        if (foot.wing().moving()) {
            faces(pieces, opened, false, pose, buffers.getBuffer(RenderType.solid()));
        } else {
            Look look = new Look(foot.wing().heard(), foot.wing().out(), foot.wing().pose(), opened, pieces.stream().map(Piece::light).toList());
            KeptFaces.draw(foot, 0, look, pose, buffers, 1, (at, out) -> faces(pieces, opened, false, at, out));
        }
        if (near && !ShaderPacks.inUse()) {   // some packs draw a layer that adds light black, and the pane beneath is bright by itself
            faces(pieces, opened, true, pose, buffers.getBuffer(RenderType.eyes(TextureAtlas.LOCATION_BLOCKS)));   // adds light
        }
        if (foot.wing().stuck() != null) {
            float beat = 0.5f + 0.5f * Mth.sin((foot.getLevel().getGameTime() % 1000 + partial) * 0.6f);
            LevelRenderer.renderLineBox(pose, buffers.getBuffer(RenderType.lines()), new AABB(foot.wing().stuck()).inflate(0.02), 1, 0.25f + 0.5f * beat, 0.1f, 1);
        }
    }

    private static void faces(List<Piece> pieces, double opened, boolean shining, PoseStack pose, VertexConsumer out) {
        float glow = Mth.lerp((float) Mth.smoothstep(Mth.clamp((opened - 0.8) / 0.2, 0, 1)), 0.7f, 1);   // the light comes up as the movement ends
        for (Piece piece : pieces) {
            pose.pushPose();
            pose.translate(piece.at.x, piece.at.y, piece.at.z);
            pose.mulPose(piece.turn);
            draw(piece.mesh, piece.turn, shining ? 0.12f * glow * glow : glow, shining ? LightTexture.FULL_BRIGHT : piece.light, pose, out, shining, PLAIN, WingRenderer::sprite);
            pose.popPose();
        }
    }

    /** All faces, or `lit` only those that shine, a little before the pane: in one plane with it they would come and go. */
    static void draw(WingMesh mesh, Quaternionf turn, float glow, int light, PoseStack pose, VertexConsumer out, boolean lit, float[] tint, Function<Stuff, TextureAtlasSprite> sprites) {
        Stuff last = null;
        TextureAtlasSprite sprite = null;
        Vector3f normal = new Vector3f();
        for (WingMesh.Face face : mesh.faces) {
            boolean shines = face.stuff() == Stuff.PANE || face.stuff() == Stuff.PALE;
            if (lit && !shines) {
                continue;
            }
            if (face.stuff() != last) {
                last = face.stuff();
                sprite = sprites.apply(last);
            }
            float bright = shines ? glow : shade(turn.transform(face.normal(), normal));
            float[] c = face.corners();
            float before = lit ? 0.01f : 0;
            for (int i = 0; i < 20; i += 5) {
                out.addVertex(pose.last(), c[i] + before * face.normal().x, c[i + 1] + before * face.normal().y, c[i + 2] + before * face.normal().z).setColor(bright * tint[0], bright * tint[1], bright * tint[2], tint[3]).setUv(sprite.getU(c[i + 3]), sprite.getV(c[i + 4]))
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
