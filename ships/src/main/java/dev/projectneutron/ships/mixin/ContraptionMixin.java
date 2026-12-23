package dev.projectneutron.ships.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.contraptions.Contraption;
import dev.projectneutron.ships.EdgeDrops;
import dev.projectneutron.ships.ShipHostLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Where a contraption cannot put a block back, Create drops the block but forgets what was in it. */
@Mixin(value = Contraption.class, remap = false)
abstract class ContraptionMixin {
    @WrapOperation(method = "addBlocksToWorld", at = @At(
        value = "INVOKE",
        target = "Lnet/minecraft/world/level/block/Block;dropResources(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/entity/BlockEntity;)V"
    ))
    private void neutron$dropContentsToo(
        BlockState state, LevelAccessor level, BlockPos pos, BlockEntity none, Operation<Void> dropBlock, @Local StructureBlockInfo block
    ) {
        BlockEntity contents = null;
        if (level instanceof ShipHostLevel host) {
            contents = EdgeDrops.empty(host, (Contraption) (Object) this, block, state, pos);
        }
        dropBlock.call(state, level, pos, contents);
    }
}
