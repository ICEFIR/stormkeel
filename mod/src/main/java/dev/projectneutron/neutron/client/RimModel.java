package dev.projectneutron.neutron.client;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockModel;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.Material;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ModelState;
import net.minecraft.client.resources.model.UnbakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import net.neoforged.neoforge.client.model.geometry.IGeometryBakingContext;
import net.neoforged.neoforge.client.model.geometry.IGeometryLoader;
import net.neoforged.neoforge.client.model.geometry.IUnbakedGeometry;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

/**
 * Any model of flat sides, with a rim laid over it where its material ends. The `rim` texture is a sheet of 16 by 16 stamps; blocks with the
 * same sheet run on into each other, whatever their shapes are. The rim lies on just the corners of the side below it, in the same layer, as
 * the grass lies on the side of an earth block, so the two never flicker.
 */
public record RimModel(BlockModel base) implements IUnbakedGeometry<RimModel> {
    public static final class Loader implements IGeometryLoader<RimModel> {
        public static final Loader INSTANCE = new Loader();

        @Override
        public RimModel read(JsonObject json, JsonDeserializationContext context) {
            return new RimModel(context.deserialize(GsonHelper.getAsJsonObject(json, "base"), BlockModel.class));
        }
    }

    @Override
    public BakedModel bake(IGeometryBakingContext context, ModelBaker baker, Function<Material, TextureAtlasSprite> sprites, ModelState state, ItemOverrides overrides) {
        return new Baked(base.bake(baker, base, sprites, state, true), sprites.apply(context.getMaterial("rim")));
    }

    @Override
    public void resolveParents(Function<ResourceLocation, UnbakedModel> models, IGeometryBakingContext context) {
        base.resolveParents(models);
    }

    private static final ModelProperty<int[][]> TILES = new ModelProperty<>();
    private static final ChunkRenderTypeSet PLAIN = ChunkRenderTypeSet.of(RenderType.solid()), RIMMED = ChunkRenderTypeSet.of(RenderType.cutoutMipped());

    /** What stands around a block, the same if all of it is the same. */
    private static final class Near {
        private final Rims[] around;
        private final int hash;

        Near(Rims[] around) {
            this.around = around;
            int hash = 1;
            for (Rims one : around) {
                hash = 31 * hash + System.identityHashCode(one);
            }
            this.hash = hash;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Near near && Arrays.equals(around, near.around);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }

    static final class Baked extends BakedModelWrapper<BakedModel> {
        private static final int CORNER = DefaultVertexFormat.BLOCK.getVertexSize() / 4, UV = DefaultVertexFormat.BLOCK.getOffset(VertexFormatElement.UV0) / 4;
        private static final int[] BESIDE = {4, 22, 10, 16, 12, 14};   // the places of the six neighbours that share a side
        private static final int[][] NONE = {};
        private static final int MOST = 4096;
        private static final float INSET = 1 / 1024f;   // keeps the edge of a tile from showing the next one

        private final TextureAtlasSprite sheet;
        private final List<BakedQuad> quads = new ArrayList<>();
        private final List<Direction> hiddenBy = new ArrayList<>();   // the neighbour that hides each of them, if any
        private final Rims rims;
        private final int[][] alone;
        private final Map<Integer, BakedQuad> laid = new ConcurrentHashMap<>();
        private final Map<Near, int[][]> known = new ConcurrentHashMap<>();   // a hull has few kinds of places, over and over

        Baked(BakedModel base, TextureAtlasSprite sheet) {
            super(base);
            this.sheet = sheet;
            for (Direction side : Arrays.copyOf(Direction.values(), 7)) {   // the last is null: sides that nothing hides
                for (BakedQuad quad : base.getQuads(null, side, RandomSource.create(0), ModelData.EMPTY, null)) {
                    quads.add(quad);
                    hiddenBy.add(side);
                }
            }
            rims = new Rims(quads.stream().map(quad -> Rims.Side.of(quad.getDirection(), corners(quad))).toList());
            alone = rims.stamps(new Rims[Rims.AROUND]);
        }

        private static BlockPos put(BlockPos.MutableBlockPos at, BlockPos pos, int place) {
            return at.setWithOffset(pos, place % 3 - 1, place / 9 - 1, place / 3 % 3 - 1);
        }

        /** Nothing at all, if no side has a rim. */
        private static int[][] bare(int[][] tiles) {
            return Arrays.stream(tiles).allMatch(side -> side.length == 0) ? NONE : tiles;
        }

        private static List<Vector3f> corners(BakedQuad quad) {
            int[] data = quad.getVertices();
            List<Vector3f> out = new ArrayList<>();
            for (int at = 0; at < data.length; at += CORNER) {
                out.add(new Vector3f(Float.intBitsToFloat(data[at]), Float.intBitsToFloat(data[at + 1]), Float.intBitsToFloat(data[at + 2])));
            }
            return out;
        }

        @Override
        public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
            ModelData below = originalModel.getModelData(level, pos, state, data);
            BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
            BlockState[] states = new BlockState[Rims.AROUND];
            boolean seen = false;
            for (int place : BESIDE) {
                BlockState other = states[place] = SubLevelAdapter.getNeighborState(level, pos, put(at, pos, place));
                seen |= !other.isSolidRender(level, at);
            }
            if (!seen) {   // most blocks of a thick wall
                return below.derive().with(TILES, NONE).build();
            }
            BlockModelShaper models = Minecraft.getInstance().getBlockRenderer().getBlockModelShaper();
            Rims[] around = new Rims[Rims.AROUND];
            for (int place = 0; place < Rims.AROUND; place++) {
                BlockState other = place == Rims.SELF ? state : states[place] != null ? states[place] : SubLevelAdapter.getNeighborState(level, pos, put(at, pos, place));
                around[place] = other == state ? rims : !other.isAir() && models.getBlockModel(other) instanceof Baked baked && baked.sheet == sheet ? baked.rims : null;
            }
            if (known.size() > MOST) {
                known.clear();
            }
            return below.derive().with(TILES, known.computeIfAbsent(new Near(around), near -> bare(rims.stamps(near.around)))).build();
        }

        @Override
        public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource random, ModelData data) {
            int[][] tiles = data.has(TILES) ? data.get(TILES) : alone;
            return tiles.length == 0 ? PLAIN : RIMMED;
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random) {
            return getQuads(state, side, random, ModelData.EMPTY, null);
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random, ModelData data, @Nullable RenderType type) {
            List<BakedQuad> plain = originalModel.getQuads(state, side, random, data, null);
            int[][] tiles = data.has(TILES) ? data.get(TILES) : alone;
            if (tiles.length == 0) {
                return plain;
            }
            List<BakedQuad> out = new ArrayList<>(plain);
            for (int s = 0; s < tiles.length; s++) {
                if (hiddenBy.get(s) == side) {
                    for (int tile : tiles[s]) {
                        int at = s;
                        out.add(PictureModel.lit(laid.computeIfAbsent(256 * s + tile, key -> lay(quads.get(at), tile)), data));
                    }
                }
            }
            return out;
        }

        private BakedQuad lay(BakedQuad quad, int tile) {
            int[] data = quad.getVertices().clone();
            List<Vector3f> corners = corners(quad);
            for (int i = 0; i < corners.size(); i++) {
                float[] flat = Rims.flat(quad.getDirection(), corners.get(i));
                data[i * CORNER + UV] = Float.floatToRawIntBits(sheet.getU((tile % 16 + Math.clamp(flat[0], INSET, 1 - INSET)) / 16));
                data[i * CORNER + UV + 1] = Float.floatToRawIntBits(sheet.getV((tile / 16 + Math.clamp(flat[1], INSET, 1 - INSET)) / 16));
            }
            return new BakedQuad(data, -1, quad.getDirection(), sheet, quad.isShade(), quad.hasAmbientOcclusion());
        }
    }
}
