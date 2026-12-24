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
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.EvenSlopeBlock;
import dev.projectneutron.neutron.block.LanternGlassBlock;
import dev.projectneutron.neutron.block.UprightSlabBlock;
import dev.projectneutron.neutron.block.WindowGlass;
import dev.projectneutron.neutron.block.WindowJoins;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.registries.DeferredBlock;
import org.jetbrains.annotations.Nullable;

/**
 * Panes, windows and narrow bands that show one large piece instead of a grid of single ones, drawn with Create's connected textures.
 *
 * Only the client's picture of a block changes; the world stores nothing about it, so nothing can go wrong when a ship is
 * assembled or turned. A side runs on only into the same block in the same state. The materials whole hulls are made of stay
 * single: joined, they made the client build a chunk section more than twice as long after each broken block, and a ship in
 * battle loses blocks all the time.
 *
 * Create keeps these classes outside its `api` package. After an update of Create, check that this compiles, and look at
 * large panes from all six sides: whether Create still turns `getUpDirection` and `getRightDirection` around as noted there.
 */
final class JoinedBlocks {
    static final int UP = 1, RIGHT = 2, DOWN = 4, LEFT = 8, UP_RIGHT = 16, DOWN_RIGHT = 32, DOWN_LEFT = 64, UP_LEFT = 128;

    private JoinedBlocks() {}

    static void register() {
        CTTypeRegistry.register(Neighbors.TYPE);
        for (String block : List.of("bronze_trim", "vermilion_inlay")) {
            new Joined(block).register(block);
        }
        new Burning("hearth_window", "lantern_glass", "lantern_side").register("hearth_window").register("lantern_glass");
        Joined steel = new Alike(List.of(BuildingBlocks.FORGED_STEEL, BuildingBlocks.COG_CREST, BuildingBlocks.BOLTED_STEEL),
            Stream.concat(Stream.of("bolted_steel"), Stream.of(BuildingBlocks.Temper.values()).map(t -> "forged_steel_" + t.getSerializedName())).toArray(String[]::new));
        steel.register("forged_steel");
        steel.register("cog_crest");
        steel.register("bolted_steel");
        for (String metal : List.of("forged_brass", "forged_bronze", "forged_dark_brass")) {
            new Joined(metal).register(metal);
        }
        for (String metal : BuildingBlocks.GUN_METALS) {
            List<DeferredBlock<? extends Block>> shapes = BuildingBlocks.all().stream().filter(b -> List.of(metal, metal + "_slab", metal + "_upright_slab").contains(b.getId().getPath())).toList();
            Plate plate = new Plate(shapes, metal);
            shapes.forEach(shape -> plate.register(shape.getId().getPath()));
            new Slope(metal).register(metal + "_slope");
        }
        for (String hoop : List.of("steel_hoop", "brass_hoop")) {
            new Hoop(hoop).register(hoop);
        }
        new Pane("crystal_panel", "crystal_panel_off", "crystal_panel_amber", "crystal_panel_gold").register("crystal_panel");
        for (String glass : List.of("amberglass", "amberglass_pane", "clearglass")) {
            new Glass(glass).register(glass);
        }
        new Window("faeglass").register("faeglass").register("faeglass_steep_slope").register("faeglass_shallow_slope").register("faeglass_diagonal");
        new Joined("crystal_window", "crystal_window_glow").register("crystal_window");
        new Joined(Stream.of("calm", "amber", "gold").flatMap(tone -> Stream.of("petal_glass_" + tone, "petal_glass_" + tone + "_glint")).toArray(String[]::new)).register("petal_glass");
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, path);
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

    static class Joined extends ConnectedTextureBehaviour.Base {
        private final Map<ResourceLocation, CTSpriteShiftEntry> sheets = new HashMap<>();

        /** Draws each of these textures from the sheet named after it. */
        Joined(String... textures) {
            for (String texture : textures) {
                ResourceLocation plain = id("block/" + texture);
                sheets.put(plain, CTSpriteShifter.getCT(Neighbors.TYPE, plain, id("block/" + texture + "_joined")));
            }
        }

        Joined register(String block) {
            CreateClient.MODEL_SWAPPER.getCustomBlockModels().register(id(block), model -> new CTModel(model, this));
            return this;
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
        static Direction head(Direction face) {
            return face == Direction.UP ? Direction.NORTH : face == Direction.DOWN ? Direction.SOUTH : Direction.UP;
        }

        static Direction right(Direction face) {
            return right(face, head(face));
        }

        static Direction right(Direction face, Direction up) {
            Vec3i right = up.getNormal().cross(face.getNormal());
            return Direction.fromDelta(right.getX(), right.getY(), right.getZ());
        }

        /** The set of neighbours for a rule of its own, which says whether a face goes on to a side and to a corner between two. */
        static int joined(BiPredicate<Direction, Direction> runs, Corner corner, Direction face, Direction up) {
            Direction right = right(face, up), down = up.getOpposite(), left = right.getOpposite();
            return (runs.test(face, up) ? UP : 0) | (runs.test(face, right) ? RIGHT : 0) | (runs.test(face, down) ? DOWN : 0) | (runs.test(face, left) ? LEFT : 0)
                | (corner.runs(face, up, right) ? UP_RIGHT : 0) | (corner.runs(face, down, right) ? DOWN_RIGHT : 0)
                | (corner.runs(face, down, left) ? DOWN_LEFT : 0) | (corner.runs(face, up, left) ? UP_LEFT : 0);
        }

        interface Corner {
            boolean runs(Direction face, Direction one, Direction two);
        }

        /** Create turns both around again for some sides, so they are given to it turned. */
        @Override
        protected Direction getUpDirection(BlockAndTintGetter level, BlockPos pos, BlockState state, Direction face) {
            return face == Direction.DOWN ? head(face).getOpposite() : head(face);
        }

        @Override
        protected Direction getRightDirection(BlockAndTintGetter level, BlockPos pos, BlockState state, Direction face) {
            return face == Direction.DOWN || face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? right(face).getOpposite() : right(face);
        }

        /**
         * The tile for a set of neighbours; glints are put in here, in places of the sheet that no set of neighbours uses. It goes by the
         * block's place alone: the game draws anew only what touches a changed block, so a look further away would leave old pieces.
         */
        int finish(int joined, BlockPos pos, Direction face, Direction right, Direction up) {
            return joined;
        }

        @Override
        public CTContext buildContext(BlockAndTintGetter level, BlockPos pos, BlockState state, Direction face, ContextRequirement requirement) {
            CTContext near = super.buildContext(level, pos, state, face, requirement);
            near.topRight &= near.up && near.right;   // a corner counts only between two joined sides
            near.bottomRight &= near.down && near.right;
            near.bottomLeft &= near.down && near.left;
            near.topLeft &= near.up && near.left;
            show(near, finish(Neighbors.TYPE.getTextureIndex(near), pos, face, right(face), head(face)));
            return near;
        }

        static void show(CTContext near, int tile) {
            near.up = (tile & UP) != 0;
            near.right = (tile & RIGHT) != 0;
            near.down = (tile & DOWN) != 0;
            near.left = (tile & LEFT) != 0;
            near.topRight = (tile & UP_RIGHT) != 0;
            near.bottomRight = (tile & DOWN_RIGHT) != 0;
            near.bottomLeft = (tile & DOWN_LEFT) != 0;
            near.topLeft = (tile & UP_LEFT) != 0;
        }
    }

    /** Hearth windows and lantern glass, whose fire runs on from one into the other; `LanternGlassBlock.Joins` holds the rule. */
    static class Burning extends Joined {
        // A narrow side is drawn twice, from the sheet of the pane and from its own. Sets of neighbours are pane in the one and nothing in the other; the places after them the other way round, fire and then plain iron.
        private static final int RIM = Window.SPARE[Window.JOINS.length];

        Burning(String... textures) {
            super(textures);
        }

        @Override
        public CTContext buildContext(BlockAndTintGetter level, BlockPos pos, BlockState state, Direction face, ContextRequirement requirement) {
            LanternGlassBlock.Joins joins = new LanternGlassBlock.Joins(at -> SubLevelAdapter.getNeighborState(level, pos, at), pos);
            CTContext near = new CTContext();
            int set = joined(joins::runs, joins::runs, face, head(face));
            boolean narrow = state.is(BuildingBlocks.LANTERN_GLASS) && face != state.getValue(LanternGlassBlock.FACING) && !joins.clear(face);
            show(near, !narrow ? set : joins.burns(face) ? Window.SPARE[Arrays.binarySearch(Window.JOINS, set)] : RIM);
            return near;
        }
    }

    /** Blocks that run on into each other whatever their states are, such as steel of any colour. */
    static class Alike extends Joined {
        private final List<? extends Supplier<? extends Block>> blocks;

        Alike(List<? extends Supplier<? extends Block>> blocks, String... textures) {
            super(textures);
            this.blocks = blocks;
        }

        @Override
        public boolean connectsTo(BlockState state, BlockState other, BlockAndTintGetter level, BlockPos pos, BlockPos otherPos, Direction face) {
            for (Supplier<? extends Block> block : blocks) {
                if (other.is(block.get())) {
                    return !isBeingBlocked(state, level, pos, otherPos, face);
                }
            }
            return false;
        }
    }

    /**
     * A ring about a barrel. Round the barrel it never ends, whatever lies there: on a stepped barrel it turns a corner at every block,
     * and would show a border at each of them. Only along the axis does it end, where no more of it follows.
     */
    static class Hoop extends Joined {
        Hoop(String texture) {
            super(texture);
        }

        @Override
        public boolean connectsTo(BlockState state, BlockState other, BlockAndTintGetter level, BlockPos pos, BlockPos otherPos, Direction face) {
            Direction.Axis axis = state.getValue(RotatedPillarBlock.AXIS);
            BlockPos step = otherPos.subtract(pos);
            return step.distManhattan(BlockPos.ZERO) != Math.abs(step.get(axis)) || other == state;
        }
    }

    /**
     * A plate that also comes in halves. Two halves in one space are a whole block, and whole ones run on into each other whichever way they
     * were laid. A single half runs on only into halves that lie as it does; its thin sides carry another texture and stay as they are.
     */
    static class Plate extends Joined {
        private final List<? extends Supplier<? extends Block>> shapes;

        /** `shapes`: the full block and those of its halves that there are. */
        Plate(List<? extends Supplier<? extends Block>> shapes, String... textures) {
            super(textures);
            this.shapes = shapes;
        }

        private static boolean whole(BlockState state) {
            return state.getOptionalValue(SlabBlock.TYPE).map(t -> t == SlabType.DOUBLE).orElse(true) && state.getOptionalValue(UprightSlabBlock.SIDE).map(s -> s == UprightSlabBlock.Side.DOUBLE).orElse(true);
        }

        @Override
        public boolean connectsTo(BlockState state, BlockState other, BlockAndTintGetter level, BlockPos pos, BlockPos otherPos, Direction face) {
            if (whole(state)) {
                return whole(other) && shapes.stream().anyMatch(shape -> other.is(shape.get())) && !isBeingBlocked(state, level, pos, otherPos, face);
            }
            return other.is(state.getBlock()) && other.getOptionalValue(SlabBlock.TYPE).equals(state.getOptionalValue(SlabBlock.TYPE)) && other.getOptionalValue(UprightSlabBlock.SIDE).equals(state.getOptionalValue(UprightSlabBlock.SIDE));
        }
    }

    /** The slanted side of a slope runs on to the left and the right, into slopes of the same turn. Its other sides stand alone. */
    static class Slope extends Joined {
        Slope(String texture) {
            super(texture);
        }

        /**
         * Create's copy of a joined side always asks for smooth light. The game works that out for a block's six directions only, so on the
         * slant it comes out as a dark step from one block to the next.
         */
        @Override
        Joined register(String block) {
            CreateClient.MODEL_SWAPPER.getCustomBlockModels().register(id(block), model -> new CTModel(model, this) {
                @Override
                public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random, ModelData data, @Nullable RenderType layer) {
                    List<BakedQuad> quads = super.getQuads(state, side, random, data, layer);
                    return state == null || quads.isEmpty() ? quads : quads.stream().map(q -> q.getDirection() == EvenSlopeBlock.slant(state) ? evenlyLit(q) : q).toList();
                }
            });
            return this;
        }

        private static BakedQuad evenlyLit(BakedQuad quad) {
            return new BakedQuad(quad.getVertices(), quad.getTintIndex(), quad.getDirection(), quad.getSprite(), quad.isShade(), false);
        }

        /** Whatever stands before a slant never closes it. */
        @Override
        public boolean buildContextForOccludedDirections() {
            return true;
        }

        @Override
        public CTContext buildContext(BlockAndTintGetter level, BlockPos pos, BlockState state, Direction face, ContextRequirement requirement) {
            CTContext near = new CTContext();
            if (face == EvenSlopeBlock.slant(state)) {
                near.right = EvenSlopeBlock.runsOn(level, pos, state, true);
                near.left = EvenSlopeBlock.runsOn(level, pos, state, false);
            }
            return near;
        }
    }

    /**
     * Crystal panels, which carry a long faint glint here and there. It runs up to the right through three blocks: one, the next to
     * the right, and the one above that. Its pieces lie in the sheet where only one corner joins, which no pane ever shows.
     */
    static class Pane extends Joined {
        static final int INSIDE = 255;
        private static final int CELL = 4;   // at most one glint in so many blocks each way

        Pane(String... textures) {
            super(textures);
        }

        @Override
        int finish(int joined, BlockPos pos, Direction face, Direction right, Direction up) {
            return joined != INSIDE ? joined : switch (piece(pos, face, along(right, pos), along(up, pos))) {
                case 1 -> UP_RIGHT;
                case 2 -> DOWN_RIGHT;
                case 3 -> DOWN_LEFT;
                default -> INSIDE;
            };
        }

        /** Which piece of a glint, 1 to 3, lies on the side of the block `right` and `up` in its plane; 0 for none. */
        private int piece(BlockPos pos, Direction face, int right, int up) {
            long chance = Mth.getSeed(Math.floorDiv(right, CELL), 6 * along(face, pos) + face.ordinal(), Math.floorDiv(up, CELL));
            int x = Math.floorMod(right, CELL) - (int) Math.floorMod(chance >> 4, CELL - 1L), y = Math.floorMod(up, CELL) - (int) Math.floorMod(chance >> 12, CELL - 1L);
            boolean none = Math.floorMod(chance >> 20, 4L) == 0;
            return none ? 0 : x == 0 && y == 0 ? 1 : x == 1 && y == 0 ? 2 : x == 1 && y == 1 ? 3 : 0;
        }
    }

    /**
     * Fae glass: one window out of blocks and slopes, also round corners, with long glints that run on through the whole of it, rim and all. The sheet
     * holds every set of neighbours four times: plain, and with each piece of a glint.
     */
    static class Window extends Joined {
        private static final int APART = 7;   // blocks from one glint to the next, along the window
        static final int[] JOINS = IntStream.range(0, 256).filter(Window::shows).toArray(), SPARE = IntStream.range(0, 256).filter(k -> !shows(k)).toArray();

        Window(String... textures) {
            super(textures);
        }

        /** Whether some block has just these neighbours: a corner counts only between two joined sides. */
        private static boolean shows(int k) {
            return ((k & UP_RIGHT) == 0 || (k & UP) != 0 && (k & RIGHT) != 0) && ((k & DOWN_RIGHT) == 0 || (k & DOWN) != 0 && (k & RIGHT) != 0)
                && ((k & DOWN_LEFT) == 0 || (k & DOWN) != 0 && (k & LEFT) != 0) && ((k & UP_LEFT) == 0 || (k & UP) != 0 && (k & LEFT) != 0);
        }

        @Override
        int finish(int joined, BlockPos pos, Direction face, Direction right, Direction up) {
            return glint(joined, pos, right, up);
        }

        /** The same tile with the piece of a long glint that belongs to this place, if any does. */
        static int glint(int joined, BlockPos pos, Direction right, Direction up) {
            int piece = switch (Math.floorMod(along(right, pos) - along(up, pos), APART)) {
                case 0 -> 1;
                case APART - 1 -> 2;
                case 1 -> 3;
                default -> 0;
            };
            int set = Arrays.binarySearch(JOINS, joined);
            assert set >= 0 : "a joined corner without its sides at " + pos + ": " + joined;
            return piece == 0 ? joined : SPARE[JOINS.length * (piece - 1) + set];
        }

        @Override
        public CTContext buildContext(BlockAndTintGetter level, BlockPos pos, BlockState state, Direction face, ContextRequirement requirement) {
            Direction up = ((WindowGlass) state.getBlock()).head(state, face, head(face));
            Direction right = right(face, up);
            WindowJoins joins = WindowGlass.joins(level, pos);
            CTContext near = new CTContext();
            show(near, finish(joined(joins::runs, joins::runs, face, up), pos, face, right, up));
            return near;
        }
    }

    /** Clear glass: here and there a broad streak that lies within one block, so none is ever cut off. */
    static class Glass extends Pane {
        Glass(String... textures) {
            super(textures);
        }

        @Override
        int finish(int joined, BlockPos pos, Direction face, Direction right, Direction up) {
            int tile = super.finish(joined, pos, face, right, up);
            return tile == DOWN_RIGHT || tile == DOWN_LEFT ? Pane.INSIDE : tile;
        }
    }
}
