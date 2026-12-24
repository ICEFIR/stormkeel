package dev.projectneutron.neutron.flora;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.projectneutron.neutron.Neutron;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.jetbrains.annotations.Nullable;

/** The fae cherry in its colourings, listed in `scripts/fae_cherry.py`, which writes `data/neutron/fae_cherry.json` with every shape a tree can grow into. */
public final class FaeCherry {
    /** One colouring and its blocks. */
    public record Kind(String id, DeferredBlock<TrunkBlock> trunk, DeferredBlock<ShelfBlock> crown, DeferredBlock<FaeSaplingBlock> sapling,
                       DeferredBlock<LowFlowerBlock> bush, DeferredBlock<PetalCarpetBlock> petals, DeferredBlock<HangingBranchBlock> branch, Supplier<SimpleParticleType> petal) {}

    /** A block of a tree, seen from its foot; without a form it is a shelf. */
    record Piece(BlockPos at, TrunkBlock.@Nullable Form form, Direction way) {}

    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Neutron.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Neutron.MOD_ID);
    private static final DeferredRegister<ParticleType<?>> PARTICLES = DeferredRegister.create(Registries.PARTICLE_TYPE, Neutron.MOD_ID);
    private static final Map<String, Kind> KINDS = new LinkedHashMap<>();
    private static final Map<String, List<Piece>> TREES = new LinkedHashMap<>();

    static {
        JsonObject table = FaeFlora.table("/data/neutron/fae_cherry.json");
        for (JsonElement one : table.getAsJsonArray("kinds")) {
            String id = one.getAsJsonObject().get("id").getAsString();
            int buds = one.getAsJsonObject().get("buds").getAsInt();
            DeferredBlock<TrunkBlock> trunk = BLOCKS.register(id + "_trunk", () -> new TrunkBlock(FaeFlora.wood().noOcclusion()));
            ITEMS.register(id + "_trunk", () -> new TrunkBlock.Item(trunk.get(), new Item.Properties()));
            Supplier<SimpleParticleType> petal = PARTICLES.register(id + "_petal", () -> new SimpleParticleType(false));
            KINDS.put(id, new Kind(id, trunk, add(id + "_crown", () -> new ShelfBlock(petal, FaeFlora.leaves().lightLevel(s -> s.getValue(ShelfBlock.JOINS.get(Direction.DOWN)) ? 0 : buds))),
                add(id + "_sapling", () -> new FaeSaplingBlock(KINDS.get(id), FaeFlora.plant(SoundType.CHERRY_SAPLING).randomTicks())),
                add(id + "_bush", () -> new LowFlowerBlock(new FaeFlora.Row(id + "_bush", "low", 0, "fae_soil", 0), 14, FaeFlora.plant(SoundType.CHERRY_LEAVES))),
                add(id + "_petals", () -> new PetalCarpetBlock(FaeFlora.plant(SoundType.PINK_PETALS))),
                add(id + "_branch", () -> new HangingBranchBlock(FaeFlora.plant(SoundType.CHERRY_LEAVES).lightLevel(s -> s.getValue(HangingLanternBlock.TIP) ? buds : 0))), petal));
        }
        table.getAsJsonObject("trees").entrySet().forEach(tree -> TREES.put(tree.getKey(), tree.getValue().getAsJsonArray().asList().stream().map(JsonElement::getAsJsonArray).map(FaeCherry::piece).toList()));
    }

    private FaeCherry() {}

    private static Piece piece(JsonArray p) {
        String form = p.get(3).getAsString();
        return new Piece(new BlockPos(p.get(0).getAsInt(), p.get(1).getAsInt(), p.get(2).getAsInt()), form.equals("shelf") ? null : TrunkBlock.Form.valueOf(form.toUpperCase(Locale.ROOT)),
            form.equals("shelf") ? Direction.EAST : Direction.byName(p.get(4).getAsString()));
    }

    private static <B extends Block> DeferredBlock<B> add(String id, Supplier<B> make) {
        DeferredBlock<B> block = BLOCKS.register(id, make);
        ITEMS.register(id, () -> new BlockItem(block.get(), new Item.Properties()));
        return block;
    }

    public static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        PARTICLES.register(modEventBus);
        modEventBus.addListener((BuildCreativeModeTabContentsEvent event) -> {
            if (event.getTabKey().equals(FaeFlora.TAB)) {
                KINDS.values().forEach(kind -> List.of(kind.sapling(), kind.trunk(), kind.crown(), kind.bush(), kind.petals(), kind.branch()).forEach(event::accept));
            }
        });
    }

    public static Map<String, Kind> kinds() {
        return Collections.unmodifiableMap(KINDS);
    }

    static Map<String, List<Piece>> trees() {
        return TREES;
    }

    /** The names of the shapes. */
    public static List<String> shapes() {
        return new ArrayList<>(TREES.keySet());
    }
}
