package dev.projectneutron.neutron.client.line;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.platform.NativeImage;
import dev.projectneutron.neutron.block.line.Joints.Arm;
import dev.projectneutron.neutron.block.line.Joints.Piece;
import dev.projectneutron.neutron.block.line.LineBlock.Strand;
import dev.projectneutron.neutron.block.line.Surface;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceMetadata;
import net.neoforged.neoforge.client.model.IQuadTransformer;
import org.junit.jupiter.api.Test;

class LineModelTest {
    private static final class Sprite extends TextureAtlasSprite {
        Sprite(SpriteContents contents) {
            super(TextureAtlas.LOCATION_BLOCKS, contents, 256, 256, 32, 32);
        }
    }

    /** What is really drawn: no side of a line is a strip of zero width on the texture, where its neighbour in the atlas would show through. */
    @Test
    void everySideShowsAPartOfItsOwnTexture() {
        ResourceLocation name = ResourceLocation.withDefaultNamespace("line");
        try (SpriteContents contents = new SpriteContents(name, new FrameSize(16, 16), new NativeImage(16, 16, false), ResourceMetadata.EMPTY)) {
            TextureAtlasSprite sprite = new Sprite(contents);
            LineModel.Baked model = new LineModel.Baked(List.of(new LineModel.Layer(12, 1, "", 0), new LineModel.Layer(8, 2, "", 0), new LineModel.Layer(4, 3, "", 0)), List.of(sprite, sprite, sprite), sprite, ItemTransforms.NO_TRANSFORMS);
            for (Direction side : new Direction[] {null, Direction.SOUTH}) {
                for (Surface surface : List.of(Surface.FULL, new Surface(4, Direction.WEST, 4))) {
                    for (int gap = 0; gap <= 3; gap++) {
                        List<BakedQuad> quads = model.draw(new Piece(new Strand(Direction.DOWN, side, surface), Map.of(Direction.WEST, new Arm(0, false), Direction.EAST, new Arm(0, false, gap))));
                        assertTrue(quads.size() >= 12, "three layers with a top, two flanks and an end, got " + quads.size());
                        for (BakedQuad quad : quads) {
                            String what = "side " + side + ", " + surface + ", gap " + gap + ", " + quad.getDirection();
                            assertTrue(width(quad, 0, sprite.getU0(), sprite.getU1()) > 0.01 && width(quad, 1, sprite.getV0(), sprite.getV1()) > 0.01, what);
                        }
                    }
                }
            }
        }
    }

    /** How much of the sprite a quad covers along u or v; it must stay inside. */
    private static double width(BakedQuad quad, int which, float from, float to) {
        double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 4; i++) {
            double at = (Float.intBitsToFloat(quad.getVertices()[i * IQuadTransformer.STRIDE + IQuadTransformer.UV0 + which]) - from) / (to - from);
            low = Math.min(low, at);
            high = Math.max(high, at);
        }
        assertTrue(low >= -1e-4 && high <= 1 + 1e-4, "from " + low + " to " + high);
        return high - low;
    }
}
