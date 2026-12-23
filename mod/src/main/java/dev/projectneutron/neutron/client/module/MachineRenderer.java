package dev.projectneutron.neutron.client.module;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.client.mesh.KeptFaces;
import dev.projectneutron.neutron.client.module.MachineFaces.Face;
import dev.projectneutron.neutron.module.Machine;
import dev.projectneutron.neutron.module.MachineFootEntity;
import dev.projectneutron.neutron.module.MachinePose;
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
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Draws a machine part by part, each where {@link MachinePose} puts it. */
public final class MachineRenderer implements BlockEntityRenderer<MachineFootEntity> {
    /** Side brightness lies in the corners of a kept mesh. A turning part gets a new mesh after so many degrees, long before one sees it. */
    private static final float STEP = 10;

    /** All that the finished faces of a part depend on: the file they come from, how the part is turned, and the light on it. */
    private record Look(MachineFaces from, int x, int y, int z, int light) {}

    @Override
    public void render(MachineFootEntity foot, float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        MachineFaces faces = foot.machine() == null ? null : MachineModels.get(foot.machine());
        if (faces == null) {
            return;
        }
        Machine machine = faces.machine();
        Matrix4f frame = foot.frame(machine);
        int lead = machine.part(foot.joint());
        Matrix4f[] places = MachinePose.of(machine, lead < 0 ? Map.of() : Map.of(lead, foot.valueAt((double) foot.getLevel().getGameTime() + partial)));
        for (int i = 0; i < places.length; i++) {
            List<Face> mine = faces.of(i);
            if (mine.isEmpty()) {
                continue;
            }
            Matrix4f place = new Matrix4f(frame).mul(places[i]);
            Matrix3f turn = place.normal(new Matrix3f());
            int lit = light(foot, place, mine);
            pose.pushPose();
            pose.mulPose(place);
            if (mine.stream().anyMatch(f -> !f.clear())) {
                KeptFaces.draw(foot, i, look(faces, turn, lit), pose.last(), out -> write(mine, false, turn, lit, new PoseStack().last(), out, MachineRenderer::sprite));
            }
            if (mine.stream().anyMatch(Face::clear)) {
                write(mine, true, turn, lit, pose.last(), buffers.getBuffer(RenderType.translucent()), MachineRenderer::sprite);
            }
            pose.popPose();
        }
    }

    private static Look look(MachineFaces from, Matrix3f turn, int light) {
        Vector3f euler = turn.getNormalizedRotation(new Quaternionf()).getEulerAnglesXYZ(new Vector3f());
        return new Look(from, step(euler.x), step(euler.y), step(euler.z), light);
    }

    private static int step(float radians) {
        return Math.round((float) Math.toDegrees(radians) / STEP);
    }

    private static TextureAtlasSprite sprite(ResourceLocation texture) {
        return Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS).apply(texture);
    }

    /** The game's brightness of a side, between its fixed values for the six directions. */
    static float shade(Vector3f n) {
        return Math.min(1, n.x * n.x * 0.6f + n.y * n.y * (3 + n.y) / 4 + n.z * n.z * 0.8f);
    }

    /** The brightest of some places spread over a part: a single one may lie in shade or in a solid block. */
    private static int light(MachineFootEntity foot, Matrix4f place, List<Face> faces) {
        int block = 0, sky = 0, step = Math.max(1, faces.size() / 8);
        Vector3f at = new Vector3f();
        for (int i = 0; i < faces.size(); i += step) {
            Face f = faces.get(i);
            place.transformPosition(at.set(f.at()[0], f.at()[1], f.at()[2]).fma(0.6f, f.normal()));
            int here = LevelRenderer.getLightColor(foot.getLevel(), BlockPos.containing((double) foot.getBlockPos().getX() + at.x, (double) foot.getBlockPos().getY() + at.y, (double) foot.getBlockPos().getZ() + at.z));
            block = Math.max(block, LightTexture.block(here));
            sky = Math.max(sky, LightTexture.sky(here));
        }
        return LightTexture.pack(block, sky);
    }

    /** The solid faces of a part, or the clear ones. */
    static void write(List<Face> faces, boolean clear, Matrix3f turn, int light, PoseStack.Pose pose, VertexConsumer out, Function<ResourceLocation, TextureAtlasSprite> sprites) {
        ResourceLocation last = null;
        TextureAtlasSprite sprite = null;
        Vector3f normal = new Vector3f();
        for (Face f : faces) {
            if (f.clear() != clear) {
                continue;
            }
            if (!f.texture().equals(last)) {
                sprite = sprites.apply(last = f.texture());
            }
            float bright = f.light() > 0 ? 1 : shade(turn.transform(f.normal(), normal));
            int lit = LightTexture.pack(Math.max(f.light(), LightTexture.block(light)), LightTexture.sky(light));
            for (int i = 0; i < 4; i++) {
                out.addVertex(pose, f.at()[3 * i], f.at()[3 * i + 1], f.at()[3 * i + 2]).setColor(bright, bright, bright, 1).setUv(sprite.getU(f.uv()[2 * i]), sprite.getV(f.uv()[2 * i + 1]))
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(lit).setNormal(pose, f.normal().x, f.normal().y, f.normal().z);
            }
        }
    }

    @Override
    public boolean shouldRenderOffScreen(MachineFootEntity foot) {
        return true;
    }

    @Override
    public int getViewDistance() {
        return 256;
    }

    @Override
    public AABB getRenderBoundingBox(MachineFootEntity foot) {
        MachineFaces faces = foot.machine() == null ? null : MachineModels.get(foot.machine());
        return new AABB(foot.getBlockPos()).inflate(faces == null ? 1 : faces.reach());
    }
}
