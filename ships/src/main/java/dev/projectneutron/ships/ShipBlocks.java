package dev.projectneutron.ships;

import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Function;

/** The first plain blocks to steer and move a ship with. */
final class ShipBlocks {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(NeutronShips.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(NeutronShips.MOD_ID);

    static final DeferredBlock<HelmBlock> HELM = add("helm", HelmBlock::new, SoundType.WOOD);
    static final DeferredBlock<SightingRingBlock> SIGHTING_RING = add("sighting_ring", SightingRingBlock::new, SoundType.COPPER);
    static final DeferredBlock<ShipPartBlock.Facing> THRUSTER = add("thruster", of -> new ShipPartBlock.Facing(1, of), SoundType.COPPER);
    static final DeferredBlock<ShipPartBlock> LIFT_CORE = add("lift_core", of -> new ShipPartBlock(2, of), SoundType.COPPER);
    static final DeferredBlock<ShipPartBlock.Facing> STEERING_JET = add("steering_jet", of -> new ShipPartBlock.Facing(3, of), SoundType.COPPER);
    static final DeferredBlock<ShipPartBlock.Blade> RUDDER = add("rudder", of -> new ShipPartBlock.Blade(4, of), SoundType.METAL);
    static final DeferredBlock<ShipPartBlock.Blade> FIN = add("fin", of -> new ShipPartBlock.Blade(5, of), SoundType.METAL);
    static final DeferredBlock<ControlBlock> CONTROL = add("automatic_control", ControlBlock::new, SoundType.COPPER);

    private ShipBlocks() {}

    private static <B extends Block> DeferredBlock<B> add(String name, Function<BlockBehaviour.Properties, B> make, SoundType sound) {
        BlockBehaviour.Properties properties = BlockBehaviour.Properties.of().strength(3, 6).sound(sound);
        DeferredBlock<B> block = BLOCKS.registerBlock(name, make, name.equals("helm") || name.equals("sighting_ring") ? properties.noOcclusion() : properties);
        ITEMS.registerSimpleBlockItem(block);
        return block;
    }

    static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        modBus.addListener((BuildCreativeModeTabContentsEvent event) -> {
            if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
                ITEMS.getEntries().forEach(item -> event.accept(((DeferredItem<?>) item).get()));
            }
        });
    }
}
