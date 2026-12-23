package dev.projectneutron.neutron.flora;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.Clearable;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;

/** The flowers in a holder, one in each slot. It never ticks; the client draws them as part of the holder's own model. */
public class HolderEntity extends BlockEntity implements Clearable {
    /** For each slot the blocks to draw in it from below; none if it is empty. */
    public static final ModelProperty<List<List<BlockState>>> SHOWN = new ModelProperty<>();

    private final NonNullList<ItemStack> flowers;

    HolderEntity(BlockPos pos, BlockState state) {
        super(FaeDecor.HOLDER.get(), pos, state);
        flowers = NonNullList.withSize(((HolderBlock) state.getBlock()).row.slots().size(), ItemStack.EMPTY);
    }

    /** Puts one of the stack into the first empty slot. */
    boolean put(ItemStack stack) {
        int free = flowers.indexOf(flowers.stream().filter(ItemStack::isEmpty).findFirst().orElse(null));
        if (free < 0) {
            return false;
        }
        flowers.set(free, stack.copyWithCount(1));
        changed();
        return true;
    }

    /** Takes the last flower out again. */
    ItemStack take() {
        for (int slot = flowers.size() - 1; slot >= 0; slot--) {
            if (!flowers.get(slot).isEmpty()) {
                ItemStack flower = flowers.set(slot, ItemStack.EMPTY);
                changed();
                return flower;
            }
        }
        return ItemStack.EMPTY;
    }

    /** Whoever moves a holder with its contents empties the old one first, so that it drops nothing. */
    @Override
    public void clearContent() {
        flowers.clear();
        changed();
    }

    public List<ItemStack> flowers() {
        return flowers.stream().filter(stack -> !stack.isEmpty()).toList();
    }

    public List<List<BlockState>> shown() {
        return flowers.stream().map(HolderEntity::shown).toList();
    }

    /** A cut night flower stays open. */
    private static List<BlockState> shown(ItemStack stack) {
        if (!(stack.getItem() instanceof BlockItem item)) {
            return List.of();
        }
        BlockState state = item.getBlock().defaultBlockState();
        if (item.getBlock() instanceof DoublePlantBlock) {
            return List.of(state, state.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER));
        }
        return List.of(item.getBlock() instanceof NightFlowerBlock ? state.setValue(NightFlowerBlock.OPEN, NightFlowerBlock.WIDE) : state);
    }

    private void changed() {
        setChanged();
        if (level != null) {
            light();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    /** The holder is as bright as the brightest flower in it. */
    private void light() {
        var lights = level.getAuxLightManager(worldPosition);
        if (lights != null) {
            lights.setLightAt(worldPosition, shown().stream().flatMap(List::stream).mapToInt(BlockState::getLightEmission).max().orElse(0));
        }
    }

    @Override
    public void onLoad() {
        super.onLoad();
        light();
        requestModelDataUpdate();
    }

    @Override
    public ModelData getModelData() {
        return ModelData.of(SHOWN, shown());
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        ContainerHelper.saveAllItems(tag, flowers, registries);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        flowers.clear();
        ContainerHelper.loadAllItems(tag, flowers, registries);
        if (level != null) {
            light();   // filled after it was put, as a command or a ship does it
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveCustomOnly(registries);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public void onDataPacket(Connection connection, ClientboundBlockEntityDataPacket packet, HolderLookup.Provider registries) {
        super.onDataPacket(connection, packet, registries);
        requestModelDataUpdate();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_IMMEDIATE);
    }
}
