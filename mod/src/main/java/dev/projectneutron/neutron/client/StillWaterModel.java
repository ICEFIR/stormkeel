package dev.projectneutron.neutron.client;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.StillWaterBlock;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.Material;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ModelState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;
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
 * A block of still water: its surface shows its part of a picture `blocks` wide, by its place, like {@link PictureModel}, and its strokes of light lie
 * across the block's axis. Where the pond has no wall or floor, plain water shows there. It is drawn at `light` at least, all looks alike, wherever
 * some light of the sky or a lamp falls on it: at night the strokes stay turquoise, no edge shows between two looks, and the pond is no black hole. In the dark it
 * fades to a faint rest, for it only throws light back. All of it is opaque, so nothing has to be sorted or drawn twice.
 */
public record StillWaterModel(int blocks, int light) implements IUnbakedGeometry<StillWaterModel> {
    static final float HEIGHT = 14 / 16f;
    private static final int DARK = 5, LIT = 8;   // its least light where no light falls on it, and from how much on it has all of it

    public static final class Loader implements IGeometryLoader<StillWaterModel> {
        public static final Loader INSTANCE = new Loader();

        @Override
        public StillWaterModel read(JsonObject json, JsonDeserializationContext context) {
            return new StillWaterModel(GsonHelper.getAsInt(json, "blocks"), GsonHelper.getAsInt(json, "light"));
        }
    }

    @Override
    public BakedModel bake(IGeometryBakingContext context, ModelBaker baker, Function<Material, TextureAtlasSprite> sprites, ModelState state, ItemOverrides overrides) {
        return new Baked(blocks, light, sprites.apply(context.getMaterial("surface")), sprites.apply(context.getMaterial("side")));
    }

    /** Tells the game to leave the drawing of the liquid to the block's model, and what an eye below the surface sees. */
    public static final IClientFluidTypeExtensions LIQUID = new IClientFluidTypeExtensions() {
        private static final ResourceLocation PLAIN = ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "block/still_water_plain");

        @Override
        public ResourceLocation getStillTexture() {
            return PLAIN;
        }

        @Override
        public ResourceLocation getFlowingTexture() {
            return PLAIN;
        }

        @Override
        public boolean renderFluid(FluidState fluid, BlockAndTintGetter level, BlockPos pos, VertexConsumer out, BlockState state) {
            return state.getBlock() instanceof StillWaterBlock;
        }

        @Override
        public Vector3f modifyFogColor(Camera camera, float partialTick, ClientLevel level, int distance, float darken, Vector3f color) {
            return new Vector3f(0.05f, 0.16f, 0.2f);
        }

        @Override
        public void modifyFogRender(Camera camera, FogRenderer.FogMode mode, float distance, float partialTick, float near, float far, com.mojang.blaze3d.shaders.FogShape shape) {
            com.mojang.blaze3d.systems.RenderSystem.setShaderFogStart(-2);
            com.mojang.blaze3d.systems.RenderSystem.setShaderFogEnd(14);
        }
    };

    /** The least light of water on which `falls` so much, of the sky or of lamps. */
    static int least(int light, int falls) {
        return falls >= LIT ? light : DARK + (light - DARK) * falls / LIT;
    }

    /** Where a block stands, whether more of the pond lies on it, and what light falls on its corners: north-west, north-east, south-west, south-east. */
    private record Place(BlockPos pos, boolean covered, int[] falls) {}

    private static final class Baked implements IDynamicBakedModel {
        private static final ModelProperty<Place> PLACE = new ModelProperty<>();
        private static final Place ALONE = new Place(BlockPos.ZERO, false, new int[] {LIT, LIT, LIT, LIT});
        private static final ChunkRenderTypeSet LAYERS = ChunkRenderTypeSet.of(RenderType.solid());

        private final int blocks, light;
        private final TextureAtlasSprite surface, side;

        Baked(int blocks, int light, TextureAtlasSprite surface, TextureAtlasSprite side) {
            this.blocks = blocks;
            this.light = light;
            this.surface = surface;
            this.side = side;
        }

        @Override
        public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
            boolean covered = SubLevelAdapter.getNeighborState(level, pos, pos.above()).getBlock() instanceof StillWaterBlock;
            return data.derive().with(PLACE, new Place(pos.immutable(), covered, falls(level, pos))).build();
        }

        /** Every corner takes the brightest of the four spaces around it, so blocks that share one agree and no step shows. */
        private static int[] falls(BlockAndTintGetter level, BlockPos pos) {
            int[] out = new int[4];
            for (BlockPos at : BlockPos.betweenClosed(pos.offset(-1, 0, -1), pos.offset(1, 0, 1))) {
                int light = Math.max(level.getBrightness(LightLayer.SKY, at), level.getBrightness(LightLayer.BLOCK, at)), x = at.getX() - pos.getX(), z = at.getZ() - pos.getZ();
                for (int corner = 0; corner < 4; corner++) {
                    if ((x == 0 || x > 0 == corner % 2 > 0) && (z == 0 || z > 0 == corner / 2 > 0)) {
                        out[corner] = Math.max(out[corner], light);
                    }
                }
            }
            return out;
        }

        @Override
        public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource random, ModelData data) {
            return LAYERS;
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction face, RandomSource random, ModelData data, @Nullable RenderType type) {
            Place place = data.has(PLACE) ? data.get(PLACE) : ALONE;
            List<BakedQuad> out = new ArrayList<>();
            if (face == null && !place.covered) {   // not under UP: a block above does not touch the surface
                boolean along = state == null || state.getValue(StillWaterBlock.AXIS) == Direction.Axis.Z;
                Direction right = along ? Direction.EAST : Direction.SOUTH, down = along ? Direction.SOUTH : Direction.WEST;
                out.add(quad(Direction.UP, right, down, surface, place, HEIGHT, false));
                out.add(quad(Direction.UP, right, down, surface, place, HEIGHT, true));
            } else if (face != null && face != Direction.UP) {
                out.add(quad(face, PictureModel.right(face), PictureModel.down(face), side, place, face == Direction.DOWN || place.covered ? 1 : HEIGHT, false));
            }
            return out;
        }

        /** The side `at` of the block, up to `height`, with its part of the picture; seen from within if `below`. */
        private BakedQuad quad(Direction at, Direction right, Direction down, TextureAtlasSprite sprite, Place place, float height, boolean below) {
            Direction out = below ? at.getOpposite() : at;
            QuadBakingVertexConsumer quad = Faces.begin(sprite, out, 0);   // smooth light goes on above our own least light
            boolean level = at.getAxis() == Direction.Axis.Y;
            float top = level ? 0 : 1 - height, depth = level && at == Direction.UP ? height : 1;
            float[][] corners = {{0, top}, {0, 1}, {1, 1}, {1, top}};
            boolean turned = right.step().cross(down.step()).dot(out.step()) > 0;   // counterclockwise as seen from outside
            int column = PictureModel.along(right, place.pos, blocks), row = PictureModel.along(down, place.pos, blocks);
            Vector3f normal = out.step();
            for (int i = 0; i < 4; i++) {
                float[] corner = corners[turned ? 3 - i : i];
                Vector3f p = new Vector3f(0.5f).add(at.step().mul(depth - 0.5f)).add(right.step().mul(corner[0] - 0.5f)).add(down.step().mul(corner[1] - 0.5f));
                quad.addVertex(p.x, p.y, p.z).setColor(-1).setUv(sprite.getU((column + corner[0]) / blocks), sprite.getV((row + corner[1]) / blocks)).setLight(LightTexture.pack(least(light, place.falls[(p.x > 0.5f ? 1 : 0) + (p.z > 0.5f ? 2 : 0)]), 0)).setNormal(normal.x, normal.y, normal.z);
            }
            return quad.bakeQuad();
        }

        @Override
        public boolean useAmbientOcclusion() {
            return true;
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
            return side;
        }

        @Override
        public ItemOverrides getOverrides() {
            return ItemOverrides.EMPTY;
        }
    }
}
