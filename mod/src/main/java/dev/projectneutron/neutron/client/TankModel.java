package dev.projectneutron.neutron.client;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonObject;
import dev.projectneutron.neutron.block.BuildingBlocks.HoneyglassBlock;
import dev.projectneutron.neutron.block.BuildingBlocks.QuenchglassBlock;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;
import net.minecraft.client.renderer.RenderType;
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
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import net.neoforged.neoforge.client.model.geometry.IGeometryBakingContext;
import net.neoforged.neoforge.client.model.geometry.IGeometryLoader;
import net.neoforged.neoforge.client.model.geometry.IUnbakedGeometry;
import net.neoforged.neoforge.client.model.pipeline.QuadBakingVertexConsumer;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

/**
 * A tank: the `shape` is its glass with the hoops, and `DEPTH` behind it stands moving water, one body through all blocks of the tank that run the same way. The water
 * is a picture `blocks` wide, and each block shows the part that belongs to its place. It runs down the sides, so that its bubbles rise.
 */
public record TankModel(int blocks, BlockModel shape) implements IUnbakedGeometry<TankModel> {
    static final float DEPTH = 1.5f / 16;

    public static final class Loader implements IGeometryLoader<TankModel> {
        public static final Loader INSTANCE = new Loader();

        @Override
        public TankModel read(JsonObject json, JsonDeserializationContext context) {
            return new TankModel(GsonHelper.getAsInt(json, "blocks"), context.deserialize(GsonHelper.getAsJsonObject(json, "shape"), BlockModel.class));
        }
    }

    @Override
    public BakedModel bake(IGeometryBakingContext context, ModelBaker baker, Function<Material, TextureAtlasSprite> sprites, ModelState state, ItemOverrides overrides) {
        return new Baked(shape.bake(baker, shape, sprites, state, true), blocks, sprites.apply(context.getMaterial("water")), sprites.apply(context.getMaterial("particle")));
    }

    @Override
    public void resolveParents(Function<ResourceLocation, UnbakedModel> models, IGeometryBakingContext context) {
        shape.resolveParents(models);
    }

    /** How the water ends towards one edge of a side: short of a free corner, at the border of its block, or on to the wall that steps out there. */
    enum Edge { SHORT, EVEN, ON }

    /** The water behind one side: `across` and `down` run as its picture does, and each has an edge at its start and its end. */
    static Edge edge(boolean beside, boolean above, boolean closed) {
        return beside ? above ? Edge.ON : Edge.EVEN : closed ? Edge.EVEN : Edge.SHORT;
    }

    /** Which way the picture's right runs on a side. Above and below, the water crosses a lying tube. */
    static Direction right(Direction side, Direction.Axis tube) {
        return side.getAxis() == Direction.Axis.Y && tube == Direction.Axis.Z ? side == Direction.UP ? Direction.NORTH : Direction.SOUTH : PictureModel.right(side);
    }

    static Direction down(Direction side, Direction.Axis tube) {
        return side.getAxis() == Direction.Axis.Y && tube == Direction.Axis.Z ? Direction.EAST : PictureModel.down(side);
    }

    /** Where a block stands, and per side the four edges of its water: left, right, top, bottom. */
    private record Place(BlockPos pos, Edge[][] edges) {}

    private static final ModelProperty<Place> PLACE = new ModelProperty<>();
    private static final Place ALONE = new Place(BlockPos.ZERO, Stream.generate(() -> new Edge[] {Edge.SHORT, Edge.SHORT, Edge.SHORT, Edge.SHORT}).limit(6).toArray(Edge[][]::new));

    private static final class Baked extends BakedModelWrapper<BakedModel> {
        private static final ChunkRenderTypeSet LAYERS = ChunkRenderTypeSet.of(RenderType.solid(), RenderType.translucent());

        private final int blocks;
        private final TextureAtlasSprite water, chips;

        Baked(BakedModel glass, int blocks, TextureAtlasSprite water, TextureAtlasSprite chips) {
            super(glass);
            this.blocks = blocks;
            this.water = water;
            this.chips = chips;
        }

        @Override
        public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
            Direction.Axis tube = state.getValue(RotatedPillarBlock.AXIS);
            Edge[][] edges = new Edge[6][4];
            for (Direction side : Direction.values()) {
                Direction right = right(side, tube), down = down(side, tube);
                Direction[] ways = {right.getOpposite(), right, down.getOpposite(), down};
                for (int i = 0; i < 4; i++) {
                    BlockPos next = pos.relative(ways[i]);
                    BlockState there = SubLevelAdapter.getNeighborState(level, pos, next);
                    boolean closed = there.getBlock() instanceof HoneyglassBlock && !there.is(state.getBlock()) || there.isSolidRender(level, next);
                    edges[side.ordinal()][i] = edge(QuenchglassBlock.together(state, there), QuenchglassBlock.together(state, SubLevelAdapter.getNeighborState(level, pos, next.relative(side))), closed);
                }
            }
            return super.getModelData(level, pos, state, data).derive().with(PLACE, new Place(pos.immutable(), edges)).build();
        }

        @Override
        public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource random, ModelData data) {
            return LAYERS;
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random) {
            return getQuads(state, side, random, ModelData.EMPTY, null);
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random, ModelData data, @Nullable RenderType type) {
            List<BakedQuad> quads = new ArrayList<>();
            if (side != null && (type == null || type == RenderType.solid())) {
                water(side, state == null ? Direction.Axis.Y : state.getValue(RotatedPillarBlock.AXIS), data.has(PLACE) ? data.get(PLACE) : ALONE, quads);
            }
            if (type == null || type == RenderType.translucent()) {
                quads.addAll(originalModel.getQuads(state, side, random, data, null));
            }
            return quads;
        }

        /** The sheet of water behind a side, and a strip at each edge where the wall steps out, up to the water there. A strip belongs to the next block's part of the picture. */
        private void water(Direction side, Direction.Axis tube, Place place, List<BakedQuad> quads) {
            Edge[] edges = place.edges[side.ordinal()];
            float x0 = start(edges[0]), x1 = 1 - start(edges[1]), y0 = start(edges[2]), y1 = 1 - start(edges[3]);
            quads.add(sheet(side, tube, place.pos, 0, 0, x0, x1, y0, y1));
            if (edges[0] == Edge.ON) {
                quads.add(sheet(side, tube, place.pos, -1, 0, 1 - DEPTH, 1, y0, y1));
            }
            if (edges[1] == Edge.ON) {
                quads.add(sheet(side, tube, place.pos, 1, 0, 0, DEPTH, y0, y1));
            }
            if (edges[2] == Edge.ON) {
                quads.add(sheet(side, tube, place.pos, 0, -1, x0, x1, 1 - DEPTH, 1));
            }
            if (edges[3] == Edge.ON) {
                quads.add(sheet(side, tube, place.pos, 0, 1, x0, x1, 0, DEPTH));
            }
        }

        private static float start(Edge edge) {
            return edge == Edge.SHORT ? DEPTH : 0;
        }

        /** A part of the block that lies `column` and `row` blocks from this one, along the picture. */
        private BakedQuad sheet(Direction side, Direction.Axis tube, BlockPos pos, int column, int row, float x0, float x1, float y0, float y1) {
            Direction right = right(side, tube), down = down(side, tube);
            int u = Math.floorMod(PictureModel.along(right, pos, blocks) + column, blocks), v = Math.floorMod(PictureModel.along(down, pos, blocks) + row, blocks);
            float[][] corners = {{x0, y0}, {x0, y1}, {x1, y1}, {x1, y0}};
            boolean turned = right.step().cross(down.step()).dot(side.step()) > 0;   // the corners run counterclockwise as seen from outside
            QuadBakingVertexConsumer quad = Faces.begin(water, side, 0);
            Vector3f out = side.step();
            for (int i = 0; i < 4; i++) {
                float[] at = corners[turned ? 3 - i : i];
                Vector3f p = new Vector3f(0.5f).add(side.step().mul(0.5f - DEPTH)).add(right.step().mul(column + at[0] - 0.5f)).add(down.step().mul(row + at[1] - 0.5f));
                quad.addVertex(p.x, p.y, p.z).setColor(-1).setUv(water.getU((u + at[0]) / blocks), water.getV((v + at[1]) / blocks)).setLight(0).setNormal(out.x, out.y, out.z);
            }
            return quad.bakeQuad();
        }

        @Override
        public TextureAtlasSprite getParticleIcon() {
            return chips;
        }

        @Override
        public TextureAtlasSprite getParticleIcon(ModelData data) {
            return chips;
        }
    }
}
