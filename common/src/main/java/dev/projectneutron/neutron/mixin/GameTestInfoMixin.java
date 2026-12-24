package dev.projectneutron.neutron.mixin;

import dev.projectneutron.neutron.gametest.Awake;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestRunner;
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
    private long startTick;
    @Shadow
    private Throwable error;
    @Unique
    private BooleanSupplier neutron$runs;
    @Unique
    private int neutron$waited;
    @Unique
    private long neutron$end;

    /** What went wrong first is what one wants to read. */
    @Inject(method = "fail", at = @At("HEAD"), cancellable = true)
    private void neutron$firstOnly(Throwable e, CallbackInfo info) {
        if (error != null) {
            info.cancel();
        }
    }

    @Inject(method = "prepareTestStructure", at = @At("RETURN"))
    private void neutron$wake(CallbackInfoReturnable<GameTestInfo> info) {
        neutron$runs = Awake.around((GameTestInfo) (Object) this);
        neutron$waited = 0;
        neutron$end = System.nanoTime() + NEUTRON$PATIENCE;
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void neutron$wait(GameTestRunner runner, CallbackInfo info) {
        if (runner == null) { // all tests were stopped by one before it in this tick
            info.cancel();
            return;
        }
        if (neutron$runs == null) {
            return;
        }
        boolean runs = neutron$runs.getAsBoolean();
        if (!runs && System.nanoTime() - neutron$end < 0) {
            neutron$waited++;
            info.cancel();
            return;
        }
        neutron$runs = null;
        startTick += neutron$waited; // a test that is run again in its old room has a clock already, and waiting is no part of its time
        if (!runs) { // it ends here, without having begun, and all who wait for its end hear of it
            GameTestInfo test = (GameTestInfo) (Object) this;
            test.fail(new GameTestAssertException("the land round this test does not wake up"));
            test.getListeners().forEach(listener -> listener.testFailed(test, runner));
            info.cancel();
        }
    }
}
