package dev.projectneutron.neutron.client.mesh;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.TextureAtlasStitchedEvent;

/**
 * The solid faces of what a block entity draws, kept on the graphics card as long as they look the same. Only its own renderer draws them,
 * so nothing can be missing or be there twice. They go with the block entity, with its level, and when the textures are stitched anew.
 */
public final class KeptFaces {
    private record Piece(BlockEntity owner, int number) {}

    private record Look(Object of, VertexFormat format) {}

    private static final Kept<Piece, Look, SolidMesh> KEPT = new Kept<>();

    private KeptFaces() {}

    /**
     * Draws one piece at once. `look` is all that the finished faces depend on, light included, and is compared with `equals`; the pose is
     * not part of it. `faces` is only asked when there are none for this look.
     */
    public static void draw(BlockEntity owner, int piece, Object look, PoseStack.Pose pose, Consumer<VertexConsumer> faces) {
        KEPT.of(new Piece(owner, piece), new Look(look, SolidMesh.format()), () -> new SolidMesh(faces)).draw(pose);
    }

    public static void onClientTick(ClientTickEvent.Post event) {
        KEPT.dropIf(piece -> piece.owner.isRemoved() || piece.owner.getLevel() != Minecraft.getInstance().level);
    }

    public static void onTextures(TextureAtlasStitchedEvent event) {
        RenderSystem.recordRenderCall(() -> KEPT.dropIf(piece -> true));
    }
}
