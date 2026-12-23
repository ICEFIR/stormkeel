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
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.EvenSlopeBlock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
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
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.data.ModelData;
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
    private static final int UP = 1, RIGHT = 2, DOWN = 4, LEFT = 8, UP_RIGHT = 16, DOWN_RIGHT = 32, DOWN_LEFT = 64, UP_LEFT = 128;

    private JoinedBlocks() {}

    static void register() {
        CTTypeRegistry.register(Neighbors.TYPE);
        for (String block : List.of("hearth_window", "bronze_trim", "vermilion_inlay")) {
            new Joined(block).register(block);
        }
        Joined steel = new Alike(List.of(BuildingBlocks.FORGED_STEEL, BuildingBlocks.COG_CREST), Stream.of(BuildingBlocks.Temper.values()).map(t -> "forged_steel_" + t.getSerializedName()).toArray(String[]::new));
        steel.register("forged_steel");
        steel.register("cog_crest");
        for (String metal : List.of("forged_brass", "forged_bronze")) {
            new Joined(metal).register(metal);
        }
        for (String metal : BuildingBlocks.GUN_METALS) {
            new Joined(metal).register(metal);
            new Slope(metal).register(metal + "_slope");
        }
        for (String hoop : List.of("steel_hoop", "brass_hoop")) {
            new Hoop(hoop).register(hoop);
        }
        new Pane("crystal_panel", "crystal_panel_off", "crystal_panel_amber", "crystal_panel_gold").register("crystal_panel");
        for (String glass : List.of("amberglass", "amberglass_pane", "clearglass")) {
            new Glass(glass).register(glass);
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

    static class Joined extends ConnectedTextureBehaviour.Base {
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
        private static Direction head(Direction face) {
            return face == Direction.UP ? Direction.NORTH : face == Direction.DOWN ? Direction.SOUTH : Direction.UP;
        }

        private static Direction right(Direction face) {
            Vec3i right = head(face).getNormal().cross(face.getNormal());
            return Direction.fromDelta(right.getX(), right.getY(), right.getZ());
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
            int tile = finish(Neighbors.TYPE.getTextureIndex(near), pos, face, right(face), head(face));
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
        void register(String block) {
            CreateClient.MODEL_SWAPPER.getCustomBlockModels().register(id(block), model -> new CTModel(model, this) {
                @Override
                public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random, ModelData data, @Nullable RenderType layer) {
                    List<BakedQuad> quads = super.getQuads(state, side, random, data, layer);
                    return state == null ? quads : quads.stream().map(q -> q.getDirection() == EvenSlopeBlock.slant(state) ? evenlyLit(q) : q).toList();
                }
            });
        }

        static BakedQuad evenlyLit(BakedQuad quad) {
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
        private static int piece(BlockPos pos, Direction face, int right, int up) {
            long chance = Mth.getSeed(Math.floorDiv(right, CELL), 6 * along(face, pos) + face.ordinal(), Math.floorDiv(up, CELL));
            int x = Math.floorMod(right, CELL) - (int) Math.floorMod(chance >> 4, CELL - 1L), y = Math.floorMod(up, CELL) - (int) Math.floorMod(chance >> 12, CELL - 1L);
            boolean none = Math.floorMod(chance >> 20, 4L) == 0;
            return none ? 0 : x == 0 && y == 0 ? 1 : x == 1 && y == 0 ? 2 : x == 1 && y == 1 ? 3 : 0;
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
