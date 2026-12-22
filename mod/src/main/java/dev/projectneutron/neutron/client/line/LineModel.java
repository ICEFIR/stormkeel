package dev.projectneutron.neutron.client.line;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.projectneutron.neutron.block.line.Joints;
import dev.projectneutron.neutron.block.line.Joints.Arm;
import dev.projectneutron.neutron.block.line.Joints.Piece;
import dev.projectneutron.neutron.block.line.LineBlock.Strand;
import dev.projectneutron.neutron.block.line.Surface;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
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
 * Draws a line with the joints it has where it lies. A model file gives its cross-section as layers, each with a width, a
 * height above the surface, a texture and optionally the light it shines with.
 */
public record LineModel(List<Layer> layers) implements IUnbakedGeometry<LineModel> {
    record Layer(int width, int height, String texture, int light) {}

    public static final class Loader implements IGeometryLoader<LineModel> {
        public static final Loader INSTANCE = new Loader();

        @Override
        public LineModel read(JsonObject json, JsonDeserializationContext context) {
            List<Layer> layers = new ArrayList<>();
            for (JsonElement each : GsonHelper.getAsJsonArray(json, "layers")) {
                JsonObject layer = each.getAsJsonObject();
                layers.add(new Layer(GsonHelper.getAsInt(layer, "width"), GsonHelper.getAsInt(layer, "height"), GsonHelper.getAsString(layer, "texture"), GsonHelper.getAsInt(layer, "light", 0)));
            }
            return new LineModel(layers);
        }
    }

    @Override
    public BakedModel bake(IGeometryBakingContext context, ModelBaker baker, Function<Material, TextureAtlasSprite> sprites, ModelState state, ItemOverrides overrides) {
        return new Baked(layers, layers.stream().map(layer -> sprites.apply(context.getMaterial(layer.texture))).toList(), sprites.apply(context.getMaterial("particle")), context.getTransforms());
    }

    private static final class Baked implements IDynamicBakedModel {
        private static final ModelProperty<List<Piece>> PIECES = new ModelProperty<>();
        /** What an item shows: a short straight run. */
        private static final List<Piece> SAMPLE = List.of(new Piece(new Strand(Direction.DOWN, null, Surface.FULL), Map.of(Direction.NORTH, new Arm(0, false), Direction.SOUTH, new Arm(0, false))));

        private final List<Layer> layers;
        private final List<TextureAtlasSprite> sprites;
        private final TextureAtlasSprite particle;
        private final ItemTransforms transforms;
        private final Map<Piece, List<BakedQuad>> drawn = new ConcurrentHashMap<>();   // few forms, met thousands of times

        Baked(List<Layer> layers, List<TextureAtlasSprite> sprites, TextureAtlasSprite particle, ItemTransforms transforms) {
            this.layers = layers;
            this.sprites = sprites;
            this.particle = particle;
            this.transforms = transforms;
        }

        @Override
        public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
            return data.derive().with(PIECES, Joints.of(level, pos, state)).build();
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random, ModelData data, @Nullable RenderType type) {
            if (side != null) {
                return List.of();
            }
            List<Piece> pieces = data.has(PIECES) ? data.get(PIECES) : SAMPLE;
            if (pieces.size() == 1) {
                return drawn.computeIfAbsent(pieces.getFirst(), this::draw);
            }
            List<BakedQuad> quads = new ArrayList<>();
            pieces.forEach(piece -> quads.addAll(drawn.computeIfAbsent(piece, this::draw)));
            return quads;
        }

        private List<BakedQuad> draw(Piece piece) {
            List<BakedQuad> quads = new ArrayList<>();
            for (int i = 0; i < layers.size(); i++) {
                Layer layer = layers.get(i);
                Brush brush = new Brush(piece.strand(), layer.height, sprites.get(i), layer.light, quads);
                for (LineBoxes.Box box : LineBoxes.of(piece, layer.width, layer.height)) {
                    brush.box(box);
                }
            }
            return List.copyOf(quads);
        }

        @Override
        public boolean useAmbientOcclusion() {
            return false;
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
            return particle;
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

    /** Turns boxes that lie on a strand's surface into quads. */
    private record Brush(Strand strand, int height, TextureAtlasSprite sprite, int light, List<BakedQuad> quads) {
        private static final double SET_BACK = 0.05;   // sixteenths

        /** Point at `a` along `u`, `b` along `v` and `h` above the surface, in blocks. */
        private Vector3f point(LineBoxes.Box box, double a, double b, double h) {
            double deep = box.level() != null ? box.level() : LineBoxes.depth(strand.surface(), box.u(), box.v(), a, b);
            Vector3f at = new Vector3f(8);
            at.add(box.u().step().mul((float) a)).add(box.v().step().mul((float) b)).add(strand.face().step().mul((float) (8 + deep - h)));
            return at.div(16);
        }

        void box(LineBoxes.Box x) {
            Direction up = strand.face().getOpposite();
            Direction u = x.u(), v = x.v();
            double a0 = x.a0(), a1 = x.a1(), b0 = x.b0(), b1 = x.b1(), h0 = x.h0(), h1 = x.h1();
            double flank = v == strand.side() ? b1 - SET_BACK * height : b1;   // the layers of a half line end in one plane; the lower one has to win there
            quad(up, x, new double[][] {{a0, b0, h1}, {a1, b0, h1}, {a1, b1, h1}, {a0, b1, h1}}, 0, 1);
            if (x.open().contains(v.getOpposite())) {
                quad(v.getOpposite(), x, new double[][] {{a0, b0, h0}, {a1, b0, h0}, {a1, b0, h1}, {a0, b0, h1}}, 0, 2);
            }
            if (x.open().contains(v)) {
                quad(v, x, new double[][] {{a0, flank, h0}, {a1, flank, h0}, {a1, flank, h1}, {a0, flank, h1}}, 0, 2);
            }
            if (x.open().contains(u.getOpposite())) {
                quad(u.getOpposite(), x, new double[][] {{a0, b0, h0}, {a0, flank, h0}, {a0, flank, h1}, {a0, b0, h1}}, 1, 2);
            }
            if (x.open().contains(u)) {
                quad(u, x, new double[][] {{a1, b0, h0}, {a1, flank, h0}, {a1, flank, h1}, {a1, b0, h1}}, 1, 2);
            }
        }

        /** Four corners in any turning sense; `s` and `t` say which of a, b and h run across and down the texture. */
        private void quad(Direction out, LineBoxes.Box box, double[][] corners, int s, int t) {
            Vector3f[] at = new Vector3f[4];
            for (int i = 0; i < 4; i++) {
                at[i] = point(box, corners[i][0], corners[i][1], corners[i][2]);
            }
            Vector3f normal = new Vector3f(at[1]).sub(at[0]).cross(new Vector3f(at[2]).sub(at[0])).normalize();
            boolean back = normal.dot(out.step()) < 0;
            if (back) {
                normal.negate();
            }
            QuadBakingVertexConsumer quad = new QuadBakingVertexConsumer();
            quad.setSprite(sprite);
            quad.setDirection(out);
            quad.setShade(light == 0);
            for (int i = 0; i < 4; i++) {
                int k = back ? 3 - i : i;
                quad.addVertex(at[k].x, at[k].y, at[k].z).setColor(-1)
                    .setUv(sprite.getU(texture(box, corners[k][s], s)), sprite.getV(texture(box, corners[k][t], t)))
                    .setLight(LightTexture.pack(light, light)).setNormal(normal.x, normal.y, normal.z);
            }
            quads.add(quad.bakeQuad());
        }

        private static float texture(LineBoxes.Box box, double at, int which) {
            return (float) (which == 0 ? box.column(at) / 16 : Math.clamp((which == 2 ? 16 - at : at + 8) / 16, 0, 1));
        }
    }
}
