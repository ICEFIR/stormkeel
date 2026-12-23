package dev.projectneutron.neutron.client;

import com.mojang.math.Transformation;
import dev.projectneutron.neutron.flora.FaeDecor;
import dev.projectneutron.neutron.flora.FaeSaplingBlock;
import dev.projectneutron.neutron.flora.HolderEntity;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.QuadTransformers;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/** A flower holder with the models of the flowers in it, moved into their slots. It becomes part of the chunk's mesh, so a filled holder costs a frame no more than a plant does. */
final class HolderModel extends BakedModelWrapper<BakedModel> {
    private final List<FaeDecor.Slot> slots;
    private final Matrix4f turn;
    /** What spills over the edge as soon as a flower stands in it. */
    private final @Nullable BakedModel leaves;

    /** `angle` turns it from the north, to which it is drawn. */
    HolderModel(BakedModel holder, List<FaeDecor.Slot> slots, float angle, @Nullable BakedModel leaves) {
        super(holder);
        this.leaves = leaves;
        this.slots = slots;
        turn = new Matrix4f().translate(0.5f, 0, 0.5f).rotateY((float) Math.toRadians(angle)).translate(-0.5f, 0, -0.5f);
    }

    private static ModelResourceLocation leaves(ResourceLocation holder) {
        return ModelResourceLocation.standalone(holder.withPath(id -> "block/" + id + "_leaves"));
    }

    static void ask(ModelEvent.RegisterAdditional event) {
        FaeDecor.holders().forEach(holder -> event.register(leaves(holder.getId())));
    }

    /** The leaves of a holder, or null if they could not be loaded or baked: then it does without them. */
    static @Nullable BakedModel leaves(Map<ModelResourceLocation, BakedModel> baked, ResourceLocation holder) {
        BakedModel leaves = baked.get(leaves(holder));
        return leaves == baked.get(ModelBakery.MISSING_MODEL_VARIANT) ? null : leaves;
    }

    static void wrap(ModelEvent.ModifyBakingResult event) {
        for (var holder : FaeDecor.holders()) {
            BakedModel leaves = leaves(event.getModels(), holder.getId());
            for (BlockState state : holder.get().getStateDefinition().getPossibleStates()) {
                event.getModels().computeIfPresent(BlockModelShaper.stateToModelLocation(state), (at, model) -> new HolderModel(model, holder.get().row.slots(), angle(state), leaves));
            }
        }
    }

    private static float angle(BlockState state) {
        return state.getOptionalValue(HorizontalDirectionalBlock.FACING).map(way -> 180 - way.toYRot()).orElse(0f);
    }

    private static BakedModel of(BlockState flower) {
        return Minecraft.getInstance().getBlockRenderer().getBlockModel(flower);
    }

    private static List<List<BlockState>> shown(ModelData data) {
        List<List<BlockState>> shown = data.get(HolderEntity.SHOWN);
        return shown == null ? List.of() : shown;
    }

    @Override
    public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource random, ModelData data) {
        List<ChunkRenderTypeSet> types = new ArrayList<>(List.of(super.getRenderTypes(state, random, data)));
        if (leaves != null) {
            types.add(leaves.getRenderTypes(state, random, ModelData.EMPTY));
        }
        shown(data).forEach(slot -> slot.forEach(flower -> types.add(of(flower).getRenderTypes(flower, random, ModelData.EMPTY))));
        return ChunkRenderTypeSet.union(types);
    }

    @Override
    public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random, ModelData data, @Nullable RenderType type) {
        List<BakedQuad> own = type == null || state == null || super.getRenderTypes(state, random, data).contains(type) ? super.getQuads(state, side, random, data, type) : List.of();
        List<List<BlockState>> shown = shown(data);
        if (side != null || shown.stream().allMatch(List::isEmpty)) {
            return own;   // no neighbour hides a flower, so all of it comes with the faces that are always drawn
        }
        List<BakedQuad> quads = new ArrayList<>(own);
        boolean tree = shown.stream().flatMap(List::stream).anyMatch(flower -> flower != null && flower.getBlock() instanceof FaeSaplingBlock);   // a small tree stands in bare earth
        if (leaves != null && !tree && (type == null || leaves.getRenderTypes(state, random, ModelData.EMPTY).contains(type))) {
            quads.addAll(QuadTransformers.applying(new Transformation(turn)).process(leaves.getQuads(state, null, random, ModelData.EMPTY, type)));
        }
        for (int i = 0; i < Math.min(slots.size(), shown.size()); i++) {
            FaeDecor.Slot slot = slots.get(i);
            for (int story = 0; story < shown.get(i).size(); story++) {
                BlockState flower = shown.get(i).get(story);
                BakedModel model = of(flower);
                RandomSource dice = RandomSource.create(i);
                if (type != null && !model.getRenderTypes(flower, dice, ModelData.EMPTY).contains(type)) {
                    continue;
                }
                Matrix4f into = new Matrix4f(turn).translate(slot.x() / 16, slot.y() / 16, slot.z() / 16).scale(slot.size()).translate(-0.5f, story, -0.5f);
                var move = QuadTransformers.applying(new Transformation(into));
                for (int face = -1; face < 6; face++) {
                    dice.setSeed(i);   // the same picture for every side
                    quads.addAll(move.process(model.getQuads(flower, face < 0 ? null : Direction.from3DDataValue(face), dice, ModelData.EMPTY, type)));
                }
            }
        }
        return quads;
    }
}
