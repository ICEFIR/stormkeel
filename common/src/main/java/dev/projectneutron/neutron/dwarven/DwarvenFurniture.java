package dev.projectneutron.neutron.dwarven;

import dev.projectneutron.neutron.Neutron;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.item.BedItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour.Properties;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.world.poi.ExtendPoiTypesEvent;
import net.neoforged.neoforge.event.BlockEntityTypeAddBlocksEvent;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Furniture of dwarven rooms. `scripts/dwarven_furniture.py` draws it. */
public final class DwarvenFurniture {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Neutron.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Neutron.MOD_ID);

    public static final DeferredBlock<BunkBedBlock> RED_BED = bed("red", DyeColor.RED), OCHRE_BED = bed("ochre", DyeColor.ORANGE), GREEN_BED = bed("green", DyeColor.GREEN), VIOLET_BED = bed("violet", DyeColor.PURPLE);

    public static final DeferredBlock<DwarvenTableBlock> TABLE = add("dwarven_table", DwarvenTableBlock::new, wood(1.5f));
    public static final DeferredBlock<DwarvenBenchBlock> BENCH = add("dwarven_bench", DwarvenBenchBlock::new, wood(1));
    public static final DeferredBlock<KeepsakeBlock> KEEPSAKE = add("keepsake", KeepsakeBlock::new, wood(0.2f).noCollission().lightLevel(KeepsakeBlock::light));
    public static final DeferredBlock<SeaChestBlock> SEA_CHEST = add("sea_chest", SeaChestBlock::new, wood(2.5f));
    public static final DeferredBlock<IronStoveBlock> STOVE = add("iron_stove", IronStoveBlock::new, iron(2).lightLevel(state -> state.getValue(IronStoveBlock.LIT) ? IronStoveBlock.LIGHT : 0));
    public static final DeferredBlock<StovePipeBlock> STOVE_PIPE = add("stove_pipe", StovePipeBlock::new, iron(1));
    public static final DeferredBlock<WallRowBlock.Hooks> COAT_HOOKS = add("coat_hooks", WallRowBlock.Hooks::new, wood(0.5f).noCollission());
    public static final DeferredBlock<WallRowBlock.Shelf> WALL_SHELF = add("wall_shelf", WallRowBlock.Shelf::new, wood(0.5f));
    public static final DeferredBlock<DarkBookshelfBlock> BOOKSHELF = add("dark_oak_bookshelf", DarkBookshelfBlock::new, wood(1.5f));
    public static final DeferredBlock<IronLanternBlock> LANTERN = add("dark_iron_lantern", IronLanternBlock::new, Properties.ofFullCopy(Blocks.LANTERN));
    public static final DeferredBlock<SeaChartBlock> SEA_CHART = add("sea_chart", SeaChartBlock::new, wood(0.2f).noCollission());
    public static final DeferredBlock<ShellTrophyBlock> SHELL_TROPHY = add("shell_trophy", ShellTrophyBlock::new, iron(2));
    public static final DeferredBlock<DwarvenStoolBlock> STOOL = add("dwarven_stool", DwarvenStoolBlock::new, wood(1));
    public static final DeferredBlock<WheelLampBlock> WHEEL_LAMP = add("wheel_lamp", WheelLampBlock::new, iron(2).lightLevel(state -> 15).pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<HallBannerBlock> MOUNTAIN_BANNER = add("mountain_banner", HallBannerBlock::new, cloth().noCollission().pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<DwarvenCarpetBlock> CARPET = add("dwarven_carpet", DwarvenCarpetBlock::new, cloth());

    private DwarvenFurniture() {}

    public static List<BunkBedBlock> beds() {
        return List.of(RED_BED.get(), OCHRE_BED.get(), GREEN_BED.get(), VIOLET_BED.get());
    }

    private static Set<BlockState> heads() {
        return beds().stream().flatMap(bed -> bed.getStateDefinition().getPossibleStates().stream()).filter(state -> state.getValue(BedBlock.PART) == BedPart.HEAD).collect(Collectors.toUnmodifiableSet());
    }

    public static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        modEventBus.addListener((ExtendPoiTypesEvent event) -> event.addStatesToPoi(PoiTypes.HOME, heads()));   // a villager may live in one
        modEventBus.addListener((BlockEntityTypeAddBlocksEvent event) -> event.modify(BlockEntityType.BARREL, SEA_CHEST.get()));
        ResourceKey<CreativeModeTab> tab = ResourceKey.create(Registries.CREATIVE_MODE_TAB, ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "building"));
        modEventBus.addListener((BuildCreativeModeTabContentsEvent event) -> {
            if (event.getTabKey().equals(tab)) {
                ITEMS.getEntries().forEach(item -> event.accept(item.get()));
            }
        });
    }

    private static DeferredBlock<BunkBedBlock> bed(String wool, DyeColor color) {
        Properties properties = Properties.of().mapColor(color).sound(SoundType.WOOD).strength(0.2f).noOcclusion().ignitedByLava().pushReaction(PushReaction.DESTROY);
        DeferredBlock<BunkBedBlock> bed = BLOCKS.register(wool + "_bunk_bed", () -> new BunkBedBlock(color, properties));
        ITEMS.register(wool + "_bunk_bed", () -> new BedItem(bed.get(), new Item.Properties().stacksTo(1)));
        return bed;
    }

    private static Properties wood(float strength) {
        return Properties.of().mapColor(MapColor.COLOR_BROWN).sound(SoundType.WOOD).strength(strength).noOcclusion().ignitedByLava();
    }

    private static Properties cloth() {
        return Properties.of().mapColor(MapColor.COLOR_RED).sound(SoundType.WOOL).strength(0.2f).noOcclusion().ignitedByLava();
    }

    private static Properties iron(float strength) {
        return Properties.of().mapColor(MapColor.COLOR_GRAY).sound(SoundType.LANTERN).strength(strength).noOcclusion();
    }

    private static <B extends Block> DeferredBlock<B> add(String id, Function<Properties, B> make, Properties properties) {
        DeferredBlock<B> block = BLOCKS.register(id, () -> make.apply(properties));
        ITEMS.registerSimpleBlockItem(block);
        return block;
    }
}
