package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.BuildingBlocks;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.stream.Collectors;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.registries.DeferredBlock;

/**
 * Blocks that show one large plate or pane instead of a grid of single ones, drawn from one sheet of tiles each.
 *
 * Only the client's picture of a block changes; the world stores nothing about it, so nothing can go wrong when a ship is
 * assembled or turned. Glass and windows join only the same block in the same state. Plates also run on into slabs, stairs
 * and slopes of their material, which wear the faint joints of a plate's middle on every side.
 */
final class JoinedBlocks {
    private static final Set<String> FLUSH = Set.of("", "_stairs", "_slab", "_upright_slab", "_steep_slope", "_shallow_slope");

    private JoinedBlocks() {}

    @FunctionalInterface
    private interface Kind {
        JoinedModel of(BakedModel plain, Map<TextureAtlasSprite, TextureAtlasSprite> sheets, BiPredicate<BlockState, BlockState> joins);
    }

    static void join(ModelEvent.ModifyBakingResult event) {
        for (String plate : List.of("white_ceramic", "dusk_plate", "brass_plate", "riveted_iron", "riveted_bronze")) {
            Set<Block> material = BuildingBlocks.all().stream().filter(block -> block.getId().getPath().startsWith(plate) && FLUSH.contains(block.getId().getPath().substring(plate.length()))).map(DeferredBlock::get).collect(Collectors.toSet());
            join(event, plate, List.of(plate), (state, other) -> material.contains(other.getBlock()), JoinedModel::new);
        }
        for (String window : List.of("hearth_window", "brass_window", "bronze_trim", "vermilion_inlay")) {
            join(event, window, List.of(window), BlockState::equals, JoinedModel::new);
        }
        join(event, "gold_trim", List.of("gold_trim"), BlockState::equals, Beam::new);
        join(event, "petal_glass", List.of("petal_glass_calm", "petal_glass_calm_glint", "petal_glass_amber", "petal_glass_amber_glint", "petal_glass_gold", "petal_glass_gold_glint"), BlockState::equals, JoinedModel::new);
        join(event, "crystal_panel", List.of("crystal_panel", "crystal_panel_off", "crystal_panel_amber", "crystal_panel_gold"), BlockState::equals, Pane::new);
        join(event, "crystal_window", List.of("crystal_window", "crystal_window_glow"), BlockState::equals, JoinedModel::new);
    }

    /** Lets a block draw each of these textures from the sheet named after it. */
    private static void join(ModelEvent.ModifyBakingResult event, String name, List<String> textures, BiPredicate<BlockState, BlockState> joins, Kind kind) {
        Map<TextureAtlasSprite, TextureAtlasSprite> sheets = new HashMap<>();
        textures.forEach(texture -> sheets.put(sprite(event, texture), sprite(event, texture + "_joined")));
        Map<BakedModel, BakedModel> made = new HashMap<>();
        for (BlockState state : BuiltInRegistries.BLOCK.get(id(name)).getStateDefinition().getPossibleStates()) {
            event.getModels().computeIfPresent(BlockModelShaper.stateToModelLocation(id(name), state), (at, plain) -> made.computeIfAbsent(plain, p -> kind.of(p, sheets, joins)));
        }
    }

    private static TextureAtlasSprite sprite(ModelEvent.ModifyBakingResult event, String texture) {
        return event.getTextureGetter().apply(new Material(TextureAtlas.LOCATION_BLOCKS, id("block/" + texture)));
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, path);
    }

    /**
     * Crystal panels, which carry a long faint glint here and there. It runs up to the right through three blocks: one, the next to
     * the right, and the one above that. Its pieces lie in the sheet where only one corner joins, which no pane ever shows.
     */
    private static final class Pane extends JoinedModel {
        private static final int INSIDE = 255;
        private static final int CELL = 4;   // at most one glint in so many blocks each way

        Pane(BakedModel plain, Map<TextureAtlasSprite, TextureAtlasSprite> sheets, BiPredicate<BlockState, BlockState> joins) {
            super(plain, sheets, joins);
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

    /**
     * A pillar whose picture runs along its axis, for beams of any width. A rare faint glint runs along the grain over three
     * blocks. Its pieces lie in the sheet where a corner is set although a side next to it is not, which no beam ever shows.
     */
    private static final class Beam extends JoinedModel {
        private static final int LONG = 6;   // at most one glint in so many blocks along each row

        Beam(BakedModel plain, Map<TextureAtlasSprite, TextureAtlasSprite> sheets, BiPredicate<BlockState, BlockState> joins) {
            super(plain, sheets, joins);
        }

        /** Up, east or north along the grain; the ends lie like those of any full block. */
        @Override
        Direction head(BlockState state, Direction face) {
            Direction.Axis grain = state.getValue(BlockStateProperties.AXIS);
            return grain == face.getAxis() ? super.head(state, face) : grain == Direction.Axis.X ? Direction.EAST : grain == Direction.Axis.Y ? Direction.UP : Direction.NORTH;
        }

        @Override
        int finish(int joined, BlockPos pos, Direction face, Direction right, Direction up) {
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

    private static int along(Direction way, BlockPos pos) {
        return way.getStepX() * pos.getX() + way.getStepY() * pos.getY() + way.getStepZ() * pos.getZ();
    }
}
