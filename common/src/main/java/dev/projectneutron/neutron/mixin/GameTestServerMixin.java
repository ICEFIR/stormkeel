package dev.projectneutron.neutron.mixin;

import dev.projectneutron.neutron.gametest.Leftovers;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.MultipleTestTracker;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The game puts its tests at a random place up to 15 million blocks out, where a ship may fall through the ground. Ours stand near the middle, always at
 * the same place, away from the spawn. And they are only over, and only passed, when nothing of them is left.
 */
@Mixin(GameTestServer.class)
abstract class GameTestServerMixin {
    @Redirect(method = "startTests", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/RandomSource;nextIntBetweenInclusive(II)I"), require = 2)
    private int neutron$nearTheMiddle(RandomSource random, int least, int most) {
        return -3000;
    }

    @Inject(method = "startTests", at = @At("HEAD"))
    private void neutron$before(ServerLevel level, CallbackInfo info) {
        Leftovers.begin(level.getServer());
    }

    @Redirect(method = "tickServer", at = @At(value = "INVOKE", target = "Lnet/minecraft/gametest/framework/MultipleTestTracker;isDone()Z"))
    private boolean neutron$over(MultipleTestTracker tests) {
        return tests.isDone() && Leftovers.settled((MinecraftServer) (Object) this);
    }

    @Redirect(method = "tickServer", at = @At(value = "INVOKE", target = "Lnet/minecraft/gametest/framework/MultipleTestTracker;hasFailedRequired()Z"))
    private boolean neutron$failed(MultipleTestTracker tests) {
        return tests.hasFailedRequired() || Leftovers.found();
    }

    /** The number with which the game ends, and 0 means that all is well. */
    @Redirect(method = "onServerExit", at = @At(value = "INVOKE", target = "Lnet/minecraft/gametest/framework/MultipleTestTracker;getFailedRequiredCount()I"))
    private int neutron$exit(MultipleTestTracker tests) {
        return Math.max(tests.getFailedRequiredCount(), Leftovers.found() ? 1 : 0);
    }
}
