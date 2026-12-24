package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.item.StillWaterBucketItem;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.util.function.Supplier;

/** What belongs to the building blocks without being one: their liquids with the buckets, the crystal that many are made of, and their tab. */
public final class BuildingParts {
    static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Neutron.MOD_ID);
    static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Neutron.MOD_ID);
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, Neutron.MOD_ID);

    public static final DeferredBlock<Block> NEUTRON_CRYSTAL_BLOCK = BLOCKS.register(
        "neutron_crystal_block",
        () -> new Block(BlockBehaviour.Properties.of()
            .mapColor(MapColor.COLOR_LIGHT_BLUE)
            .strength(4.5f, 8.0f)
            .requiresCorrectToolForDrops()
            .sound(SoundType.AMETHYST)
            .lightLevel(s -> 12))
    );
    public static final DeferredItem<BlockItem> NEUTRON_CRYSTAL_BLOCK_ITEM = ITEMS.registerSimpleBlockItem(NEUTRON_CRYSTAL_BLOCK);

    public static final DeferredItem<Item> RESONANT_CRYSTAL = ITEMS.register(
        "resonant_crystal",
        () -> new Item(new Item.Properties().stacksTo(64))
    );

    private static final DeferredRegister<FluidType> FLUID_TYPES = DeferredRegister.create(NeoForgeRegistries.Keys.FLUID_TYPES, Neutron.MOD_ID);
    private static final DeferredRegister<Fluid> FLUIDS = DeferredRegister.create(Registries.FLUID, Neutron.MOD_ID);

    // A pond that never flows: the liquid, its kind, and the block that holds it. A bucket carries it, so there is no block item.
    public static final Supplier<FluidType> STILL_WATER_TYPE = FLUID_TYPES.register("still_water", StillWater::type);
    public static final Supplier<StillWater> STILL_WATER_FLUID = FLUIDS.register("still_water", StillWater::new);
    public static final DeferredBlock<StillWaterBlock> STILL_WATER = BLOCKS.register(
        "still_water",
        () -> new StillWaterBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WATER).replaceable().noCollission().strength(100).pushReaction(PushReaction.DESTROY).noLootTable().liquid().sound(SoundType.EMPTY))
    );

    // Lava for gutters and pipes, which flows. It is tagged as lava, so what takes lava by its tag takes it too.
    public static final Supplier<FluidType> DEEP_LAVA_TYPE = FLUID_TYPES.register("deep_lava", DeepLava::type);
    public static final Supplier<DeepLava.Source> DEEP_LAVA_FLUID = FLUIDS.register("deep_lava", DeepLava.Source::new);
    public static final Supplier<DeepLava.Running> RUNNING_DEEP_LAVA_FLUID = FLUIDS.register("running_deep_lava", DeepLava.Running::new);
    public static final DeferredBlock<DeepLavaBlock> DEEP_LAVA = BLOCKS.register(
        "deep_lava",
        () -> new DeepLavaBlock(BlockBehaviour.Properties.of().mapColor(MapColor.FIRE).replaceable().noCollission().strength(100).lightLevel(state -> DeepLava.LIGHT).pushReaction(PushReaction.DESTROY).noLootTable().liquid().sound(SoundType.EMPTY))
    );

    public static final DeferredItem<StillWaterBucketItem> STILL_WATER_BUCKET = ITEMS.register(
        "still_water_bucket",
        () -> new StillWaterBucketItem(new Item.Properties().stacksTo(1).craftRemainder(Items.BUCKET))
    );

    public static final DeferredItem<BucketItem> DEEP_LAVA_BUCKET = ITEMS.register(
        "deep_lava_bucket",
        () -> new BucketItem(DEEP_LAVA_FLUID.get(), new Item.Properties().stacksTo(1).craftRemainder(Items.BUCKET))
    );

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> BUILDING_TAB = TABS.register(
        "building",
        () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.neutron.building"))
            .withTabsBefore(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "neutron"))
            .icon(() -> new ItemStack(BuildingBlocks.RIVETED_BRONZE.get()))
            .displayItems((params, output) -> {
                BuildingBlocks.all().forEach(block -> output.accept(block.get()));
                output.accept(STILL_WATER_BUCKET.get());
                output.accept(DEEP_LAVA_BUCKET.get());
            })
            .build()
    );

    private BuildingParts() {}

    static void register(IEventBus modEventBus) {
        FLUID_TYPES.register(modEventBus);
        FLUIDS.register(modEventBus);
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        TABS.register(modEventBus);
    }
}
