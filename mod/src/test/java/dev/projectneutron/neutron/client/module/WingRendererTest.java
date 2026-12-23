package dev.projectneutron.neutron.client.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.projectneutron.neutron.client.module.WingPattern.Stuff;
import dev.projectneutron.neutron.module.Turned;
import dev.projectneutron.neutron.module.WingShape;
import dev.projectneutron.neutron.module.WingShape.Pose;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceMetadata;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** Draws into the game's own vertex buffers, as a frame does: every vertex is whole, and what is seen lies where it is felt. */
class WingRendererTest {
    private static final class Sprite extends TextureAtlasSprite {
        Sprite(SpriteContents contents) {
            super(TextureAtlas.LOCATION_BLOCKS, contents, 256, 256, 32, 32);
        }
    }

    private static final Pose POSE = new Pose(15, 75, 30);

    private static List<Vector3f> draw(WingMesh mesh, Quaternionf turn, Vector3f at, VertexFormat format, boolean lit, TextureAtlasSprite sprite) {
        PoseStack pose = new PoseStack();
        pose.translate(0.5f + at.x, 0.5f + at.y, 0.5f + at.z);
        pose.mulPose(turn);
        try (ByteBufferBuilder memory = new ByteBufferBuilder(1 << 16)) {
            BufferBuilder out = new BufferBuilder(memory, VertexFormat.Mode.QUADS, format);
            WingRenderer.draw(mesh, turn, 1, 0, pose, out, lit, new float[] {1, 1, 1, 1}, stuff -> sprite);
            try (MeshData drawn = out.buildOrThrow()) {   // throws at a vertex that lacks a part of the format
                long faces = mesh.faces.stream().filter(f -> !lit || f.stuff() == Stuff.PANE || f.stuff() == Stuff.PALE).count();
                assertEquals(4 * faces, drawn.drawState().vertexCount(), "vertices");
                ByteBuffer bytes = drawn.vertexBuffer();
                List<Vector3f> corners = new ArrayList<>();
                for (int i = 0; i < drawn.drawState().vertexCount(); i++) {
                    int from = bytes.position() + i * format.getVertexSize();
                    corners.add(new Vector3f(bytes.getFloat(from), bytes.getFloat(from + 4), bytes.getFloat(from + 8)));
                }
                return corners;
            }
        }
    }

    private static boolean near(List<Turned> parts, Vector3f at) {
        float play = 0.02f;
        for (int i = 0; i < 27; i++) {
            double x = at.x + (i % 3 - 1) * play, y = at.y + (i / 3 % 3 - 1) * play, z = at.z + (i / 9 - 1) * play;
            if (parts.stream().anyMatch(part -> part.holds(x, y, z))) {
                return true;
            }
        }
        return false;
    }

    /** A ship's blocks lie about 20 million blocks out. Its wings must take their light from the same places as on the ground. */
    @Test
    void lightIsTakenAtTheSamePlacesAboard() {
        BlockPos far = new BlockPos(20_000_000, 64, -20_480_000);
        for (Direction out : Direction.values()) {
            for (boolean lower : new boolean[] {false, true}) {
                for (double opened : new double[] {0, 0.4, 1}) {
                    Quaternionf turn = new Quaternionf(WingShape.turn(out, POSE, lower, opened));
                    Vector3d hinge = WingShape.hinge(out, POSE, lower).add(0.5, 0.5, 0.5);
                    List<BlockPos> there = WingRenderer.around(turn, new Vector3d(hinge).add(far.getX(), far.getY(), far.getZ()), 8).stream().map(at -> at.subtract(far)).toList();
                    assertEquals(WingRenderer.around(turn, hinge, 8), there, out + ", opened " + opened);
                }
            }
        }
    }

    @Test
    void whatIsSeenLiesWhereItIsFelt() {
        ResourceLocation name = ResourceLocation.withDefaultNamespace("wing");
        try (SpriteContents contents = new SpriteContents(name, new FrameSize(16, 16), new NativeImage(16, 16, false), ResourceMetadata.EMPTY)) {
            TextureAtlasSprite sprite = new Sprite(contents);
            for (Direction out : Direction.values()) {
                List<Turned> drum = WingShape.drum(BlockPos.ZERO, out, POSE.roll());
                for (Vector3f corner : draw(WingRenderer.DRUM, new Quaternionf(WingShape.frame(out, POSE.roll())), new Vector3f(), DefaultVertexFormat.BLOCK, false, sprite)) {
                    assertTrue(near(drum, corner), out + ": the drum is seen but not felt at " + corner);
                }
                for (boolean lower : new boolean[] {false, true}) {
                    for (double opened : new double[] {0, 0.4, 1}) {
                        blade(out, lower, opened, sprite);
                    }
                }
            }
        }
    }

    private static void blade(Direction out, boolean lower, double opened, TextureAtlasSprite sprite) {
        Quaternionf turn = new Quaternionf(WingShape.turn(out, POSE, lower, opened));
        Vector3f hinge = WingShape.hinge(out, POSE, lower).get(new Vector3f());
        List<Turned> rows = new ArrayList<>();
        for (int row = 1; row <= 9; row++) {
            rows.add(WingShape.part(BlockPos.ZERO, out, POSE, new BlockPos(0, lower ? -row : row, 0), opened));
        }
        draw(WingRenderer.blade(8, true), turn, hinge, DefaultVertexFormat.NEW_ENTITY, true, sprite);
        List<Vector3f> corners = draw(WingRenderer.blade(8, true), turn, hinge, DefaultVertexFormat.BLOCK, false, sprite);
        for (Vector3f corner : corners) {
            Vector3f from = new Vector3f(corner).sub(0.5f, 0.5f, 0.5f).sub(hinge);
            Vector3f own = turn.conjugate(new Quaternionf()).transform(from);
            assertTrue(own.y < 0.49 || near(rows, corner), out + ": row " + own.y + " is seen but not felt at " + corner);   // before it only the hinge
        }
        for (int row = 1; row <= 9; row++) {
            for (int side = -1; side <= 1; side += 2) {
                Vector3f end = turn.transform(new Vector3f((float) (side * WingShape.half(row)), row + 0.5f, 0.75f)).add(hinge).add(0.5f, 0.5f, 0.5f);
                assertTrue(corners.stream().anyMatch(corner -> corner.distance(end) < 0.51), out + ": row " + row + " is felt but not seen at " + end);
            }
        }
    }
}
