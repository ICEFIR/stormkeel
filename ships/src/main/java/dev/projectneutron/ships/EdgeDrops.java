package dev.projectneutron.ships;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.api.contraption.storage.item.MountedItemStorage;
import com.simibubi.create.content.contraptions.Contraption;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Containers;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;

/**
 * Items inside a contraption's block that found no place. In an ordinary world that takes bedrock in the way; aboard,
 * everything beside the hull refuses blocks, so it happens whenever an arm swings over the edge.
 */
public final class EdgeDrops {
    private EdgeDrops() {}

    /** Drops what the block held. Returns the block entity if its contents must stay in the dropped item instead. */
    @Nullable
    public static BlockEntity empty(ShipHostLevel host, Contraption contraption, StructureBlockInfo block, BlockState state, BlockPos pos) {
        if (AllBlocks.CREATIVE_CRATE.has(state)) {
            return null; // Its stock is without end.
        }
        BlockEntity blockEntity = block.nbt() == null ? null : BlockEntity.loadStatic(pos, state, block.nbt(), host.registryAccess());
        MountedItemStorage mounted = contraption.getStorage().getAllItemStorages().get(block.pos());
        if (state.getBlock() instanceof ShulkerBoxBlock && blockEntity != null) {
            if (mounted != null) {
                mounted.unmount(host, state, pos, blockEntity);
            }
            return blockEntity;
        }
        // While it moved, the mounted storage was the true content; the saved data is old.
        IItemHandler content = mounted;
        if (content == null && blockEntity != null) {
            blockEntity.setLevel(host);
            content = Capabilities.ItemHandler.BLOCK.getCapability(host, pos, state, blockEntity, null);
        }
        if (content != null) {
            Vec3 at = Vec3.atCenterOf(pos);
            for (int slot = 0; slot < content.getSlots(); slot++) {
                Containers.dropItemStack(host, at.x, at.y, at.z, content.getStackInSlot(slot).copy());
            }
        }
        return null;
    }
}
