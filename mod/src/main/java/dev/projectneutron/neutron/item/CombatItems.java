package dev.projectneutron.neutron.item;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.CombatBlocks;
import dev.projectneutron.neutron.block.ShieldPeople;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.Arrays;
import java.util.List;

/** The items of gun and shield. */
public final class CombatItems {
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Neutron.MOD_ID);
    private static final DeferredRegister.DataComponents COMPONENTS =
        DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, Neutron.MOD_ID);

    /** Whose craft a shield projector is; its recipe sets it. Without it: plain. */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<ShieldPeople>> SHIELD_PEOPLE =
        COMPONENTS.registerComponentType("shield_people", type -> type.persistent(ShieldPeople.CODEC).networkSynchronized(ShieldPeople.STREAM_CODEC));

    public static final DeferredItem<BlockItem> SHIELD_PROJECTOR = ITEMS.register("shield_projector",
        () -> new BlockItem(CombatBlocks.SHIELD_PROJECTOR.get(), new Item.Properties()) {
            @Override
            public String getDescriptionId(ItemStack stack) {
                ShieldPeople people = stack.getOrDefault(SHIELD_PEOPLE, ShieldPeople.PLAIN);
                return people == ShieldPeople.PLAIN ? super.getDescriptionId(stack) : super.getDescriptionId(stack) + "." + people.getSerializedName();
            }
        });
    public static final DeferredItem<BlockItem> DECK_GUN =
        ITEMS.registerSimpleBlockItem(CombatBlocks.DECK_GUN);
    public static final DeferredItem<BlockItem> MISSILE_NEST =
        ITEMS.registerSimpleBlockItem(CombatBlocks.MISSILE_NEST);
    public static final DeferredItem<Item> ARMOUR_PIERCING_SHELL = ITEMS.register(
        "armour_piercing_shell",
        () -> new Item(new Item.Properties().stacksTo(16))
    );

    private CombatItems() {}

    public static void register(IEventBus modEventBus) {
        ITEMS.register(modEventBus);
        COMPONENTS.register(modEventBus);
    }

    /** One projector of each people, for a creative tab. */
    public static List<ItemStack> projectors() {
        return Arrays.stream(ShieldPeople.values()).map(people -> {
            ItemStack projector = new ItemStack(SHIELD_PROJECTOR.get());
            if (people != ShieldPeople.PLAIN) {
                projector.set(SHIELD_PEOPLE, people);
            }
            return projector;
        }).toList();
    }
}
