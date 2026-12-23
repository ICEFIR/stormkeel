package dev.projectneutron.neutron.item;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.BuildingBlocks;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.module.ModulePartBlock;
import dev.projectneutron.neutron.block.ShieldPeople;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Playable NeoForge 1.21.1 item & Creative Mode Tab registry matching `assets/neutron/models/item/*.json` 1:1.
 */
public final class NeutronItems {
    public static final DeferredRegister.Items ITEMS =
        DeferredRegister.createItems(NeutronMod.MOD_ID);

    public static final DeferredRegister<CreativeModeTab> CREATIVE_TABS =
        DeferredRegister.create(Registries.CREATIVE_MODE_TAB, NeutronMod.MOD_ID);

    public static final DeferredRegister.DataComponents COMPONENTS =
        DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, NeutronMod.MOD_ID);

    /** Whose craft a shield projector is; its recipe sets it. Without it: plain. */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<ShieldPeople>> SHIELD_PEOPLE =
        COMPONENTS.registerComponentType("shield_people", type -> type.persistent(ShieldPeople.CODEC).networkSynchronized(ShieldPeople.STREAM_CODEC));

    // Block items (8)
    public static final DeferredItem<BlockItem> SHIELD_PROJECTOR = ITEMS.register("shield_projector",
        () -> new BlockItem(NeutronBlocks.SHIELD_PROJECTOR.get(), new Item.Properties()) {
            @Override
            public String getDescriptionId(ItemStack stack) {
                ShieldPeople people = stack.getOrDefault(SHIELD_PEOPLE, ShieldPeople.PLAIN);
                return people == ShieldPeople.PLAIN ? super.getDescriptionId(stack) : super.getDescriptionId(stack) + "." + people.getSerializedName();
            }
        });
    public static final DeferredItem<BlockItem> KINETIC_FLUX_GENERATOR =
        ITEMS.registerSimpleBlockItem(NeutronBlocks.KINETIC_FLUX_GENERATOR);
    public static final DeferredItem<BlockItem> VISCOUS_TURBINE =
        ITEMS.registerSimpleBlockItem(NeutronBlocks.VISCOUS_TURBINE);
    public static final DeferredItem<BlockItem> EMP_TURRET_BASE =
        ITEMS.registerSimpleBlockItem(NeutronBlocks.EMP_TURRET_BASE);
    public static final DeferredItem<BlockItem> DECK_GUN =
        ITEMS.registerSimpleBlockItem(NeutronBlocks.DECK_GUN);
    public static final DeferredItem<BlockItem> ACCELERATOR_BREECH =
        ITEMS.registerSimpleBlockItem(NeutronBlocks.ACCELERATOR_BREECH);
    public static final DeferredItem<BlockItem> ACCELERATOR_COIL =
        ITEMS.registerSimpleBlockItem(NeutronBlocks.ACCELERATOR_COIL);
    public static final DeferredItem<BlockItem> NEUTRON_CRYSTAL_BLOCK =
        ITEMS.registerSimpleBlockItem(NeutronBlocks.NEUTRON_CRYSTAL_BLOCK);

    // Modules (3)
    public static final DeferredItem<BlockItem> FAE_FOOT =
        ITEMS.registerSimpleBlockItem(NeutronBlocks.FAE_FOOT);
    public static final DeferredItem<Item> ARMOR_PLATE = ITEMS.registerSimpleItem("armor_plate");
    public static final DeferredItem<ModulePartBlock.Item> FIORWING_ROW =
        ITEMS.register("fiorwing_row", () -> new ModulePartBlock.Item(NeutronBlocks.FIORWING_ROW.get(), new Item.Properties()));
    public static final DeferredItem<ModulePartBlock.Item> FIORWING_TIP =
        ITEMS.register("fiorwing_tip", () -> new ModulePartBlock.Item(NeutronBlocks.FIORWING_TIP.get(), new Item.Properties()));

    // Standalone items (4)
    public static final DeferredItem<Item> RESONANT_CRYSTAL = ITEMS.register(
        "resonant_crystal",
        () -> new Item(new Item.Properties().stacksTo(64))
    );

    public static final DeferredItem<Item> ARMOUR_PIERCING_SHELL = ITEMS.register(
        "armour_piercing_shell",
        () -> new Item(new Item.Properties().stacksTo(16))
    );

    public static final DeferredItem<EmpLauncherItem> EMP_LAUNCHER = ITEMS.register(
        "emp_launcher",
        () -> new EmpLauncherItem(new Item.Properties().stacksTo(1))
    );

    public static final DeferredItem<NeutronBlueprintItem> NEUTRON_BLUEPRINT = ITEMS.register(
        "neutron_blueprint",
        () -> new NeutronBlueprintItem(new Item.Properties().stacksTo(16))
    );

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> NEUTRON_TAB = CREATIVE_TABS.register(
        "neutron",
        () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.neutron"))
            .icon(() -> new ItemStack(RESONANT_CRYSTAL.get()))
            .displayItems((params, output) -> {
                for (ShieldPeople people : ShieldPeople.values()) {
                    ItemStack projector = new ItemStack(SHIELD_PROJECTOR.get());
                    if (people != ShieldPeople.PLAIN) {
                        projector.set(SHIELD_PEOPLE, people);
                    }
                    output.accept(projector);
                }
                output.accept(KINETIC_FLUX_GENERATOR.get());
                output.accept(VISCOUS_TURBINE.get());
                output.accept(EMP_TURRET_BASE.get());
                output.accept(DECK_GUN.get());
                output.accept(ARMOUR_PIERCING_SHELL.get());
                output.accept(ACCELERATOR_BREECH.get());
                output.accept(ACCELERATOR_COIL.get());
                output.accept(NEUTRON_CRYSTAL_BLOCK.get());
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
            .displayItems((params, output) -> BuildingBlocks.all().forEach(block -> output.accept(block.get())))
            .build()
    );

    private NeutronItems() {}

    public static void register(IEventBus modEventBus) {
        COMPONENTS.register(modEventBus);
        ITEMS.register(modEventBus);
        CREATIVE_TABS.register(modEventBus);
    }
}
