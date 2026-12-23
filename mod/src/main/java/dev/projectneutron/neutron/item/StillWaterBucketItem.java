package dev.projectneutron.neutron.item;

import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.block.StillWaterBlock;
import net.minecraft.advancements.CriteriaTriggers;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/** A bucket of still water. The game's own bucket item pours only liquids that flow. The pond is laid for the way the player looks. */
public class StillWaterBucketItem extends Item {
    StillWaterBucketItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack bucket = player.getItemInHand(hand);
        BlockHitResult hit = getPlayerPOVHitResult(level, player, ClipContext.Fluid.NONE);
        if (hit.getType() != HitResult.Type.BLOCK) {
            return InteractionResultHolder.pass(bucket);
        }
        BlockPos clicked = hit.getBlockPos();
        BlockPos pos = level.getBlockState(clicked).canBeReplaced() ? clicked : clicked.relative(hit.getDirection());
        BlockState there = level.getBlockState(pos);
        if (!level.mayInteract(player, clicked) || !player.mayUseItemAt(pos, hit.getDirection(), bucket) || !there.canBeReplaced() || there.getBlock() instanceof StillWaterBlock) {
            return InteractionResultHolder.fail(bucket);
        }
        if (!level.isClientSide && there.getFluidState().isEmpty()) {
            level.destroyBlock(pos, true);
        }
        BlockState water = NeutronBlocks.STILL_WATER.get().defaultBlockState().setValue(StillWaterBlock.AXIS, player.getDirection().getAxis());
        if (!level.setBlock(pos, water, Block.UPDATE_ALL_IMMEDIATE)) {
            return InteractionResultHolder.fail(bucket);
        }
        level.playSound(player, pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 1, 1);
        level.gameEvent(player, GameEvent.FLUID_PLACE, pos);
        if (player instanceof ServerPlayer who) {
            CriteriaTriggers.PLACED_BLOCK.trigger(who, pos, bucket);
        }
        player.awardStat(Stats.ITEM_USED.get(this));
        return InteractionResultHolder.sidedSuccess(ItemUtils.createFilledResult(bucket, player, BucketItem.getEmptySuccessItem(bucket, player)), level.isClientSide);
    }
}
