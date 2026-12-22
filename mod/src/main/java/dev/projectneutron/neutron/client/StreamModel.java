package dev.projectneutron.neutron.client;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonObject;
import dev.projectneutron.neutron.block.ForgeStreamBlock;
import dev.projectneutron.neutron.block.ForgeStreamBlock.Lane;
import dev.projectneutron.neutron.block.ForgeStreamBlock.Picture;
import java.util.EnumMap;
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
import org.jetbrains.annotations.Nullable;

/**
 * A stream or fall in one picture as wide as itself. A block takes its lane from how many of its kind lie beside it, and its
 * place along the way from where it is: over the top and down the front, step after step.
 */
public record StreamModel(int length, int light) implements IUnbakedGeometry<StreamModel> {
    public static final class Loader implements IGeometryLoader<StreamModel> {
        public static final Loader INSTANCE = new Loader();

        @Override
        public StreamModel read(JsonObject json, JsonDeserializationContext context) {
            return new StreamModel(GsonHelper.getAsInt(json, "length"), GsonHelper.getAsInt(json, "light", 0));
        }
    }

    @Override
    public BakedModel bake(IGeometryBakingContext context, ModelBaker baker, Function<Material, TextureAtlasSprite> sprites, ModelState state, ItemOverrides overrides) {
        Map<Picture, TextureAtlasSprite> pictures = new EnumMap<>(Picture.class);
        for (Picture picture : Picture.values()) {
            pictures.put(picture, sprites.apply(context.getMaterial(picture.getSerializedName())));
        }
        return new Baked(length, light, pictures, sprites.apply(context.getMaterial("particle")), context.getTransforms());
    }

    /** A block's lane, and how far down the stream its top begins. */
    private record Place(Lane lane, int row) {}

    private record Piece(Direction facing, Direction side, Place place) {}

    private static final class Baked implements IDynamicBakedModel {
        private static final ModelProperty<Place> PLACE = new ModelProperty<>();
        private static final Place ALONE = new Place(new Lane(Picture.THREAD, 0), 0);

        private final int length;
        private final int light;
        private final Map<Picture, TextureAtlasSprite> pictures;
        private final TextureAtlasSprite particle;
        private final ItemTransforms transforms;
        private final Map<Piece, List<BakedQuad>> drawn = new ConcurrentHashMap<>();

        Baked(int length, int light, Map<Picture, TextureAtlasSprite> pictures, TextureAtlasSprite particle, ItemTransforms transforms) {
            this.length = length;
            this.light = light;
            this.pictures = pictures;
            this.particle = particle;
            this.transforms = transforms;
        }

        @Override
        public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
            Direction facing = state.getValue(ForgeStreamBlock.FACING);
            int row = pos.getX() * facing.getStepX() + pos.getZ() * facing.getStepZ() - pos.getY();
            return data.derive().with(PLACE, new Place(ForgeStreamBlock.lane(level, pos, state), Math.floorMod(row, length))).build();
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random, ModelData data, @Nullable RenderType type) {
            if (side == null) {
                return List.of();
            }
            Direction facing = state == null ? Direction.SOUTH : state.getValue(ForgeStreamBlock.FACING);
            return drawn.computeIfAbsent(new Piece(facing, side, data.has(PLACE) ? data.get(PLACE) : ALONE), this::draw);
        }

        private List<BakedQuad> draw(Piece piece) {
            Direction facing = piece.facing, side = piece.side, across = ForgeStreamBlock.across(facing);
            Lane lane = piece.place.lane;
            int number = side == across ? lane.picture().lanes - 1 : side == across.getOpposite() ? 0 : lane.number();   // seen from the side, only its cooled skin
            Direction right = side.getAxis() == across.getAxis() ? side.getCounterClockWise() : across;
            Direction down = side.getAxis() == Direction.Axis.Y ? facing : Direction.DOWN;
            int row = side == Direction.UP ? piece.place.row : (piece.place.row + 1) % length;
            return List.of(PictureModel.quad(side, right, down, pictures.get(lane.picture()), number, lane.picture().lanes, row, length, light));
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
}
