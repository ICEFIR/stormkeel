package dev.projectneutron.ships.mixin;

import dev.projectneutron.ships.ServerShips;
import dev.projectneutron.ships.ShipChunk;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Keeps whether a hull stands in it, and tells the ships what changes in the ground. No event of NeoForge covers every change. */
@Mixin(LevelChunk.class)
abstract class LevelChunkMixin implements ShipChunk {
    @Unique
    private boolean neutron$hull;

    @Override
    public void neutron$setHull(boolean hull) {
        neutron$hull = hull;
    }

    @Override
    public boolean neutron$isHull() {
        return neutron$hull;
    }

    @Shadow
    @Final
    Level level;

    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void neutron$tellShips(BlockPos pos, BlockState now, boolean moved, CallbackInfoReturnable<BlockState> cir) {
        BlockState before = cir.getReturnValue();
        if (before != null && level instanceof ServerLevel server) {
            ServerShips.blockChanged(server, pos, before, now);
        }
    }
}
