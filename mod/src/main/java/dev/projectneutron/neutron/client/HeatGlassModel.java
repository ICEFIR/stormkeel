package dev.projectneutron.neutron.client;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonObject;
import dev.projectneutron.neutron.block.HeatGlassBlock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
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
 * Draws heat glass: a sheet of it an eighth of a block behind either face, bars where its pane ends and plates where bars cross. All of it
 * hangs on the block's own state, and a pane also ends where its neighbour is gone; its place only chooses the part of the slow waves in the glass. The two textures are laid out in
 * `scripts/heat_glass.py`. A `kindled` one has a sheet of amber in its middle that shines by itself.
 */
public record HeatGlassModel(boolean kindled) implements IUnbakedGeometry<HeatGlassModel> {
    public static final class Loader implements IGeometryLoader<HeatGlassModel> {
        public static final Loader INSTANCE = new Loader();

        @Override
        public HeatGlassModel read(JsonObject json, JsonDeserializationContext context) {
            return new HeatGlassModel(GsonHelper.getAsBoolean(json, "kindled", false));
        }
    }

    @Override
    public BakedModel bake(IGeometryBakingContext context, ModelBaker baker, Function<Material, TextureAtlasSprite> sprites, ModelState state, ItemOverrides overrides) {
        return new Baked(kindled ? sprites.apply(context.getMaterial("amber")) : null, sprites.apply(context.getMaterial("glass")), sprites.apply(context.getMaterial("frame")), sprites.apply(context.getMaterial("particle")), context.getTransforms());
    }

    /** What a face shows. */
    enum Skin { GLASS, UPRIGHT, LEVEL, PLATE, DEPTH, AMBER }

    /**
     * An upright or level face in sixteenths: `x` to the right, `y` up, `z` towards the front, which is south or west. It looks along `axis`,
     * 0 to 2 for these three, to the larger numbers if `far`. For glass, `u` and `v` are the quarter of a block in the sheet it shows, from right to left if `turned`.
     */
    record Face(Skin skin, int axis, boolean far, double x0, double y0, double z0, double x1, double y1, double z1, int u, int v, boolean turned) {
        /** The side on which something solid hides it: twice the axis, and one more towards the larger numbers. -1 for a face within the block. */
        int hidden() {
            if (axis != 2 && z1 - z0 == SHEET) {   // the edge of a plate goes with the plate, else it shows as a dark line through the glass
                return z0 == 0 ? 4 : 5;
            }
            boolean outside = axis == 2 ? skin != Skin.AMBER : (axis == 0 ? x0 : y0) == (far ? 16 : 0);
            return outside ? 2 * axis + (far ? 1 : 0) : -1;
        }
    }

    /** How far bars stand from the faces of the block, and the glass from there. */
    static final double BAR = 0.5, SHEET = 2.5;
    /** How wide half a bar is, and the plate at the end of one; the second number is for a pane only one block wide or high. */
    static final double HALF = 4, PLATE = 8, SMALL = 5;

    /** Everything one block shows. `gleam` is the part of the streaks on it, `column` and `row` its place among the waves, `turned` whether the picture lies the other way round, and `on` says to which sides the pane goes on: left, right, up, down. */
    static List<Face> faces(boolean[] on, int gleam, int column, int row, boolean turned, boolean kindled) {
        List<Face> faces = new ArrayList<>();
        boolean[] ends = {!on[0], !on[1], !on[2], !on[3]};
        for (int i = 0; i < 4; i++) {   // the four quarters of the pane, each by the two sides it touches
            int h = i % 2, v = i / 2;
            int kind = (ends[h] ? 1 : 0) + (ends[2 + v] ? 2 : 0);
            for (boolean front : new boolean[] {true, false}) {
                double z = front ? 16 - SHEET : SHEET;
                faces.add(new Face(Skin.GLASS, 2, front, 8 * h, 8 - 8 * v, z, 8 + 8 * h, 16 - 8 * v, z, 4 * gleam + (turned ? 3 - 2 * column - h : 2 * column + h), 4 * kind + 2 * row + v, turned));
            }
        }
        if (kindled) {
            faces.add(new Face(Skin.AMBER, 2, true, 0, 0, 8, 16, 16, 8, 0, 0, false));
            faces.add(new Face(Skin.AMBER, 2, false, 0, 0, 8, 16, 16, 8, 0, 0, false));
        }
        for (int side = 0; side < 4; side++) {
            if (ends[side]) {
                boolean upright = side < 2, large = side == 1 || side == 2;   // whether it lies at the larger numbers
                double low = large ? 16 - HALF : 0, high = low + HALF;
                double x0 = upright ? low : 0, x1 = upright ? high : 16, y0 = upright ? 0 : low, y1 = upright ? 16 : high;
                Skin bar = upright ? Skin.UPRIGHT : Skin.LEVEL;
                faces.add(new Face(bar, 2, true, x0, y0, 16 - BAR, x1, y1, 16 - BAR, 0, 0, false));
                faces.add(new Face(bar, 2, false, x0, y0, BAR, x1, y1, BAR, 0, 0, false));
                double in = large ? low : high, out = large ? 16 : 0;
                faces.add(depth(upright, !large, in, 0, 16, BAR, 16 - BAR));   // the side that looks into the pane
                faces.add(depth(upright, large, out, 0, 16, 0, 16));           // and the one at the edge of the block
            }
        }
        double wide = ends[0] && ends[1] ? SMALL : PLATE, high = ends[2] && ends[3] ? SMALL : PLATE;
        for (int i = 0; i < 4; i++) {
            int h = i % 2, v = i / 2;
            if (ends[h] && ends[2 + v]) {
                double x0 = h == 0 ? 0 : 16 - wide, y0 = v == 0 ? 16 - high : 0, x1 = x0 + wide, y1 = y0 + high;
                faces.add(new Face(Skin.PLATE, 2, true, x0, y0, 16, x1, y1, 16, 0, 0, false));
                faces.add(new Face(Skin.PLATE, 2, false, x0, y0, 0, x1, y1, 0, 0, 0, false));
                for (double from : new double[] {0, 16 - SHEET}) {   // its thin edges, in front of the glass on both sides
                    faces.add(depth(true, h == 0, h == 0 ? x1 : x0, y0, y1, from, from + SHEET));
                    faces.add(depth(false, v == 1, v == 1 ? y1 : y0, x0, x1, from, from + SHEET));
                }
            }
        }
        return faces;
    }

    private static Face depth(boolean upright, boolean far, double at, double from, double to, double z0, double z1) {
        return upright ? new Face(Skin.DEPTH, 0, far, at, from, z0, at, to, z1, 0, 0, false) : new Face(Skin.DEPTH, 1, far, from, at, z0, to, at, z1, 0, 0, false);
    }

    static final class Baked implements IDynamicBakedModel {
        private static final ModelProperty<Integer> PLACE = new ModelProperty<>();
        private static final ModelProperty<BlockState> SHOWN = new ModelProperty<>();
        private static final ChunkRenderTypeSet LAYERS = ChunkRenderTypeSet.of(RenderType.solid(), RenderType.translucent());
        /** Light at which the amber sheet is drawn at least. */
        private static final int SHINE = 13;

        private record Look(@Nullable BlockState state, int place, boolean clear) {}

        private final @Nullable TextureAtlasSprite amber;
        private final TextureAtlasSprite glass, frame, iron;
        private final ItemTransforms transforms;
        private final Map<Look, Map<Optional<Direction>, List<BakedQuad>>> drawn = new ConcurrentHashMap<>();

        Baked(@Nullable TextureAtlasSprite amber, TextureAtlasSprite glass, TextureAtlasSprite frame, TextureAtlasSprite iron, ItemTransforms transforms) {
            this.amber = amber;
            this.glass = glass;
            this.frame = frame;
            this.iron = iron;
            this.transforms = transforms;
        }

        @Override
        public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
            int along = state.getValue(HeatGlassBlock.AXIS) == Direction.Axis.Z ? pos.getX() : pos.getZ();
            return data.derive().with(PLACE, (along & 1) + 2 * (~pos.getY() & 1)).with(SHOWN, HeatGlassBlock.shown(level, pos, state)).build();
        }

        @Override
        public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource random, ModelData data) {
            return LAYERS;
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random, ModelData data, @Nullable RenderType type) {
            int place = data.has(PLACE) ? data.get(PLACE) : 0;
            BlockState shown = data.has(SHOWN) ? data.get(SHOWN) : state;
            if (type != null) {
                return quads(shown, side, place, type == RenderType.translucent());
            }
            List<BakedQuad> all = new ArrayList<>(quads(shown, side, place, false));   // items, and cracks while it is broken
            all.addAll(quads(shown, side, place, true));
            return all;
        }

        private List<BakedQuad> quads(@Nullable BlockState state, @Nullable Direction side, int place, boolean clear) {
            return drawn.computeIfAbsent(new Look(state, place, clear), this::draw).getOrDefault(Optional.ofNullable(side), List.of());
        }

        /** By the side on which something solid would hide them; those that nothing hides are under no side. */
        private Map<Optional<Direction>, List<BakedQuad>> draw(Look look) {
            BlockState state = look.state;
            Direction.Axis axis = state == null ? Direction.Axis.Z : state.getValue(HeatGlassBlock.AXIS);
            boolean[] on = state == null ? new boolean[4] : new boolean[] {state.getValue(HeatGlassBlock.LEFT), state.getValue(HeatGlassBlock.RIGHT), state.getValue(HeatGlassBlock.UP), state.getValue(HeatGlassBlock.DOWN)};
            Direction right = HeatGlassBlock.right(axis);
            Direction[] ways = {right, Direction.UP, right.getClockWise()};   // the front is south, or west
            Map<Optional<Direction>, List<BakedQuad>> quads = new HashMap<>();
            for (Face face : faces(on, state == null ? 0 : state.getValue(HeatGlassBlock.GLEAM), look.place % 2, look.place / 2, state != null && state.getValue(HeatGlassBlock.TURNED), amber != null)) {
                if ((face.skin == Skin.GLASS) == look.clear) {
                    Direction out = face.far ? ways[face.axis] : ways[face.axis].getOpposite();
                    int hidden = face.hidden();
                    Optional<Direction> side = hidden < 0 ? Optional.empty() : Optional.of(hidden % 2 == 1 ? ways[hidden / 2] : ways[hidden / 2].getOpposite());
                    quads.computeIfAbsent(side, k -> new ArrayList<>()).add(quad(face, ways, out));
                }
            }
            return quads;
        }

        private BakedQuad quad(Face face, Direction[] ways, Direction out) {
            TextureAtlasSprite sprite = face.skin == Skin.GLASS ? glass : face.skin == Skin.DEPTH ? iron : face.skin == Skin.AMBER ? amber : frame;
            int light = face.skin == Skin.AMBER ? SHINE : 0;
            double[] low = {face.x0, face.y0, face.z0}, high = {face.x1, face.y1, face.z1};
            int s = face.axis == 0 ? 2 : 0, t = face.axis == 1 ? 2 : 1;   // the two ways along the face
            double[][] corners = new double[4][];
            Vector3f[] at = new Vector3f[4];
            for (int i = 0; i < 4; i++) {
                corners[i] = low.clone();
                corners[i][s] = i == 1 || i == 2 ? high[s] : low[s];
                corners[i][t] = i >= 2 ? high[t] : low[t];
                at[i] = new Vector3f(8);
                for (int k = 0; k < 3; k++) {
                    at[i].add(ways[k].step().mul((float) corners[i][k] - 8));
                }
                at[i].div(16);
            }
            Vector3f normal = out.step();
            boolean back = new Vector3f(at[1]).sub(at[0]).cross(new Vector3f(at[2]).sub(at[0])).dot(normal) < 0;
            QuadBakingVertexConsumer quad = Faces.begin(sprite, out, light);
            for (int i = 0; i < 4; i++) {
                int k = back ? 3 - i : i;
                float u, v;
                if (face.skin == Skin.GLASS) {
                    u = (face.u + ((k == 1 || k == 2) != face.turned ? 1 : 0)) / 16f;
                    v = (face.v + (k >= 2 ? 0 : 1)) / 16f;
                } else if (face.skin == Skin.DEPTH || face.skin == Skin.AMBER) {   // the plain iron of the outer frame, and the sheet inside
                    u = (float) corners[k][s] / 16;
                    v = 1 - (float) corners[k][t] / 16;
                } else {   // pictures of a block each: upright bars and plates above, level bars below
                    u = (float) corners[k][s] / 32 + (face.skin == Skin.PLATE ? 0.5f : 0);
                    v = 0.5f - (float) corners[k][t] / 32 + (face.skin == Skin.LEVEL ? 0.5f : 0);
                }
                quad.addVertex(at[k].x, at[k].y, at[k].z).setColor(-1).setUv(sprite.getU(u), sprite.getV(v)).setLight(LightTexture.pack(light, light)).setNormal(normal.x, normal.y, normal.z);
            }
            return quad.bakeQuad();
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
            return iron;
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
