package dev.projectneutron.neutron.flora;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.projectneutron.neutron.Neutron;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour.Properties;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Fae decor, listed in `scripts/fae_decor.py`, which writes `data/neutron/fae_decor.json`: empty holders for small flowers, a wreath and a railing. */
public final class FaeDecor {
    /** Where a flower stands in its holder, in sixteenths, and how large it is drawn. */
    public record Slot(float x, float y, float z, float size) {}

    /**
     * One holder.
     *
     * @param takes the blocks that fit in
     * @param shape its outline; of one on a wall, as it hangs on the wall to its south
     */
    public record Row(String id, String hangs, TagKey<Block> takes, VoxelShape shape, List<Slot> slots) {}

    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Neutron.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Neutron.MOD_ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, Neutron.MOD_ID);
    private static final List<DeferredBlock<? extends Block>> ALL = new ArrayList<>();
    private static final List<DeferredBlock<HolderBlock>> HOLDERS = new ArrayList<>();
    static final Supplier<BlockEntityType<HolderEntity>> HOLDER = ENTITIES.register("flower_holder", () -> BlockEntityType.Builder.of(HolderEntity::new, HOLDERS.stream().map(Supplier::get).toArray(Block[]::new)).build(null));

    static {
        JsonObject table = FaeFlora.table("/data/neutron/fae_decor.json");
        for (JsonElement one : table.getAsJsonArray("holders")) {
            Row row = row(one.getAsJsonObject());
            HOLDERS.add(add(row.id(), p -> row.hangs().equals("wall") ? new HolderBlock.OnWall(row, p) : new HolderBlock(row, p), () -> pearl().strength(0.6f).noOcclusion().pushReaction(PushReaction.DESTROY)));
        }
        for (JsonElement id : table.getAsJsonArray("garlands")) {
            add(id.getAsString(), p -> new GarlandBlock(p, 0), () -> FaeFlora.plant(SoundType.VINE).lightLevel(s -> 2));
        }
        for (JsonElement id : table.getAsJsonArray("railings")) {
            add(id.getAsString(), WallBlock::new, () -> pearl().strength(2.5f, 7).requiresCorrectToolForDrops().forceSolidOn());
        }
    }

    private FaeDecor() {}

    public static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        ENTITIES.register(modEventBus);
        modEventBus.addListener((BuildCreativeModeTabContentsEvent event) -> {
            if (event.getTabKey().equals(FaeFlora.TAB)) {
                ALL.forEach(event::accept);
            }
        });
    }

    public static List<DeferredBlock<? extends Block>> all() {
        return Collections.unmodifiableList(ALL);
    }

    public static List<DeferredBlock<HolderBlock>> holders() {
        return Collections.unmodifiableList(HOLDERS);
    }

    private static <B extends Block> DeferredBlock<B> add(String id, Function<Properties, B> make, Supplier<Properties> properties) {
        DeferredBlock<B> block = BLOCKS.register(id, () -> make.apply(properties.get()));
        ITEMS.registerSimpleBlockItem(block);
        ALL.add(block);
        return block;
    }

    private static Row row(JsonObject o) {
        JsonArray box = o.getAsJsonArray("outline");
        List<Slot> slots = o.getAsJsonArray("slots").asList().stream().map(JsonElement::getAsJsonArray).map(s -> new Slot(s.get(0).getAsFloat(), s.get(1).getAsFloat(), s.get(2).getAsFloat(), s.get(3).getAsFloat())).toList();
        return new Row(o.get("id").getAsString(), o.get("hangs").getAsString(), TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, o.get("takes").getAsString())),
            Block.box(box.get(0).getAsDouble(), box.get(1).getAsDouble(), box.get(2).getAsDouble(), box.get(3).getAsDouble(), box.get(4).getAsDouble(), box.get(5).getAsDouble()), slots);
    }

    private static Properties pearl() {
        return Properties.of().mapColor(MapColor.QUARTZ).sound(SoundType.CALCITE);
    }
}
