package dev.projectneutron.ships.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalIntRef;
import dev.projectneutron.ships.ServerShips;
import dev.projectneutron.ships.ShipChunk;
import dev.projectneutron.ships.ShipHostLevel;
import java.util.List;
import java.util.Queue;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Sends block, block entity and modded chunk broadcasts of the host level to the ship's relay. */
@Mixin(ChunkMap.class)
abstract class ChunkMapMixin {
    @Shadow
    @Final
    ServerLevel level;

    @Inject(method = "getPlayers", at = @At("HEAD"), cancellable = true)
    private void neutron$trackByRelay(ChunkPos pos, boolean borderOnly, CallbackInfoReturnable<List<ServerPlayer>> cir) {
        if (level instanceof ShipHostLevel) {
            cir.setReturnValue(ServerShips.get().relayFor(pos));
        }
    }

    /** Around each hull lie chunks that nothing can ever be written to. They are not worth a place on disk. */
    @Inject(method = "save(Lnet/minecraft/world/level/chunk/ChunkAccess;)Z", at = @At("HEAD"), cancellable = true)
    private void neutron$saveHullsOnly(ChunkAccess chunk, CallbackInfoReturnable<Boolean> cir) {
        if (level instanceof ShipHostLevel && !ServerShips.get().isHull(chunk.getPos())
            && !((chunk instanceof ImposterProtoChunk made ? made.getWrapped() : chunk) instanceof ShipChunk hull && hull.neutron$isHull())) {
            chunk.setUnsaved(false);
            cir.setReturnValue(false);
        }
    }

    /**
     * Minecraft can hang for ever while it shuts down, in any level. The step that unloads a chunk puts itself back in the
     * queue while that chunk is still loading, and the loading needs this same thread. With no time limit, as in a shutdown,
     * the loop then never ends. Each call now runs only the steps that were waiting when it began.
     */
    @WrapOperation(method = "processUnloads", at = @At(value = "INVOKE", target = "Ljava/util/Queue;poll()Ljava/lang/Object;"))
    private Object neutron$endUnloading(Queue<?> steps, Operation<Object> poll, @Share("left") LocalIntRef left) {
        if (left.get() == 0) {
            left.set(steps.size() + 1); // first turn of this call
        }
        left.set(left.get() - 1);
        return left.get() == 0 ? null : poll.call(steps);
    }
}
