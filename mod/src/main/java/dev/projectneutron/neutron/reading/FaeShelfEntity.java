package dev.projectneutron.neutron.reading;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Clearable;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** What players put on a shelf. It is there only while something lies in it; see {@link FaeBookshelfBlock.Shown}. */
public final class FaeShelfEntity extends BlockEntity implements Clearable {
    private final NonNullList<ItemStack> items = NonNullList.withSize(FaeBookshelfBlock.PLACES.size(), ItemStack.EMPTY);

    FaeShelfEntity(BlockPos pos, BlockState state) {
        super(FaeReading.SHELF_ENTITY.get(), pos, state);
    }

    ItemStack get(int place) {
        return items.get(place);
    }

    void set(int place, ItemStack stack) {
        items.set(place, stack);
    }

    /** All that lay in it, and nothing stays. */
    List<ItemStack> empty() {
        List<ItemStack> all = items.stream().filter(stack -> !stack.isEmpty()).toList();
        items.clear();
        return all;
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (!level.isClientSide) {
            FaeBookshelfBlock.settle(level, worldPosition, this);
        }
    }

    /** On a client nobody removes it when the last thing leaves, unless it says here that it no longer fits. */
    @Override
    public boolean isValidBlockState(BlockState state) {
        return super.isValidBlockState(state) && (level == null || !level.isClientSide || FaeBookshelfBlock.holds(state));
    }

    public int count() {
        return (int) items.stream().filter(stack -> !stack.isEmpty()).count();
    }

    @Override
    public void clearContent() {
        items.clear();
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        items.clear();
        ContainerHelper.loadAllItems(tag, items, registries);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        ContainerHelper.saveAllItems(tag, items, registries);
    }
}
