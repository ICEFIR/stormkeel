package dev.projectneutron.neutron.client;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonObject;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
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
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.Blocks;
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

/** Draws a thin pane of fae glass, two pixels thick: the strips of `ThinWindow` from the sheet of joined tiles, and a pearl edge along each narrow side where the window ends. */
public record PaneModel() implements IUnbakedGeometry<PaneModel> {
    public static final class Loader implements IGeometryLoader<PaneModel> {
        public static final Loader INSTANCE = new Loader();

        @Override
        public PaneModel read(JsonObject json, JsonDeserializationContext context) {
            return new PaneModel();
        }
    }

    @Override
    public BakedModel bake(IGeometryBakingContext context, ModelBaker baker, Function<Material, TextureAtlasSprite> sprites, ModelState state, ItemOverrides overrides) {
        Material pane = context.getMaterial("pane");
        return new Baked(sprites.apply(new Material(pane.atlasLocation(), pane.texture().withSuffix("_joined"))), sprites.apply(context.getMaterial("edge")));
    }

    static final class Baked implements IDynamicBakedModel {
        private static final ModelProperty<List<List<BakedQuad>>> DRAWN = new ModelProperty<>();   // what the game may leave out below and above, then all else
        private static final ChunkRenderTypeSet LAYERS = ChunkRenderTypeSet.of(RenderType.translucent());

        private final TextureAtlasSprite sheet, edge;

        Baked(TextureAtlasSprite sheet, TextureAtlasSprite edge) {
            this.sheet = sheet;
            this.edge = edge;
        }

        @Override
        public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
            return data.derive().with(DRAWN, draw(new ThinWindow(at -> SubLevelAdapter.getNeighborState(level, pos, at), pos))).build();
        }

        @Override
        public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource random, ModelData data) {
            return LAYERS;
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random, ModelData data, @Nullable RenderType type) {
            if (state == null || side != null && side.getAxis().isHorizontal()) {
                return List.of();
            }
            List<List<BakedQuad>> drawn = data.has(DRAWN) ? data.get(DRAWN) : draw(new ThinWindow(at -> at.equals(BlockPos.ZERO) ? state : Blocks.AIR.defaultBlockState(), BlockPos.ZERO));
            return drawn.get(side == null ? 2 : side.ordinal());
        }

        private List<List<BakedQuad>> draw(ThinWindow window) {
            List<List<BakedQuad>> out = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
            for (ThinWindow.Strip s : window.strips()) {
                int tile = s.whole() ? JoinedBlocks.Window.glint(s.joined(), window.pos(), JoinedBlocks.Joined.right(s.face()), Direction.UP) : s.joined();
                out.get(2).add(upright(s.face(), 1, s.left(), s.right(), s.top(), s.bottom(), sheet, 1f / 16, tile % 16 + s.column() / 16f, tile / 16 + s.top() / 16f));
            }
            for (Direction way : Direction.Plane.HORIZONTAL) {
                if (window.lone() || window.ends(way)) {
                    out.get(2).add(upright(way, 1, 7, 9, 0, 16, edge, 1, 7 / 16f, 0));
                }
            }
            for (Direction height : Direction.Plane.VERTICAL) {
                for (ThinWindow.Cap cap : window.caps(height)) {
                    out.get(height.ordinal()).add(level(height, cap));
                }
            }
            return out;
        }

        /** Part of a side `out` pixels from the block's middle. The picture's upper left corner lies at `u`, `v` of the sprite, counted in tiles of which one is `scale` of it wide. */
        private static BakedQuad upright(Direction face, int out, int left, int right, int top, int bottom, TextureAtlasSprite sprite, float scale, float u, float v) {
            Vector3f across = JoinedBlocks.Joined.right(face).step(), normal = face.step();
            QuadBakingVertexConsumer quad = Faces.begin(sprite, face, 0);
            for (int[] at : new int[][] {{left, top}, {left, bottom}, {right, bottom}, {right, top}}) {   // counterclockwise as seen from outside
                Vector3f p = new Vector3f(8, 16 - at[1], 8).add(new Vector3f(across).mul(at[0] - 8)).add(new Vector3f(normal).mul(out)).div(16);
                quad.addVertex(p.x, p.y, p.z).setColor(-1).setUv(sprite.getU((u + (at[0] - left) / 16f) * scale), sprite.getV((v + (at[1] - top) / 16f) * scale)).setLight(0).setNormal(normal.x, normal.y, normal.z);
            }
            return quad.bakeQuad();
        }

        private BakedQuad level(Direction height, ThinWindow.Cap cap) {
            boolean up = height == Direction.UP;
            int[][] corners = {{cap.x0(), cap.z0()}, {cap.x0(), cap.z1()}, {cap.x1(), cap.z1()}, {cap.x1(), cap.z0()}};
            QuadBakingVertexConsumer quad = Faces.begin(edge, height, 0);
            for (int i = 0; i < 4; i++) {
                int[] at = corners[up ? i : 3 - i];
                quad.addVertex(at[0] / 16f, up ? 1 : 0, at[1] / 16f).setColor(-1).setUv(edge.getU(at[0] / 16f), edge.getV(at[1] / 16f)).setLight(0).setNormal(0, up ? 1 : -1, 0);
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
            return edge;
        }

        @Override
        public ItemOverrides getOverrides() {
            return ItemOverrides.EMPTY;
        }
    }
}
