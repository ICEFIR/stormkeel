package dev.projectneutron.neutron.gametest;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.BuildingBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.registries.DeferredBlock;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Every building block in every shape and state, with the data generated for it. */
@GameTestHolder(NeutronMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BuildingBlockGameTests {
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
                helper.assertTrue(state.is(BlockTags.MINEABLE_WITH_PICKAXE) && pickaxe.isCorrectToolForDrops(state), state + " must be mineable with a pickaxe");
                int count = block instanceof SlabBlock && state.getValue(SlabBlock.TYPE) == SlabType.DOUBLE ? 2 : 1;
                List<ItemStack> drops = Block.getDrops(state, helper.getLevel(), helper.absolutePos(POS), null, null, pickaxe);
                helper.assertTrue(
                    drops.size() == 1 && drops.getFirst().is(block.asItem()) && drops.getFirst().getCount() == count,
                    state + " must drop itself x" + count + ", got " + drops
                );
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

    private static <I extends RecipeInput> ItemStack craft(Recipe<I> recipe, I input, ServerLevel level) {
        return recipe.matches(input, level) ? recipe.assemble(input, level.registryAccess()) : ItemStack.EMPTY;
    }

    /** The list also says how a new block looks and how bright each state is; pictures of ships rely on it. */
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

    /** The server sets heat, wing tone and crystal light through plain block states; everything else has one fixed level. */
    @GameTest(template = "empty")
    public static void everyStateGivesItsOwnLight(GameTestHelper helper) {
        Map<String, Integer> steady = Map.of("honeyglass", 8, "honeyglass_pane", 8, "hearth_window", 13, "hearth_window_pane", 13, "blossom_lamp", 15);
        Map<BuildingBlocks.Tone, Integer> tones = Map.of(BuildingBlocks.Tone.CALM, 6, BuildingBlocks.Tone.AMBER, 9, BuildingBlocks.Tone.GOLD, 12);
        for (DeferredBlock<? extends Block> block : BuildingBlocks.all()) {
            for (BlockState state : block.get().getStateDefinition().getPossibleStates()) {
                int wanted = state.hasProperty(BuildingBlocks.HEAT) ? List.of(0, 4, 8, 12).get(state.getValue(BuildingBlocks.HEAT))
                    : state.hasProperty(BuildingBlocks.TONE) ? tones.get(state.getValue(BuildingBlocks.TONE))
                    : state.hasProperty(BuildingBlocks.LIT) ? (state.getValue(BuildingBlocks.LIT) ? 10 : 0)
                    : steady.getOrDefault(block.getId().getPath(), 0);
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
        for (Block block : List.of(BuildingBlocks.HONEYGLASS.get(), BuildingBlocks.PETAL_GLASS.get())) {
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                helper.setBlock(POS, state);
                BlockPos at = helper.absolutePos(POS);
                helper.assertTrue(state.propagatesSkylightDown(helper.getLevel(), at) && state.getLightBlock(helper.getLevel(), at) == 0, state + " must not dim daylight");
            }
        }
        helper.setBlock(POS, Blocks.AIR);
        helper.succeed();
    }

    /** Once light has settled, wing glass has full daylight and its own glow at its foot and its tip. */
    @GameTest(template = "empty")
    public static void wingGlassIsLitFromFootToTip(GameTestHelper helper) {
        List<Block> wings = List.of(BuildingBlocks.PETAL_GLASS_PANEL.get(), BuildingBlocks.PETAL_GLASS.get());
        for (int y = 1; y <= 4; y++) {
            for (int i = 0; i < wings.size(); i++) {
                helper.setBlock(new BlockPos(1 + 2 * i, y, 2), wings.get(i));
            }
        }
        helper.runAfterDelay(40, () -> {
            for (int i = 0; i < wings.size(); i++) {
                for (int y : new int[] {1, 4}) {   // tests beside this one may add light, never take it
                    BlockPos front = helper.absolutePos(new BlockPos(1 + 2 * i, y, 1));
                    int sky = helper.getLevel().getBrightness(LightLayer.SKY, front);
                    int glow = helper.getLevel().getBrightness(LightLayer.BLOCK, front);
                    helper.assertTrue(sky == 15 && glow >= 5, wings.get(i) + " at height " + y + ": sky " + sky + ", glow " + glow);
                }
            }
            helper.succeed();
        });
    }

    private static JsonObject catalogue() {
        try (InputStream in = NeutronMod.class.getResourceAsStream("/data/neutron/building_blocks.json")) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
