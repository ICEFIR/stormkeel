package dev.projectneutron.neutron.gametest;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.BuildingBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.registries.DeferredBlock;

import java.util.List;
import java.util.Set;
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
    public static void everyBuildingBlockDropsItselfAndCanBeMade(GameTestHelper helper) {
        var level = helper.getLevel();
        ItemStack pickaxe = new ItemStack(Items.IRON_PICKAXE);
        Set<ResourceLocation> made = level.getRecipeManager().getRecipes().stream()
            .map(r -> BuiltInRegistries.ITEM.getKey(r.value().getResultItem(level.registryAccess()).getItem()))
            .collect(Collectors.toSet());
        for (DeferredBlock<? extends Block> deferred : BuildingBlocks.all()) {
            Block block = deferred.get();
            ResourceLocation id = deferred.getId();
            helper.assertTrue(block.asItem() instanceof BlockItem, id + " has no item");
            helper.assertTrue(block.defaultBlockState().is(BlockTags.MINEABLE_WITH_PICKAXE), id + " is not mineable with a pickaxe");
            helper.assertTrue(made.contains(id), id + " has no recipe");
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                int count = block instanceof SlabBlock && state.getValue(SlabBlock.TYPE) == SlabType.DOUBLE ? 2 : 1;
                List<ItemStack> drops = Block.getDrops(state, level, helper.absolutePos(POS), null, null, pickaxe);
                helper.assertTrue(
                    drops.size() == 1 && drops.getFirst().is(block.asItem()) && drops.getFirst().getCount() == count,
                    state + " must drop itself x" + count + ", got " + drops
                );
            }
        }
        helper.succeed();
    }

    /** The Python catalogue and this registry must name the same blocks. */
    @GameTest(template = "empty")
    public static void generatedFilesCoverEveryRegisteredBlock(GameTestHelper helper) {
        for (DeferredBlock<? extends Block> block : BuildingBlocks.all()) {
            String id = block.getId().getPath();
            for (String file : List.of("assets/neutron/blockstates/" + id, "assets/neutron/models/item/" + id, "data/neutron/loot_table/blocks/" + id)) {
                helper.assertTrue(NeutronMod.class.getResource("/" + file + ".json") != null, "missing " + file + ".json; run `just assets-gen`");
            }
        }
        helper.succeed();
    }

    /** The server sets heat, wing tone and crystal light through plain block states. */
    @GameTest(template = "empty")
    public static void stateShowingBlocksGlowAsTheServerSetsThem(GameTestHelper helper) {
        int last = -1;
        for (int heat = 0; heat <= 3; heat++) {
            helper.setBlock(POS, BuildingBlocks.EMBER_PLATE.get().defaultBlockState().setValue(BuildingBlocks.HEAT, heat));
            last = brighterThan(helper, last);
        }
        last = -1;
        for (BuildingBlocks.Tone tone : BuildingBlocks.Tone.values()) {
            helper.setBlock(POS, BuildingBlocks.PETAL_GLASS.get().defaultBlockState().setValue(BuildingBlocks.TONE, tone));
            last = brighterThan(helper, last);
        }
        BlockState crystal = BuildingBlocks.CRYSTAL_PANEL.get().defaultBlockState();
        helper.assertTrue(crystal.getValue(BuildingBlocks.LIT) && crystal.getLightEmission() == 10, "a new crystal panel must be lit");
        helper.assertTrue(crystal.setValue(BuildingBlocks.LIT, false).getLightEmission() == 0, "a dark crystal panel must give no light");
        helper.setBlock(POS, Blocks.AIR);
        helper.succeed();
    }

    private static int brighterThan(GameTestHelper helper, int last) {
        BlockState state = helper.getBlockState(POS);
        helper.assertTrue(state.getLightEmission() > last, state + " must be brighter than the state before it");
        return state.getLightEmission();
    }
}
