package dev.projectneutron.neutron.client;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonObject;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.stream.IntStream;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.Material;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ModelState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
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
 * Full block that shows its part of a picture many blocks wide, by its place in the world. The picture repeats, so it has no
 * seam. Assembling a ship moves all its blocks by the same way, which keeps the picture whole.
 */
public record PictureModel(int blocks, int light) implements IUnbakedGeometry<PictureModel> {
    public static final class Loader implements IGeometryLoader<PictureModel> {
        public static final Loader INSTANCE = new Loader();

        @Override
        public PictureModel read(JsonObject json, JsonDeserializationContext context) {
            return new PictureModel(GsonHelper.getAsInt(json, "blocks"), GsonHelper.getAsInt(json, "light", 0));
        }
    }

    @Override
    public BakedModel bake(IGeometryBakingContext context, ModelBaker baker, Function<Material, TextureAtlasSprite> sprites, ModelState state, ItemOverrides overrides) {
        return new Baked(blocks, light, sprites.apply(context.getMaterial("all")), context.getTransforms());
    }

    /** One side of a full block with a part of a picture of `columns` by `rows` blocks; `right` and `down` say how it lies on that side. */
    static BakedQuad quad(Direction side, Direction right, Direction down, TextureAtlasSprite sprite, int column, int columns, int row, int rows, int light) {
        QuadBakingVertexConsumer quad = new QuadBakingVertexConsumer();
        quad.setSprite(sprite);
        quad.setDirection(side);
        quad.setShade(light == 0);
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
        private static final ModelProperty<BlockPos> PLACE = new ModelProperty<>();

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

        /** Which way a texture's right and down run across a side, as on any full block. */
        private static Direction right(Direction side) {
            return switch (side) {
                case NORTH -> Direction.WEST;
                case WEST -> Direction.SOUTH;
                case EAST -> Direction.NORTH;
                default -> Direction.EAST;
            };
        }

        private static Direction down(Direction side) {
            return side == Direction.UP ? Direction.SOUTH : side == Direction.DOWN ? Direction.NORTH : Direction.DOWN;
        }

        private int along(Direction way, BlockPos pos) {
            Vec3i n = way.getNormal();
            return Math.floorMod(n.getX() * pos.getX() + n.getY() * pos.getY() + n.getZ() * pos.getZ(), blocks);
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
            return parts.get(blocks * (blocks * side.ordinal() + along(down(side), pos)) + along(right(side), pos));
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
