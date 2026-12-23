package dev.projectneutron.neutron.client.mesh;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.TextureAtlasStitchedEvent;
import net.neoforged.neoforge.client.model.pipeline.VertexConsumerWrapper;

/**
 * The solid faces of what a block entity draws, kept on the graphics card as long as they look the same. Only its own renderer draws them,
 * so nothing can be missing or be there twice. What has not been drawn for some seconds goes: that is so for all that is far away, unloaded,
 * or in a level that was left.
 */
public final class KeptFaces {
    /** Writes solid faces, each corner through the pose. */
    public interface Faces {
        void write(PoseStack pose, VertexConsumer out);
    }

    /** Corners as they come, but darker. */
    static final class Darker extends VertexConsumerWrapper {
        private final float bright;

        Darker(VertexConsumer out, float bright) {
            super(out);
            this.bright = bright;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            parent.setColor(Math.round(r * bright), Math.round(g * bright), Math.round(b * bright), a);
            return this;
        }
    }

    private record Piece(BlockEntity owner, int number) {}

    private record Look(Object of, VertexFormat format) {}

    private static final int UNSEEN = 100;   // ticks
    private static final Kept<Piece, Look, SolidMesh> KEPT = new Kept<>(UNSEEN);

    private KeptFaces() {}

    /**
     * Draws one piece. `look` is all that the finished faces depend on, light included, and is compared with `equals`; the pose is not part
     * of it. `faces` is only asked when there are none for this look, or where fog would fall on kept ones otherwise than on fresh ones:
     * then they are sent anew. `bright`, 0 to 1, darkens all of it for this frame alone and is not part of the look: so a part that turns
     * is shaded for the way it stands without being made anew.
     */
    public static void draw(BlockEntity owner, int piece, Object look, PoseStack pose, MultiBufferSource buffers, float bright, Faces faces) {
        SolidMesh mesh = KEPT.of(new Piece(owner, piece), new Look(look, SolidMesh.format()), () -> new SolidMesh(out -> faces.write(new PoseStack(), out)));
        if (mesh.fogIsRight(pose.last())) {
            mesh.draw(pose.last(), bright);
        } else {
            VertexConsumer out = buffers.getBuffer(RenderType.solid());
            faces.write(pose, bright == 1 ? out : new Darker(out, bright));
        }
    }

    public static void onClientTick(ClientTickEvent.Post event) {
        KEPT.tick();
    }

    /** The places of the textures may be others now. */
    public static void onTextures(TextureAtlasStitchedEvent event) {
        RenderSystem.recordRenderCall(KEPT::clear);
    }
}
