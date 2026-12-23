package dev.projectneutron.neutron.client;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonObject;
import dev.projectneutron.neutron.block.SashWindowBlock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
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

/** Draws a sash window: thin bars and frame of real depth, clear glass between them, and curtains in the room behind it. */
public record SashModel(boolean curtains) implements IUnbakedGeometry<SashModel> {
    static final int LEFT = 1, RIGHT = 2, UP = 4, DOWN = 8, UP_LEFT = 16, UP_RIGHT = 32, DOWN_LEFT = 64, DOWN_RIGHT = 128;

    public static final class Loader implements IGeometryLoader<SashModel> {
        public static final Loader INSTANCE = new Loader();

        @Override
        public SashModel read(JsonObject json, JsonDeserializationContext context) {
            return new SashModel(json.getAsJsonObject("textures").has("curtain"));
        }
    }

    enum Part { FRAME, GLASS, GLINT, CURTAIN }

    /** In sixteenths, seen from outside: x to the right, y up, z out of the room. */
    record Box(Part part, double x0, double y0, double z0, double x1, double y1, double z1) {}

    @Override
    public BakedModel bake(IGeometryBakingContext context, ModelBaker baker, Function<Material, TextureAtlasSprite> sprites, ModelState state, ItemOverrides overrides) {
        Function<String, TextureAtlasSprite> sprite = name -> sprites.apply(context.getMaterial(name));
        return new Baked(sprite.apply("frame"), sprite.apply("glass"), sprite.apply("glint"), curtains ? sprite.apply("curtain") : null, context.getTransforms());
    }

    /** The parts of one block. `joined` says on which sides, and across which corners, the window goes on, and `hung` on which sides its curtain does; -1 for none. */
    static List<Box> boxes(int joined, int hung) {
        boolean left = (joined & LEFT) != 0, right = (joined & RIGHT) != 0, up = (joined & UP) != 0, down = (joined & DOWN) != 0;
        List<Box> boxes = new ArrayList<>();
        boxes.add(new Box(left || up ? Part.GLASS : Part.GLINT, 0, 0, 8.99, 16, 16, 9));
        double x0 = left ? 0 : 2, x1 = right ? 16 : 14;
        // sides: a frame where the window ends, else half of a bar that the next block completes
        boxes.add(left ? new Box(Part.FRAME, 0, 0, 8.5, 0.5, 16, 9.5) : new Box(Part.FRAME, 0, 0, 8, 2, 16, 10));
        boxes.add(right ? new Box(Part.FRAME, 15.5, 0, 8.5, 16, 16, 9.5) : new Box(Part.FRAME, 14, 0, 8, 16, 16, 10));
        if (!up) {
            boxes.add(new Box(Part.FRAME, x0, 14, 8, x1, 16, 10));
        }
        if (!down) {
            boxes.add(new Box(Part.FRAME, x0, 0, 8, x1, 2, 10));
            boxes.add(new Box(Part.FRAME, 0, 0, 10, 16, 1, 12));   // sill
        }
        corner(boxes, joined, LEFT | UP, UP_LEFT, 0, 14);   // where the outline of a large window turns inwards
        corner(boxes, joined, RIGHT | UP, UP_RIGHT, 14, 14);
        corner(boxes, joined, LEFT | DOWN, DOWN_LEFT, 0, 0);
        corner(boxes, joined, RIGHT | DOWN, DOWN_RIGHT, 14, 0);
        // bars; the level one is a little thinner, so the two never lie in one plane
        boxes.add(new Box(Part.FRAME, 7.5, down ? 0 : 2, 8.5, 8.5, up ? 16 : 14, 9.5));
        boxes.add(new Box(Part.FRAME, left ? 0.5 : 2, 7.5, 8.6, right ? 15.5 : 14, 8.5, 9.4));
        if (hung >= 0) {
            if ((hung & LEFT) == 0) {
                boxes.add(new Box(Part.CURTAIN, 0, 0, 5.5, 4.5, 16, 6.5));
            }
            if ((hung & RIGHT) == 0) {
                boxes.add(new Box(Part.CURTAIN, 11.5, 0, 5.5, 16, 16, 6.5));
            }
            if ((hung & UP) == 0) {
                boxes.add(new Box(Part.CURTAIN, 0, 12.5, 5.2, 16, 16, 6.8));
            }
        }
        return boxes;
    }

    private static void corner(List<Box> boxes, int joined, int sides, int across, double x, double y) {
        if ((joined & sides) == sides && (joined & across) == 0) {
            boxes.add(new Box(Part.FRAME, x, y, 8, x + 2, y + 2, 10));
        }
    }

    static final class Baked implements IDynamicBakedModel {
        private static final ModelProperty<Integer> JOINED = new ModelProperty<>(), HUNG = new ModelProperty<>();
        private static final ChunkRenderTypeSet LAYERS = ChunkRenderTypeSet.of(RenderType.solid(), RenderType.translucent());

        private record Look(Direction facing, int joined, int hung, boolean glass) {}

        private final TextureAtlasSprite frame, glass, glint;
        private final @Nullable TextureAtlasSprite curtain;
        private final ItemTransforms transforms;
        private final Map<Look, List<BakedQuad>> drawn = new ConcurrentHashMap<>();

        Baked(TextureAtlasSprite frame, TextureAtlasSprite glass, TextureAtlasSprite glint, @Nullable TextureAtlasSprite curtain, ItemTransforms transforms) {
            this.frame = frame;
            this.glass = glass;
            this.glint = glint;
            this.curtain = curtain;
            this.transforms = transforms;
        }

        @Override
        public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
            Direction right = right(state.getValue(SashWindowBlock.FACING)), left = right.getOpposite();
            BlockPos above = pos.above(), below = pos.below();
            BlockPos[] around = {pos.relative(left), pos.relative(right), above, below, above.relative(left), above.relative(right), below.relative(left), below.relative(right)};
            int joined = 0, hung = 0;
            for (int i = 0; i < around.length; i++) {
                BlockState other = level.getBlockState(around[i]);
                if (SashWindowBlock.joins(state, other)) {
                    joined |= 1 << i;
                    hung |= other.getValue(SashWindowBlock.CURTAIN) == state.getValue(SashWindowBlock.CURTAIN) ? 1 << i : 0;
                }
            }
            return data.derive().with(JOINED, joined).with(HUNG, hung).build();
        }

        /** The right hand of whoever looks at the window from outside. */
        static Direction right(Direction facing) {
            return facing.getCounterClockWise();
        }

        @Override
        public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource random, ModelData data) {
            return LAYERS;
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random, ModelData data, @Nullable RenderType type) {
            if (side != null) {
                return List.of();
            }
            Direction facing = state == null ? Direction.NORTH : state.getValue(SashWindowBlock.FACING);
            int joined = data.has(JOINED) ? data.get(JOINED) : 0, hung = curtain == null ? -1 : data.has(HUNG) ? data.get(HUNG) : 0;
            if (type != null) {
                return drawn.computeIfAbsent(new Look(facing, joined, hung, type == RenderType.translucent()), this::draw);
            }
            List<BakedQuad> all = new ArrayList<>(drawn.computeIfAbsent(new Look(facing, joined, hung, false), this::draw));   // items, and cracks while it is broken
            all.addAll(drawn.computeIfAbsent(new Look(facing, joined, hung, true), this::draw));
            return all;
        }

        private List<BakedQuad> draw(Look look) {
            List<BakedQuad> quads = new ArrayList<>();
            for (Box box : boxes(look.joined, look.hung)) {
                if (look.glass == clear(box.part)) {
                    draw(box, look.facing, quads);
                }
            }
            return List.copyOf(quads);
        }

        private static boolean clear(Part part) {
            return part == Part.GLASS || part == Part.GLINT;
        }

        private TextureAtlasSprite sprite(Part part) {
            return switch (part) {
                case FRAME -> frame;
                case GLASS -> glass;
                case GLINT -> glint;
                case CURTAIN -> curtain;
            };
        }

        private void draw(Box box, Direction facing, List<BakedQuad> quads) {
            TextureAtlasSprite sprite = sprite(box.part);
            double[] low = {box.x0, box.y0, box.z0}, high = {box.x1, box.y1, box.z1};
            Direction[] axes = {right(facing), Direction.UP, facing};
            for (int axis = 0; axis < 3; axis++) {
                if (clear(box.part) && axis != 2) {
                    continue;   // a pane shows no edges
                }
                int s = axis == 0 ? 2 : 0, t = axis == 1 ? 2 : 1;
                for (boolean far : new boolean[] {false, true}) {
                    Direction out = far ? axes[axis] : axes[axis].getOpposite();
                    double[][] corners = new double[4][];
                    for (int i = 0; i < 4; i++) {
                        corners[i] = low.clone();
                        corners[i][axis] = far ? high[axis] : low[axis];
                        corners[i][s] = i == 1 || i == 2 ? high[s] : low[s];
                        corners[i][t] = i >= 2 ? high[t] : low[t];
                    }
                    quads.add(quad(corners, axes, out, s, t, sprite));
                }
            }
        }

        private static BakedQuad quad(double[][] corners, Direction[] axes, Direction out, int s, int t, TextureAtlasSprite sprite) {
            Vector3f[] at = new Vector3f[4];
            for (int i = 0; i < 4; i++) {
                at[i] = new Vector3f(8);
                for (int k = 0; k < 3; k++) {
                    at[i].add(axes[k].step().mul((float) corners[i][k] - 8));
                }
                at[i].div(16);
            }
            boolean back = new Vector3f(at[1]).sub(at[0]).cross(new Vector3f(at[2]).sub(at[0])).dot(out.step()) < 0;
            QuadBakingVertexConsumer quad = new QuadBakingVertexConsumer();
            quad.setSprite(sprite);
            quad.setDirection(out);
            quad.setShade(true);
            Vector3f normal = out.step();
            for (int i = 0; i < 4; i++) {
                int k = back ? 3 - i : i;
                quad.addVertex(at[k].x, at[k].y, at[k].z).setColor(-1).setUv(sprite.getU((float) corners[k][s] / 16), sprite.getV(1 - (float) corners[k][t] / 16)).setLight(0).setNormal(normal.x, normal.y, normal.z);
            }
            return quad.bakeQuad();
        }

        @Override
        public boolean useAmbientOcclusion() {
            return false;   // bars this thin only turn dirty with it
        }

        @Override
        public boolean isGui3d() {
            return true;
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
            return frame;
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
