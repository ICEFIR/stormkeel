package dev.projectneutron.neutron.reading;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.items.IItemHandler;

/** A shelf as hoppers and funnels see it, also while it has no memory of its own yet. It exists on the server only, as a client does not know what lies there. */
record ShelfItems(Level level, BlockPos pos) implements IItemHandler {
    @Override
    public int getSlots() {
        return FaeBookshelfBlock.PLACES.size();
    }

    @Override
    public ItemStack getStackInSlot(int place) {
        return FaeBookshelfBlock.kept(level, pos, place).copy();
    }

    @Override
    public ItemStack insertItem(int place, ItemStack stack, boolean simulate) {
        if (stack.isEmpty() || !isItemValid(place, stack) || !getStackInSlot(place).isEmpty()) {
            return stack;
        }
        if (!simulate && !FaeBookshelfBlock.put(level, pos, place, stack.copyWithCount(1))) {
            return stack;
        }
        return stack.copyWithCount(stack.getCount() - 1);
    }

    @Override
    public ItemStack extractItem(int place, int amount, boolean simulate) {
        return amount < 1 ? ItemStack.EMPTY : simulate ? FaeBookshelfBlock.kept(level, pos, place).copyWithCount(1) : FaeBookshelfBlock.take(level, pos, place);
    }

    @Override
    public int getSlotLimit(int place) {
        return 1;
    }

    @Override
    public boolean isItemValid(int place, ItemStack stack) {
        return stack.is(FaeReading.SHELF_THINGS);
    }
}
