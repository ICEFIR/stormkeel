package dev.projectneutron.neutron.mixin;

import dev.projectneutron.neutron.gametest.Awake;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * The game wakes only the few chunks of a test's own room. Whether the land beside it ran hung on where the test happened to stand, and every new test
 * moved the others. Now all land within {@link Awake#AROUND} blocks runs before a test begins, and until it ends.
 */
@Mixin(GameTestInfo.class)
abstract class GameTestInfoMixin {
    /** So long the land may take, on a busy machine and for all tests of a batch together. */
    @Unique
    private static final long NEUTRON$PATIENCE = TimeUnit.MINUTES.toNanos(2);

    @Shadow
    @Final
    private ServerLevel level;
    @Shadow
    private long startTick;
    @Unique
    private BooleanSupplier neutron$runs;
    @Unique
    private long neutron$since;
    @Unique
    private long neutron$end;

    @Inject(method = "prepareTestStructure", at = @At("RETURN"))
    private void neutron$wake(CallbackInfoReturnable<GameTestInfo> info) {
        neutron$runs = Awake.around((GameTestInfo) (Object) this);
        neutron$since = level.getGameTime();
        neutron$end = System.nanoTime() + NEUTRON$PATIENCE;
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void neutron$wait(GameTestRunner runner, CallbackInfo info) {
        if (neutron$runs == null) {
            return;
        }
        boolean runs = neutron$runs.getAsBoolean();
        if (!runs && System.nanoTime() - neutron$end < 0) {
            info.cancel();
            return;
        }
        neutron$runs = null;
        startTick += level.getGameTime() - neutron$since; // a test that is run again in its old room has a clock already, and waiting is no part of its time
        if (!runs) { // as its first step, so that all who wait for its end hear of it
            ((GameTestInfo) (Object) this).setRunAtTickTime(0, () -> {
                throw new GameTestAssertException("the land round this test does not wake up");
            });
        }
    }
}
