package dev.projectneutron.neutron.client;

import com.simibubi.create.CreateClient;
import com.simibubi.create.foundation.block.connected.CTModel;
import com.simibubi.create.foundation.block.connected.CTSpriteShiftEntry;
import com.simibubi.create.foundation.block.connected.CTSpriteShifter;
import com.simibubi.create.foundation.block.connected.CTType;
import com.simibubi.create.foundation.block.connected.CTTypeRegistry;
import com.simibubi.create.foundation.block.connected.ConnectedTextureBehaviour;
import com.simibubi.create.foundation.block.connected.ConnectedTextureBehaviour.CTContext;
import com.simibubi.create.foundation.block.connected.ConnectedTextureBehaviour.ContextRequirement;
import dev.projectneutron.neutron.NeutronMod;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * Panes, windows and narrow bands that show one large piece instead of a grid of single ones, drawn with Create's connected textures.
 *
 * Only the client's picture of a block changes; the world stores nothing about it, so nothing can go wrong when a ship is
 * assembled or turned. A side runs on only into the same block in the same state. The materials whole hulls are made of stay
 * single: joined, they made the client build a chunk section more than twice as long after each broken block, and a ship in
 * battle loses blocks all the time.
 *
 * Create keeps these classes outside its `api` package. After an update of Create, check that this compiles, and look at gold beams
 * and large panes from all six sides: whether Create still turns `getUpDirection` and `getRightDirection` around as noted there.
 */
final class JoinedBlocks {
    private static final int UP = 1, RIGHT = 2, DOWN = 4, LEFT = 8, UP_RIGHT = 16, DOWN_RIGHT = 32, DOWN_LEFT = 64, UP_LEFT = 128;

    private JoinedBlocks() {}

    static void register() {
        CTTypeRegistry.register(Neighbors.TYPE);
        for (String block : List.of("hearth_window", "bronze_trim", "vermilion_inlay")) {
            new Joined(block).register(block);
        }
        new Beam("gold_trim").register("gold_trim");
        new Pane("crystal_panel", "crystal_panel_off", "crystal_panel_amber", "crystal_panel_gold").register("crystal_panel");
        for (String glass : List.of("amberglass", "amberglass_pane")) {
            new Pane(glass).register(glass);
        }
        new Joined("crystal_window", "crystal_window_glow").register("crystal_window");
        new Joined(Stream.of("calm", "amber", "gold").flatMap(tone -> Stream.of("petal_glass_" + tone, "petal_glass_" + tone + "_glint")).toArray(String[]::new)).register("petal_glass");
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, path);
    }

    private static int along(Direction way, BlockPos pos) {
        return way.getStepX() * pos.getX() + way.getStepY() * pos.getY() + way.getStepZ() * pos.getZ();
    }

    /** A sheet of 16 by 16 tiles, one for every set of the eight neighbours; the generator draws them in the same order. */
    private enum Neighbors implements CTType {
        TYPE;

        private static final ResourceLocation ID = id("neighbors");
        private static final ContextRequirement ALL = ContextRequirement.builder().all().build();

        @Override
        public ResourceLocation getId() {
            return ID;
        }

        @Override
        public int getSheetSize() {
            return 16;
        }

        @Override
        public ContextRequirement getContextRequirement() {
            return ALL;
        }

        @Override
        public int getTextureIndex(CTContext near) {
            return (near.up ? UP : 0) | (near.right ? RIGHT : 0) | (near.down ? DOWN : 0) | (near.left ? LEFT : 0)
                | (near.topRight ? UP_RIGHT : 0) | (near.bottomRight ? DOWN_RIGHT : 0) | (near.bottomLeft ? DOWN_LEFT : 0) | (near.topLeft ? UP_LEFT : 0);
        }
    }

    private static class Joined extends ConnectedTextureBehaviour.Base {
        private final Map<ResourceLocation, CTSpriteShiftEntry> sheets = new HashMap<>();

        /** Draws each of these textures from the sheet named after it. */
        Joined(String... textures) {
            for (String texture : textures) {
                ResourceLocation plain = id("block/" + texture);
                sheets.put(plain, CTSpriteShifter.getCT(Neighbors.TYPE, plain, id("block/" + texture + "_joined")));
            }
        }

        void register(String block) {
            CreateClient.MODEL_SWAPPER.getCustomBlockModels().register(id(block), model -> new CTModel(model, this));
        }

        @Override
        public CTSpriteShiftEntry getShift(BlockState state, Direction face, TextureAtlasSprite sprite) {
            return sheets.get(sprite.contents().name());
        }

        /** The same for every side; Create asks before it knows which texture a side has. */
        @Override
        public CTType getDataType(BlockAndTintGetter level, BlockPos pos, BlockState state, Direction face) {
            return Neighbors.TYPE;
        }

        /** Only within one flat face: not where more of the same stands in front of the neighbour. */
        @Override
        public boolean connectsTo(BlockState state, BlockState other, BlockAndTintGetter level, BlockPos pos, BlockPos otherPos, Direction face) {
            return state == other && !isBeingBlocked(state, level, pos, otherPos, face);
        }

        /** Which way the head of the texture points on a side. */
        Direction head(BlockState state, Direction face) {
            return face == Direction.UP ? Direction.NORTH : face == Direction.DOWN ? Direction.SOUTH : Direction.UP;
        }

        private Direction right(BlockState state, Direction face) {
            Vec3i right = head(state, face).getNormal().cross(face.getNormal());
            return Direction.fromDelta(right.getX(), right.getY(), right.getZ());
        }

        /** Create turns both around again for some sides, so they are given to it turned. */
        @Override
        protected Direction getUpDirection(BlockAndTintGetter level, BlockPos pos, BlockState state, Direction face) {
            return face == Direction.DOWN ? head(state, face).getOpposite() : head(state, face);
        }

        @Override
        protected Direction getRightDirection(BlockAndTintGetter level, BlockPos pos, BlockState state, Direction face) {
            return face == Direction.DOWN || face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? right(state, face).getOpposite() : right(state, face);
        }

        /** The tile for a set of neighbours; glints are put in here, in places of the sheet that no set of neighbours uses. */
        int finish(int joined, BlockAndTintGetter level, BlockState state, BlockPos pos, Direction face, Direction right, Direction up) {
            return joined;
        }

        @Override
        public CTContext buildContext(BlockAndTintGetter level, BlockPos pos, BlockState state, Direction face, ContextRequirement requirement) {
            CTContext near = super.buildContext(level, pos, state, face, requirement);
            near.topRight &= near.up && near.right;   // a corner counts only between two joined sides
            near.bottomRight &= near.down && near.right;
            near.bottomLeft &= near.down && near.left;
            near.topLeft &= near.up && near.left;
            int tile = finish(Neighbors.TYPE.getTextureIndex(near), level, state, pos, face, right(state, face), head(state, face));
            near.up = (tile & UP) != 0;
            near.right = (tile & RIGHT) != 0;
            near.down = (tile & DOWN) != 0;
            near.left = (tile & LEFT) != 0;
            near.topRight = (tile & UP_RIGHT) != 0;
            near.bottomRight = (tile & DOWN_RIGHT) != 0;
            near.bottomLeft = (tile & DOWN_LEFT) != 0;
            near.topLeft = (tile & UP_LEFT) != 0;
            return near;
        }
    }

    /**
     * Crystal panels, which carry a long faint glint here and there. It runs up to the right through three blocks: one, the next to
     * the right, and the one above that. Its pieces lie in the sheet where only one corner joins, which no pane ever shows.
     */
    private static final class Pane extends Joined {
        private static final int INSIDE = 255;
        private static final int CELL = 4;   // at most one glint in so many blocks each way

        Pane(String... textures) {
            super(textures);
        }

        @Override
        int finish(int joined, BlockAndTintGetter level, BlockState state, BlockPos pos, Direction face, Direction right, Direction up) {
            int piece = joined != INSIDE ? 0 : piece(pos, face, along(right, pos), along(up, pos));
            if (piece == 0) {
                return joined;
            }
            BlockPos first = piece == 1 ? pos : piece == 2 ? pos.relative(right, -1) : pos.relative(right, -1).relative(up, -1), next = first.relative(right);
            boolean whole = inside(level, state, first, face, right, up) && inside(level, state, next, face, right, up) && inside(level, state, next.relative(up), face, right, up);
            return !whole ? INSIDE : piece == 1 ? UP_RIGHT : piece == 2 ? DOWN_RIGHT : DOWN_LEFT;   // a glint that would be cut off is left out
        }

        /** Whether the pane goes on all around a block. */
        private boolean inside(BlockAndTintGetter level, BlockState state, BlockPos pos, Direction face, Direction right, Direction up) {
            for (int x = -1; x <= 1; x++) {
                for (int y = -1; y <= 1; y++) {
                    BlockPos at = pos.relative(right, x).relative(up, y);
                    if (!connectsTo(state, level.getBlockState(at), level, pos, at, face)) {
                        return false;
                    }
                }
            }
            return true;
        }

        /** Which piece of a glint, 1 to 3, lies on the side of the block `right` and `up` in its plane; 0 for none. */
        private static int piece(BlockPos pos, Direction face, int right, int up) {
            long chance = Mth.getSeed(Math.floorDiv(right, CELL), 6 * along(face, pos) + face.ordinal(), Math.floorDiv(up, CELL));
            int x = Math.floorMod(right, CELL) - (int) Math.floorMod(chance >> 4, CELL - 1L), y = Math.floorMod(up, CELL) - (int) Math.floorMod(chance >> 12, CELL - 1L);
            boolean none = Math.floorMod(chance >> 20, 4L) == 0;
            return none ? 0 : x == 0 && y == 0 ? 1 : x == 1 && y == 0 ? 2 : x == 1 && y == 1 ? 3 : 0;
        }
    }

    /**
     * A pillar whose picture runs along its axis, for beams of any width. A rare faint glint runs along the grain over three
     * blocks. Its pieces lie in the sheet where a corner is set although a side next to it is not, which no beam ever shows.
     */
    private static final class Beam extends Joined {
        private static final int LONG = 6;   // at most one glint in so many blocks along each row

        Beam(String... textures) {
            super(textures);
        }

        /** Up, east or north along the grain; the ends lie like those of any full block. */
        @Override
        Direction head(BlockState state, Direction face) {
            Direction.Axis grain = state.getValue(BlockStateProperties.AXIS);
            return grain == face.getAxis() ? super.head(state, face) : grain == Direction.Axis.X ? Direction.EAST : grain == Direction.Axis.Y ? Direction.UP : Direction.NORTH;
        }

        @Override
        int finish(int joined, BlockAndTintGetter level, BlockState state, BlockPos pos, Direction face, Direction right, Direction up) {
            int first = switch (joined) {   // one row, the left or right row of a wider beam, or inside it
                case UP | DOWN, 255 -> UP_RIGHT;
                case UP | DOWN | LEFT | UP_LEFT | DOWN_LEFT -> UP_RIGHT;
                case UP | DOWN | RIGHT | UP_RIGHT | DOWN_RIGHT -> DOWN_LEFT;
                default -> 0;
            };
            if (first == 0) {
                return joined;
            }
            long chance = Mth.getSeed(along(right, pos), 6 * along(face, pos) + face.ordinal(), Math.floorDiv(along(up, pos), LONG));
            int piece = Math.floorMod(along(up, pos), LONG) - (int) Math.floorMod(chance >> 4, LONG - 2L);
            if (piece < 0 || piece > 2 || Math.floorMod(chance >> 12, 2L) == 0) {
                return joined;
            }
            return (joined == 255 ? 0 : joined) | first * (piece + 1);
        }
    }
}
