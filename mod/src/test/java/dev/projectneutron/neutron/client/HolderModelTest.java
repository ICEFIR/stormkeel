package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.flora.HolderEntity;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.junit.jupiter.api.Test;

/** The leaves over a holder are an extra: whatever goes wrong with them, the holder is drawn. */
class HolderModelTest {
    private static final ResourceLocation POT = ResourceLocation.fromNamespaceAndPath("neutron", "pearl_pot");
    private static final ModelResourceLocation LEAVES = ModelResourceLocation.standalone(POT.withPath("block/pearl_pot_leaves"));
    private static final RandomSource DICE = RandomSource.create(0);

    /** A model of these faces. */
    record Plain(List<BakedQuad> faces) implements BakedModel {
        Plain(int faces) {
            this(IntStream.range(0, faces).mapToObj(i -> new BakedQuad(new int[32], -1, Direction.UP, null, false)).toList());
        }

        @Override
        public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource random) {
            return side == null ? faces : List.of();
        }

        @Override
        public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource random, ModelData data) {
            return ChunkRenderTypeSet.of(RenderType.cutout());
        }

        @Override
        public boolean useAmbientOcclusion() {
            return false;
        }

        @Override
        public boolean isGui3d() {
            return false;
        }

        @Override
        public boolean usesBlockLight() {
            return false;
        }

        @Override
        public boolean isCustomRenderer() {
            return false;
        }

        @Override
        public TextureAtlasSprite getParticleIcon() {
            return null;
        }

        @Override
        public ItemTransforms getTransforms() {
            return ItemTransforms.NO_TRANSFORMS;
        }

        @Override
        public ItemOverrides getOverrides() {
            return ItemOverrides.EMPTY;
        }
    }

    private static int faces(BakedModel leaves, List<List<BlockState>> shown) {
        ModelData data = ModelData.of(HolderEntity.SHOWN, shown);
        return new HolderModel(new Plain(5), List.of(), 0, leaves).getQuads(null, null, DICE, data, null).size();
    }

    @Test
    void leavesThatAreNotThereAreLeftOut() {
        BakedModel missing = new Plain(6), good = new Plain(3);
        Map<ModelResourceLocation, BakedModel> baked = new HashMap<>(Map.of(ModelBakery.MISSING_MODEL_VARIANT, missing));
        assertNull(HolderModel.leaves(baked, POT), "a failed bake leaves no entry");
        baked.put(LEAVES, missing);
        assertNull(HolderModel.leaves(baked, POT), "the cube of a missing model must not cover the pot");
        baked.put(LEAVES, good);
        assertSame(good, HolderModel.leaves(baked, POT), "after a reload with the model");
    }

    @Test
    void aHolderIsDrawnWithAndWithoutLeaves() {
        List<List<BlockState>> empty = List.of(List.of()), filled = List.of(Collections.singletonList(null));   // there is no slot, so the flower itself is not drawn
        for (BakedModel leaves : new BakedModel[] {null, new Plain(3)}) {
            assertEquals(5, faces(leaves, empty), "no flower, no leaves");
            assertEquals(leaves == null ? 5 : 8, faces(leaves, filled), "with a flower");
            HolderModel model = new HolderModel(new Plain(5), List.of(), 0, leaves);
            assertTrue(model.getRenderTypes(null, DICE, ModelData.EMPTY).contains(RenderType.cutout()), "an empty holder needs no leaves to be drawn");
        }
    }
}
