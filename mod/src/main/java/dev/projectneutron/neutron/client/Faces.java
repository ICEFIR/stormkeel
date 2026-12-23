package dev.projectneutron.neutron.client;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.neoforged.neoforge.client.model.pipeline.QuadBakingVertexConsumer;
import org.jetbrains.annotations.Nullable;

/** The one place where our models begin a face, so that none forgets how the game is to light it. */
public final class Faces {
    private Faces() {}

    /**
     * A face that looks `side`, to be given its four corners. One with a light of its own is always equally bright. Any other takes smooth
     * light, which NeoForge leaves off here: without it the light jumps from block to block, and a lit wall has stripes.
     */
    public static QuadBakingVertexConsumer begin(@Nullable TextureAtlasSprite sprite, Direction side, int light) {
        QuadBakingVertexConsumer face = new QuadBakingVertexConsumer();
        face.setSprite(sprite);
        face.setDirection(side);
        face.setShade(light == 0);
        face.setHasAmbientOcclusion(light == 0);
        return face;
    }
}
