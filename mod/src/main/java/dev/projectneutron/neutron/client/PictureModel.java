package dev.projectneutron.neutron.client;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import java.util.stream.IntStream;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockModel;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.Material;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ModelState;
import net.minecraft.client.resources.model.UnbakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.IDynamicBakedModel;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import net.neoforged.neoforge.client.model.geometry.IGeometryBakingContext;
import net.neoforged.neoforge.client.model.geometry.IGeometryLoader;
import net.neoforged.neoforge.client.model.geometry.IUnbakedGeometry;
import net.neoforged.neoforge.client.model.pipeline.QuadBakingVertexConsumer;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

/**
 * Block that shows its part of a picture many blocks wide, by its place in the world: a full one, or any `shape` made of upright boxes, such
 * as stairs, that goes on with the picture of the wall beside it. The picture repeats, so it has no seam. Assembling a ship moves all its
 * blocks by the same way, which keeps the picture whole.
 */
public record PictureModel(int blocks, int light, @Nullable BlockModel shape) implements IUnbakedGeometry<PictureModel> {
    public static final class Loader implements IGeometryLoader<PictureModel> {
        public static final Loader INSTANCE = new Loader();

        @Override
        public PictureModel read(JsonObject json, JsonDeserializationContext context) {
            return new PictureModel(GsonHelper.getAsInt(json, "blocks"), GsonHelper.getAsInt(json, "light", 0), json.has("shape") ? context.deserialize(json.get("shape"), BlockModel.class) : null);
        }
    }

    @Override
    public BakedModel bake(IGeometryBakingContext context, ModelBaker baker, Function<Material, TextureAtlasSprite> sprites, ModelState state, ItemOverrides overrides) {
        TextureAtlasSprite sprite = sprites.apply(context.getMaterial("all"));
        return shape == null ? new Baked(blocks, light, sprite, context.getTransforms()) : new Shaped(shape.bake(baker, shape, sprites, state, true), blocks, sprite);
    }

    @Override
    public void resolveParents(Function<ResourceLocation, UnbakedModel> models, IGeometryBakingContext context) {
        if (shape != null) {
            shape.resolveParents(models);
        }
    }

    /** Which way a texture's right and down run across a side, as on any full block. */
    static Direction right(Direction side) {
        return switch (side) {
            case NORTH -> Direction.WEST;
            case WEST -> Direction.SOUTH;
            case EAST -> Direction.NORTH;
            default -> Direction.EAST;
        };
    }

    static Direction down(Direction side) {
        return side == Direction.UP ? Direction.SOUTH : side == Direction.DOWN ? Direction.NORTH : Direction.DOWN;
    }

    /** The block's place along a way, counted within the picture. */
    static int along(Direction way, BlockPos pos, int blocks) {
        Vec3i n = way.getNormal();
        return Math.floorMod(n.getX() * pos.getX() + n.getY() * pos.getY() + n.getZ() * pos.getZ(), blocks);
    }

    /**
     * On how many blocks in a row the whole picture lies. A slant is longer than the block it crosses, so it takes fewer: six slopes of 45
     * degrees for eight blocks. The picture still closes, and is hardly stretched.
     */
    static int steps(int blocks, float lean) {
        return Math.max(1, Math.round(blocks * (float) Math.sqrt(1 - lean * lean)));
    }

    private static final ModelProperty<BlockPos> PLACE = new ModelProperty<>();
    /** The light at the corners of a block, for its long side; `corner` counts them. */
    private static final ModelProperty<int[]> LIGHTS = new ModelProperty<>();
    private static final int CORNER = DefaultVertexFormat.BLOCK.getVertexSize() / 4, UV = DefaultVertexFormat.BLOCK.getOffset(VertexFormatElement.UV0) / 4, COLOR = DefaultVertexFormat.BLOCK.getOffset(VertexFormatElement.COLOR) / 4, LIGHT = DefaultVertexFormat.BLOCK.getOffset(VertexFormatElement.UV2) / 4;
    /** The game shades a side by where it looks, 0.8 to the north and south and 0.6 to the east and west. One that looks between them gets the middle, whichever it counts as. */
    private static final int ASKEW = 0xFFB3B3B3;

    /** A corner by its way from the middle: west or east, north or south, and below, at or above half the height. */
    private static int corner(int x, int y, int z) {
        return (x > 0 ? 1 : 0) + (z > 0 ? 2 : 0) + 4 * (y + 1);
    }

    /**
     * The light of the brightest of the spaces whose long sides meet at each corner. The game gives a side that does not lie on the edge of its block the
     * light of that one block; along a diagonal wall it falls by two from block to block and would show as upright bands.
     */
    static int[] lights(ToIntFunction<BlockPos> light, BlockPos pos) {
        int[] out = new int[12];
        for (int i = 0; i < out.length; i++) {
            int x = (i & 1) * 2 - 1, z = (i & 2) - 1, y = i / 4 - 1, block = 0, sky = 0;
            for (BlockPos at : List.of(pos, pos.offset(x, 0, z), pos.offset(0, y, 0), pos.offset(x, y, z))) {
                int one = light.applyAsInt(at);
                block = Math.max(block, LightTexture.block(one));
                sky = Math.max(sky, LightTexture.sky(one));
            }
            out[i] = LightTexture.pack(block, sky);
        }
        return out;
    }

    /** The same side with the light of its corners, if it is the long side of a wedge and they are known. */
    static BakedQuad lit(BakedQuad quad, ModelData data) {
        if (!data.has(LIGHTS) || quad.getVertices()[COLOR] != ASKEW) {
            return quad;
        }
        int[] lights = data.get(LIGHTS), corners = quad.getVertices().clone();
        for (int at = 0; at < corners.length; at += CORNER) {
            int[] way = new int[3];
            for (int k = 0; k < 3; k++) {
                float from = Float.intBitsToFloat(corners[at + k]) - 0.5f;
                way[k] = Math.abs(from) < 0.25f ? 0 : from > 0 ? 1 : -1;
            }
            corners[at + LIGHT] = lights[corner(way[0], way[1], way[2])];
        }
        return new BakedQuad(corners, quad.getTintIndex(), quad.getDirection(), quad.getSprite(), quad.isShade(), false);
    }

    /** Another model with the picture laid on by where each corner lies, however the model was turned. */
    private static final class Shaped extends BakedModelWrapper<BakedModel> {
        private final int blocks;
        private final TextureAtlasSprite sprite;
        private final boolean wedge;

        Shaped(BakedModel shape, int blocks, TextureAtlasSprite sprite) {
            super(shape);
            this.blocks = blocks;
            this.sprite = sprite;
            this.wedge = shape.getQuads(null, null, RandomSource.create(0), ModelData.EMPTY, null).stream().anyMatch(quad -> laid(quad, BlockPos.ZERO).getVertices()[COLOR] == ASKEW);
        }

        @Override
        public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
            ModelData.Builder out = data.derive().with(PLACE, pos.immutable());
            return (wedge ? out.with(LIGHTS, lights(at -> LightTexture.pack(level.getBrightness(LightLayer.BLOCK, at), level.getBrightness(LightLayer.SKY, at)), pos)) : out).build();
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random) {
            return getQuads(state, side, random, ModelData.EMPTY, null);
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random, ModelData data, @Nullable RenderType type) {
            BlockPos pos = data.has(PLACE) ? data.get(PLACE) : BlockPos.ZERO;
            return originalModel.getQuads(state, side, random, data, type).stream().map(quad -> lit(laid(quad, pos), data)).toList();
        }

        private BakedQuad laid(BakedQuad quad, BlockPos pos) {
            Direction right = right(quad.getDirection()), down = down(quad.getDirection());
            int[] corners = quad.getVertices().clone();
            Vector3f[] at = new Vector3f[corners.length / CORNER];
            Arrays.setAll(at, i -> new Vector3f(Float.intBitsToFloat(corners[i * CORNER]), Float.intBitsToFloat(corners[i * CORNER + 1]), Float.intBitsToFloat(corners[i * CORNER + 2])));
            Vector3f normal = new Vector3f(at[2]).sub(at[0]).cross(new Vector3f(at[3]).sub(at[1])).normalize();
            boolean upright = Math.abs(normal.y) < 1e-3f, askew = upright && quad.getDirection().getAxis().isHorizontal() && normal.dot(quad.getDirection().step()) < 0.99f;
            // On the long side of a wedge one block of the picture lies stretched, so that its joints meet the straight walls at both ends.
            int columns = upright ? blocks : steps(blocks, normal.dot(right.step())), rows = steps(blocks, normal.dot(down.step()));
            int column = along(right, pos, columns), row = along(down, pos, rows);
            for (int i = 0; i < at.length; i++) {
                Vector3f p = at[i].sub(0.5f, 0.5f, 0.5f);
                corners[i * CORNER + UV] = Float.floatToRawIntBits(sprite.getU((column + 0.5f + p.dot(right.step())) / columns));
                corners[i * CORNER + UV + 1] = Float.floatToRawIntBits(sprite.getV((row + 0.5f + p.dot(down.step())) / rows));
                if (askew) {
                    corners[i * CORNER + COLOR] = ASKEW;
                }
            }
            return new BakedQuad(corners, quad.getTintIndex(), quad.getDirection(), sprite, quad.isShade() && !askew, quad.hasAmbientOcclusion());
        }
    }

    /** One side of a full block with a part of a picture of `columns` by `rows` blocks; `right` and `down` say how it lies on that side. */
    static BakedQuad quad(Direction side, Direction right, Direction down, TextureAtlasSprite sprite, int column, int columns, int row, int rows, int light) {
        QuadBakingVertexConsumer quad = Faces.begin(sprite, side, light);
        Vector3f out = side.step();
        int[][] corners = right.step().cross(down.step()).dot(out) < 0 ? new int[][] {{0, 0}, {0, 1}, {1, 1}, {1, 0}} : new int[][] {{0, 0}, {1, 0}, {1, 1}, {0, 1}};   // counterclockwise from outside
        for (int[] corner : corners) {
            Vector3f at = new Vector3f(0.5f).add(side.step().mul(0.5f)).add(right.step().mul(corner[0] - 0.5f)).add(down.step().mul(corner[1] - 0.5f));
            quad.addVertex(at.x, at.y, at.z).setColor(-1).setUv(sprite.getU((float) (column + corner[0]) / columns), sprite.getV((float) (row + corner[1]) / rows))
                .setLight(LightTexture.pack(light, light)).setNormal(out.x, out.y, out.z);
        }
        return quad.bakeQuad();
    }

    private static final class Baked implements IDynamicBakedModel {
        private final int blocks;
        private final TextureAtlasSprite sprite;
        private final ItemTransforms transforms;
        private final List<List<BakedQuad>> parts;   // by side, then row by row

        Baked(int blocks, int light, TextureAtlasSprite sprite, ItemTransforms transforms) {
            this.blocks = blocks;
            this.sprite = sprite;
            this.transforms = transforms;
            this.parts = Arrays.stream(Direction.values()).flatMap(side -> IntStream.range(0, blocks * blocks).mapToObj(i -> List.of(quad(side, right(side), down(side), sprite, i % blocks, blocks, i / blocks, blocks, light)))).toList();
        }

        @Override
        public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
            return data.derive().with(PLACE, pos.immutable()).build();
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random, ModelData data, @Nullable RenderType type) {
            if (side == null) {
                return List.of();
            }
            BlockPos pos = data.has(PLACE) ? data.get(PLACE) : BlockPos.ZERO;
            return parts.get(blocks * (blocks * side.ordinal() + along(down(side), pos, blocks)) + along(right(side), pos, blocks));
        }

        @Override
        public boolean useAmbientOcclusion() {
            return true;
        }

        @Override
        public boolean isGui3d() {
            return true;
        }

        @Override
        public boolean usesBlockLight() {
            return true;
        }

        @Override
        public boolean isCustomRenderer() {
            return false;
        }

        @Override
        public TextureAtlasSprite getParticleIcon() {
            return sprite;
        }

        @Override
        public ItemOverrides getOverrides() {
            return ItemOverrides.EMPTY;
        }

        @Override
        public ItemTransforms getTransforms() {
            return transforms;
        }
    }
}
