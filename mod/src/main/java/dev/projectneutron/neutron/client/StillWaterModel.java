package dev.projectneutron.neutron.client;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.StillWaterBlock;
import dev.projectneutron.neutron.block.StillWaterBlock.Look;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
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
import net.minecraft.util.Mth;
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
    private static final int RIM = Math.round(16 - 16 * HEIGHT);   // pixels from the surface to the top of its block
    private static final int STRIP = 2;   // pixels; so broad are the strips in which strokes end at a border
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
        Map<Look, TextureAtlasSprite> looks = new EnumMap<>(Look.class);
        for (Look look : Look.values()) {
            looks.put(look, sprites.apply(context.getMaterial(look.getSerializedName())));
        }
        return new Baked(blocks, light, looks);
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

    /** At which pixel a stroke ends in the strip `row`, counted from the border `column` into the brighter block. */
    static int end(int column, int row, int room) {
        return Math.floorMod((int) (Mth.getSeed(column, 0, row) >> 7), room);
    }

    /** What a block shows at its border to a neighbour: that one's look if less light lies there, so that the strokes of the brighter block end in it, each at another place. */
    static Look border(Look own, BlockState neighbor) {
        return neighbor.getBlock() instanceof StillWaterBlock && neighbor.getValue(StillWaterBlock.LOOK).compareTo(own) < 0 ? neighbor.getValue(StillWaterBlock.LOOK) : own;
    }

    /** On which sides water that has more on it stands beside a surface, by bits of `Direction`. The game draws no side between two blocks of water, so what rises above that surface is missing there. */
    static int steps(Predicate<BlockPos> water, BlockPos pos) {
        int out = 0;
        if (water.test(pos.above())) {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                out |= water.test(pos.relative(side)) && !water.test(pos.relative(side).above()) ? 1 << side.ordinal() : 0;
            }
        }
        return out;
    }

    /**
     * The light on the four corners: north-west, north-east, south-west, south-east. Every corner takes the brightest of the spaces around it that hold
     * water, so blocks that share one agree and no step shows. No other space counts: at the edge of a ship's plot it may belong to another ship, and a section that
     * is being drawn does not say so.
     */
    static int[] falls(ToIntFunction<BlockPos> light, Predicate<BlockPos> water, BlockPos pos) {
        int[] out = new int[4];
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                BlockPos at = pos.offset(x, 0, z);
                int there = water.test(at) ? light.applyAsInt(at) : 0;
                for (int corner = 0; corner < 4; corner++) {
                    if ((x == 0 || x > 0 == corner % 2 > 0) && (z == 0 || z > 0 == corner / 2 > 0)) {
                        out[corner] = Math.max(out[corner], there);
                    }
                }
            }
        }
        return out;
    }

    /** The way a stroke runs, and the way from one to the next; together the right and the down of the picture. */
    private static Direction right(@Nullable BlockState state) {
        return state == null || state.getValue(StillWaterBlock.AXIS) == Direction.Axis.Z ? Direction.EAST : Direction.SOUTH;
    }

    private static Direction down(@Nullable BlockState state) {
        return right(state).getClockWise();
    }

    /**
     * Where a block stands, whether more of the pond lies on it, its `steps`, its borders at the two ends of its strokes, and what light `falls` on its corners.
     */
    private record Place(BlockPos pos, boolean covered, int steps, Look left, Look right, int[] falls) {
        int light(float x, float z) {
            float a = Math.clamp(x, 0, 1), b = Math.clamp(z, 0, 1);
            return Math.round((falls[0] * (1 - a) + falls[1] * a) * (1 - b) + (falls[2] * (1 - a) + falls[3] * a) * b);
        }
    }

    private static final class Baked implements IDynamicBakedModel {
        private static final ModelProperty<Place> PLACE = new ModelProperty<>();
        private static final Place ALONE = new Place(BlockPos.ZERO, false, 0, Look.PLAIN, Look.PLAIN, new int[] {LIT, LIT, LIT, LIT});
        private static final ChunkRenderTypeSet LAYERS = ChunkRenderTypeSet.of(RenderType.solid());

        private final int blocks, light;
        private final Map<Look, TextureAtlasSprite> looks;
        private final TextureAtlasSprite side;

        Baked(int blocks, int light, Map<Look, TextureAtlasSprite> looks) {
            this.blocks = blocks;
            this.light = light;
            this.looks = looks;
            this.side = looks.get(Look.PLAIN);
        }

        @Override
        public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
            Function<BlockPos, BlockState> there = at -> SubLevelAdapter.getNeighborState(level, pos, at);
            Predicate<BlockPos> water = at -> there.apply(at).getBlock() instanceof StillWaterBlock;
            int[] falls = falls(at -> Math.max(level.getBrightness(LightLayer.SKY, at), level.getBrightness(LightLayer.BLOCK, at)), water, pos);
            Direction right = right(state);
            Look own = state.getValue(StillWaterBlock.LOOK), before = border(own, there.apply(pos.relative(right.getOpposite()))), after = border(own, there.apply(pos.relative(right)));
            return data.derive().with(PLACE, new Place(pos.immutable(), water.test(pos.above()), steps(water, pos), before, after, falls)).build();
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
                Direction right = right(state), down = down(state);
                Look own = state == null ? Look.PLAIN : state.getValue(StillWaterBlock.LOOK);
                out.add(quad(Direction.UP, right, down, looks.get(own), place, HEIGHT, true, 0, 16, 0, 16));
                if (place.left == own && place.right == own) {
                    out.add(quad(Direction.UP, right, down, looks.get(own), place, HEIGHT, false, 0, 16, 0, 16));
                    return out;
                }
                out.add(quad(Direction.UP, right, down, side, place, HEIGHT - 0.01f, false, -1, 17, -1, 17));   // so that no gap between the strips can show the floor
                int room = place.left != own && place.right != own ? 8 : 16, column = across(right, place.pos), row = across(down, place.pos);
                for (int strip = 0; strip < 16; strip += STRIP) {
                    int from = place.left == own ? 0 : end(column, 16 * row + strip, room), to = place.right == own ? 16 : 16 - end(column + 1, 16 * row + strip, room);
                    if (from > 0) {
                        out.add(quad(Direction.UP, right, down, looks.get(place.left), place, HEIGHT, false, 0, from, strip, strip + STRIP));
                    }
                    if (to > from) {
                        out.add(quad(Direction.UP, right, down, looks.get(own), place, HEIGHT, false, from, to, strip, strip + STRIP));
                    }
                    if (to < 16) {
                        out.add(quad(Direction.UP, right, down, looks.get(place.right), place, HEIGHT, false, to, 16, strip, strip + STRIP));
                    }
                }
            } else if (face == null) {
                for (Direction beside : Direction.Plane.HORIZONTAL) {
                    if ((place.steps & 1 << beside.ordinal()) != 0) {
                        out.add(quad(beside, PictureModel.right(beside), PictureModel.down(beside), side, place, 1, false, 0, 16, 0, RIM));
                    }
                }
            } else if (face != Direction.UP) {
                out.add(quad(face, PictureModel.right(face), PictureModel.down(face), side, place, 1, false, 0, 16, face == Direction.DOWN || place.covered ? 0 : RIM, 16));
            }
            return out;
        }

        private static int across(Direction way, BlockPos pos) {
            return way.getStepX() * pos.getX() + way.getStepZ() * pos.getZ();
        }

        /** A part of the block's side `at`, in pixels of its picture, `depth` from the block's middle plane outward; seen from within if `below`. */
        private BakedQuad quad(Direction at, Direction right, Direction down, TextureAtlasSprite sprite, Place place, float depth, boolean below, int x0, int x1, int y0, int y1) {
            Direction out = below ? at.getOpposite() : at;
            QuadBakingVertexConsumer quad = Faces.begin(sprite, out, 0);   // smooth light goes on above our own least light
            int[][] corners = {{x0, y0}, {x0, y1}, {x1, y1}, {x1, y0}};
            boolean turned = right.step().cross(down.step()).dot(out.step()) > 0;   // counterclockwise as seen from outside
            int column = PictureModel.along(right, place.pos, blocks), row = PictureModel.along(down, place.pos, blocks);
            Vector3f normal = out.step();
            for (int i = 0; i < 4; i++) {
                float x = corners[turned ? 3 - i : i][0] / 16f, y = corners[turned ? 3 - i : i][1] / 16f;
                Vector3f p = new Vector3f(0.5f).add(at.step().mul(depth - 0.5f)).add(right.step().mul(x - 0.5f)).add(down.step().mul(y - 0.5f));
                quad.addVertex(p.x, p.y, p.z).setColor(-1).setUv(sprite.getU((column + Math.clamp(x, 0, 1)) / blocks), sprite.getV((row + Math.clamp(y, 0, 1)) / blocks))
                    .setLight(LightTexture.pack(least(light, place.light(p.x, p.z)), 0)).setNormal(normal.x, normal.y, normal.z);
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
