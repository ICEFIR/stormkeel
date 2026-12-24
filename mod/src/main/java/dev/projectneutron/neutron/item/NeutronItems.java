package dev.projectneutron.neutron.item;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.module.MachineLeverItem;
import dev.projectneutron.neutron.module.ModulePartBlock;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Playable NeoForge 1.21.1 item & Creative Mode Tab registry matching `assets/neutron/models/item/*.json` 1:1.
 */
public final class NeutronItems {
    public static final DeferredRegister.Items ITEMS =
        DeferredRegister.createItems(Neutron.MOD_ID);

    public static final DeferredRegister<CreativeModeTab> CREATIVE_TABS =
        DeferredRegister.create(Registries.CREATIVE_MODE_TAB, Neutron.MOD_ID);

    // Block items
    public static final DeferredItem<BlockItem> KINETIC_FLUX_GENERATOR =
        ITEMS.registerSimpleBlockItem(NeutronBlocks.KINETIC_FLUX_GENERATOR);
    public static final DeferredItem<BlockItem> VISCOUS_TURBINE =
        ITEMS.registerSimpleBlockItem(NeutronBlocks.VISCOUS_TURBINE);
    public static final DeferredItem<BlockItem> EMP_TURRET_BASE =
        ITEMS.registerSimpleBlockItem(NeutronBlocks.EMP_TURRET_BASE);
    public static final DeferredItem<BlockItem> ACCELERATOR_BREECH =
        ITEMS.registerSimpleBlockItem(NeutronBlocks.ACCELERATOR_BREECH);
    public static final DeferredItem<BlockItem> ACCELERATOR_COIL =
        ITEMS.registerSimpleBlockItem(NeutronBlocks.ACCELERATOR_COIL);
    public static final DeferredItem<BlockItem> NEUTRON_CRYSTAL_BLOCK =
        ITEMS.registerSimpleBlockItem(NeutronBlocks.NEUTRON_CRYSTAL_BLOCK);

    // Modules
    public static final DeferredItem<BlockItem> MACHINE_FOOT =
        ITEMS.registerSimpleBlockItem(NeutronBlocks.MACHINE_FOOT);
    public static final DeferredItem<BlockItem> DRIVE_CONTROL =
        ITEMS.registerSimpleBlockItem(NeutronBlocks.DRIVE_CONTROL);

    public static final DeferredItem<BlockItem> MACHINE_LEVER =
        ITEMS.register("machine_lever", () -> new MachineLeverItem(NeutronBlocks.MACHINE_LEVER.get(), new Item.Properties()));
    public static final DeferredItem<BlockItem> FAE_FOOT =
        ITEMS.registerSimpleBlockItem(NeutronBlocks.FAE_FOOT);
    public static final DeferredItem<Item> ARMOR_PLATE = ITEMS.registerSimpleItem("armor_plate");
    public static final DeferredItem<ModulePartBlock.Item> FIORWING_ROW =
        ITEMS.register("fiorwing_row", () -> new ModulePartBlock.Item(NeutronBlocks.FIORWING_ROW.get(), new Item.Properties()));
    public static final DeferredItem<ModulePartBlock.Item> FIORWING_TIP =
        ITEMS.register("fiorwing_tip", () -> new ModulePartBlock.Item(NeutronBlocks.FIORWING_TIP.get(), new Item.Properties()));

    // Standalone items
    public static final DeferredItem<Item> RESONANT_CRYSTAL = ITEMS.register(
        "resonant_crystal",
        () -> new Item(new Item.Properties().stacksTo(64))
    );

    public static final DeferredItem<EmpLauncherItem> EMP_LAUNCHER = ITEMS.register(
        "emp_launcher",
        () -> new EmpLauncherItem(new Item.Properties().stacksTo(1))
    );

    public static final DeferredItem<NeutronBlueprintItem> NEUTRON_BLUEPRINT = ITEMS.register(
        "neutron_blueprint",
        () -> new NeutronBlueprintItem(new Item.Properties().stacksTo(16))
    );

    public static final DeferredItem<StillWaterBucketItem> STILL_WATER_BUCKET = ITEMS.register(
        "still_water_bucket",
        () -> new StillWaterBucketItem(new Item.Properties().stacksTo(1).craftRemainder(Items.BUCKET))
    );

    public static final DeferredItem<BucketItem> DEEP_LAVA_BUCKET = ITEMS.register(
        "deep_lava_bucket",
        () -> new BucketItem(NeutronBlocks.DEEP_LAVA_FLUID.get(), new Item.Properties().stacksTo(1).craftRemainder(Items.BUCKET))
    );

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> NEUTRON_TAB = CREATIVE_TABS.register(
        "neutron",
        () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.neutron"))
            .icon(() -> new ItemStack(RESONANT_CRYSTAL.get()))
            .displayItems((params, output) -> {
                CombatItems.projectors().forEach(output::accept);
                output.accept(KINETIC_FLUX_GENERATOR.get());
                output.accept(VISCOUS_TURBINE.get());
                output.accept(EMP_TURRET_BASE.get());
                output.accept(CombatItems.DECK_GUN.get());
                output.accept(CombatItems.MISSILE_NEST.get());
                output.accept(CombatItems.ARMOUR_PIERCING_SHELL.get());
                output.accept(ACCELERATOR_BREECH.get());
                output.accept(ACCELERATOR_COIL.get());
                output.accept(NEUTRON_CRYSTAL_BLOCK.get());
                output.accept(MACHINE_FOOT.get());
                output.accept(DRIVE_CONTROL.get());
                output.accept(MACHINE_LEVER.get());
                output.accept(ARMOR_PLATE.get());
                output.accept(FAE_FOOT.get());
                output.accept(FIORWING_ROW.get());
                output.accept(FIORWING_TIP.get());
                output.accept(RESONANT_CRYSTAL.get());
                output.accept(EMP_LAUNCHER.get());
                output.accept(NEUTRON_BLUEPRINT.get());
            })
            .build()
    );

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> BUILDING_TAB = CREATIVE_TABS.register(
        "building",
        () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.neutron.building"))
            .withTabsBefore(NEUTRON_TAB.getId())
            .icon(() -> new ItemStack(BuildingBlocks.RIVETED_BRONZE.get()))
            .displayItems((params, output) -> {
                BuildingBlocks.all().forEach(block -> output.accept(block.get()));
                output.accept(STILL_WATER_BUCKET.get());
                output.accept(DEEP_LAVA_BUCKET.get());
            })
            .build()
    );

    private NeutronItems() {}

    public static void register(IEventBus modEventBus) {
        ITEMS.register(modEventBus);
        CREATIVE_TABS.register(modEventBus);
    }
}
