package dev.projectneutron.neutron.flora;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.projectneutron.neutron.Neutron;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour.OffsetType;
import net.minecraft.world.level.block.state.BlockBehaviour.Properties;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * The fae plants. They are listed in `scripts/fae_flora.py` and nowhere else: it writes `data/neutron/fae_flora.json`, and one block is registered here for
 * every row of that. Only a shape that does something new needs Java.
 */
public final class FaeFlora {
    private static final String TABLE = "/data/neutron/fae_flora.json";
    static final ResourceKey<CreativeModeTab> TAB = ResourceKey.create(Registries.CREATIVE_MODE_TAB, ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "building"));

    /**
     * One row of the table.
     *
     * @param light  light of the open or lit state
     * @param stands a block tag of ours that names what bears the plant, or "wall", "ceiling" or nothing for the shapes that hold themselves
     * @param grows  a crop takes its next step in one of so many random ticks under the open sky by day
     */
    public record Row(String id, String shape, int light, String stands, int grows) {
        TagKey<Block> ground() {
            return TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, stands));
        }
    }

    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Neutron.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Neutron.MOD_ID);
    private static final Map<Row, DeferredBlock<Block>> ALL = new LinkedHashMap<>();

    static {
        for (Row row : rows()) {
            DeferredBlock<Block> block = BLOCKS.register(row.id(), () -> make(row));
            ITEMS.register(row.id(), () -> row.shape().equals("lily") ? new FaeLilyBlock.Item(block.get(), new Item.Properties()) : new BlockItem(block.get(), new Item.Properties()));
            ALL.put(row, block);
        }
    }

    private FaeFlora() {}

    public static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        modEventBus.addListener((BuildCreativeModeTabContentsEvent event) -> {
            if (event.getTabKey().equals(TAB)) {
                ALL.values().forEach(event::accept);
            }
        });
    }

    /** Every plant with its row, in the order of the table. */
    public static Map<Row, DeferredBlock<Block>> all() {
        return Collections.unmodifiableMap(ALL);
    }

    private static Iterable<Row> rows() {
        return table(TABLE).getAsJsonArray("plants").asList().stream().map(JsonElement::getAsJsonObject).map(FaeFlora::row).toList();
    }

    /** A table that the asset generator wrote into the mod. */
    static JsonObject table(String path) {
        try (InputStream in = FaeFlora.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException(path + " is missing; run `just assets-gen`");
            }
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Row row(JsonObject o) {
        return new Row(o.get("id").getAsString(), o.get("shape").getAsString(), o.get("light").getAsInt(), o.get("stands").getAsString(), o.get("grows").getAsInt());
    }

    private static Block make(Row row) {
        int light = row.light();
        return switch (row.shape()) {
            case "low" -> new LowFlowerBlock(row, 9, plant(SoundType.GRASS).lightLevel(s -> light));
            case "bell", "fan" -> new LowFlowerBlock(row, 15, plant(SoundType.GRASS).lightLevel(s -> light));
            case "night" -> new NightFlowerBlock(row, plant(SoundType.GRASS).randomTicks().lightLevel(s -> light * s.getValue(NightFlowerBlock.OPEN) / NightFlowerBlock.WIDE));
            case "mat" -> new CarpetBlock(Properties.of().mapColor(MapColor.PLANT).strength(0.1f).sound(SoundType.MOSS_CARPET).pushReaction(PushReaction.DESTROY).lightLevel(s -> light));
            case "reed" -> new ReedBlock(row, plant(SoundType.WET_GRASS).lightLevel(s -> TallFaeFlowerBlock.blooms(s) ? light : 0));
            case "orb" -> new Block(leaves().lightLevel(s -> light));
            case "hedge" -> new HedgeBlock(leaves());
            case "garland" -> new GarlandBlock(plant(SoundType.VINE).lightLevel(s -> light), 4);
            case "tall", "queen", "spire", "showpiece" -> new TallFaeFlowerBlock(row, plant(SoundType.GRASS).lightLevel(s -> TallFaeFlowerBlock.blooms(s) ? light : 0));
            case "lily" -> new FaeLilyBlock(row, plant(SoundType.LILY_PAD).lightLevel(s -> s.getValue(FaeLilyBlock.FORM) == FaeLilyBlock.Form.BLOOM ? light : 0));
            case "climber" -> new ClimbingFlowerBlock(plant(SoundType.VINE).lightLevel(s -> light));
            case "lantern" -> new HangingLanternBlock(plant(SoundType.CAVE_VINES).lightLevel(s -> s.getValue(HangingLanternBlock.TIP) ? light : 0));
            case "bark" -> new RotatedPillarBlock(wood());
            case "bough" -> new BoughBlock(wood().noOcclusion());
            case "tier" -> new CrownBlock(leaves().lightLevel(s -> light).offsetType(OffsetType.XYZ));
            case "crystal" -> new LightCrystalBlock(row, plant(SoundType.AMETHYST_CLUSTER).randomTicks().lightLevel(s -> light * s.getValue(LightCrystalBlock.AGE) / LightCrystalBlock.RIPE));
            default -> throw new IllegalStateException(TABLE + " has a shape without a block: " + row.shape());
        };
    }

    static Properties plant(SoundType sound) {
        return Properties.of().mapColor(MapColor.PLANT).noCollission().noOcclusion().instabreak().sound(sound).pushReaction(PushReaction.DESTROY);
    }

    private static Properties leaves() {
        return Properties.of().mapColor(MapColor.WARPED_NYLIUM).strength(0.2f).sound(SoundType.CHERRY_LEAVES).noOcclusion().ignitedByLava()
            .isValidSpawn((s, l, p, type) -> false).isSuffocating((s, l, p) -> false).isViewBlocking((s, l, p) -> false);
    }

    private static Properties wood() {
        return Properties.of().mapColor(MapColor.QUARTZ).strength(2, 3).sound(SoundType.CHERRY_WOOD).ignitedByLava();
    }
}
