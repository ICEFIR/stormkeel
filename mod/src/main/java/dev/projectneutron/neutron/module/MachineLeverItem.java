package dev.projectneutron.neutron.module;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;

/** A lever in the hand: clicked at the bed of a machine it learns which one it is for, and then it is placed. Without that it finds the nearest one. */
public final class MachineLeverItem extends BlockItem {
    private static final String MACHINE = "machine";

    public MachineLeverItem(Block block, Properties properties) {
        super(block, properties);
    }

    /** Where the bed of its machine is, in the level; null if it was never clicked at one. */
    static @Nullable BlockPos machine(ItemStack stack) {
        CompoundTag tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        return tag.contains(MACHINE) ? BlockPos.of(tag.getLong(MACHINE)) : null;
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (!(context.getLevel().getBlockEntity(context.getClickedPos()) instanceof MachineFootEntity)) {
            return super.useOn(context);
        }
        if (!context.getLevel().isClientSide) {
            CustomData.update(DataComponents.CUSTOM_DATA, context.getItemInHand(), tag -> tag.putLong(MACHINE, context.getClickedPos().asLong()));
            if (context.getPlayer() != null) {
                context.getPlayer().displayClientMessage(Component.translatable("neutron.machine_lever.linked"), true);
            }
        }
        return InteractionResult.sidedSuccess(context.getLevel().isClientSide);
    }
}
