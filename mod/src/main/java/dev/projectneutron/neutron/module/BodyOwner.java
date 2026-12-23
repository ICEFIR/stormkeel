package dev.projectneutron.neutron.module;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.phys.BlockHitResult;

/** The block entity whose module fills spaces with {@link ModuleBodyBlock}. */
public interface BodyOwner {
    /** Whether it has put this part there. */
    boolean owns(BlockPos space, int part);

    /** One of its spaces is gone, and nobody asked it: a command, or another mod. */
    void bodyLost(BlockPos space);

    /** One of its spaces was broken by hand or in a blast. */
    void bodyBroken(BlockPos space, boolean drops);

    ItemInteractionResult bodyUsed(ItemStack stack, Player player, BlockHitResult hit);

    InteractionResult bodyWrenched(UseOnContext context, boolean back);

    ItemStack bodyPicked(BlockPos space);

    /** Something beside one of its spaces changed, perhaps redstone. */
    void signalChanged();
}
