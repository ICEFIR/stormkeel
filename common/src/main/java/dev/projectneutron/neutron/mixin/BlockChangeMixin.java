package dev.projectneutron.neutron.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** What a round has broken and still stands must not go if somebody has put another block there. */
@Mixin(LevelChunk.class)
abstract class BlockChangeMixin {
    @Shadow
    @Final
    Level level;

    @ModifyExpressionValue(method = "setBlockState", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState neutron$tellRounds(BlockState old, BlockPos pos, BlockState state, boolean isMoving) {
        if (!old.is(state.getBlock()) && level instanceof ServerLevel server) {
            NeutronSimManager.getInstance().onBlockReplaced(server, pos);
        }
        return old;
    }
}
