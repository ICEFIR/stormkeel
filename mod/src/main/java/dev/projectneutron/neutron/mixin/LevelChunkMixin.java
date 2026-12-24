package dev.projectneutron.neutron.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.projectneutron.neutron.compat.BlocksMark;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Every change of a block in a loaded chunk goes through here. */
@Mixin(LevelChunk.class)
abstract class LevelChunkMixin implements BlocksMark {
    @Unique
    private long neutron$mark;
    @Unique
    private long neutron$shapes;

    @Override
    public long neutron$blocksMark() {
        return neutron$mark;
    }

    @Override
    public long neutron$shapesMark() {
        return neutron$shapes;
    }

    /** A chunk that the server sends once more is filled anew, past {@code setBlockState}. */
    @Inject(method = "replaceWithPacketData", at = @At("RETURN"))
    private void neutron$markAll(CallbackInfo info) {
        neutron$shapes++;
    }

    @ModifyExpressionValue(method = "setBlockState", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState neutron$markBlocks(BlockState old, BlockPos pos, BlockState state, boolean isMoving) {
        if (old.isAir() != state.isAir()) {
            neutron$mark++;
        }
        if (old != state && (old.canOcclude() || state.canOcclude())) {
            neutron$shapes++;
        }
        return old;
    }
}
