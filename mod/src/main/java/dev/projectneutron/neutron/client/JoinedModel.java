package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.block.Flush;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.IQuadTransformer;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import org.jetbrains.annotations.Nullable;

/**
 * Full block that takes each side from a sheet of 16 by 16 tiles, one for every set of the eight neighbours in that side's plane.
 *
 * It is built for large hulls: neighbours are asked for only when a side is really drawn, corners only where both sides beside them
 * join, and every finished side is kept, since a hull shows the same few thousands of times.
 */
class JoinedModel extends BakedModelWrapper<BakedModel> {
    static final int UP = 1, RIGHT = 2, DOWN = 4, LEFT = 8, UP_RIGHT = 16, DOWN_RIGHT = 32, DOWN_LEFT = 64, UP_LEFT = 128;
    private static final int TILES = 16;
    private static final ModelProperty<Place> PLACE = new ModelProperty<>();
    private static final Direction[] HEADS = new Direction[6], RIGHTS = new Direction[6];

    static {
        for (Direction face : Direction.values()) {
            HEADS[face.ordinal()] = face == Direction.UP ? Direction.NORTH : face == Direction.DOWN ? Direction.SOUTH : Direction.UP;
            RIGHTS[face.ordinal()] = right(HEADS[face.ordinal()], face);
        }
    }

    /** Where a block stands, and the tile of each side once it is known. It lives only while its section is built. */
    private static final class Place {
        private final BlockAndTintGetter level;
        private final BlockPos pos;
        private final BlockState state;
        private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        private final int[] tiles = new int[6];

        private Place(BlockAndTintGetter level, BlockPos pos, BlockState state) {
            this.level = level;
            this.pos = pos.immutable();
            this.state = state;
            Arrays.fill(tiles, -1);
        }
    }

    /** One side of the plain model, and its look for each tile that was needed so far. */
    private record Pieces(@Nullable TextureAtlasSprite sheet, BakedQuad[] byTile) {}

    private final Map<TextureAtlasSprite, TextureAtlasSprite> sheets;
    private final BiPredicate<BlockState, BlockState> joins;
    private final Map<BakedQuad, Pieces> drawn = new ConcurrentHashMap<>();

    JoinedModel(BakedModel plain, Map<TextureAtlasSprite, TextureAtlasSprite> sheets, BiPredicate<BlockState, BlockState> joins) {
        super(plain);
        this.sheets = sheets;
        this.joins = joins;
    }

    @Override
    public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData data) {
        return super.getModelData(level, pos, state, data).derive().with(PLACE, new Place(level, pos, state)).build();
    }

    @Override
    public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random, ModelData data, @Nullable RenderType type) {
        List<BakedQuad> plain = super.getQuads(state, side, random, data, type);
        Place place = plain.isEmpty() ? null : data.get(PLACE);
        if (place == null) {
            return plain;
        }
        if (plain.size() == 1) {
            return List.of(joined(plain.getFirst(), place));
        }
        List<BakedQuad> out = new ArrayList<>(plain.size());
        plain.forEach(quad -> out.add(joined(quad, place)));
        return out;
    }

    private BakedQuad joined(BakedQuad quad, Place place) {
        Pieces pieces = drawn.get(quad);
        if (pieces == null) {
            pieces = drawn.computeIfAbsent(quad, q -> new Pieces(sheets.get(q.getSprite()), new BakedQuad[TILES * TILES]));
        }
        if (pieces.sheet == null) {
            return quad;
        }
        int face = quad.getDirection().ordinal();
        if (place.tiles[face] < 0) {
            place.tiles[face] = tile(place, quad.getDirection());
        }
        int tile = place.tiles[face];
        BakedQuad piece = pieces.byTile[tile];
        return piece != null ? piece : (pieces.byTile[tile] = piece(quad, pieces.sheet, tile));
    }

    /** The same side with one tile of the sheet in place of its whole texture. */
    private static BakedQuad piece(BakedQuad quad, TextureAtlasSprite sheet, int tile) {
        TextureAtlasSprite plain = quad.getSprite();
        int[] vertices = quad.getVertices().clone();
        for (int at = IQuadTransformer.UV0; at < vertices.length; at += IQuadTransformer.STRIDE) {
            float u = (Float.intBitsToFloat(vertices[at]) - plain.getU0()) / (plain.getU1() - plain.getU0());
            float v = (Float.intBitsToFloat(vertices[at + 1]) - plain.getV0()) / (plain.getV1() - plain.getV0());
            vertices[at] = Float.floatToRawIntBits(sheet.getU((tile % TILES + u) / TILES));
            vertices[at + 1] = Float.floatToRawIntBits(sheet.getV((tile / TILES + v) / TILES));
        }
        return new BakedQuad(vertices, quad.getTintIndex(), quad.getDirection(), sheet, quad.isShade(), quad.hasAmbientOcclusion());
    }

    /** Which way the head of the texture points on a side. */
    Direction head(BlockState state, Direction face) {
        return HEADS[face.ordinal()];
    }

    private static Direction right(Direction head, Direction face) {
        Vec3i right = head.getNormal().cross(face.getNormal());
        return Direction.fromDelta(right.getX(), right.getY(), right.getZ());
    }

    private int tile(Place place, Direction face) {
        Direction up = head(place.state, face), right = up == HEADS[face.ordinal()] ? RIGHTS[face.ordinal()] : right(up, face), down = up.getOpposite(), left = right.getOpposite();
        int joined = (runsOn(place, face, up, null) ? UP : 0) | (runsOn(place, face, right, null) ? RIGHT : 0) | (runsOn(place, face, down, null) ? DOWN : 0) | (runsOn(place, face, left, null) ? LEFT : 0);
        joined |= (joined & (UP | RIGHT)) == (UP | RIGHT) && runsOn(place, face, up, right) ? UP_RIGHT : 0;
        joined |= (joined & (DOWN | RIGHT)) == (DOWN | RIGHT) && runsOn(place, face, down, right) ? DOWN_RIGHT : 0;
        joined |= (joined & (DOWN | LEFT)) == (DOWN | LEFT) && runsOn(place, face, down, left) ? DOWN_LEFT : 0;
        joined |= (joined & (UP | LEFT)) == (UP | LEFT) && runsOn(place, face, up, left) ? UP_LEFT : 0;
        return finish(joined, place.pos, face, right, up);
    }

    /** The tile for a set of neighbours; a pane puts its glints in here. */
    int finish(int joined, BlockPos pos, Direction face, Direction right, Direction up) {
        return joined;
    }

    /** Whether this side goes on in the next block, or in the one diagonally behind it, within one flat face: not where more of the same stands in front of it. */
    private boolean runsOn(Place place, Direction face, Direction way, @Nullable Direction then) {
        BlockPos.MutableBlockPos at = place.at.setWithOffset(place.pos, way);
        if (then != null) {
            at.move(then);
        }
        BlockState other = SubLevelAdapter.getNeighborState(place.level, place.pos, at);
        if (!joins(place.state, other) || other.getBlock() != place.state.getBlock() && !Flush.runsOn(place.level, place.pos, at, other, face)) {
            return false;
        }
        BlockState front = SubLevelAdapter.getNeighborState(place.level, place.pos, at.move(face));
        return front.isAir() || !joins(place.state, front) || !Block.isFaceFull(front.getShape(place.level, at), face.getOpposite());
    }

    private boolean joins(BlockState mine, BlockState other) {
        return mine == other || joins.test(mine, other);
    }
}
