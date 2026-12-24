package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.compat.ShaderPacks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * Where trails and flames are drawn: a layer that adds light. Some shader packs draw such a layer black, so under a pack they
 * are plain, fully lit surfaces instead. Those cannot fade, so what fades has to get thin there: see {@link #solid}.
 */
record Glow(VertexConsumer out, @Nullable TextureAtlasSprite white) {
    private static final ResourceLocation WHITE = ResourceLocation.fromNamespaceAndPath("neoforge", "white");

    /** For one thing at a time: ask again after something else has been drawn. */
    static Glow in(MultiBufferSource buffers) {
        return ShaderPacks.inUse()
            ? new Glow(buffers.getBuffer(RenderType.solid()), Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS).apply(WHITE))
            : new Glow(buffers.getBuffer(RenderType.lightning()), null);
    }

    boolean solid() {
        return white != null;
    }

    /**
     * One side of a trail.
     *
     * @param corners x, y, z of each: two where it begins, two where it ends
     * @param begins red, green, blue and strength there; {@code ends} the same for its end
     * @param nx and the other two: the way this side faces
     */
    void side(PoseStack.Pose pose, float[] corners, float[] begins, float[] ends, float nx, float ny, float nz) {
        for (int i = 0; i < 4; i++) {
            float[] colour = i < 2 ? begins : ends;
            out.addVertex(pose, corners[3 * i], corners[3 * i + 1], corners[3 * i + 2]).setColor(colour[0], colour[1], colour[2], white == null ? colour[3] : 1.0f);
            if (white != null) {
                out.setUv(white.getU(i == 0 || i == 3 ? 0 : 1), white.getV(i < 2 ? 0 : 1)).setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(pose, nx, ny, nz);
            }
        }
    }

    /** Four sides along -z that get thinner: from {@code wide} to each side at {@code z} to a share {@code tip} of it. */
    void jet(PoseStack.Pose pose, float wide, float z, float length, float tip, float[] begins, float[] ends) {
        float[][] corners = {{-wide, -wide}, {wide, -wide}, {wide, wide}, {-wide, wide}};
        float thin = solid() ? Math.min(tip, 0.08f) : tip;
        for (int i = 0; i < 4; i++) {
            float[] a = corners[i], b = corners[(i + 1) % 4];
            side(pose, new float[] {a[0], a[1], z, b[0], b[1], z, b[0] * thin, b[1] * thin, z - length, a[0] * thin, a[1] * thin, z - length}, begins, ends,
                (a[0] + b[0]) / (2 * wide), (a[1] + b[1]) / (2 * wide), 0);
        }
    }
}
