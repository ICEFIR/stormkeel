package dev.projectneutron.neutron.reading;

import dev.projectneutron.neutron.Neutron;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour.Properties;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.event.BlockEntityTypeAddBlocksEvent;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Furniture of the fae's reading places. `scripts/fae_reading.py` draws it. */
public final class FaeReading {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Neutron.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Neutron.MOD_ID);

    public static final DeferredBlock<FaeBookshelfBlock> BOOKSHELF = add("fae_bookshelf", FaeBookshelfBlock::new, SoundType.CHISELED_BOOKSHELF, 1.5f, 0);
    public static final DeferredBlock<FaeWallCaseBlock> WALL_CASE = add("fae_wall_case", FaeWallCaseBlock::new, SoundType.CHISELED_BOOKSHELF, 1.5f, 0);
    public static final DeferredBlock<FaeBenchBlock> BENCH = add("fae_bench", FaeBenchBlock::new, SoundType.CALCITE, 1, 0);
    public static final DeferredBlock<FaeTableBlock> TABLE = add("fae_table", FaeTableBlock::new, SoundType.CALCITE, 1, 0);
    public static final DeferredBlock<FaeLecternBlock> LECTERN = add("fae_lectern", FaeLecternBlock::new, SoundType.CALCITE, 1.5f, 0);
    public static final DeferredBlock<ReadingLampBlock> LAMP = add("crystal_reading_lamp", ReadingLampBlock::new, SoundType.AMETHYST, 0.5f, ReadingLampBlock.LIGHT);
    public static final DeferredBlock<FaeRingDoorBlock> RING_DOOR = add("fae_ring_door", FaeRingDoorBlock::new, SoundType.AMETHYST, 3, FaeRingDoorBlock.LIGHT);
    /** Minecraft's door with our leaf; it opens by hand, and its loot table drops it once. */
    public static final DeferredBlock<DoorBlock> DOOR = add("fae_door", p -> new DoorBlock(BlockSetType.CHERRY, p.pushReaction(PushReaction.DESTROY)), SoundType.CHERRY_WOOD, 1.5f, 0);
    public static final DeferredBlock<FaeStairBlock> STAIR = add("fae_stair", FaeStairBlock::new, SoundType.CALCITE, 1.5f, 0);
    public static final DeferredBlock<LayerBlock> IVORY_LAYER = add("court_ivory_layer", LayerBlock::new, SoundType.CALCITE, 0.5f, 0);
    public static final DeferredBlock<LayerBlock> PALE_IVORY_LAYER = add("pale_ivory_layer", LayerBlock::new, SoundType.CALCITE, 0.5f, 0);
    public static final DeferredBlock<FaeChandelierBlock> CHANDELIER = add("fae_chandelier", FaeChandelierBlock::new, SoundType.AMETHYST, 0.5f, 15);

    private static final DeferredRegister<BlockEntityType<?>> ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, Neutron.MOD_ID);
    static final Supplier<BlockEntityType<FaeShelfEntity>> SHELF_ENTITY = ENTITIES.register("fae_bookshelf", () -> BlockEntityType.Builder.of(FaeShelfEntity::new, BOOKSHELF.get(), WALL_CASE.get()).build(null));

    /** All that a shelf takes. The first two also say how it looks there; anything else shows as a small box. */
    public static final TagKey<Item> SHELF_THINGS = tag("shelf_things"), SHELF_BOOKS = tag("shelf_books"), SHELF_CRYSTALS = tag("shelf_crystals");

    private FaeReading() {}

    private static TagKey<Item> tag(String name) {
        return ItemTags.create(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, name));
    }

    public static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        ENTITIES.register(modEventBus);
        modEventBus.addListener((RegisterCapabilitiesEvent event) -> event.registerBlock(Capabilities.ItemHandler.BLOCK, (level, pos, state, entity, side) -> level.isClientSide ? null : new ShelfItems(level, pos.immutable()), BOOKSHELF.get(), WALL_CASE.get()));
        modEventBus.addListener((BlockEntityTypeAddBlocksEvent event) -> {
            event.modify(BlockEntityType.LECTERN, LECTERN.get());
        });
        ResourceKey<?> tab = ResourceKey.create(Registries.CREATIVE_MODE_TAB, ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "building"));
        modEventBus.addListener((BuildCreativeModeTabContentsEvent event) -> {
            if (event.getTabKey().equals(tab)) {
                ITEMS.getEntries().forEach(item -> event.accept(item.get()));
            }
        });
    }

    private static <B extends Block> DeferredBlock<B> add(String id, Function<Properties, B> make, SoundType sound, float strength, int light) {
        DeferredBlock<B> block = BLOCKS.register(id, () -> make.apply(Properties.of().mapColor(MapColor.QUARTZ).sound(sound).strength(strength).noOcclusion().lightLevel(state -> light)));
        ITEMS.registerSimpleBlockItem(block);
        return block;
    }
}
