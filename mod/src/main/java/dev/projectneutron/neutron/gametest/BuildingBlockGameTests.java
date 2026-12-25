package dev.projectneutron.neutron.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.simibubi.create.content.contraptions.StructureTransform;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.ForgeFrameBlock;
import dev.projectneutron.neutron.block.HeatGlassBlock;
import dev.projectneutron.neutron.block.HeatGlassFloorBlock;
import dev.projectneutron.neutron.block.HeatGlassLidBlock;
import dev.projectneutron.neutron.block.HeatGlassPipeBlock;
import dev.projectneutron.neutron.block.ClockFaceBlock;
import dev.projectneutron.neutron.block.CogCrestBlock;
import dev.projectneutron.neutron.block.CrystalWindowBlock;
import dev.projectneutron.neutron.block.FishingNetBlock;
import dev.projectneutron.neutron.block.Fitting;
import dev.projectneutron.neutron.block.ForgeLavaBlock;
import dev.projectneutron.neutron.block.ForgeStreamBlock;
import dev.projectneutron.neutron.block.GunCoilBlock;
import dev.projectneutron.neutron.block.GalleryWindow;
import dev.projectneutron.neutron.block.GreatClockBlock;
import dev.projectneutron.neutron.block.MugsBlock;
import dev.projectneutron.neutron.block.PetalGlassVeinBlock;
import dev.projectneutron.neutron.block.RuneInlayBlock;
import dev.projectneutron.neutron.block.RunePlateBlock;
import dev.projectneutron.neutron.block.SashWindowBlock;
import dev.projectneutron.neutron.block.SeamedCanvas;
import dev.projectneutron.neutron.block.EvenSlopeBlock;
import dev.projectneutron.neutron.block.SlopeBlock;
import dev.projectneutron.neutron.block.StandingBlock;
import dev.projectneutron.neutron.block.UprightSlabBlock;
import dev.projectneutron.neutron.block.WoodCarvingBlock;
import dev.projectneutron.neutron.block.line.LightBandBlock;
import dev.projectneutron.neutron.block.line.ConduitBlock;
import dev.projectneutron.neutron.block.line.SurfaceLine;
import dev.projectneutron.neutron.block.UprightPaneBlock;
import dev.projectneutron.neutron.block.WedgeBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.registries.DeferredBlock;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** Every building block in every shape and state, with the data generated for it. */
@GameTestHolder(Neutron.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BuildingBlockGameTests {
    /** Blocks that drop without a tool. One a line and sorted, so that two patches with new blocks do not clash. */
    private static final Set<String> BY_HAND = Set.of(
        "amberglass",
        "amberglass_pane",
        "bare_blue_light_band",
        "blossom_lamp",
        "blue_light_band",
        "blue_light_band_half",
        "brass_sash_window",
        "brass_window_pane",
        "chalk_marks",
        "clearglass",
        "clearglass_upright_diagonal",
        "crew_cloth",
        "crimson_canvas",
        "crimson_canvas_slab",
        "crimson_canvas_upright_slab",
        "crystal_conduit",
        "crystal_conduit_half",
        "dark_iron_ladder",
        "faeglass",
        "faeglass_diagonal",
        "faeglass_pane",
        "faeglass_shallow_slope",
        "faeglass_steep_slope",
        "fishing_net",
        "gold_border",
        "gold_hairline",
        "gold_line",
        "hearth_window_pane",
        "heat_glass",
        "heat_glass_floor",
        "heat_glass_lid",
        "heat_glass_pipe",
        "heat_glass_riser",
        "honeyglass",
        "honeyglass_pane",
        "kettle",
        "kindled_heat_glass",
        "lantern_glass",
        "light_band",
        "light_band_half",
        "mugs",
        "ochre_canvas",
        "ochre_canvas_slab",
        "ochre_canvas_upright_slab",
        "oxblood_panel",
        "pearl_ladder",
        "pegged_dark_oak",
        "pegged_dark_oak_slab",
        "pegged_dark_oak_stairs",
        "pegged_oak",
        "pegged_oak_slab",
        "pegged_oak_stairs",
        "pegged_spruce",
        "pegged_spruce_slab",
        "pegged_spruce_stairs",
        "petal_glass",
        "petal_glass_panel",
        "petal_glass_vein",
        "quenchglass",
        "quenchglass_pane",
        "red_canvas",
        "red_canvas_seam",
        "red_canvas_seam_slab",
        "red_canvas_seam_upright_slab",
        "red_canvas_slab",
        "red_canvas_stairs",
        "red_canvas_upright_slab",
        "sash_window",
        "teal_canvas",
        "teal_canvas_slab",
        "teal_canvas_upright_slab",
        "tool_board",
        "vermilion_border",
        "vermilion_line",
        "wide_blue_light_band",
        "wood_carving");

    /** Light of the blocks that have the same in every state; all others of that kind have none. */
    private static final Map<String, Integer> STEADY_LIGHT = Map.ofEntries(
        Map.entry("amberglass", 6),
        Map.entry("amberglass_pane", 6),
        Map.entry("blossom_lamp", 15),
        Map.entry("brass_lantern", 15),
        Map.entry("brass_window", 13),
        Map.entry("brass_window_pane", 13),
        Map.entry("crystal_window", 7),
        Map.entry("cut_crystal", 6),
        Map.entry("dark_iron_lamp", 15),
        Map.entry("dusk_window", 6),
        Map.entry("ember_seam", 3),
        Map.entry("forge_lava_stream", 15),
        Map.entry("gallery_window", 6),
        Map.entry("gallery_window_steep_slope", 6),
        Map.entry("hearth_window", 13),
        Map.entry("hearth_window_pane", 13),
        Map.entry("honeyglass", 8),
        Map.entry("honeyglass_pane", 8),
        Map.entry("kindled_heat_glass", 10),
        Map.entry("lantern_glass", 13),
        Map.entry("light_band", 14),
        Map.entry("light_band_half", 14)
    );

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private BuildingBlockGameTests() {}

    @GameTest(template = "empty")
    public static void everyBuildingBlockStateCanBePlaced(GameTestHelper helper) {
        for (DeferredBlock<? extends Block> block : BuildingBlocks.all()) {
            for (BlockState state : block.get().getStateDefinition().getPossibleStates()) {
                helper.setBlock(POS, Blocks.AIR);
                helper.setBlock(POS, state);
                BlockState placed = helper.getBlockState(POS);
                helper.assertTrue(placed == state, "placed " + state + " but found " + placed);
            }
        }
        helper.setBlock(POS, Blocks.AIR);
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void everyBuildingBlockDropsItself(GameTestHelper helper) {
        ItemStack pickaxe = new ItemStack(Items.IRON_PICKAXE);
        for (DeferredBlock<? extends Block> deferred : BuildingBlocks.all()) {
            Block block = deferred.get();
            helper.assertTrue(block.asItem() instanceof BlockItem, deferred.getId() + " has no item");
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                int count = block instanceof SlabBlock && state.getValue(SlabBlock.TYPE) == SlabType.DOUBLE || block instanceof UprightSlabBlock && state.getValue(UprightSlabBlock.SIDE) == UprightSlabBlock.Side.DOUBLE ? 2
                    : state.hasProperty(GreatClockBlock.PART) && state.getValue(GreatClockBlock.PART) != GreatClockBlock.MIDDLE ? 0
                    : state.hasProperty(MugsBlock.MUGS) ? state.getValue(MugsBlock.MUGS)
                    : state.hasProperty(SurfaceLine.Half.CORNER) && state.getValue(SurfaceLine.Half.CORNER) ? 2
                    : state.hasProperty(BlockStateProperties.DOWN) && state.getBlock() instanceof SurfaceLine ? (int) SurfaceLine.FACES.values().stream().filter(state::getValue).count() : 1;
                List<ItemStack> drops = Block.getDrops(state, helper.getLevel(), helper.absolutePos(POS), null, null, pickaxe);
                if (state.hasProperty(HeatGlassLidBlock.RISER) && state.getValue(HeatGlassLidBlock.RISER) != HeatGlassLidBlock.Riser.NONE) {
                    helper.assertTrue(drops.size() == 2 && drops.getLast().is(BuildingBlocks.HEAT_GLASS_RISER.asItem()), state + " must drop its riser too, got " + drops);
                    drops = drops.subList(0, 1);
                }
                helper.assertTrue(
                    count == 0 && drops.stream().allMatch(ItemStack::isEmpty) || drops.size() == 1 && drops.getFirst().is(block.asItem()) && drops.getFirst().getCount() == count,
                    state + " must drop itself x" + count + ", got " + drops
                );
            }
        }
        helper.succeed();
    }

    /** Sixteen parts laid as one picture are still one picture after any turn, and after a mirror. */
    @GameTest(template = "empty")
    public static void aCogStaysWholeWhenItsShipTurns(GameTestHelper helper) {
        for (Direction facing : Direction.values()) {
            for (Rotation rotation : Rotation.values()) {
                sameCog(helper, facing, rotation + "", rotation::rotate, state -> state.rotate(rotation));
            }
            for (Mirror mirror : Mirror.values()) {
                sameCog(helper, facing, mirror + "", mirror::mirror, state -> state.mirror(mirror));
            }
            for (Direction.Axis axis : Direction.Axis.values()) {   // and on a bearing, which turns about any axis
                for (Rotation rotation : Rotation.values()) {
                    for (Mirror mirror : Mirror.values()) {
                        StructureTransform transform = new StructureTransform(BlockPos.ZERO, axis, rotation, mirror);
                        sameCog(helper, facing, rotation + " about " + axis + " after " + mirror, way -> Direction.getNearest(Vec3.atLowerCornerOf(transform.applyWithoutOffset(new BlockPos(way.getNormal())))), transform::apply);
                    }
                }
            }
        }
        helper.succeed();
    }

    private static void sameCog(GameTestHelper helper, Direction facing, String how, UnaryOperator<Direction> turn, UnaryOperator<BlockState> turned) {
        BlockState first = BuildingBlocks.COG_CREST.get().defaultBlockState().setValue(CogCrestBlock.FACING, facing);
        Vec3i middle = Vec3i.ZERO;
        for (int part : CogCrestBlock.PART.getPossibleValues()) {
            BlockState now = turned.apply(first.setValue(CogCrestBlock.PART, part));
            Vec3i at = CogCrestBlock.fromMiddle(facing, part), there = middle;
            for (Direction.Axis axis : Direction.Axis.values()) {   // where the ship takes the block
                there = there.relative(turn.apply(Direction.fromAxisAndDirection(axis, Direction.AxisDirection.POSITIVE)), at.get(axis));
            }
            Vec3i drawn = CogCrestBlock.fromMiddle(now.getValue(CogCrestBlock.FACING), now.getValue(CogCrestBlock.PART));
            helper.assertTrue(now.getValue(CogCrestBlock.FACING) == turn.apply(facing) && drawn.equals(there), facing + " " + how + ": part " + part + " goes to " + there + " but shows the picture of " + drawn);
        }
    }

    @GameTest(template = "empty")
    public static void aCogGoesOnBesideItsOtherParts(GameTestHelper helper) {
        BlockState crest = BuildingBlocks.COG_CREST.get().defaultBlockState().setValue(CogCrestBlock.FACING, Direction.SOUTH);
        BlockPos at = new BlockPos(1, 2, 1);
        for (int part : CogCrestBlock.PART.getPossibleValues()) {
            helper.setBlock(at.west(), crest.setValue(CogCrestBlock.PART, part));
            helper.setBlock(at.north(), Blocks.STONE);
            Player player = helper.makeMockPlayer(GameType.CREATIVE);
            BlockHitResult hit = new BlockHitResult(helper.absoluteVec(at.north().getCenter()), Direction.SOUTH, helper.absolutePos(at.north()), false);
            BlockState placed = BuildingBlocks.COG_CREST.get().getStateForPlacement(new BlockPlaceContext(player, InteractionHand.MAIN_HAND, new ItemStack(BuildingBlocks.COG_CREST.get()), hit));
            int wanted = part % CogCrestBlock.SIDE == CogCrestBlock.SIDE - 1 ? 0 : part + 1;
            helper.assertTrue(placed.getValue(CogCrestBlock.PART) == wanted, "right of part " + part + " comes " + wanted + ", not " + placed.getValue(CogCrestBlock.PART));
        }
        helper.succeed();
    }

    /** Each block is mined with the tool its list entry names: metal with stone or better, stone with any pickaxe, glass, lamps and cloth by hand too. */
    @GameTest(template = "empty")
    public static void everyBuildingBlockIsMinedWithItsOwnTool(GameTestHelper helper) {
        ItemStack wood = new ItemStack(Items.WOODEN_PICKAXE);
        ItemStack stone = new ItemStack(Items.STONE_PICKAXE);
        for (DeferredBlock<? extends Block> block : BuildingBlocks.all()) {
            JsonObject listed = catalogue().getAsJsonObject("blocks").getAsJsonObject(block.getId().toString());
            boolean axe = listed.get("tool").getAsString().equals("axe");
            boolean hard = listed.get("stone_tool").getAsBoolean();
            BlockState state = block.get().defaultBlockState();
            helper.assertTrue(state.is(BlockTags.MINEABLE_WITH_AXE) == axe && state.is(BlockTags.MINEABLE_WITH_PICKAXE) != axe, state + " must be tagged for its own tool only");
            helper.assertTrue(state.requiresCorrectToolForDrops() != BY_HAND.contains(block.getId().getPath()), state + ": wrong about harvest by hand");
            if (state.requiresCorrectToolForDrops()) {
                helper.assertTrue(stone.isCorrectToolForDrops(state) && wood.isCorrectToolForDrops(state) != hard, state + " needs the wrong pickaxe");
            }
        }
        helper.succeed();
    }

    /** The list written by `scripts/building_blocks.py` and this registry must name the same blocks. */
    @GameTest(template = "empty")
    public static void theCatalogueAndTheRegistryAgree(GameTestHelper helper) {
        Set<String> listed = new TreeSet<>();
        listed.addAll(catalogue().getAsJsonObject("blocks").keySet());
        Set<String> registered = BuildingBlocks.all().stream().map(b -> b.getId().toString()).collect(Collectors.toCollection(TreeSet::new));
        helper.assertTrue(listed.equals(registered), "listed " + listed + " but registered " + registered);
        for (String id : listed) {
            helper.assertTrue(BuiltInRegistries.BLOCK.containsKey(ResourceLocation.parse(id)), id + " is listed but not in the game");
        }
        helper.succeed();
    }

    /** Blocks that point to a texture of Minecraft or Create would show the missing-texture pattern if its path were wrong. */
    @GameTest(template = "empty")
    public static void everyBorrowedTextureExists(GameTestHelper helper) {
        JsonArray borrowed = catalogue().getAsJsonArray("borrowed_textures");
        helper.assertTrue(!borrowed.isEmpty(), "the list names no borrowed texture");
        for (JsonElement each : borrowed) {
            ResourceLocation texture = ResourceLocation.parse(each.getAsString());
            Path file = ModList.get().getModFileById(texture.getNamespace()).getFile().findResource("assets", texture.getNamespace(), "textures", texture.getPath() + ".png");
            helper.assertTrue(Files.exists(file), texture + " is not in " + texture.getNamespace());
        }
        helper.succeed();
    }

    /** Lays out every listed recipe and checks what comes out of it. */
    @GameTest(template = "empty")
    public static void everyListedRecipeWorks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        JsonObject recipes = catalogue().getAsJsonObject("recipes");
        for (String id : recipes.keySet()) {
            JsonObject wanted = recipes.getAsJsonObject(id);
            List<ItemStack> grid = new ArrayList<>();
            wanted.getAsJsonArray("grid").forEach(item -> grid.add(new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(item.getAsString())))));
            int width = wanted.get("width").getAsInt();
            RecipeHolder<?> holder = level.getRecipeManager().byKey(ResourceLocation.parse(id)).orElse(null);
            ItemStack made = switch (holder == null ? null : holder.value()) {
                case StonecutterRecipe cut when width == 0 -> craft(cut, new SingleRecipeInput(grid.getFirst()), level);
                case CraftingRecipe craft when width > 0 -> craft(craft, CraftingInput.of(width, grid.size() / width, grid), level);
                case null, default -> ItemStack.EMPTY;
            };
            String got = BuiltInRegistries.ITEM.getKey(made.getItem()) + " x" + made.getCount();
            helper.assertTrue(got.equals(wanted.get("result").getAsString() + " x" + wanted.get("count").getAsInt()), id + " made " + got + ", wanted " + wanted);
        }
        helper.succeed();
    }

    /** No recipe of ours, of whatever part of the mod, wants a grid that makes something else already, in the game or in another mod. */
    @GameTest(template = "empty")
    public static void noRecipeTakesTheGridOfAnother(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<String> clashes = new ArrayList<>();
        int asked = 0;
        for (RecipeHolder<CraftingRecipe> holder : level.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING)) {
            List<ItemStack[]> places = holder.value().getIngredients().stream().map(Ingredient::getItems).toList();
            if (!holder.id().getNamespace().equals("neutron") || places.isEmpty()) {
                continue;
            }
            asked++;
            int width = holder.value() instanceof ShapedRecipe shaped ? shaped.getWidth() : Math.min(3, places.size());
            int choices = places.stream().mapToInt(items -> items.length).max().orElse(1);
            for (int n = 0; n < choices; n++) {   // each item that will do gets its turn
                List<ItemStack> grid = new ArrayList<>();
                for (ItemStack[] items : places) {
                    grid.add(items.length == 0 ? ItemStack.EMPTY : items[n % items.length].copyWithCount(1));
                }
                while (grid.size() % width != 0) {
                    grid.add(ItemStack.EMPTY);
                }
                List<String> made = crafted(CraftingInput.of(width, grid.size() / width, grid), level);
                if (!made.equals(List.of(holder.id().toString()))) {
                    clashes.add(holder.id() + " from " + grid + " makes " + made);
                }
            }
        }
        helper.assertTrue(asked > 100, "only " + asked + " recipes of ours were found");
        helper.assertTrue(clashes.isEmpty(), String.join("; ", clashes));
        for (Block planks : List.of(Blocks.SPRUCE_PLANKS, Blocks.DARK_OAK_PLANKS, Blocks.OAK_PLANKS)) {
            List<String> square = crafted(CraftingInput.of(2, 2, Collections.nCopies(4, new ItemStack(planks))), level);
            helper.assertTrue(square.equals(List.of("minecraft:crafting_table")), "four " + planks + " make " + square);
        }
        helper.succeed();
    }

    private static List<String> crafted(CraftingInput grid, ServerLevel level) {
        return level.getRecipeManager().getRecipesFor(RecipeType.CRAFTING, grid, level).stream().map(holder -> holder.id().toString()).toList();
    }

    private static <I extends RecipeInput> ItemStack craft(Recipe<I> recipe, I input, ServerLevel level) {
        return recipe.matches(input, level) ? recipe.assemble(input, level.registryAccess()) : ItemStack.EMPTY;
    }

    /** The list also says how a new block looks and how bright each state is. */
    @GameTest(template = "empty")
    public static void defaultStatesAndLightMatchTheCatalogue(GameTestHelper helper) {
        JsonObject blocks = catalogue().getAsJsonObject("blocks");
        for (DeferredBlock<? extends Block> block : BuildingBlocks.all()) {
            JsonObject wanted = blocks.getAsJsonObject(block.getId().toString());
            Map<String, String> state = new TreeMap<>(properties(block.get().defaultBlockState()));
            state.remove("waterlogged");
            Map<String, String> listed = new TreeMap<>();
            wanted.getAsJsonObject("default").entrySet().forEach(e -> listed.put(e.getKey(), e.getValue().getAsString()));
            helper.assertTrue(state.equals(listed), block.getId() + " starts as " + state + ", listed as " + listed);
            JsonObject light = wanted.getAsJsonObject("light");
            for (BlockState each : block.get().getStateDefinition().getPossibleStates()) {
                String key = light.keySet().stream().filter(k -> k.isEmpty() || k.equals(k.split("=")[0] + "=" + properties(each).get(k.split("=")[0]))).findFirst().orElseThrow();
                helper.assertTrue(each.getLightEmission() == light.get(key).getAsInt(), each + " gives light " + each.getLightEmission() + ", listed as " + light.get(key));
            }
        }
        helper.succeed();
    }

    private static Map<String, String> properties(BlockState state) {
        return state.getValues().entrySet().stream().collect(Collectors.toMap(e -> e.getKey().getName(), e -> e.getValue().toString().toLowerCase(Locale.ROOT)));
    }

    /** Placed by hand a gun coil looks at the player and its barrel never runs the way it looks; it turns with its ship and comes back. */
    @GameTest(template = "empty")
    public static void aGunCoilLiesAcrossItsBarrel(GameTestHelper helper) {
        for (Block block : List.of(BuildingBlocks.GUN_COIL.get(), BuildingBlocks.GUN_COIL_HALF.get())) {
            BlockPos floor = new BlockPos(2, 1, 2);
            helper.setBlock(floor, Blocks.STONE);
            for (float yaw : new float[] {0, 90, 180, 270}) {
                helper.setBlock(floor.above(), Blocks.AIR);
                BlockState laid = click(helper, block, floor, Direction.UP, new Vec3(0.5, 1, 0.5), yaw);
                helper.assertTrue(laid.is(block) && laid.getValue(GunCoilBlock.FACING).getAxis() != laid.getValue(GunCoilBlock.ALONG), "by hand it is " + laid);
            }
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                boolean across = state.getValue(GunCoilBlock.FACING).getAxis() != state.getValue(GunCoilBlock.ALONG);
                BlockState turned = state;
                for (int i = 0; i < 4; i++) {
                    turned = turned.rotate(helper.getLevel(), helper.absolutePos(BlockPos.ZERO), Rotation.CLOCKWISE_90);
                    helper.assertTrue(turned.getValue(GunCoilBlock.FACING).getAxis() != turned.getValue(GunCoilBlock.ALONG) == across, state + " turned is " + turned);
                }
                helper.assertTrue(turned == state, state + " does not come back from four turns");
                for (Mirror mirror : Mirror.values()) {
                    helper.assertTrue(state.mirror(mirror).mirror(mirror) == state, state + " does not come back from " + mirror);
                }
            }
        }
        helper.succeed();
    }

    /** The server sets heat, wing tone and crystal light through plain block states; everything else has one fixed level. */
    @GameTest(template = "empty")
    public static void everyStateGivesItsOwnLight(GameTestHelper helper) {
        Map<BuildingBlocks.Tone, Integer> tones = Map.of(BuildingBlocks.Tone.CALM, 6, BuildingBlocks.Tone.AMBER, 9, BuildingBlocks.Tone.GOLD, 12);
        for (DeferredBlock<? extends Block> block : BuildingBlocks.all()) {
            for (BlockState state : block.get().getStateDefinition().getPossibleStates()) {
                int wanted = state.is(BuildingBlocks.RUNE_PLATE.get()) ? (state.getValue(RunePlateBlock.LIT) ? 7 : 0)
                    : state.hasProperty(ForgeLavaBlock.CRUST) ? Map.of(ForgeLavaBlock.Crust.LAKE, 15, ForgeLavaBlock.Crust.RIM, 10, ForgeLavaBlock.Crust.SET, 3, ForgeLavaBlock.Crust.FURNACE, 15, ForgeLavaBlock.Crust.BLAZE, 15).get(state.getValue(ForgeLavaBlock.CRUST))
                    : state.hasProperty(HeatGlassPipeBlock.FILLED) ? (state.getValue(HeatGlassPipeBlock.FILLED) ? 12 : 0)
                    : state.hasProperty(GreatClockBlock.PART) ? (state.getValue(GreatClockBlock.PART) == GreatClockBlock.MIDDLE ? 9 : 0)
                    : state.hasProperty(Fitting.Spire.PART) ? (state.getValue(Fitting.Spire.PART) == Fitting.Spire.Part.TIP ? 6 : 0)
                    : state.hasProperty(Fitting.Blade.PART) ? Map.of(Fitting.Blade.Part.BUD, 13, Fitting.Blade.Part.FOOT, 14, Fitting.Blade.Part.SHAFT, 12, Fitting.Blade.Part.SHOULDER, 11, Fitting.Blade.Part.TIP, 9).get(state.getValue(Fitting.Blade.PART))
                    : state.hasProperty(LightBandBlock.GLOW) ? 2 * state.getValue(LightBandBlock.GLOW)
                    : state.hasProperty(GunCoilBlock.GLOW) ? List.of(0, 3, 6, 10, 13).get(state.getValue(GunCoilBlock.GLOW))
                    : state.hasProperty(ConduitBlock.GLOW) ? List.of(0, 3, 6, 10).get(state.getValue(ConduitBlock.GLOW))
                    : state.hasProperty(RuneInlayBlock.GLOW) ? Map.of(RuneInlayBlock.Glow.DARK, 0, RuneInlayBlock.Glow.DULL, 2, RuneInlayBlock.Glow.LIT, 7).get(state.getValue(RuneInlayBlock.GLOW))
                    : state.hasProperty(BuildingBlocks.HEAT) ? List.of(0, 4, 8, 12).get(state.getValue(BuildingBlocks.HEAT))
                    : state.hasProperty(BuildingBlocks.LIT) ? (state.getValue(BuildingBlocks.LIT) ? 10 : 0)
                    : state.hasProperty(BuildingBlocks.TONE) ? tones.get(state.getValue(BuildingBlocks.TONE))
                    : STEADY_LIGHT.getOrDefault(block.getId().getPath(), 0);
                helper.assertTrue(state.getLightEmission() == wanted, state + " gives light " + state.getLightEmission() + ", wanted " + wanted);
            }
        }
        BlockState newPanel = BuildingBlocks.CRYSTAL_PANEL.get().defaultBlockState();
        helper.assertTrue(newPanel.getValue(BuildingBlocks.LIT), "a new crystal panel must be lit");
        helper.succeed();
    }

    /** Honeyglass is glass to the sky, on every axis, and so is wing glass. */
    @GameTest(template = "empty")
    public static void clearBlocksLetDaylightThrough(GameTestHelper helper) {
        for (Block block : List.of(BuildingBlocks.HONEYGLASS.get(), BuildingBlocks.QUENCHGLASS.get(), BuildingBlocks.PETAL_GLASS.get(), BuildingBlocks.PETAL_GLASS_VEIN.get())) {
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                helper.setBlock(POS, state);
                BlockPos at = helper.absolutePos(POS);
                helper.assertTrue(state.propagatesSkylightDown(helper.getLevel(), at) && state.getLightBlock(helper.getLevel(), at) == 0, state + " must not dim daylight");
            }
        }
        helper.setBlock(POS, Blocks.AIR);
        helper.succeed();
    }

    /** Canvas is a whole block to stand on and to look at, and daylight falls through three layers of it without loss. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void daylightFallsThroughCanvas(GameTestHelper helper) {
        List<String> cloth = Stream.of("red_canvas", "red_canvas_seam", "crimson_canvas", "teal_canvas", "ochre_canvas").flatMap(id -> Stream.of(id, id + "_slab", id + "_upright_slab")).collect(Collectors.toList());
        cloth.add("red_canvas_stairs");
        BlockPos at = helper.absolutePos(POS);
        for (String id : cloth) {
            for (BlockState state : named(id).getStateDefinition().getPossibleStates()) {
                boolean dry = !state.hasProperty(BlockStateProperties.WATERLOGGED) || !state.getValue(BlockStateProperties.WATERLOGGED);
                helper.assertTrue(state.getFluidState().isEmpty() == dry && state.getLightBlock(helper.getLevel(), at) == (dry ? 0 : 1) && state.propagatesSkylightDown(helper.getLevel(), at) == dry && !state.useShapeForLightOcclusion(), state + " must let light through");
                if (!id.endsWith("slab") && !id.endsWith("stairs")) {
                    helper.assertTrue(state.isSolidRender(helper.getLevel(), at) && state.isCollisionShapeFullBlock(helper.getLevel(), at), state + " must stay a whole block");
                }
            }
        }
        for (int x = 1; x <= 3; x++) {   // under any other roof this wide the middle has less than full daylight
            for (int z = 1; z <= 3; z++) {
                helper.setBlock(new BlockPos(x, 4, z), named("red_canvas"));
                helper.setBlock(new BlockPos(x, 3, z), named("teal_canvas_slab"));
                helper.setBlock(new BlockPos(x, 2, z), named("red_canvas_seam"));
            }
        }
        BlockPos under = helper.absolutePos(new BlockPos(2, 1, 2));
        helper.startSequence().thenIdle(40).thenWaitUntil(() -> {
            int sky = helper.getLevel().getBrightness(LightLayer.SKY, under);
            helper.assertTrue(sky == 15, "under three layers of canvas the sky gives " + sky);
        }).thenSucceed();
    }

    /** Once light has settled, wing glass has full daylight and its own glow at its foot and its tip. */
    @GameTest(template = "empty", timeoutTicks = 600)   // light takes longer beside a large ship in the same server
    public static void wingGlassIsLitFromFootToTip(GameTestHelper helper) {
        List<Block> wings = List.of(BuildingBlocks.PETAL_GLASS_PANEL.get(), BuildingBlocks.PETAL_GLASS.get());
        for (int y = 1; y <= 4; y++) {
            for (int i = 0; i < wings.size(); i++) {
                helper.setBlock(new BlockPos(1 + 2 * i, y, 2), wings.get(i));
            }
        }
        helper.startSequence().thenIdle(40).thenWaitUntil(() -> {   // not at once: light on its way may be right for a moment
            for (int i = 0; i < wings.size(); i++) {
                for (int y : new int[] {1, 4}) {   // tests beside this one may add light, never take it
                    BlockPos front = helper.absolutePos(new BlockPos(1 + 2 * i, y, 1));
                    int sky = helper.getLevel().getBrightness(LightLayer.SKY, front);
                    int glow = helper.getLevel().getBrightness(LightLayer.BLOCK, front);
                    helper.assertTrue(sky == 15 && glow >= 5, wings.get(i) + " at height " + y + ": sky " + sky + ", glow " + glow);
                }
            }
        }).thenSucceed();
    }

    /** A player clicks `face` of the block at `clicked`, `at` within that block, looking `yaw`. */
    private static BlockState click(GameTestHelper helper, Block block, BlockPos clicked, Direction face, Vec3 at, float yaw) {
        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        player.setYRot(yaw);
        ItemStack stack = new ItemStack(block);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        BlockPos pos = helper.absolutePos(clicked);
        BlockHitResult hit = new BlockHitResult(Vec3.atLowerCornerOf(pos).add(at), face, pos, false);
        BlockPlaceContext context = new BlockPlaceContext(player, InteractionHand.MAIN_HAND, stack, hit);
        boolean placed = ((BlockItem) stack.getItem()).place(context).consumesAction();
        helper.assertTrue(placed, block + " was not placed on " + clicked + ", where there is " + helper.getLevel().getBlockState(context.getClickedPos()));
        return helper.getLevel().getBlockState(context.getClickedPos());
    }

    private static final float NORTHWARD = 180;

    /** A window looks at whoever places it; the next one beside it looks the same way with the same curtains, whatever way the player looks. */
    @GameTest(template = "empty")
    public static void windowsRunOnBesideEachOtherAndTurn(GameTestHelper helper) {
        BlockPos floor = new BlockPos(1, 1, 1), first = floor.above();
        helper.setBlock(floor, Blocks.STONE);
        BlockState one = click(helper, named("sash_window"), floor, Direction.UP, new Vec3(0.5, 1, 0.5), NORTHWARD);
        helper.assertTrue(one.getValue(SashWindowBlock.FACING) == Direction.SOUTH, "must look at the player, got " + one);
        BlockState red = one.setValue(SashWindowBlock.CURTAIN, SashWindowBlock.Curtain.RED);
        helper.setBlock(first, red);
        BlockState next = click(helper, named("sash_window"), first, Direction.EAST, new Vec3(1, 0.5, 0.5), 90);
        helper.assertTrue(next == red && SashWindowBlock.joins(red, next), "must run on like " + red + ", got " + next);
        helper.assertTrue(!SashWindowBlock.joins(red, named("brass_sash_window").defaultBlockState().setValue(SashWindowBlock.FACING, Direction.SOUTH)), "cream and brass are two windows");
        helper.assertTrue(red.rotate(helper.getLevel(), helper.absolutePos(first), Rotation.CLOCKWISE_90).getValue(SashWindowBlock.FACING) == Direction.WEST, "must turn with a ship");
        helper.assertTrue(red.mirror(Mirror.LEFT_RIGHT).getValue(SashWindowBlock.FACING) == Direction.NORTH, "must turn in a mirror");
        helper.succeed();
    }

    /** Laid block after block, heat glass cuts itself into few even panes; it does so again when one is broken, and glass that only loses its neighbour is drawn as if it ended there. */
    @GameTest(template = "empty")
    public static void heatGlassCutsItselfIntoPanes(GameTestHelper helper) {
        Block glass = BuildingBlocks.HEAT_GLASS.get();
        BlockPos start = new BlockPos(0, 2, 2);
        helper.setBlock(start.below(), Blocks.STONE);
        click(helper, glass, start.below(), Direction.UP, new Vec3(0.5, 1, 0.5), NORTHWARD);
        for (int i = 0; i < 4; i++) {   // whichever way the player looks meanwhile
            click(helper, glass, start.east(i), Direction.EAST, new Vec3(1, 0.5, 0.5), 90);
        }
        helper.assertTrue(row(helper, start, 5).equals("[-][]"), "five blocks gave " + row(helper, start, 5));
        BlockPos second = start.east();
        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        BlockState old = helper.getBlockState(second);
        old.onDestroyedByPlayer(helper.getLevel(), helper.absolutePos(second), player, false, old.getFluidState());
        helper.assertTrue(row(helper, start, 5).equals("o [-]"), "without its second block it is " + row(helper, start, 5));
        helper.setBlock(start.east(4), Blocks.AIR);
        helper.assertTrue(row(helper, start, 5).equals("o [] "), "without its last block it is " + row(helper, start, 5));
        BlockState middle = glass.defaultBlockState().setValue(HeatGlassBlock.LEFT, true).setValue(HeatGlassBlock.RIGHT, true);
        for (int i = 0; i < 5; i++) {   // as a command builds it, one after the other: each keeps what it was given, though its neighbour is not there yet
            helper.setBlock(start.east(i), Blocks.AIR);
        }
        for (int i = 0; i < 4; i++) {
            BlockState given = middle.setValue(HeatGlassBlock.LEFT, i > 0).setValue(HeatGlassBlock.RIGHT, i < 3);
            helper.setBlock(start.east(i), Block.updateFromNeighbourShapes(given, helper.getLevel(), helper.absolutePos(start.east(i))));
        }
        helper.assertTrue(row(helper, start, 5).equals("[--] "), "built by commands it is " + row(helper, start, 5));
        BlockState left = glass.defaultBlockState().setValue(HeatGlassBlock.LEFT, true).setValue(HeatGlassBlock.UP, true);
        for (Rotation turn : Rotation.values()) {   // the side on which the pane goes on turns with a ship
            BlockState turned = left.rotate(helper.getLevel(), helper.absolutePos(start), turn);
            Direction right = HeatGlassBlock.right(turned.getValue(HeatGlassBlock.AXIS)), on = turned.getValue(HeatGlassBlock.LEFT) ? right.getOpposite() : right;
            helper.assertTrue(on == turn.rotate(Direction.WEST) && turned.getValue(HeatGlassBlock.LEFT) != turned.getValue(HeatGlassBlock.RIGHT) && turned.getValue(HeatGlassBlock.UP), turn + " gave " + turned);
        }
        helper.succeed();
    }

    /** Ships, structures and commands place blocks in steps. Whichever comes first, a window of two panes with its frame looks as it was given. */
    @GameTest(template = "empty")
    public static void aForgeWindowIsTheSameInWhateverOrderItIsBuilt(GameTestHelper helper) {
        int wide = 3, high = 2;   // two panes, one block and two blocks wide, two high
        Map<BlockPos, BlockState> given = new LinkedHashMap<>();
        for (int y = 0; y < high + 2; y++) {
            for (int x = 0; x < wide + 2; x++) {
                int across = x == 0 ? 1 : x == wide + 1 ? -1 : 0, up = y == 0 ? 1 : y == high + 1 ? -1 : 0;
                boolean glass = across == 0 && up == 0;
                BlockState state = glass
                    ? BuildingBlocks.HEAT_GLASS.get().defaultBlockState().setValue(HeatGlassBlock.LEFT, x == 3).setValue(HeatGlassBlock.RIGHT, x == 2).setValue(HeatGlassBlock.UP, y == 1).setValue(HeatGlassBlock.DOWN, y == 2)
                    : BuildingBlocks.FORGE_FRAME.get().defaultBlockState().setValue(ForgeFrameBlock.OPENING, Stream.of(ForgeFrameBlock.Opening.values()).filter(o -> o.leadsTo(across, up)).findFirst().orElseThrow())
                        .setValue(ForgeFrameBlock.PLATE, (across == 0 ? x : y) % 2 == 0 ? ForgeFrameBlock.Plate.SECOND : ForgeFrameBlock.Plate.FIRST);
                given.put(new BlockPos(x, y + 1, 2), state);
            }
        }
        Comparator<BlockPos> rows = Comparator.<BlockPos>comparingInt(BlockPos::getY).thenComparingInt(BlockPos::getX);
        Map<String, Comparator<BlockPos>> orders = Map.of("by row", rows, "by column", Comparator.<BlockPos>comparingInt(BlockPos::getX).thenComparingInt(BlockPos::getY),
            "frame last", Comparator.<BlockPos>comparingInt(pos -> given.get(pos).getBlock() instanceof ForgeFrameBlock ? 1 : 0).thenComparing(rows),
            "frame first", Comparator.<BlockPos>comparingInt(pos -> given.get(pos).getBlock() instanceof ForgeFrameBlock ? 0 : 1).thenComparing(rows.reversed()));
        orders.forEach((order, by) -> {
            given.keySet().forEach(pos -> helper.setBlock(pos, Blocks.AIR));
            for (BlockPos pos : given.keySet().stream().sorted(by).toList()) {
                helper.setBlock(pos, Block.updateFromNeighbourShapes(given.get(pos), helper.getLevel(), helper.absolutePos(pos)));
            }
            given.forEach((pos, wanted) -> {
                BlockState built = helper.getBlockState(pos), shown = built.getBlock() instanceof HeatGlassBlock ? HeatGlassBlock.shown(helper.getLevel(), helper.absolutePos(pos), built) : built;
                helper.assertTrue(built == wanted && shown == wanted, order + ": at " + pos + " it is " + built + ", drawn as " + shown + ", wanted " + wanted);
            });
        });
        helper.succeed();
    }

    /** A row of heat glass from west to east: `[` and `]` begin and end a pane, `-` lies within it, `o` is one of its own. */
    private static String row(GameTestHelper helper, BlockPos start, int length) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < length; i++) {
            BlockState state = helper.getBlockState(start.east(i));
            if (state.getBlock() instanceof HeatGlassBlock) {
                state = HeatGlassBlock.shown(helper.getLevel(), helper.absolutePos(start.east(i)), state);
            }
            if (!(state.getBlock() instanceof HeatGlassBlock)) {
                out.append(' ');
            } else {
                boolean left = state.getValue(HeatGlassBlock.LEFT), right = state.getValue(HeatGlassBlock.RIGHT);
                out.append(left ? right ? '-' : ']' : right ? '[' : 'o');
            }
        }
        return out.toString();
    }

    /** Glass in a floor cuts its strip into panes as it is laid, again when a block is broken, and turns with a ship. One stands on it as on any block. */
    @GameTest(template = "empty")
    public static void glassInAFloorCutsItsStrip(GameTestHelper helper) {
        Block glass = BuildingBlocks.HEAT_GLASS_FLOOR.get();
        BlockPos start = new BlockPos(0, 2, 2);
        helper.setBlock(start.below(), Blocks.STONE);
        click(helper, glass, start.below(), Direction.UP, new Vec3(0.5, 1, 0.5), 90);
        for (int i = 0; i < 4; i++) {
            click(helper, glass, start.east(i), Direction.EAST, new Vec3(1, 0.5, 0.5), NORTHWARD);
        }
        helper.assertTrue(strip(helper, start).equals("[-][]"), "five blocks gave " + strip(helper, start));
        BlockPos second = helper.absolutePos(start.east());
        BlockState old = helper.getLevel().getBlockState(second);
        helper.assertTrue(old.isCollisionShapeFullBlock(helper.getLevel(), second) && old.getFriction(helper.getLevel(), second, null) == Blocks.STONE.getFriction(), "one must walk on it");
        old.onDestroyedByPlayer(helper.getLevel(), second, helper.makeMockPlayer(GameType.CREATIVE), false, old.getFluidState());
        helper.assertTrue(strip(helper, start).equals("o [-]"), "without its second block it is " + strip(helper, start));
        BlockState east = glass.defaultBlockState().setValue(HeatGlassFloorBlock.AXIS, Direction.Axis.X).setValue(BlockStateProperties.EAST, true);
        BlockState turned = east.rotate(helper.getLevel(), second, Rotation.CLOCKWISE_90);
        helper.assertTrue(turned == glass.defaultBlockState().setValue(BlockStateProperties.SOUTH, true), "turned it is " + turned);
        helper.succeed();
    }

    private static String strip(GameTestHelper helper, BlockPos start) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            BlockState state = helper.getBlockState(start.east(i));
            boolean glass = state.getBlock() instanceof HeatGlassFloorBlock, west = glass && state.getValue(BlockStateProperties.WEST), east = glass && state.getValue(BlockStateProperties.EAST);
            out.append(!glass ? ' ' : west ? east ? '-' : ']' : east ? '[' : 'o');
        }
        return out.toString();
    }

    /** Lid and riser share a block, whichever is laid first, and a lid is cut as a floor is. */
    @GameTest(template = "empty")
    public static void aLidAndARiserShareABlock(GameTestHelper helper) {
        Block lid = BuildingBlocks.HEAT_GLASS_LID.get(), riser = BuildingBlocks.HEAT_GLASS_RISER.get();
        BlockPos one = new BlockPos(1, 2, 2), other = one.east(3);
        BlockState both = lid.defaultBlockState().setValue(HeatGlassLidBlock.RISER, HeatGlassLidBlock.Riser.SOUTH);
        for (BlockPos at : List.of(one, other)) {
            helper.setBlock(at.below(), Blocks.STONE);
            boolean first = at == one;
            click(helper, first ? lid : riser, at.below(), Direction.UP, new Vec3(0.5, 1, 0.5), 0);
            click(helper, first ? riser : lid, at.below(), Direction.UP, new Vec3(0.5, 1, 0.5), 0);
            helper.assertTrue(helper.getBlockState(at) == both, "lid and riser make " + helper.getBlockState(at));
            helper.assertTrue(Block.getDrops(both, helper.getLevel(), helper.absolutePos(at), null).size() == 2, "both should drop");
        }
        helper.succeed();
    }

    /** Turning round twice or mirroring twice gives back every property of every state. */
    @GameTest(template = "empty")
    public static void forgeWindowsTurnAndComeBack(GameTestHelper helper) {
        for (Block block : List.of(BuildingBlocks.HEAT_GLASS.get(), BuildingBlocks.KINDLED_HEAT_GLASS.get(), BuildingBlocks.HEAT_GLASS_FLOOR.get(), BuildingBlocks.HEAT_GLASS_LID.get(), BuildingBlocks.HEAT_GLASS_RISER.get(), BuildingBlocks.FORGE_FRAME.get())) {
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                UnaryOperator<BlockState> quarter = s -> s.rotate(helper.getLevel(), helper.absolutePos(BlockPos.ZERO), Rotation.CLOCKWISE_90);
                UnaryOperator<BlockState> half = s -> s.rotate(helper.getLevel(), helper.absolutePos(BlockPos.ZERO), Rotation.CLOCKWISE_180);
                helper.assertTrue(half.apply(half.apply(state)) == state && quarter.apply(quarter.apply(state)) == half.apply(state), state + " does not come back from a turn");
                for (Mirror mirror : Mirror.values()) {
                    helper.assertTrue(state.mirror(mirror).mirror(mirror) == state, state + " does not come back from " + mirror);
                }
            }
        }
        helper.succeed();
    }

    /** A forged frame turns to the glass beside it, whichever of the two is there first. */
    @GameTest(template = "empty")
    public static void forgeFramesTurnToTheirWindow(GameTestHelper helper) {
        Block frame = BuildingBlocks.FORGE_FRAME.get();
        BlockPos foot = new BlockPos(2, 1, 2), glass = foot.above();
        helper.setBlock(glass, BuildingBlocks.HEAT_GLASS.get());
        BlockState below = click(helper, frame, glass, Direction.DOWN, new Vec3(0.5, 0, 0.5), 90);
        helper.assertTrue(below.getValue(ForgeFrameBlock.OPENING) == ForgeFrameBlock.Opening.UP && below.getValue(ForgeFrameBlock.AXIS) == Direction.Axis.Z, "under the glass it is " + below);
        BlockState beside = click(helper, frame, glass, Direction.WEST, new Vec3(0, 0.5, 0.5), NORTHWARD);
        helper.assertTrue(beside.getValue(ForgeFrameBlock.OPENING) == ForgeFrameBlock.Opening.RIGHT, "left of the glass it is " + beside);
        BlockState corner = click(helper, frame, foot, Direction.WEST, new Vec3(0, 0.5, 0.5), NORTHWARD);
        helper.assertTrue(corner.getValue(ForgeFrameBlock.OPENING) == ForgeFrameBlock.Opening.UP_RIGHT, "between two beams it is " + corner);
        BlockState other = click(helper, frame, foot, Direction.EAST, new Vec3(1, 0.5, 0.5), NORTHWARD);
        helper.assertTrue(other.getValue(ForgeFrameBlock.OPENING) == ForgeFrameBlock.Opening.UP_LEFT, "at the other end it is " + other);
        // the frame first, corners before beams: each knows its place as soon as glass is laid in it
        helper.setBlock(glass, Blocks.AIR);
        List<BlockPos> ring = List.of(foot.west(), foot.east(), glass.above().west(), glass.above().east(), foot, glass.west(), glass.east(), glass.above());
        ring.forEach(pos -> helper.setBlock(pos, frame));
        helper.setBlock(glass.north(), Blocks.STONE);
        click(helper, BuildingBlocks.HEAT_GLASS.get(), glass.north(), Direction.SOUTH, new Vec3(0.5, 0.5, 1), NORTHWARD);
        List<ForgeFrameBlock.Opening> found = ring.stream().map(pos -> helper.getBlockState(pos).getValue(ForgeFrameBlock.OPENING)).toList();
        helper.assertTrue(found.equals(List.of(ForgeFrameBlock.Opening.UP_RIGHT, ForgeFrameBlock.Opening.UP_LEFT, ForgeFrameBlock.Opening.DOWN_RIGHT, ForgeFrameBlock.Opening.DOWN_LEFT, ForgeFrameBlock.Opening.UP, ForgeFrameBlock.Opening.RIGHT, ForgeFrameBlock.Opening.LEFT, ForgeFrameBlock.Opening.DOWN)), "a frame before its glass is " + found);
        helper.assertTrue(corner.rotate(helper.getLevel(), helper.absolutePos(foot), Rotation.CLOCKWISE_180).getValue(ForgeFrameBlock.OPENING) == ForgeFrameBlock.Opening.UP_LEFT, "must turn with a ship");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void uprightSlabsStandWhereClickedAndTwoFillTheSpace(GameTestHelper helper) {
        Block slab = named("white_ceramic_upright_slab");
        BlockPos floor = new BlockPos(2, 1, 2);
        BlockPos above = floor.above();
        helper.setBlock(floor, Blocks.STONE);
        for (Direction side : Direction.Plane.HORIZONTAL) {   // on a floor, along the nearest edge
            helper.setBlock(above, Blocks.AIR);
            Vec3 at = new Vec3(0.5 + 0.4 * side.getStepX(), 1, 0.5 + 0.4 * side.getStepZ());
            BlockState placed = click(helper, slab, floor, Direction.UP, at, NORTHWARD);
            helper.assertTrue(placed.getValue(UprightSlabBlock.SIDE).getSerializedName().equals(side.getSerializedName()), "clicked the " + side + " edge, got " + placed);
            Direction open = side.getOpposite();   // the open face takes the second half
            placed = click(helper, slab, above, open, new Vec3(0.5, 0.5, 0.5), NORTHWARD);
            helper.assertTrue(placed.getValue(UprightSlabBlock.SIDE) == UprightSlabBlock.Side.DOUBLE, "two halves gave " + placed);
        }
        helper.setBlock(above, Blocks.AIR);
        BlockState wall = click(helper, slab, floor, Direction.WEST, new Vec3(0, 0.5, 0.5), NORTHWARD);
        helper.assertTrue(wall.getValue(UprightSlabBlock.SIDE) == UprightSlabBlock.Side.EAST, "against a wall to the east, got " + wall);

        Block crystal = named("crystal_panel_upright_slab");
        BlockState half = crystal.defaultBlockState().setValue(BuildingBlocks.LIT, false).setValue(UprightSlabBlock.WATERLOGGED, true);
        helper.setBlock(above, half);
        BlockState whole = click(helper, crystal, above, Direction.SOUTH, new Vec3(0.5, 0.5, 0.5), NORTHWARD);
        helper.assertTrue(whole.equals(half.setValue(UprightSlabBlock.SIDE, UprightSlabBlock.Side.DOUBLE).setValue(UprightSlabBlock.WATERLOGGED, false)), "a dark half in water must become a dry, dark block, got " + whole);
        helper.succeed();
    }

    /** Clicking block after block draws a V: the point first, then upwards. */
    @GameTest(template = "empty")
    public static void veinsCarryOnTheLineTheyTouch(GameTestHelper helper) {
        Block vein = BuildingBlocks.PETAL_GLASS_VEIN.get();
        int[][] cells = {{2, 1}, {2, 2}, {1, 3}, {3, 3}, {1, 4}, {3, 4}};
        String[] wanted = {"point_down", "arms_down", "left_1", "right_1", "left_2", "right_2"};
        for (float yaw : new float[] {NORTHWARD, -90}) {   // looking north, then east
            for (int i = 0; i < cells.length; i++) {
                BlockPos at = yaw == NORTHWARD ? new BlockPos(cells[i][0], cells[i][1], 2) : new BlockPos(2, cells[i][1], cells[i][0]);
                helper.setBlock(at.below(), helper.getBlockState(at.below()).isAir() ? Blocks.GLASS.defaultBlockState() : helper.getBlockState(at.below()));
                BlockState placed = click(helper, vein, at.below(), Direction.UP, new Vec3(0.5, 1, 0.5), yaw);
                helper.assertTrue(placed.getValue(PetalGlassVeinBlock.VEIN).getSerializedName().equals(wanted[i]), "piece " + i + " looking " + yaw + ": wanted " + wanted[i] + ", got " + placed);
            }
            for (int x = 1; x <= 3; x++) {
                for (int y = 0; y <= 4; y++) {
                    for (int z = 1; z <= 3; z++) {
                        helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                    }
                }
            }
        }
        helper.succeed();
    }

    /** What each turn and mirror makes of a picture that is not symmetric. */
    @GameTest(template = "empty")
    public static void everyTurnAndMirrorMovesAPictureAsWritten(GameTestHelper helper) {
        BlockState window = BuildingBlocks.CRYSTAL_WINDOW.get().defaultBlockState();
        BlockState vein = BuildingBlocks.PETAL_GLASS_VEIN.get().defaultBlockState();
        BlockState log = BuildingBlocks.RED_CANVAS_SEAM.get().defaultBlockState();
        BlockState flat = named("red_canvas_seam_slab").defaultBlockState().setValue(SlabBlock.WATERLOGGED, true);
        BlockState sheet = named("red_canvas_seam_upright_slab").defaultBlockState().setValue(UprightSlabBlock.WATERLOGGED, true).setValue(SeamedCanvas.UprightSlab.SEAM, SeamedCanvas.UprightSlab.Seam.UPRIGHT);
        Map<BlockState, List<BlockState>> wanted = Map.of(   // quarter turn clockwise, half turn, quarter turn back, mirrored north to south, mirrored east to west
            facing(window, Direction.SOUTH), List.of(facing(window, Direction.WEST), facing(window, Direction.NORTH), facing(window, Direction.EAST), facing(window, Direction.NORTH), facing(window, Direction.SOUTH)),
            facing(window, Direction.EAST), List.of(facing(window, Direction.SOUTH), facing(window, Direction.WEST), facing(window, Direction.NORTH), facing(window, Direction.EAST), facing(window, Direction.WEST)),
            piece(vein, Direction.Axis.Z, PetalGlassVeinBlock.Vein.LEFT_1), List.of(
                piece(vein, Direction.Axis.X, PetalGlassVeinBlock.Vein.LEFT_1), piece(vein, Direction.Axis.Z, PetalGlassVeinBlock.Vein.RIGHT_1), piece(vein, Direction.Axis.X, PetalGlassVeinBlock.Vein.RIGHT_1),
                piece(vein, Direction.Axis.Z, PetalGlassVeinBlock.Vein.LEFT_1), piece(vein, Direction.Axis.Z, PetalGlassVeinBlock.Vein.RIGHT_1)),
            piece(vein, Direction.Axis.X, PetalGlassVeinBlock.Vein.LEFT_1), List.of(
                piece(vein, Direction.Axis.Z, PetalGlassVeinBlock.Vein.RIGHT_1), piece(vein, Direction.Axis.X, PetalGlassVeinBlock.Vein.RIGHT_1), piece(vein, Direction.Axis.Z, PetalGlassVeinBlock.Vein.LEFT_1),
                piece(vein, Direction.Axis.X, PetalGlassVeinBlock.Vein.RIGHT_1), piece(vein, Direction.Axis.X, PetalGlassVeinBlock.Vein.LEFT_1)),
            upright(UprightSlabBlock.Side.NORTH), List.of(upright(UprightSlabBlock.Side.EAST), upright(UprightSlabBlock.Side.SOUTH), upright(UprightSlabBlock.Side.WEST), upright(UprightSlabBlock.Side.SOUTH), upright(UprightSlabBlock.Side.NORTH)),
            upright(UprightSlabBlock.Side.EAST), List.of(upright(UprightSlabBlock.Side.SOUTH), upright(UprightSlabBlock.Side.WEST), upright(UprightSlabBlock.Side.NORTH), upright(UprightSlabBlock.Side.EAST), upright(UprightSlabBlock.Side.WEST)),
            log.setValue(RotatedPillarBlock.AXIS, Direction.Axis.X), axes(log, RotatedPillarBlock.AXIS, "zxzxx"),
            flat.setValue(SeamedCanvas.Slab.AXIS, Direction.Axis.X), axes(flat, SeamedCanvas.Slab.AXIS, "zxzxx"),
            sheet.setValue(UprightSlabBlock.SIDE, UprightSlabBlock.Side.NORTH), Stream.of(UprightSlabBlock.Side.EAST, UprightSlabBlock.Side.SOUTH, UprightSlabBlock.Side.WEST, UprightSlabBlock.Side.SOUTH, UprightSlabBlock.Side.NORTH).map(side -> sheet.setValue(UprightSlabBlock.SIDE, side)).toList()
        );
        BlockPos pos = helper.absolutePos(POS);
        wanted.forEach((state, list) -> {
            List<BlockState> got = List.of(
                state.rotate(helper.getLevel(), pos, Rotation.CLOCKWISE_90), state.rotate(helper.getLevel(), pos, Rotation.CLOCKWISE_180), state.rotate(helper.getLevel(), pos, Rotation.COUNTERCLOCKWISE_90),
                state.mirror(Mirror.LEFT_RIGHT), state.mirror(Mirror.FRONT_BACK));
            helper.assertTrue(got.equals(list), state + " became " + got + ", wanted " + list);
        });
        helper.succeed();
    }

    private static List<BlockState> axes(BlockState state, EnumProperty<Direction.Axis> property, String names) {
        return names.chars().mapToObj(c -> state.setValue(property, c == 'x' ? Direction.Axis.X : Direction.Axis.Z)).toList();
    }

    private static BlockState facing(BlockState window, Direction facing) {
        return window.setValue(CrystalWindowBlock.FACING, facing);
    }

    private static BlockState piece(BlockState vein, Direction.Axis axis, PetalGlassVeinBlock.Vein piece) {
        return vein.setValue(PetalGlassVeinBlock.AXIS, axis).setValue(PetalGlassVeinBlock.VEIN, piece);
    }

    private static BlockState upright(UprightSlabBlock.Side side) {
        return named("white_ceramic_upright_slab").defaultBlockState().setValue(UprightSlabBlock.SIDE, side);
    }

    /** A sign faces its player and stands upright on every side; turns and mirrors move the plate, an empty hand picks the next sign. */
    @GameTest(template = "empty")
    public static void runePlatesFaceThePlayerAndKeepTheirSign(GameTestHelper helper) {
        RunePlateBlock plate = BuildingBlocks.RUNE_PLATE.get();
        Map<String, float[]> looks = Map.of("south_up", new float[] {180, 0}, "west_up", new float[] {-90, 0}, "up_north", new float[] {180, 90}, "up_east", new float[] {-90, 90}, "down_south", new float[] {180, -90}, "down_west", new float[] {-90, -90});
        looks.forEach((wanted, look) -> {
            Player player = helper.makeMockPlayer(GameType.CREATIVE);
            player.setYRot(look[0]);
            player.setYHeadRot(look[0]);
            player.setXRot(look[1]);
            BlockPos pos = helper.absolutePos(POS);
            BlockState placed = plate.getStateForPlacement(new BlockPlaceContext(player, InteractionHand.MAIN_HAND, new ItemStack(plate), new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false)));
            helper.assertTrue(placed.getValue(RunePlateBlock.ORIENTATION).getSerializedName().equals(wanted), "looking " + look[0] + ", " + look[1] + ": wanted " + wanted + ", got " + placed);
        });
        // Quarter turn clockwise, half turn, quarter turn back, mirrored north to south, mirrored east to west.
        Map<String, List<String>> wanted = Map.of(
            "north_up", List.of("east_up", "south_up", "west_up", "south_up", "north_up"),
            "east_up", List.of("south_up", "west_up", "north_up", "east_up", "west_up"),
            "up_north", List.of("up_east", "up_south", "up_west", "up_south", "up_north"),
            "down_east", List.of("down_south", "down_west", "down_north", "down_east", "down_west"));
        BlockPos at = helper.absolutePos(POS);
        for (BlockState state : plate.getStateDefinition().getPossibleStates()) {
            List<String> list = wanted.get(state.getValue(RunePlateBlock.ORIENTATION).getSerializedName());
            if (list != null) {
                List<BlockState> got = List.of(state.rotate(helper.getLevel(), at, Rotation.CLOCKWISE_90), state.rotate(helper.getLevel(), at, Rotation.CLOCKWISE_180), state.rotate(helper.getLevel(), at, Rotation.COUNTERCLOCKWISE_90), state.mirror(Mirror.LEFT_RIGHT), state.mirror(Mirror.FRONT_BACK));
                helper.assertTrue(got.stream().map(s -> s.getValue(RunePlateBlock.ORIENTATION).getSerializedName()).toList().equals(list), state + " became " + got + ", wanted " + list);
                helper.assertTrue(got.stream().allMatch(s -> s.getValue(RunePlateBlock.SIGN) == state.getValue(RunePlateBlock.SIGN) && s.getValue(RunePlateBlock.LIT) == state.getValue(RunePlateBlock.LIT)), state + " must keep its sign and its light");
            }
        }
        helper.setBlock(POS, plate);
        for (RunePlateBlock.Sign sign : RunePlateBlock.Sign.values()) {
            helper.assertTrue(helper.getBlockState(POS).getValue(RunePlateBlock.SIGN) == sign, "wanted " + sign + ", got " + helper.getBlockState(POS));
            helper.useBlock(POS, helper.makeMockPlayer(GameType.CREATIVE));
        }
        helper.assertTrue(helper.getBlockState(POS).getValue(RunePlateBlock.SIGN) == RunePlateBlock.Sign.FLAME, "after the last sign comes the first");
        helper.succeed();
    }

    /** Sneaking with an empty hand changes the glow of a rune, for whoever may build here and for nobody else. */
    @GameTest(template = "empty")
    public static void aSneakingPlayerLightsRunes(GameTestHelper helper) {
        BlockState plate = BuildingBlocks.RUNE_PLATE.get().defaultBlockState();
        BlockState inlay = BuildingBlocks.RUNE_INLAY.get().defaultBlockState();
        BlockState line = BuildingBlocks.EMBER_LINE.get().defaultBlockState();
        Map<BlockState, List<BlockState>> wanted = Map.of(
            plate, List.of(plate.setValue(RunePlateBlock.LIT, true), plate),
            inlay, List.of(inlay.setValue(RuneInlayBlock.GLOW, RuneInlayBlock.Glow.LIT), inlay.setValue(RuneInlayBlock.GLOW, RuneInlayBlock.Glow.DARK), inlay),
            BuildingBlocks.GALLERY_WINDOW.get().defaultBlockState(), lights(BuildingBlocks.GALLERY_WINDOW.get().defaultBlockState(), GalleryWindow.Lights.BLUE, GalleryWindow.Lights.AMBER, GalleryWindow.Lights.WHITE),
            named("gallery_window_steep_slope").defaultBlockState(), lights(named("gallery_window_steep_slope").defaultBlockState(), GalleryWindow.Lights.AMBER, GalleryWindow.Lights.WHITE, GalleryWindow.Lights.BLUE),
            BuildingBlocks.CRYSTAL_SPIRE.get().defaultBlockState(), Stream.of(Fitting.Spire.Part.TIP, Fitting.Spire.Part.BASE, Fitting.Spire.Part.SHAFT).map(part -> BuildingBlocks.CRYSTAL_SPIRE.get().defaultBlockState().setValue(Fitting.Spire.PART, part)).toList(),
            line, List.of(line.setValue(RuneInlayBlock.GLOW, RuneInlayBlock.Glow.LIT), line.setValue(RuneInlayBlock.GLOW, RuneInlayBlock.Glow.DARK), line));
        wanted.forEach((first, next) -> {
            helper.setBlock(POS, first);
            Player player = helper.makeMockPlayer(GameType.CREATIVE);
            player.setShiftKeyDown(true);
            for (BlockState state : next) {
                helper.useBlock(POS, player);
                helper.assertTrue(helper.getBlockState(POS).equals(state), "wanted " + state + ", got " + helper.getBlockState(POS));
            }
            player.getAbilities().mayBuild = false;
            helper.useBlock(POS, player);
            helper.assertTrue(helper.getBlockState(POS).equals(first), "a player who may not build must not change " + first);
        });
        helper.setBlock(POS, inlay);
        helper.useBlock(POS, helper.makeMockPlayer(GameType.CREATIVE));
        helper.assertTrue(helper.getBlockState(POS).equals(inlay), "an upright player must not change an inlay");
        helper.succeed();
    }

    /** A small clock looks away from its wall; an empty hand runs it through all 48 quarters of its day, and sneaking skips an hour. */
    @GameTest(template = "empty")
    public static void clocksLookAwayFromTheirWallAndCanBeSet(GameTestHelper helper) {
        ClockFaceBlock clock = BuildingBlocks.CLOCK_FACE.get();
        for (Direction side : Direction.Plane.HORIZONTAL) {
            helper.assertTrue(clickedOn(helper, clock, side).getValue(ClockFaceBlock.FACING) == side, clock + " must look " + side);
        }
        BlockState start = clock.defaultBlockState();
        helper.setBlock(POS, start);
        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        for (int i = 1; i <= 48; i++) {
            helper.useBlock(POS, player);
            BlockState wanted = start.setValue(ClockFaceBlock.HOUR, i / 4 % 12).setValue(ClockFaceBlock.QUARTER, i % 4);
            helper.assertTrue(helper.getBlockState(POS).equals(wanted), "wanted " + wanted + ", got " + helper.getBlockState(POS));
        }
        player.setShiftKeyDown(true);
        helper.useBlock(POS, player);
        BlockState later = start.setValue(ClockFaceBlock.HOUR, 1);
        helper.assertTrue(helper.getBlockState(POS).equals(later), "sneaking must skip an hour, got " + helper.getBlockState(POS));
        player.getAbilities().mayBuild = false;
        helper.useBlock(POS, player);
        helper.assertTrue(helper.getBlockState(POS).equals(later), "a player who may not build must not set a clock");
        helper.succeed();
    }

    /** A net hangs from a wall and lies on a floor; sneaking with an empty hand changes the form, and nobody bumps into it. */
    @GameTest(template = "empty")
    public static void netsHangOrLieAndNeverBlockTheWay(GameTestHelper helper) {
        FishingNetBlock net = BuildingBlocks.FISHING_NET.get();
        helper.assertTrue(clickedOn(helper, net, Direction.UP).getValue(FishingNetBlock.FORM) == FishingNetBlock.Form.HEAP, "on a floor a net is a heap");
        helper.assertTrue(clickedOn(helper, net, Direction.WEST).getValue(FishingNetBlock.FORM) == FishingNetBlock.Form.WALL, "on a wall a net hangs");
        helper.assertTrue(clickedOn(helper, net, Direction.WEST).getValue(FishingNetBlock.FACING) == Direction.WEST, "a net lies against the wall it is put on");
        helper.assertTrue(clickedOn(helper, net, Direction.DOWN).getValue(FishingNetBlock.FORM) == FishingNetBlock.Form.HANGING, "under a ceiling a net hangs free");
        helper.setBlock(POS, net.defaultBlockState());
        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        helper.useBlock(POS, player);
        helper.assertTrue(helper.getBlockState(POS).equals(net.defaultBlockState()), "an upright player must not change a net");
        player.setShiftKeyDown(true);
        for (FishingNetBlock.Form form : List.of(FishingNetBlock.Form.WALL, FishingNetBlock.Form.HANGING, FishingNetBlock.Form.DRAPED, FishingNetBlock.Form.HEAP)) {
            helper.useBlock(POS, player);
            helper.assertTrue(helper.getBlockState(POS).getValue(FishingNetBlock.FORM) == form, "wanted " + form + ", got " + helper.getBlockState(POS));
            helper.assertTrue(helper.getBlockState(POS).getCollisionShape(helper.getLevel(), helper.absolutePos(POS)).isEmpty(), form + " must not block the way");
        }
        helper.succeed();
    }

    /** Put into water, a clock or a net keeps the water; a stream beside it flows round it. */
    @GameTest(template = "empty", timeoutTicks = 60)
    public static void waterWashesNeitherClockNorNetAway(GameTestHelper helper) {
        List<Block> things = List.of(BuildingBlocks.CLOCK_FACE.get(), BuildingBlocks.FISHING_NET.get());
        for (Block thing : things) {
            helper.setBlock(POS, Blocks.WATER);
            BlockState wet = clickedOn(helper, thing, Direction.UP);
            helper.assertTrue(wet.getFluidState().isSource() && !thing.defaultBlockState().getFluidState().isSource(), wet + " must keep its water");
        }
        helper.setBlock(POS, Blocks.AIR);
        BlockPos.betweenClosed(new BlockPos(0, 0, 0), new BlockPos(3, 1, 4)).forEach(at -> helper.setBlock(at, Blocks.STONE));   // a tub, so that no water runs out
        for (int i = 0; i < things.size(); i++) {
            helper.setBlock(new BlockPos(2, 1, 1 + i), things.get(i));
            helper.setBlock(new BlockPos(1, 1, 1 + i), Blocks.WATER);
        }
        helper.runAfterDelay(40, () -> {
            for (int i = 0; i < things.size(); i++) {
                helper.assertBlockPresent(things.get(i), new BlockPos(2, 1, 1 + i));
                helper.setBlock(new BlockPos(1, 1, 1 + i), Blocks.AIR);
            }
            helper.succeed();
        });
    }

    private static BlockState clickedOn(GameTestHelper helper, Block block, Direction side) {
        BlockPos pos = helper.absolutePos(POS);
        return block.getStateForPlacement(new BlockPlaceContext(helper.makeMockPlayer(GameType.CREATIVE), InteractionHand.MAIN_HAND, new ItemStack(block), new BlockHitResult(Vec3.atCenterOf(pos), side, pos, false)));
    }

    private static List<BlockState> lights(BlockState window, GalleryWindow.Lights... colors) {
        return Stream.of(colors).map(color -> window.setValue(GalleryWindow.LIGHTS, color)).toList();
    }

    private static BlockState slope(Block block, Direction facing, DoubleBlockHalf half) {
        return block.defaultBlockState().setValue(SlopeBlock.FACING, facing).setValue(SlopeBlock.HALF, half);
    }

    /** On plain blocks a slope turns as stairs do; on a slope it carries the slant on, whichever way the player looks. */
    @GameTest(template = "empty")
    public static void slopesTurnLikeStairsAndCarryOnTheirSlant(GameTestHelper helper) {
        BlockPos floor = new BlockPos(2, 1, 2);
        BlockPos above = floor.above();
        Map<Float, Direction> looks = Map.of(180f, Direction.NORTH, -90f, Direction.EAST, 0f, Direction.SOUTH, 90f, Direction.WEST);
        for (Block block : List.of(named("white_ceramic_steep_slope"), named("white_ceramic_shallow_slope"))) {
            boolean steep = block == named("white_ceramic_steep_slope");
            looks.forEach((yaw, facing) -> {
                helper.setBlock(floor, Blocks.STONE);
                BlockState placed = click(helper, block, floor, Direction.UP, new Vec3(0.5, 1, 0.5), yaw);
                helper.assertTrue(placed.equals(slope(block, facing, DoubleBlockHalf.LOWER)), "on a floor looking " + facing + ", got " + placed);
                Direction onward = steep ? Direction.UP : facing;
                placed = click(helper, block, above, onward, new Vec3(0.5, 0.5, 0.5), NORTHWARD);
                helper.assertTrue(placed.equals(slope(block, facing, DoubleBlockHalf.UPPER)), "the upper half must carry on towards " + onward + ", got " + placed);
                Direction side = facing.getClockWise();
                placed = click(helper, block, above, side, new Vec3(0.5, 0.9, 0.5), NORTHWARD);
                helper.assertTrue(placed.equals(slope(block, facing, DoubleBlockHalf.LOWER)), "beside a lower half comes a lower half, got " + placed);
                helper.setBlock(above.relative(side), Blocks.AIR);
                helper.setBlock(above, Blocks.AIR);
                placed = click(helper, block, above.relative(onward), onward.getOpposite(), new Vec3(0.5, 0.5, 0.5), NORTHWARD);
                helper.assertTrue(placed.equals(slope(block, facing, DoubleBlockHalf.LOWER)), "before an upper half comes the lower half, got " + placed);
                helper.setBlock(above.relative(onward), Blocks.AIR);
                helper.setBlock(above, Blocks.AIR);
                Direction near = facing.getOpposite();   // the side of the floor block the player sees
                for (boolean high : new boolean[] {false, true}) {
                    placed = click(helper, block, floor, near, new Vec3(0.5 + 0.5 * near.getStepX(), high ? 0.8 : 0.2, 0.5 + 0.5 * near.getStepZ()), yaw);
                    helper.assertTrue(placed.equals(slope(block, facing, high ? DoubleBlockHalf.UPPER : DoubleBlockHalf.LOWER)), "against a wall, high " + high + ", got " + placed);
                    helper.setBlock(floor.relative(near), Blocks.AIR);
                }
            });
        }
        Block window = named("gallery_window_steep_slope");
        BlockState low = click(helper, window, floor, Direction.UP, new Vec3(0.5, 1, 0.5), NORTHWARD);
        BlockState high = click(helper, window, above, Direction.UP, new Vec3(0.5, 0.5, 0.5), NORTHWARD);
        helper.assertTrue(low.getValue(GalleryWindow.LIGHTS) == GalleryWindow.Lights.BLUE && high.getValue(GalleryWindow.LIGHTS) == GalleryWindow.Lights.WHITE, "blue below and white above, got " + low + " and " + high);
        helper.succeed();
    }

    /**
     * A slope stops bodies along its slant and hides of its neighbours only what it covers: its cover stays within the
     * slant, and the two halves meet without a gap.
     */
    @GameTest(template = "empty")
    public static void slopesFillAndHideWhatTheyShow(GameTestHelper helper) {
        BlockPos pos = helper.absolutePos(POS);
        BlockGetter level = helper.getLevel();
        for (Block block : List.of(named("white_ceramic_steep_slope"), named("white_ceramic_shallow_slope"))) {
            boolean steep = block == named("white_ceramic_steep_slope");
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                Direction back = state.getValue(SlopeBlock.FACING);
                boolean upper = state.getValue(SlopeBlock.HALF) == DoubleBlockHalf.UPPER;
                VoxelShape body = state.getCollisionShape(level, pos);
                VoxelShape cover = state.getOcclusionShape(level, pos);
                for (int i = 0; i < 16; i++) {
                    for (int j = 0; j < 16; j++) {
                        double depth = (i + 0.5) / 16, height = (j + 0.5) / 16;
                        Vec3 at = new Vec3(0.5 + (0.5 - depth) * back.getStepX(), height, 0.5 + (0.5 - depth) * back.getStepZ());
                        double inside = steep ? (upper ? 0.5 : 1) - height / 2 - depth : (upper ? 1 : 0.5) - depth / 2 - height;   // distance to the slant along its short way
                        boolean solid = holds(body, at);
                        helper.assertTrue(Math.abs(inside) < 0.07 || solid == inside > 0, state + ": body at depth " + depth + ", height " + height + " is " + solid);
                        boolean hides = holds(cover, at);
                        helper.assertTrue(hides ? inside > -0.01 : inside < 0.07, state + ": cover at depth " + depth + ", height " + height + " is " + hides);
                    }
                }
                helper.assertTrue(state.useShapeForLightOcclusion(), state + " must stop light by its shape, not as a whole block or not at all");
                helper.assertTrue(Block.isFaceFull(cover, back) == (steep || upper) && Block.isFaceFull(cover, Direction.DOWN) == !(steep && upper), state + " must close its full sides to light");
                BlockState other = state.setValue(SlopeBlock.HALF, state.getValue(SlopeBlock.HALF).getOtherHalf());
                Direction onward = steep ? Direction.UP : back;
                if (!upper) {
                    helper.assertTrue(!Shapes.joinIsNotEmpty(cover.getFaceShape(onward), other.getOcclusionShape(level, pos).getFaceShape(onward.getOpposite()), BooleanOp.NOT_SAME), state + " and its upper half must meet exactly");
                }
                helper.assertTrue(state.getFluidState().isSource() == state.getValue(SlopeBlock.WATERLOGGED), state + " and its water");
            }
        }
        helper.succeed();
    }

    /** The slope of 45 degrees turns as stairs do, carries on beside its like and fills what it shows. */
    @GameTest(template = "empty")
    public static void evenSlopesAreHalfABlockAndCarryOn(GameTestHelper helper) {
        Block block = named("dark_iron_slope");
        BlockPos floor = new BlockPos(2, 1, 2), above = floor.above(), pos = helper.absolutePos(above);
        BlockGetter level = helper.getLevel();
        Map.of(180f, Direction.NORTH, -90f, Direction.EAST, 0f, Direction.SOUTH, 90f, Direction.WEST).forEach((yaw, facing) -> {
            for (Half half : Half.values()) {
                BlockState state = block.defaultBlockState().setValue(EvenSlopeBlock.FACING, facing).setValue(EvenSlopeBlock.HALF, half);
                boolean top = half == Half.TOP;
                helper.setBlock(floor, Blocks.STONE);
                Direction near = facing.getOpposite();
                BlockState placed = click(helper, block, floor, near, new Vec3(0.5 + 0.5 * near.getStepX(), top ? 0.8 : 0.2, 0.5 + 0.5 * near.getStepZ()), yaw);
                helper.assertTrue(placed.equals(state), "against a wall looking " + facing + ", got " + placed);
                helper.setBlock(floor.relative(near), Blocks.AIR);
                helper.setBlock(above, state);
                for (boolean right : new boolean[] {true, false}) {
                    Direction side = right ? facing.getClockWise() : facing.getCounterClockWise();
                    placed = click(helper, block, above, side, new Vec3(0.5, top ? 0.1 : 0.9, 0.5), yaw + 90);
                    helper.assertTrue(placed.equals(state), "beside " + state + " comes the same, got " + placed);
                    helper.setBlock(above.relative(side), Blocks.AIR);
                }
                VoxelShape body = state.getCollisionShape(level, pos), cover = state.getOcclusionShape(level, pos);
                for (int i = 0; i < 256; i++) {
                    double depth = (i % 16 + 0.5) / 16, height = (i / 16 + 0.5) / 16, inside = 1 - depth - (top ? 1 - height : height);
                    Vec3 at = new Vec3(0.5 + (0.5 - depth) * facing.getStepX(), height, 0.5 + (0.5 - depth) * facing.getStepZ());
                    helper.assertTrue(Math.abs(inside) < 0.14 || holds(body, at) == inside > 0, state + ": body at depth " + depth + ", height " + height);
                    helper.assertTrue(holds(cover, at) ? inside > -0.01 : inside < 0.14, state + ": cover at depth " + depth + ", height " + height);
                }
                for (Direction side : Direction.values()) {
                    helper.assertTrue(Block.isFaceFull(cover, side) == (side == facing || side == (top ? Direction.UP : Direction.DOWN)), state + " closes two sides whole, and not or but " + side);
                }
                helper.assertFalse(Block.isFaceFull(cover, EvenSlopeBlock.slant(state)), state + " lies open before its slant");
                helper.setBlock(above, Blocks.AIR);
            }
        });
        helper.succeed();
    }

    /** The upright wedge goes into the corner of its two walls, lets nothing through them, and stays the same body after any turn and mirror. */
    @GameTest(template = "empty")
    public static void wedgesFillTheNotchesOfADiagonalWall(GameTestHelper helper) {
        BlockPos floor = new BlockPos(2, 1, 2), above = floor.above(), pos = helper.absolutePos(above);
        BlockGetter level = helper.getLevel();
        for (String name : List.of("dark_iron_wedge", "dark_bronze_wedge", "hewn_stone_wedge", "dark_hewn_stone_wedge")) {
            Block block = named(name);
            Map.of(180f, Direction.NORTH, -90f, Direction.EAST, 0f, Direction.SOUTH, 90f, Direction.WEST).forEach((yaw, facing) -> {
                Direction other = facing.getClockWise();
                BlockState state = block.defaultBlockState().setValue(WedgeBlock.FACING, facing);
                helper.setBlock(floor, Blocks.STONE);
                BlockState placed = click(helper, block, floor, Direction.UP, new Vec3(0.5, 1, 0.5), yaw + 45);
                helper.assertTrue(placed.equals(state), "in the open it turns its long side to the player: " + state + ", got " + placed);
                helper.setBlock(above, Blocks.AIR);
                helper.setBlock(above.relative(facing), Blocks.STONE);
                helper.setBlock(above.relative(other), Blocks.STONE);
                placed = click(helper, block, floor, Direction.UP, new Vec3(0.5, 1, 0.5), yaw + 225);
                helper.assertTrue(placed.equals(state), "it goes into the corner of two walls: " + state + ", got " + placed);
                for (BlockPos cell : List.of(above, above.relative(facing), above.relative(other))) {
                    helper.setBlock(cell, Blocks.AIR);
                }
                for (WedgeBlock.Part part : WedgeBlock.Part.values()) {
                    BlockState cut = state.setValue(WedgeBlock.HALF, part);
                    VoxelShape body = cut.getCollisionShape(level, pos), cover = cut.getOcclusionShape(level, pos);
                    for (int i = 0; i < 512; i++) {
                        double x = (i % 16 + 0.5) / 16 - 0.5, z = (i / 16 % 16 + 0.5) / 16 - 0.5, y = i < 256 ? 0.25 : 0.75;
                        double inside = x * (facing.getStepX() + other.getStepX()) + z * (facing.getStepZ() + other.getStepZ());
                        boolean high = part == WedgeBlock.Part.FULL || part == WedgeBlock.Part.LOWER == y < 0.5;
                        Vec3 at = new Vec3(x + 0.5, y, z + 0.5);
                        helper.assertTrue(high && Math.abs(inside) < 0.14 || holds(body, at) == (high && inside > 0), cut + ": body at " + at);
                        helper.assertTrue(holds(cover, at) ? high && inside > -0.01 : !high || inside < 0.14, cut + ": cover at " + at);
                    }
                    for (Direction side : Direction.values()) {
                        helper.assertTrue(Block.isFaceFull(cover, side) == (part == WedgeBlock.Part.FULL && (side == facing || side == other)), cut + " closes its two walls whole, and not or but " + side);
                        helper.assertTrue(cut.isFaceSturdy(level, pos, side) == (part == WedgeBlock.Part.FULL && (side == facing || side == other)), cut + " holds what stands against its two walls, and not or but " + side);
                    }
                }
                turnsLikeItsWalls(helper, state);
            });
        }
        helper.succeed();
    }

    /** Clear glass from corner to corner goes on where the next pane of a diagonal wall stands, from both sides alike. */
    @GameTest(template = "empty")
    public static void uprightPanesFormOneDiagonalWindow(GameTestHelper helper) {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            BlockState state = named("clearglass_upright_diagonal").defaultBlockState().setValue(UprightPaneBlock.FACING, facing);
            Vec3i wall = facing.getNormal().offset(facing.getClockWise().getNormal());
            for (Direction right : Direction.Plane.HORIZONTAL) {
                BlockPos next = UprightPaneBlock.beside(state, BlockPos.ZERO, right);
                helper.assertTrue(next.distManhattan(BlockPos.ZERO) == 2 && next.getX() * wall.getX() + next.getZ() * wall.getZ() == 0, state + " goes on along its own line, not to " + next);
                helper.assertTrue(next.getX() * right.getStepX() + next.getZ() * right.getStepZ() == 1, state + " goes on to the " + right + ", not to " + next);
                helper.assertTrue(UprightPaneBlock.beside(state, next, right.getOpposite()).equals(BlockPos.ZERO), state + " comes back from " + next);
            }
            for (Direction other : Direction.Plane.HORIZONTAL) {
                helper.assertTrue(UprightPaneBlock.joins(state, state.setValue(UprightPaneBlock.FACING, other)) == (other.getAxis() == facing.getAxis()), state + " beside one facing " + other);
            }
            turnsLikeItsWalls(helper, state);
        }
        helper.succeed();
    }

    /** The two walls of a wedge, the one it faces and the next one clockwise, are the same two after a turn or in a mirror. */
    private static void turnsLikeItsWalls(GameTestHelper helper, BlockState state) {
        Direction facing = state.getValue(WedgeBlock.FACING);
        Set<Direction> walls = Set.of(facing, facing.getClockWise());
        for (Rotation rotation : Rotation.values()) {
            Direction now = state.rotate(helper.getLevel(), BlockPos.ZERO, rotation).getValue(WedgeBlock.FACING);
            helper.assertTrue(walls.stream().map(rotation::rotate).collect(Collectors.toSet()).equals(Set.of(now, now.getClockWise())), state + " after " + rotation);
        }
        for (Mirror mirror : Mirror.values()) {
            Direction now = state.mirror(mirror).getValue(WedgeBlock.FACING);
            helper.assertTrue(walls.stream().map(mirror::mirror).collect(Collectors.toSet()).equals(Set.of(now, now.getClockWise())), state + " in a mirror " + mirror);
        }
    }

    private static boolean holds(VoxelShape shape, Vec3 at) {
        return shape.toAabbs().stream().anyMatch(box -> box.contains(at));
    }

    /** A stream keeps both cooled sides and its core at any width, and counts only its own row. */
    @GameTest(template = "empty")
    public static void aStreamFindsItsLanes(GameTestHelper helper) {
        Map<Integer, List<Integer>> wanted = Map.of(
            1, List.of(0), 2, List.of(0, 7), 3, List.of(0, 4, 7), 7, List.of(0, 1, 3, 4, 5, 6, 7), 8, List.of(0, 1, 2, 3, 4, 5, 6, 7),
            12, List.of(0, 1, 6, 7, 8, 9, 10, 11, 12, 13, 18, 19), 14, List.of(0, 1, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 18, 19));
        wanted.forEach((width, lanes) -> {
            List<Integer> got = IntStream.range(0, width).mapToObj(i -> ForgeStreamBlock.lane(i, width - 1 - i, i).number()).toList();
            helper.assertTrue(got.equals(lanes), width + " wide: wanted " + lanes + ", got " + got);
        });
        BlockState south = BuildingBlocks.FORGE_LAVA_STREAM.get().defaultBlockState().setValue(ForgeStreamBlock.FACING, Direction.SOUTH);
        for (int x = 1; x <= 3; x++) {
            helper.setBlock(new BlockPos(x, 2, 2), south);
        }
        helper.setBlock(new BlockPos(4, 2, 2), south.setValue(ForgeStreamBlock.FACING, Direction.EAST));
        helper.setBlock(new BlockPos(0, 3, 2), south);
        for (int x = 1; x <= 3; x++) {
            BlockPos at = helper.absolutePos(new BlockPos(x, 2, 2));
            int lane = ForgeStreamBlock.lane(helper.getLevel(), at, south).number();
            helper.assertTrue(lane == List.of(0, 4, 7).get(x - 1), "three wide, block " + x + " from the west has lane " + lane);
        }
        helper.succeed();
    }

    /** Real rows about as wide as the widest picture, where one edge is out of sight from the other: every lane once and in order, wherever the row begins. */
    @GameTest(template = "empty", batch = "broad_streams")
    public static void aBroadStreamRepeatsNoLane(GameTestHelper helper) {
        BlockPos sky = helper.absolutePos(new BlockPos(0, 60, 0));
        int lanes = ForgeStreamBlock.Picture.RUN.lanes;
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            BlockState stream = BuildingBlocks.FORGE_LAVA_STREAM.get().defaultBlockState().setValue(ForgeStreamBlock.FACING, facing);
            Direction right = ForgeStreamBlock.across(facing);
            for (int start : new int[] {0, 1, 7}) {
                for (int width : new int[] {lanes - 1, lanes, lanes + 1}) {
                    BlockPos first = sky.relative(right, start);
                    BlockPos.betweenClosed(first, first.relative(right, width - 1)).forEach(p -> helper.getLevel().setBlock(p, stream, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE));
                    List<Integer> got = IntStream.range(0, width).mapToObj(i -> ForgeStreamBlock.lane(helper.getLevel(), first.relative(right, i), stream).number()).toList();
                    String what = width + " wide, flowing " + facing + " from " + start + ": " + got;
                    helper.assertTrue(got.subList(0, 2).equals(List.of(0, 1)) && got.subList(width - 2, width).equals(List.of(lanes - 2, lanes - 1)), what);
                    helper.assertTrue(width > lanes || got.stream().sorted().distinct().toList().equals(got), what);
                    helper.assertTrue(width != lanes || got.equals(IntStream.range(0, lanes).boxed().toList()), what);
                    BlockPos.betweenClosed(first, first.relative(right, width - 1)).forEach(p -> helper.getLevel().setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE));
                }
            }
        }
        helper.succeed();
    }

    /** Forge lava burns who walks on it as magma does, until it has set; sneaking protects. */
    @GameTest(template = "empty")
    public static void forgeLavaBurnsUntilItHasSet(GameTestHelper helper) {
        BlockPos pos = helper.absolutePos(POS);
        for (ForgeLavaBlock.Crust crust : ForgeLavaBlock.Crust.values()) {
            for (boolean careful : new boolean[] {false, true}) {
                Player player = helper.makeMockPlayer(GameType.SURVIVAL);
                player.setShiftKeyDown(careful);
                BlockState state = BuildingBlocks.FORGE_LAVA.get().defaultBlockState().setValue(ForgeLavaBlock.CRUST, crust);
                float before = player.getHealth();
                state.getBlock().stepOn(helper.getLevel(), pos, state, player);
                boolean burnt = player.getHealth() < before;
                helper.assertTrue(burnt == (crust != ForgeLavaBlock.Crust.SET && !careful), state + ", careful " + careful + ": burnt " + burnt);
            }
        }
        helper.succeed();
    }

    /** Chalk and boards look away from the wall they are put on. A kettle stands on what is below it, also on a slab or a pipe. */
    @GameTest(template = "empty")
    public static void signsOfWorkFindTheirPlace(GameTestHelper helper) {
        BlockPos middle = new BlockPos(2, 2, 2);
        helper.setBlock(middle, Blocks.STONE);
        for (Block block : List.of(BuildingBlocks.CHALK_MARKS.get(), BuildingBlocks.TOOL_BOARD.get(), BuildingBlocks.WOOD_CARVING.get(), BuildingBlocks.CREW_CLOTH.get())) {
            for (Direction face : Direction.Plane.HORIZONTAL) {
                BlockState state = click(helper, block, middle, face, new Vec3(0.5, 0.5, 0.5).add(Vec3.atLowerCornerOf(face.getNormal()).scale(0.5)), NORTHWARD);
                helper.assertTrue(state.getValue(BlockStateProperties.FACING) == face, block + " on the " + face + " side: " + state);
                BlockPos at = helper.absolutePos(middle.relative(face));
                VoxelShape shape = state.getShape(helper.getLevel(), at);
                double gap = face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? shape.min(face.getAxis()) : 1 - shape.max(face.getAxis());
                helper.assertTrue(gap == 0 && shape.max(face.getAxis()) - shape.min(face.getAxis()) < 0.3 && state.getCollisionShape(helper.getLevel(), at).isEmpty(), state + " must lie flat on its wall and stop nobody: " + shape);
                helper.setBlock(middle.relative(face), Blocks.AIR);
            }
        }
        Map<BlockState, Integer> floors = Map.of(Blocks.STONE.defaultBlockState(), 0, Blocks.STONE_SLAB.defaultBlockState(), 2, Blocks.DAYLIGHT_DETECTOR.defaultBlockState(), 2, Blocks.CAMPFIRE.defaultBlockState(), 2, Blocks.STONECUTTER.defaultBlockState(), 2, Blocks.ENCHANTING_TABLE.defaultBlockState(), 1);
        floors.forEach((floor, sunk) -> {
            helper.setBlock(middle, floor);
            BlockState state = click(helper, BuildingBlocks.KETTLE.get(), middle, Direction.UP, new Vec3(0.5, 0.5, 0.5), NORTHWARD);
            helper.assertTrue(state.getValue(StandingBlock.SUNK).equals(sunk) && state.getValue(StandingBlock.FACING) == Direction.SOUTH, "a kettle on " + floor + ": " + state);
            helper.setBlock(middle.above(), Blocks.AIR);
        });
        helper.setBlock(middle, Blocks.AIR);
        helper.succeed();
    }

    /** State by state the game's chain, along every axis and under water, but as wide as its links. */
    @GameTest(template = "empty")
    public static void theChainsOfThePeoplesAreChains(GameTestHelper helper) {
        Map<Block, Integer> chains = Map.of(BuildingBlocks.DARK_IRON_CHAIN.get(), 9, BuildingBlocks.STUDDED_STEEL_CHAIN.get(), 9, BuildingBlocks.PEARL_CHAIN.get(), 5, BuildingBlocks.CRYSTAL_CHAIN.get(), 4);
        BlockPos middle = new BlockPos(2, 2, 2), at = helper.absolutePos(middle);
        chains.forEach((chain, width) -> {
            helper.assertTrue(chain.getStateDefinition().getProperties().equals(Blocks.CHAIN.getStateDefinition().getProperties()), "its states differ from a chain's");
            for (Direction.Axis axis : Direction.Axis.values()) {
                for (boolean wet : new boolean[] {false, true}) {
                    BlockState state = chain.defaultBlockState().setValue(BlockStateProperties.AXIS, axis).setValue(BlockStateProperties.WATERLOGGED, wet), thin = Blocks.CHAIN.withPropertiesOf(state);
                    helper.getLevel().setBlock(at, state, Block.UPDATE_CLIENTS);
                    helper.assertTrue(helper.getBlockState(middle) == state && state.getFluidState().equals(thin.getFluidState()) && state.getSoundType() == thin.getSoundType() && state.isSolid() == thin.isSolid(), state + " is not as " + thin);
                    AABB box = state.getShape(helper.getLevel(), at).bounds();
                    for (Direction.Axis way : Direction.Axis.values()) {
                        helper.assertTrue(box.min(way) == (way == axis ? 0 : (8 - width / 2.0) / 16) && box.max(way) == (way == axis ? 1 : (8 + width / 2.0) / 16), state + " fills " + box);
                    }
                    helper.getLevel().setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        });
        helper.succeed();
    }

    /** Both are state by state the same as the game's ladder, one climbs them, and they fall with the wall they hang on. */
    @GameTest(template = "empty")
    public static void ourLaddersAreLadders(GameTestHelper helper) {
        for (Block ladder : List.of(BuildingBlocks.DARK_IRON_LADDER.get(), BuildingBlocks.PEARL_LADDER.get())) {
            hangsAndClimbsLikeTheGames(helper, ladder);
        }
        helper.succeed();
    }

    private static void hangsAndClimbsLikeTheGames(GameTestHelper helper, Block ladder) {
        helper.assertTrue(ladder.getStateDefinition().getProperties().equals(Blocks.LADDER.getStateDefinition().getProperties()), "its states differ from a ladder's");
        BlockPos middle = new BlockPos(2, 2, 2), at = helper.absolutePos(middle);
        ServerLevel level = helper.getLevel();
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            BlockPos wall = middle.relative(facing.getOpposite());
            helper.setBlock(wall, Blocks.STONE);
            BlockState state = ladder.defaultBlockState().setValue(LadderBlock.FACING, facing), wood = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, facing);
            helper.setBlock(middle, state);
            helper.assertTrue(state.getShape(level, at).equals(wood.getShape(level, at)) && state.getCollisionShape(level, at).equals(wood.getCollisionShape(level, at)), "its body differs from a ladder's towards the " + facing);
            helper.assertTrue(state.isLadder(level, at, helper.makeMockPlayer(GameType.SURVIVAL)), "nobody can climb it");
            helper.setBlock(wall, Blocks.AIR);
            helper.assertTrue(helper.getBlockState(middle).isAir(), "without its wall there stands " + helper.getBlockState(middle));
        }
    }

    /** A click with another mug adds it, up to three; then the space is full. They stand on a slab like the kettle. */
    @GameTest(template = "empty")
    public static void mugsGatherOnATable(GameTestHelper helper) {
        BlockPos table = new BlockPos(2, 1, 2);
        Block mugs = BuildingBlocks.MUGS.get();
        helper.setBlock(table, Blocks.STONE_SLAB);
        BlockState first = click(helper, mugs, table, Direction.UP, new Vec3(0.5, 0.5, 0.5), NORTHWARD);
        helper.assertTrue(first.getValue(MugsBlock.MUGS) == 1 && first.getValue(StandingBlock.SUNK) == 2, "the first mug: " + first);
        for (int count = 2; count <= MugsBlock.MOST; count++) {
            BlockState more = click(helper, mugs, table.above(), Direction.UP, new Vec3(0.5, 0, 0.5), 0);   // from the other side of the table
            helper.assertTrue(more == first.setValue(MugsBlock.MUGS, count), count + " mugs: " + more);
        }
        click(helper, mugs, table.above(), Direction.UP, new Vec3(0.5, 0, 0.5), NORTHWARD);
        helper.assertTrue(helper.getBlockState(table.above()) == first.setValue(MugsBlock.MUGS, MugsBlock.MOST), "a fourth mug must leave the three alone: " + helper.getBlockState(table.above()));
        helper.assertTrue(helper.getBlockState(table.above(2)).is(mugs), "a fourth mug goes into the next space");
        helper.setBlock(table.above(2), Blocks.AIR);
        helper.setBlock(table.above(), Blocks.AIR);
        helper.setBlock(table, Blocks.AIR);
        helper.succeed();
    }

    /** Only a sneaking player with an empty hand picks another carving. */
    @GameTest(template = "empty")
    public static void carvingsArePickedByHand(GameTestHelper helper) {
        helper.setBlock(POS, BuildingBlocks.WOOD_CARVING.get());
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        BlockPos pos = helper.absolutePos(POS);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.NORTH, pos, false);
        for (WoodCarvingBlock.Carving wanted : List.of(WoodCarvingBlock.Carving.SHIP, WoodCarvingBlock.Carving.TALLY, WoodCarvingBlock.Carving.NAMES, WoodCarvingBlock.Carving.SHIP)) {
            helper.assertTrue(helper.getBlockState(POS).getValue(WoodCarvingBlock.CARVING) == wanted, "wanted " + wanted + ", got " + helper.getBlockState(POS));
            player.setShiftKeyDown(false);
            helper.getBlockState(POS).useWithoutItem(helper.getLevel(), player, hit);
            helper.assertTrue(helper.getBlockState(POS).getValue(WoodCarvingBlock.CARVING) == wanted, "a plain click must change nothing");
            player.setShiftKeyDown(true);
            helper.getBlockState(POS).useWithoutItem(helper.getLevel(), player, hit);
        }
        helper.setBlock(POS, Blocks.AIR);
        helper.succeed();
    }

    /** Fittings point away from the surface they are clicked onto. */
    @GameTest(template = "empty")
    public static void fittingsPointAwayFromTheirSurface(GameTestHelper helper) {
        BlockPos middle = new BlockPos(2, 2, 2);
        helper.setBlock(middle, Blocks.STONE);
        for (Direction face : Direction.values()) {
            Vec3 at = Vec3.atLowerCornerOf(face.getNormal()).scale(0.5).add(0.5, 0.5, 0.5);
            BlockState crystal = click(helper, BuildingBlocks.CUT_CRYSTAL.get(), middle, face, at, NORTHWARD);
            helper.setBlock(middle.relative(face), Blocks.AIR);
            BlockState barrel = click(helper, BuildingBlocks.CERAMIC_BARREL.get(), middle, face, at, NORTHWARD);
            helper.setBlock(middle.relative(face), Blocks.AIR);
            BlockState hinge = click(helper, BuildingBlocks.PETAL_HINGE.get(), middle, face, at, NORTHWARD);
            helper.setBlock(middle.relative(face), Blocks.AIR);
            BlockState spire = click(helper, BuildingBlocks.CRYSTAL_SPIRE.get(), middle, face, at, NORTHWARD);
            helper.assertTrue(spire.getValue(BlockStateProperties.FACING) == face, "on the " + face + " side: " + spire);
            helper.setBlock(middle.relative(face), Blocks.AIR);
            for (Direction end : new Direction[] {face, face.getOpposite()}) {   // carried on at its head, and at its foot
                BlockPos piece = middle.above(2);
                helper.setBlock(piece, spire);
                BlockState next = click(helper, BuildingBlocks.CRYSTAL_SPIRE.get(), piece, end, at, NORTHWARD);
                helper.assertTrue(next.getValue(BlockStateProperties.FACING) == face, "a spire pointing " + face + ", carried on at its " + end + " end: " + next);
                helper.setBlock(piece.relative(end), Blocks.AIR);
                helper.setBlock(piece, Blocks.AIR);
            }
            helper.assertTrue(crystal.getValue(BlockStateProperties.FACING) == face && barrel.getValue(BlockStateProperties.FACING) == face && hinge.getValue(Fitting.Hinge.AXIS) == face.getAxis(), "on the " + face + " side: " + crystal + ", " + barrel + ", " + hinge);
        }
        helper.succeed();
    }

    /** Pieces of a crystal blade choose their part by what stands above and below them, as they come and go, and a blade goes on the way it began. */
    @GameTest(template = "empty")
    public static void bladesGrowAndShrink(GameTestHelper helper) {
        BlockPos floor = new BlockPos(2, 0, 2);
        helper.setBlock(floor, Blocks.STONE);
        Block blade = BuildingBlocks.CRYSTAL_BLADE.get();
        List<List<Fitting.Blade.Part>> wanted = List.of(
            List.of(Fitting.Blade.Part.BUD),
            List.of(Fitting.Blade.Part.FOOT, Fitting.Blade.Part.TIP),
            List.of(Fitting.Blade.Part.FOOT, Fitting.Blade.Part.SHOULDER, Fitting.Blade.Part.TIP),
            List.of(Fitting.Blade.Part.FOOT, Fitting.Blade.Part.SHAFT, Fitting.Blade.Part.SHOULDER, Fitting.Blade.Part.TIP));
        for (int high = 1; high <= wanted.size(); high++) {   // the first is set by a player who looks to the north-east, the others by one who looks elsewhere
            click(helper, blade, floor.above(high - 1), Direction.UP, new Vec3(0.5, 1, 0.5), high == 1 ? -135 : 20);
            blade(helper, floor, wanted.get(high - 1));
        }
        helper.setBlock(floor.above(4), Blocks.AIR);
        blade(helper, floor, wanted.get(2));
        BlockState shoulder = helper.getBlockState(floor.above(2));
        for (Mirror mirror : Mirror.values()) {
            for (Rotation rotation : Rotation.values()) {
                BlockState there = shoulder.rotate(rotation).mirror(mirror), back = there.mirror(mirror);
                helper.assertTrue(back.equals(shoulder.rotate(rotation)), "mirrored twice by " + mirror + ": " + back);
            }
        }
        BlockState west = shoulder.mirror(Mirror.FRONT_BACK);
        helper.assertTrue(west.getValue(Fitting.Blade.FACING) == Direction.WEST && west.getValue(Fitting.Blade.TURNED), "north-east in a mirror is north-west, got " + west);
        helper.succeed();
    }

    private static void blade(GameTestHelper helper, BlockPos floor, List<Fitting.Blade.Part> parts) {
        for (int i = 0; i < parts.size(); i++) {
            BlockState state = helper.getBlockState(floor.above(i + 1));
            helper.assertTrue(state.is(BuildingBlocks.CRYSTAL_BLADE.get()) && state.getValue(Fitting.Blade.PART) == parts.get(i) && state.getValue(Fitting.Blade.FACING) == Direction.NORTH && state.getValue(Fitting.Blade.TURNED),
                "piece " + i + " of " + parts + " to the north-east, got " + state);
        }
    }

    /** A body stands on every piece of something round just as high as it is drawn, whichever way it is turned or mirrored; on floor over the water one pixel higher. */
    @GameTest(template = "empty")
    public static void roundThingsAreAsHighAsTheyAreDrawn(GameTestHelper helper) {
        for (Fitting.Round block : List.of(BuildingBlocks.ROUND_RIM.get(), BuildingBlocks.ROUND_STEPS.get(), BuildingBlocks.ROUND_FOOT.get())) {
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                List<Vec3> drawn = corners(BuiltInRegistries.BLOCK.getKey(block).getPath() + "_" + state.getValue(block.part()) + (state.getValue(Fitting.Round.MIRRORED) ? "_mirrored" : ""));
                BlockState north = state.setValue(Fitting.Round.FACING, Direction.NORTH), east = north.rotate(Rotation.CLOCKWISE_90);
                helper.assertTrue(east.getValue(Fitting.Round.FACING) == Direction.EAST, north + " turned to " + east);
                for (int i = 0; i < 16; i++) {
                    double x = (i % 4 + 0.5) / 4, z = (i / 4 + 0.5) / 4, top = -1;
                    for (int face = 0; face < drawn.size(); face += 4) {
                        List<Vec3> four = drawn.subList(face, face + 4);
                        double y = four.getFirst().y;
                        if (four.stream().allMatch(p -> p.y == y) && four.stream().mapToDouble(Vec3::x).min().orElseThrow() < x && four.stream().mapToDouble(Vec3::x).max().orElseThrow() > x
                            && four.stream().mapToDouble(Vec3::z).min().orElseThrow() < z && four.stream().mapToDouble(Vec3::z).max().orElseThrow() > z) {
                            top = Math.max(top, y);
                        }
                    }
                    double high = top < 0 ? 0 : top == 0 ? 1.0 / 16 : top, a = x, b = z;
                    for (Direction way = Direction.NORTH; way != state.getValue(Fitting.Round.FACING); way = way.getClockWise()) {
                        double before = a;
                        a = 1 - b;
                        b = before;
                    }
                    helper.assertTrue(stands(helper, state, a, b) == high, state + " at " + a + ", " + b + ": drawn " + top + ", a body stands at " + stands(helper, state, a, b));
                    helper.assertTrue(stands(helper, state.mirror(Mirror.LEFT_RIGHT), a, 1 - b) == high && stands(helper, state.mirror(Mirror.FRONT_BACK), 1 - a, b) == high, state + " in a mirror at " + a + ", " + b);
                }
            }
        }
        helper.succeed();
    }

    private static double stands(GameTestHelper helper, BlockState state, double x, double z) {
        return state.getCollisionShape(helper.getLevel(), helper.absolutePos(POS)).toAabbs().stream().filter(box -> box.minX < x && box.maxX > x && box.minZ < z && box.maxZ > z).mapToDouble(box -> box.maxY).max().orElse(0);
    }

    /** Corners of the faces of a model, four each. */
    private static List<Vec3> corners(String model) {
        try (InputStream in = NeutronMod.class.getResourceAsStream("/assets/neutron/models/block/" + model + ".obj")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().filter(line -> line.startsWith("v ")).map(line -> line.split(" ")).map(p -> new Vec3(Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[3]))).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The first piece lies behind the pond the player looks at; each piece beside it goes on round the same middle, to both sides. */
    @GameTest(template = "empty")
    public static void aRoundRimGoesOnRoundItsPond(GameTestHelper helper) {
        BlockPos first = new BlockPos(2, 1, 2);
        Block rim = BuildingBlocks.ROUND_RIM.get();
        for (int x = 1; x <= 2; x++) {
            for (int z = 0; z < 5; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        BlockState east = click(helper, rim, first.below(), Direction.UP, new Vec3(0.5, 1, 0.5), 90);
        helper.assertTrue(east.equals(rim.defaultBlockState()), "a player who looks west stands on the east side, got " + east);
        List<BlockState> south = IntStream.rangeClosed(1, 2).mapToObj(i -> click(helper, rim, first.south(i).below(), Direction.UP, new Vec3(0.5, 1, 0.5), 20)).toList();
        List<BlockState> north = IntStream.rangeClosed(1, 2).mapToObj(i -> click(helper, rim, first.north(i).below(), Direction.UP, new Vec3(0.5, 1, 0.5), 20)).toList();
        for (int i = 0; i < 2; i++) {
            helper.assertTrue(south.get(i).equals(east.setValue(BuildingBlocks.ROUND_RIM.get().part(), 2 * i + 1)), "piece " + (2 * i + 1) + " to the south, got " + south.get(i));
        }
        helper.assertTrue(north.get(0).equals(east.mirror(Mirror.LEFT_RIGHT)) && north.get(1).equals(south.get(0).mirror(Mirror.LEFT_RIGHT)), "to the north the same in a mirror, got " + north);
        helper.succeed();
    }

    /** A bearing turns ships' parts about any axis: every fitting then points where its neighbours along it have gone, and keeps all else. An axle looks the same from both ends. */
    @GameTest(template = "empty")
    public static void fittingsTurnAboutEveryAxis(GameTestHelper helper) {
        for (Block block : List.of(BuildingBlocks.CRYSTAL_SPIRE.get(), BuildingBlocks.CUT_CRYSTAL.get(), BuildingBlocks.CERAMIC_BARREL.get(), BuildingBlocks.PETAL_HINGE.get())) {
            for (Direction.Axis axis : Direction.Axis.values()) {
                for (Rotation rotation : Rotation.values()) {
                    StructureTransform transform = new StructureTransform(BlockPos.ZERO, axis, rotation, Mirror.NONE);
                    for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                        boolean axle = state.hasProperty(Fitting.Hinge.AXIS);
                        Direction way = axle ? Direction.fromAxisAndDirection(state.getValue(Fitting.Hinge.AXIS), Direction.AxisDirection.POSITIVE) : state.getValue(BlockStateProperties.FACING);
                        Direction gone = Direction.getNearest(Vec3.atLowerCornerOf(transform.applyWithoutOffset(new BlockPos(way.getNormal()))));
                        BlockState wanted = axle ? state.setValue(Fitting.Hinge.AXIS, gone.getAxis()) : state.setValue(BlockStateProperties.FACING, gone), got = transform.apply(state);
                        helper.assertTrue(got.equals(wanted), state + " turned by " + rotation + " about " + axis + ": wanted " + wanted + ", got " + got);
                        VoxelShape shape = got.getShape(helper.getLevel(), BlockPos.ZERO);
                        double along = shape.max(gone.getAxis()) - shape.min(gone.getAxis()), across = Direction.Axis.VALUES.length;
                        for (Direction.Axis other : Direction.Axis.values()) {
                            across = other == gone.getAxis() ? across : Math.min(across, shape.max(other) - shape.min(other));
                        }
                        helper.assertTrue(along > across, got + " must be longest along " + gone.getAxis() + ", is " + along + " by " + across);
                    }
                }
            }
        }
        helper.succeed();
    }

    /** Four quarter turns, or the same mirror twice, bring every picture back; two quarter turns make a half turn. */
    @GameTest(template = "empty")
    public static void picturesTurnWithTheirShip(GameTestHelper helper) {
        for (Block block : List.of(BuildingBlocks.PETAL_GLASS_VEIN.get(), BuildingBlocks.CRYSTAL_WINDOW.get(), BuildingBlocks.ROUND_RIM.get(), BuildingBlocks.ROUND_STEPS.get(), BuildingBlocks.ROUND_FOOT.get(), BuildingBlocks.RUNE_PLATE.get(), named("white_ceramic_steep_slope"), named("gallery_window_steep_slope"), BuildingBlocks.CRYSTAL_CONDUIT.get(), BuildingBlocks.CRYSTAL_CONDUIT_HALF.get(), BuildingBlocks.GOLD_LINE.get(), BuildingBlocks.GOLD_BORDER.get(), BuildingBlocks.CRYSTAL_SPIRE.get(), BuildingBlocks.CUT_CRYSTAL.get(), BuildingBlocks.CERAMIC_BARREL.get(), BuildingBlocks.PETAL_HINGE.get(), BuildingBlocks.FORGE_LAVA_STREAM.get(), BuildingBlocks.GUN_SHELL.get(), BuildingBlocks.CHALK_MARKS.get(), BuildingBlocks.TOOL_BOARD.get(), BuildingBlocks.KETTLE.get(), BuildingBlocks.MUGS.get(), BuildingBlocks.WOOD_CARVING.get(), BuildingBlocks.CREW_CLOTH.get())) {
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                BlockPos pos = helper.absolutePos(POS);
                BlockState as = state.hasProperty(SurfaceLine.Half.FACE) ? SurfaceLine.Half.proper(state) : state;
                BlockState half = state.rotate(helper.getLevel(), pos, Rotation.CLOCKWISE_90).rotate(helper.getLevel(), pos, Rotation.CLOCKWISE_90);
                helper.assertTrue(half == state.rotate(helper.getLevel(), pos, Rotation.CLOCKWISE_180), state + " after two quarter turns: " + half);
                helper.assertTrue(half.rotate(helper.getLevel(), pos, Rotation.CLOCKWISE_180) == as, state + " does not come back");
                for (Mirror mirror : Mirror.values()) {
                    helper.assertTrue(state.mirror(mirror).mirror(mirror) == as, state + " mirrored twice");
                }
                helper.assertTrue(state.mirror(Mirror.LEFT_RIGHT).mirror(Mirror.FRONT_BACK) == half, state + ": two mirrors make a half turn");
            }
        }
        helper.succeed();
    }

    /** The builder chooses where a seam runs; completing a slab, or pushing cloth with a piston, leaves it there. */
    @GameTest(template = "empty")
    public static void canvasSeamsStayWhereTheyWerePut(GameTestHelper helper) {
        BlockPos floor = new BlockPos(2, 1, 2);
        BlockPos above = floor.above();
        helper.setBlock(floor, Blocks.STONE);
        Block flat = named("red_canvas_seam_slab");
        BlockState slab = click(helper, flat, floor, Direction.UP, new Vec3(0.5, 1, 0.5), NORTHWARD);
        helper.assertTrue(slab.getValue(SeamedCanvas.Slab.AXIS) == Direction.Axis.Z, "a seam must run the way the player looks, got " + slab);
        slab = click(helper, flat, above, Direction.UP, new Vec3(0.5, 0.5, 0.5), -90);
        helper.assertTrue(slab.getValue(SlabBlock.TYPE) == SlabType.DOUBLE && slab.getValue(SeamedCanvas.Slab.AXIS) == Direction.Axis.Z, "completing a slab must keep its seam, got " + slab);

        helper.setBlock(above, Blocks.AIR);
        Block hanging = named("red_canvas_seam_upright_slab");
        BlockState sheet = click(helper, hanging, floor, Direction.UP, new Vec3(0.5, 1, 0.1), NORTHWARD);
        helper.assertTrue(sheet.getValue(SeamedCanvas.UprightSlab.SEAM) == SeamedCanvas.UprightSlab.Seam.UPRIGHT, "placed on a floor, got " + sheet);
        sheet = click(helper, hanging, above, Direction.SOUTH, new Vec3(0.5, 0.5, 0.5), NORTHWARD);
        helper.assertTrue(sheet.getValue(UprightSlabBlock.SIDE) == UprightSlabBlock.Side.DOUBLE && sheet.getValue(SeamedCanvas.UprightSlab.SEAM) == SeamedCanvas.UprightSlab.Seam.UPRIGHT, "completing a sheet must keep its seam, got " + sheet);
        helper.setBlock(above, Blocks.AIR);
        BlockState wetSlab = flat.defaultBlockState().setValue(SeamedCanvas.Slab.AXIS, Direction.Axis.Z).setValue(SlabBlock.WATERLOGGED, true);
        helper.setBlock(above, wetSlab);
        slab = click(helper, flat, above, Direction.UP, new Vec3(0.5, 0.5, 0.5), -90);
        helper.assertTrue(slab.equals(wetSlab.setValue(SlabBlock.TYPE, SlabType.DOUBLE).setValue(SlabBlock.WATERLOGGED, false)), "a slab completed under water must be dry and keep its seam, got " + slab);
        BlockState wetSheet = hanging.defaultBlockState().setValue(SeamedCanvas.UprightSlab.SEAM, SeamedCanvas.UprightSlab.Seam.UPRIGHT).setValue(UprightSlabBlock.WATERLOGGED, true);
        helper.setBlock(above, wetSheet);
        sheet = click(helper, hanging, above, Direction.SOUTH, new Vec3(0.5, 0.5, 0.5), NORTHWARD);
        helper.assertTrue(sheet.equals(wetSheet.setValue(UprightSlabBlock.SIDE, UprightSlabBlock.Side.DOUBLE).setValue(UprightSlabBlock.WATERLOGGED, false)), "a sheet completed under water must be dry and keep its seam, got " + sheet);
        helper.setBlock(above, Blocks.AIR);
        BlockState log = click(helper, BuildingBlocks.RED_CANVAS_SEAM.get(), floor, Direction.EAST, new Vec3(1, 0.5, 0.5), NORTHWARD);
        helper.assertTrue(log.getValue(RotatedPillarBlock.AXIS) == Direction.Axis.X, "a full block follows the clicked face, got " + log);
        helper.setBlock(floor.east(), Blocks.AIR);

        List<BlockState> pushed = List.of(
            BuildingBlocks.RED_CANVAS_SEAM.get().defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Z),
            flat.defaultBlockState().setValue(SeamedCanvas.Slab.AXIS, Direction.Axis.Z),
            hanging.defaultBlockState().setValue(UprightSlabBlock.SIDE, UprightSlabBlock.Side.WEST).setValue(SeamedCanvas.UprightSlab.SEAM, SeamedCanvas.UprightSlab.Seam.UPRIGHT));
        for (int i = 0; i < 3; i++) {
            helper.setBlock(new BlockPos(1, 3, 1 + i), pushed.get(i));
            helper.setBlock(new BlockPos(0, 3, 1 + i), Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST));
            helper.setBlock(new BlockPos(0, 2, 1 + i), Blocks.REDSTONE_BLOCK);
        }
        helper.runAfterDelay(10, () -> {
            for (int i = 0; i < 3; i++) {
                BlockState moved = helper.getBlockState(new BlockPos(2, 3, 1 + i));
                helper.assertTrue(moved.equals(pushed.get(i)), "a piston made " + moved + " of " + pushed.get(i));
            }
            helper.succeed();
        });
    }

    private static Block named(String id) {
        return BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, id));
    }

    /** A window goes on facing as the one it is added to, whichever way the player looks; alone it faces the player. */
    @GameTest(template = "empty")
    public static void crystalWindowsFaceAsTheirNeighbour(GameTestHelper helper) {
        BlockPos floor = new BlockPos(2, 1, 2);
        helper.setBlock(floor, Blocks.STONE);
        Block window = BuildingBlocks.CRYSTAL_WINDOW.get();
        BlockState first = click(helper, window, floor, Direction.UP, new Vec3(0.5, 1, 0.5), NORTHWARD);
        BlockState beside = click(helper, window, floor.above(), Direction.EAST, new Vec3(1, 0.5, 0.5), 90);
        BlockState above = click(helper, window, floor.above(), Direction.UP, new Vec3(0.5, 1, 0.5), -90);
        helper.assertTrue(first.getValue(CrystalWindowBlock.FACING) == Direction.SOUTH && beside.equals(first) && above.equals(first), "wanted three facing south, got " + first + ", " + beside + ", " + above);
        helper.succeed();
    }

    private static JsonObject catalogue() {
        try (InputStream in = NeutronMod.class.getResourceAsStream("/data/neutron/building_blocks.json")) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
