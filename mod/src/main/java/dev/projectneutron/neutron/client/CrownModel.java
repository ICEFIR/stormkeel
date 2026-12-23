package dev.projectneutron.neutron.client;

import com.mojang.math.Transformation;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.flora.CrownBlock;
import dev.projectneutron.neutron.flora.FaeFlora;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.IQuadTransformer;
import net.neoforged.neoforge.client.model.QuadTransformers;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

/**
 * A tree crown whose leaves are drawn a hair off their place. Crowns reach into each other, and exactly on the grid the leaves of two would lie in one plane and flicker.
 * Even and odd places in all three directions make eight classes, so no two crowns that touch have the same shift. The block itself stays where it is, and so does the wood in
 * the crown, which meets the trunk beside it.
 */
final class CrownModel extends BakedModelWrapper<BakedModel> {
    static final ModelProperty<Integer> CLASS = new ModelProperty<>();
    static final int CLASSES = 8;
    private static final ResourceLocation BARK = ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "block/fae_flora_bark");
    /** In blocks; `scripts/fae_flora.py` has the same in pixels. The leaves lie on a grid of half pixels, and seven such steps do not reach the next line of it. */
    private static final float STEP = 0.0625f / 16;
    /** Steps upwards for each class; aside it is the class itself. No two have the same sum or difference of both, so leaves that lean by 45 degrees keep apart too. */
    private static final int[] UP = {0, 4, 7, 5, 2, 6, 1, 3};
    /** Of a step more for every class, because the wood stays on the grid. */
    private static final float ALL = 0.2f;
    private static final IQuadTransformer[] MOVES = new IQuadTransformer[CLASSES];

    static {
        for (int i = 0; i < CLASSES; i++) {
            MOVES[i] = QuadTransformers.applying(new Transformation(shift(i), null, null, null));
        }
    }

    private final Predicate<BakedQuad> wood;

    CrownModel(BakedModel crown, Predicate<BakedQuad> wood) {
        super(crown);
        this.wood = wood;
    }

    private static boolean isBark(BakedQuad quad) {
        return quad.getSprite().contents().name().equals(BARK);
    }

    static void wrap(ModelEvent.ModifyBakingResult event) {
        for (var plant : FaeFlora.all().values()) {
            if (plant.get() instanceof CrownBlock crown) {
                for (BlockState state : crown.getStateDefinition().getPossibleStates()) {
                    event.getModels().computeIfPresent(BlockModelShaper.stateToModelLocation(state), (at, model) -> new CrownModel(model, CrownModel::isBark));
                }
            }
        }
    }

    static int classOf(BlockPos pos) {
        return pos.getX() & 1 | (pos.getY() & 1) << 1 | (pos.getZ() & 1) << 2;
    }

    /** Along every axis, because a crown shares heights with the one beside it and sides with the one above. */
    static Vector3f shift(int place) {
        return new Vector3f(place + ALL, UP[place] + ALL, place + ALL).mul(STEP);
    }

    @Override
    public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
        return super.getModelData(level, pos, state, data).derive().with(CLASS, classOf(pos)).build();
    }

    @Override
    public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random, ModelData data, @Nullable RenderType type) {
        List<BakedQuad> quads = super.getQuads(state, side, random, data, type);
        Integer place = data.get(CLASS);
        return place == null ? quads : quads.stream().map(quad -> wood.test(quad) ? quad : MOVES[place].process(quad)).toList();
    }
}
