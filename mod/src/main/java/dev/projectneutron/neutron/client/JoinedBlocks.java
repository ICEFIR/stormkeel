package dev.projectneutron.neutron.client;

import com.google.common.base.Suppliers;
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
import dev.projectneutron.neutron.block.Flush;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.registries.DeferredBlock;

/**
 * Blocks that show one large plate or pane instead of a grid of single ones, drawn with Create's connected textures.
 *
 * Only the client's picture of a block changes; the world stores nothing about it, so nothing can go wrong when a ship is
 * assembled or turned. Glass and windows join only the same block in the same state. Plates also run on into slabs, stairs
 * and slopes of their material, which wear the faint joints of a plate's middle on every side.
 */
final class JoinedBlocks {
    private static final Set<String> FLUSH = Set.of("", "_stairs", "_slab", "_upright_slab", "_steep_slope", "_shallow_slope");

    private JoinedBlocks() {}

    static void register() {
        CTTypeRegistry.register(Neighbors.TYPE);
        for (String plate : List.of("white_ceramic", "dusk_plate", "brass_plate", "riveted_iron", "riveted_bronze")) {
            Supplier<Set<Block>> material = Suppliers.memoize(() -> BuildingBlocks.all().stream().filter(block -> block.getId().getPath().startsWith(plate) && FLUSH.contains(block.getId().getPath().substring(plate.length()))).map(DeferredBlock::get).collect(Collectors.toSet()));
            new Behaviour((state, other) -> material.get().contains(other.getBlock())).replace(plate).register(plate);
        }
        for (String window : List.of("hearth_window", "brass_window", "bronze_trim", "vermilion_inlay")) {
            new Behaviour(BlockState::equals).replace(window).register(window);
        }
        new Beam().replace("gold_trim").register("gold_trim");
        Behaviour petal = new Behaviour(BlockState::equals), panel = new Pane();
        for (String tone : List.of("calm", "amber", "gold")) {
            petal.replace("petal_glass_" + tone).replace("petal_glass_" + tone + "_glint");
        }
        petal.register("petal_glass");
        Stream.of("", "_off", "_amber", "_gold").map(look -> "crystal_panel" + look).forEach(panel::replace);
        panel.register("crystal_panel");
        new Behaviour(BlockState::equals).replace("crystal_window").replace("crystal_window_glow").register("crystal_window");
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, path);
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
            return (near.up ? 1 : 0) | (near.right ? 2 : 0) | (near.down ? 4 : 0) | (near.left ? 8 : 0)
                | (near.topRight ? 16 : 0) | (near.bottomRight ? 32 : 0) | (near.bottomLeft ? 64 : 0) | (near.topLeft ? 128 : 0);
        }
    }

    private static class Behaviour extends ConnectedTextureBehaviour.Base {
        private final BiPredicate<BlockState, BlockState> joins;
        private final Map<ResourceLocation, CTSpriteShiftEntry> sheets = new HashMap<>();

        Behaviour(BiPredicate<BlockState, BlockState> joins) {
            this.joins = joins;
        }

        /** Draws a texture from its sheet. */
        Behaviour replace(String texture) {
            ResourceLocation original = id("block/" + texture);
            sheets.put(original, CTSpriteShifter.getCT(Neighbors.TYPE, original, id("block/" + texture + "_joined")));
            return this;
        }

        void register(String block) {
            CreateClient.MODEL_SWAPPER.getCustomBlockModels().register(id(block), model -> new CTModel(model, this));
        }

        @Override
        public CTSpriteShiftEntry getShift(BlockState state, Direction direction, TextureAtlasSprite sprite) {
            return sheets.get(sprite.contents().name());
        }

        /** The same for every side; Create asks before it knows which texture a side has. */
        @Override
        public CTType getDataType(BlockAndTintGetter level, BlockPos pos, BlockState state, Direction direction) {
            return Neighbors.TYPE;
        }

        /** Only within one flat face: never past a block that stands in front of the neighbour, nor onto one whose surface lies lower. */
        @Override
        public boolean connectsTo(BlockState state, BlockState other, BlockAndTintGetter level, BlockPos pos, BlockPos otherPos, Direction face) {
            return joins.test(state, other) && Flush.runsOn(level, pos, otherPos, face) && !isBeingBlocked(state, level, pos, otherPos, face);
        }
    }

    /**
     * Crystal panels, which carry a long faint glint here and there. It runs up to the right through three blocks: one, the next to
     * the right, and the one above that. Its pieces lie in the sheet where only one corner joins, which no pane ever shows.
     */
    private static final class Pane extends Behaviour {
        private static final int CELL = 4;   // at most one glint in so many blocks each way

        Pane() {
            super(BlockState::equals);
        }

        @Override
        public CTContext buildContext(BlockAndTintGetter level, BlockPos pos, BlockState state, Direction face, ContextRequirement requirement) {
            CTContext near = super.buildContext(level, pos, state, face, requirement);
            boolean alone = !near.up && !near.right && !near.down && !near.left;
            boolean inside = near.up && near.right && near.down && near.left && near.topRight && near.bottomRight && near.bottomLeft && near.topLeft;
            int piece = inside ? piece(pos, face, along(getRightDirection(level, pos, state, face), pos) * (face == Direction.DOWN || face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? -1 : 1),
                along(getUpDirection(level, pos, state, face), pos) * (face == Direction.DOWN ? -1 : 1)) : 0;
            if (alone || piece > 0) {
                near.up = near.right = near.down = near.left = near.topLeft = false;
                near.topRight = piece == 1;
                near.bottomRight = piece == 2;
                near.bottomLeft = piece == 3;
            }
            return near;
        }

        private static int along(Direction way, BlockPos pos) {
            return way.getStepX() * pos.getX() + way.getStepY() * pos.getY() + way.getStepZ() * pos.getZ();
        }

        /** Which piece of a glint, 1 to 3, lies on the side of the block `right` and `up` in its plane; 0 for none. */
        private static int piece(BlockPos pos, Direction face, int right, int up) {
            long chance = Mth.getSeed(Math.floorDiv(right, CELL), 6 * along(face, pos) + face.ordinal(), Math.floorDiv(up, CELL));
            int x = Math.floorMod(right, CELL) - (int) Math.floorMod(chance >> 4, CELL - 1L), y = Math.floorMod(up, CELL) - (int) Math.floorMod(chance >> 12, CELL - 1L);
            boolean none = Math.floorMod(chance >> 20, 4L) == 0;
            return none ? 0 : x == 0 && y == 0 ? 1 : x == 1 && y == 0 ? 2 : x == 1 && y == 1 ? 3 : 0;
        }
    }

    /** A pillar whose picture runs along its axis: sideways neighbours are those across the grain. Its ends lie like any full block's. */
    private static final class Beam extends Behaviour {
        Beam() {
            super(BlockState::equals);
        }

        /** Where the picture's head points: up, east or north along the grain. */
        private static Direction head(BlockState state, Direction face) {
            Direction.Axis grain = state.getValue(BlockStateProperties.AXIS);
            Direction plain = face == Direction.UP ? Direction.NORTH : face == Direction.DOWN ? Direction.SOUTH : Direction.UP;
            return grain == face.getAxis() ? plain : grain == Direction.Axis.X ? Direction.EAST : grain == Direction.Axis.Y ? Direction.UP : Direction.NORTH;
        }

        /** Create turns both around again for some sides, so they are given to it turned. */
        @Override
        protected Direction getUpDirection(BlockAndTintGetter level, BlockPos pos, BlockState state, Direction face) {
            Direction head = head(state, face);
            return face == Direction.DOWN ? head.getOpposite() : head;
        }

        @Override
        protected Direction getRightDirection(BlockAndTintGetter level, BlockPos pos, BlockState state, Direction face) {
            Vec3i right = head(state, face).getNormal().cross(face.getNormal());
            Direction seen = Direction.fromDelta(right.getX(), right.getY(), right.getZ());
            return face == Direction.DOWN || face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? seen.getOpposite() : seen;
        }
    }
}
