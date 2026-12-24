package dev.projectneutron.neutron.client.module;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.client.ShipLight;
import dev.projectneutron.neutron.client.mesh.KeptFaces;
import dev.projectneutron.neutron.client.module.MachineFaces.Face;
import dev.projectneutron.neutron.client.module.MachineFaces.Shape;
import dev.projectneutron.neutron.client.module.MachineFaces.Side;
import dev.projectneutron.neutron.crane.CraneKind;
import dev.projectneutron.neutron.module.MachineFootEntity;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.IntFunction;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import net.minecraft.client.Minecraft;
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
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Draws a machine part by part, each where its foot says it stands. */
public final class MachineRenderer implements BlockEntityRenderer<MachineFootEntity> {
    /** Ticks after which the light on a part that has not gone elsewhere is looked at again. */
    static final int LIGHT_AGAIN = 40;
    /** The rings round a shell: how far they stand out, how wide they are, and where along half a shell. */
    private static final float RING_HIGH = 0.06f, RING_WIDE = 0.2f, RING_AT = 0.45f;
    private static final ResourceLocation RING = ResourceLocation.fromNamespaceAndPath("neutron", "block/kindled_heat_glass");
    /** The numbers under which one part is kept: one for its whole mesh, then one for each side. */
    private static final int KEYS = 1 + MachineFaces.SIDES;

    /** What was last seen of the parts of each machine. */
    private static final Map<MachineFootEntity, Seen[]> SEEN = new WeakHashMap<>();
    /** Under which number each shell of its crane is kept. */
    private static final Map<MachineFootEntity, Slots> SLOTS = new WeakHashMap<>();
    /** The light that they are drawn with. */
    private static final Map<MachineFootEntity, LightBrake> DRAWN = new WeakHashMap<>();

    /** The space aboard that the middle of a part was in, and the light found there at that tick, before the world limits it: a ship that moves takes both along. */
    record Seen(BlockPos at, int light, long tick) {
        boolean holds(BlockPos at, long now) {
            return at.equals(this.at) && now >= tick && now - tick < LIGHT_AGAIN;
        }
    }

    /** All that kept faces depend on. How a part is turned is not among it: a turning part keeps its mesh and only gets another pose. */
    private record Look(Object faces, int light) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Look look && look.faces == faces && look.light == light;
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(faces) + light;
        }
    }

    @Override
    public void render(MachineFootEntity foot, float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        MachineFaces faces = foot.machine() == null ? null : MachineModels.get(foot.machine());
        if (faces == null) {
            return;
        }
        double tick = foot.drawnAt(partial);
        Matrix4f[] places = foot.placesDrawn(faces.machine(), partial);
        List<MachineFootEntity.Shown> shells = foot.shellsAt(faces.machine(), places, tick);
        int things = places.length + faces.machine().things().size();
        Slots slots = SLOTS.computeIfAbsent(foot, f -> new Slots());
        slots.keep(shells.stream().map(MachineFootEntity.Shown::id).toList());
        int all = things + (shells.isEmpty() ? 0 : slots.size());
        Shape shell = shells.isEmpty() ? null : faces.shapeOfThing(shells.getFirst().thing());       // all shells of a crane look alike
        IntFunction<Shape> shapes = i -> i < things ? shape(faces, i) : shell;
        Seen[] seen = SEEN.compute(foot, (f, was) -> was == null ? new Seen[all] : was.length < all ? Arrays.copyOf(was, all) : was);
        LightBrake brake = DRAWN.compute(foot, (f, was) -> LightBrake.of(was, faces, all, i -> shapes.apply(i).faces()));
        ShipLight.Around around = ShipLight.Around.of(foot.getLevel(), foot.getBlockPos());
        Matrix4f[] at = Arrays.copyOf(places, brake.parts());
        for (int i = 0; i < places.length; i++) {
            at[i] = foot.shows(faces.machine(), i) ? places[i] : null;     // what is not there has no place in the picture, and no share in the brake
        }
        foot.thingsAt(places, tick).forEach((thing, place) -> at[places.length + thing] = place);   // numbered behind the parts
        shells.forEach(one -> at[things + slots.of(one.id())] = one.place());                         // and the shells behind these
        int[] lit = new int[at.length];
        boolean[] drawn = new boolean[at.length];
        for (int i = 0; i < at.length; i++) {
            drawn[i] = at[i] != null;
            lit[i] = drawn[i] ? light(foot, around, seen, i, at[i], shapes.apply(i)) : 0;
        }
        brake.apply(lit, drawn, foot.getLevel().getGameTime());
        for (int i = 0; i < at.length; i++) {
            if (drawn[i]) {
                draw(foot, i, shapes.apply(i), at[i], lit[i], pose, buffers);
            }
        }
        for (MachineFootEntity.Shown one : shells) {
            if (one.next()) {
                CraneKind kind = foot.crane().kind();
                pose.pushPose();
                pose.mulPose(one.place());
                write(rings(kind.shellLong(), kind.shellRound()), n -> 1, LightTexture.FULL_BRIGHT, pose.last(), buffers.getBuffer(RenderType.solid()), MachineRenderer::sprite);
                pose.popPose();
            }
        }
    }

    /** Two glowing rings round a shell that the crane is on its way to fetch, so that one can tell from the deck, by day too. A shell lies along the machine's z. */
    static List<Face> rings(double shellLong, double shellRound) {
        List<Face> out = new ArrayList<>();
        float inside = (float) shellRound, outside = inside + RING_HIGH;
        for (int end = -1; end <= 1; end += 2) {
            float middle = end * RING_AT * (float) shellLong, back = middle - RING_WIDE / 2, front = middle + RING_WIDE / 2;
            for (int k = 0; k < 4; k++) {
                Vector3f a = corner(k), b = corner(k + 1), way = new Vector3f(a).add(b).normalize();
                out.add(ring(way, new Vector3f(a).mul(outside), new Vector3f(b).mul(outside), back, back, front, front));
                for (float z : new float[] {back, front}) {
                    boolean ahead = z == front;
                    Vector3f from = ahead ? a : b, to = ahead ? b : a;
                    Vector3f low = new Vector3f(from).mul(inside).setComponent(2, z), next = new Vector3f(from).mul(outside).setComponent(2, z);
                    Vector3f far = new Vector3f(to).mul(outside).setComponent(2, z), last = new Vector3f(to).mul(inside).setComponent(2, z);
                    out.add(ring(new Vector3f(0, 0, ahead ? 1 : -1), low, next, far, last));
                }
            }
        }
        return out;
    }

    /** One corner of a square ring whose sides are 1 away: shells are square too. */
    private static Vector3f corner(int k) {
        double turn = (k + 0.5) * Math.PI / 2, far = Math.sqrt(2);
        return new Vector3f((float) (far * Math.cos(turn)), (float) (far * Math.sin(turn)), 0);
    }

    private static Face ring(Vector3f normal, Vector3f a, Vector3f b, float back, float next, float front, float last) {
        return ring(normal, new Vector3f(a).setComponent(2, back), new Vector3f(b).setComponent(2, next), new Vector3f(b).setComponent(2, front), new Vector3f(a).setComponent(2, last));
    }

    private static Face ring(Vector3f normal, Vector3f a, Vector3f b, Vector3f c, Vector3f d) {
        return new Face(RING, 15, false, new float[] {a.x, a.y, a.z, b.x, b.y, b.z, c.x, c.y, c.z, d.x, d.y, d.z}, new float[] {0, 0, 1, 0, 1, 1, 0, 1}, normal);
    }

    /** Of a part, or of a thing that it carries. */
    private static Shape shape(MachineFaces faces, int i) {
        int parts = faces.machine().parts().size();
        return i < parts ? faces.shape(i) : faces.shapeOfThing(i - parts);
    }

    private static void draw(MachineFootEntity foot, int i, Shape shape, Matrix4f place, int lit, PoseStack pose, MultiBufferSource buffers) {
        Matrix3f turn = place.normal(new Matrix3f());
        pose.pushPose();
        pose.mulPose(place);
        if (!shape.solid().isEmpty()) {
            solid(foot, i, shape, turn, lit, pose, buffers);
        }
        if (!shape.clear().isEmpty()) {
            write(shape.clear(), n -> shade(turn.transform(n, new Vector3f())), lit, pose.last(), buffers.getBuffer(RenderType.translucent()), MachineRenderer::sprite);
        }
        pose.popPose();
    }

    /** At rest a part is one mesh that carries its brightness. Turned, it is drawn side by side, each with one brightness for all of it. */
    private static void solid(MachineFootEntity foot, int part, Shape shape, Matrix3f turn, int lit, PoseStack pose, MultiBufferSource buffers) {
        if (turn.equals(new Matrix3f(), 1e-4f)) {
            KeptFaces.draw(foot, part * KEYS, new Look(shape, lit), pose, buffers, 1, (at, out) -> write(shape.solid(), MachineRenderer::shade, lit, at.last(), out, MachineRenderer::sprite));
            return;
        }
        Vector3f normal = new Vector3f();
        for (int k = 0; k < shape.sides().size(); k++) {
            Side side = shape.sides().get(k);
            float bright = side.light() > 0 ? 1 : shade(turn.transform(side.normal(), normal));
            KeptFaces.draw(foot, part * KEYS + 1 + k, new Look(side, lit), pose, buffers, bright, (at, out) -> write(side.faces(), n -> 1, lit, at.last(), out, MachineRenderer::sprite));
        }
    }

    static TextureAtlasSprite sprite(ResourceLocation texture) {
        return Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS).apply(texture);
    }

    /** The game's brightness of a side, between its fixed values for the six directions. */
    static float shade(Vector3f n) {
        return Math.min(1, n.x * n.x * 0.6f + n.y * n.y * (3 + n.y) / 4 + n.z * n.z * 0.8f);
    }

    private static int light(MachineFootEntity foot, ShipLight.Around around, Seen[] seen, int part, Matrix4f place, Shape shape) {
        Vector3f middle = place.transformPosition(shape.middle(), new Vector3f());
        BlockPos at = BlockPos.containing(middle.x, middle.y, middle.z);
        long now = foot.getLevel().getGameTime();
        if (seen[part] == null || !seen[part].holds(at, now)) {
            seen[part] = new Seen(at, light(foot, middle, shape.half()), now);
        }
        return around.limit(seen[part].light, Vec3.atLowerCornerOf(foot.getBlockPos()).add(middle.x, middle.y, middle.z));
    }

    /** The brightest of seven places in and around a part: a single one may lie in shade or in a solid block. They do not turn with it, or its light would flicker. */
    private static int light(MachineFootEntity foot, Vector3f middle, Vector3f half) {
        float far = 0.6f + Math.max(half.x, Math.max(half.y, half.z));
        Vec3 at = Vec3.atLowerCornerOf(foot.getBlockPos()).add(middle.x, middle.y, middle.z);
        List<BlockPos> places = new ArrayList<>(7);
        for (int k = 0; k < 7; k++) {
            float way = k == 6 ? 0 : k < 3 ? far : -far;
            places.add(BlockPos.containing(at.x + (k % 3 == 0 ? way : 0), at.y + (k % 3 == 1 ? way : 0), at.z + (k % 3 == 2 ? way : 0)));
        }
        return ShipLight.brightest(foot.getLevel(), places);
    }

    /** `brightness`: of a face that does not shine by itself, by the way it looks. */
    static void write(List<Face> faces, ToDoubleFunction<Vector3f> brightness, int light, PoseStack.Pose pose, VertexConsumer out, Function<ResourceLocation, TextureAtlasSprite> sprites) {
        ResourceLocation last = null;
        TextureAtlasSprite sprite = null;
        for (Face f : faces) {
            if (!f.texture().equals(last)) {
                sprite = sprites.apply(last = f.texture());
            }
            float bright = f.light() > 0 ? 1 : (float) brightness.applyAsDouble(f.normal());
            int lit = LightTexture.pack(Math.max(f.light(), LightTexture.block(light)), LightTexture.sky(light));
            for (int i = 0; i < 4; i++) {
                out.addVertex(pose, f.at()[3 * i], f.at()[3 * i + 1], f.at()[3 * i + 2]).setColor(bright * f.paint(i, 0), bright * f.paint(i, 1), bright * f.paint(i, 2), 1).setUv(sprite.getU(f.uv()[2 * i]), sprite.getV(f.uv()[2 * i + 1]))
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
        return faces == null ? new AABB(foot.getBlockPos()) : faces.box(foot.getBlockPos(), foot.frame(faces.machine()));
    }
}
