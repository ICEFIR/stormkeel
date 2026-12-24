package dev.projectneutron.neutron.client;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonObject;
import dev.projectneutron.neutron.block.VeilSteps;
import dev.projectneutron.neutron.block.VeilglassBlock;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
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

/** The blue outside of veilglass, as `VeilSteps` says it. Each face is seen from outside only; from within there is nothing to draw. */
public final class VeilModel implements IUnbakedGeometry<VeilModel> {
    public static final class Loader implements IGeometryLoader<VeilModel> {
        public static final Loader INSTANCE = new Loader();

        @Override
        public VeilModel read(JsonObject json, JsonDeserializationContext context) {
            return new VeilModel();
        }
    }

    @Override
    public BakedModel bake(IGeometryBakingContext context, ModelBaker baker, Function<Material, TextureAtlasSprite> sprites, ModelState state, ItemOverrides overrides) {
        return new Baked(sprites.apply(context.getMaterial("veil")));
    }

    /** Four corners, seen from outside against the clock, and which way they look. */
    record Face(List<Vector3f> corners, Vector3f out) {
        static Face of(Vector3f out, Vector3f... corners) {
            boolean back = new Vector3f(corners[1]).sub(corners[0]).cross(new Vector3f(corners[2]).sub(corners[0])).dot(out) < 0;
            return new Face(back ? List.of(corners[1], corners[0], corners[3], corners[2]) : List.of(corners), out);
        }

        /** Where a corner lies in the picture, from 0 to 1: across, */
        float u(int corner) {
            return Math.abs(out.x) > Math.abs(out.z) + 1e-3f ? within(corner, p -> p.z) : within(corner, p -> p.x);
        }

        /** and down. */
        float v(int corner) {
            return Math.abs(out.y) > 0.9f ? within(corner, p -> p.z) : 1 - within(corner, p -> p.y);
        }

        /** Counted from where the face begins: one across a notch lies in the space beside its block, and beyond its own picture lie those of other blocks. */
        private float within(int corner, ToDoubleFunction<Vector3f> axis) {
            return (float) (axis.applyAsDouble(corners.get(corner)) - corners.stream().mapToDouble(axis).min().orElseThrow());
        }
    }

    /** From the middle of the block's foot so many halves of a block along two sides. */
    private static Vector3f at(Direction one, float a, Direction two, float b, float height) {
        return new Vector3f(0.5f, height, 0.5f).fma(a / 2, one.step()).fma(b / 2, two.step());
    }

    static Face flat(Direction side) {
        Direction along = side.getClockWise();
        return Face.of(side.step(), at(side, 1, along, -1, 0), at(side, 1, along, 1, 0), at(side, 1, along, 1, 1), at(side, 1, along, -1, 1));
    }

    static List<Face> across(VeilSteps.Slant slant) {
        Direction f = slant.f(), g = slant.g();
        List<Face> faces = new ArrayList<>();
        float high = 1 + 2f * (slant.run() - slant.part() + 1) / slant.run(), low = 1 + 2f * (slant.run() - slant.part()) / slant.run();   // the slant's two ends over this block
        faces.add(Face.of(f.step().mul(slant.run()).add(g.step()).normalize(), at(f, high, g, -1, 0), at(f, low, g, 1, 0), at(f, low, g, 1, 1), at(f, high, g, -1, 1)));
        for (int height = 0; height < 2; height++) {
            if (height == 1 ? slant.above() : slant.below()) {
                faces.add(Face.of(new Vector3f(0, height == 1 ? 1 : -1, 0), at(f, high, g, -1, height), at(f, 1, g, -1, height), at(f, 1, g, 1, height), at(f, low, g, 1, height)));
            }
        }
        return faces;
    }

    private static final class Baked implements IDynamicBakedModel {
        private static final ModelProperty<VeilSteps.Look> LOOK = new ModelProperty<>();
        private static final ChunkRenderTypeSet LAYERS = ChunkRenderTypeSet.of(RenderType.solid());

        private final TextureAtlasSprite veil;

        Baked(TextureAtlasSprite veil) {
            this.veil = veil;
        }

        @Override
        public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
            return data.derive().with(LOOK, VeilglassBlock.steps(level, pos).look()).build();
        }

        @Override
        public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource random, ModelData data) {
            return LAYERS;
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random, ModelData data, @Nullable RenderType type) {
            VeilSteps.Look look = data.get(LOOK);
            if (look == null) {   // nobody knows its neighbours, as with the cracks while it is broken, or on a machine that moves
                boolean outer = side != null && side.getAxis().isHorizontal() && state != null && state.getValue(VeilglassBlock.OUTER.get(side));
                return outer ? List.of(draw(flat(side))) : List.of();
            }
            if (side != null) {
                return look.sides().contains(side) ? List.of(draw(flat(side))) : List.of();
            }
            List<BakedQuad> all = new ArrayList<>();
            look.slants().forEach(slant -> across(slant).forEach(face -> all.add(draw(face))));
            return all;
        }

        private BakedQuad draw(Face face) {
            Vector3f out = face.out;
            QuadBakingVertexConsumer quad = Faces.begin(veil, Direction.getNearest(out.x, out.y, out.z), 0);
            quad.setShade(false);   // one even tone all round, else every step would show
            quad.setHasAmbientOcclusion(false);
            for (int i = 0; i < 4; i++) {
                Vector3f p = face.corners.get(i);
                quad.addVertex(p.x, p.y, p.z).setColor(-1).setUv(veil.getU(face.u(i)), veil.getV(face.v(i))).setLight(0).setNormal(out.x, out.y, out.z);
            }
            return quad.bakeQuad();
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
            return false;
        }

        @Override
        public boolean isCustomRenderer() {
            return false;
        }

        @Override
        public TextureAtlasSprite getParticleIcon() {
            return veil;
        }

        @Override
        public ItemOverrides getOverrides() {
            return ItemOverrides.EMPTY;
        }
    }
}
