package dev.projectneutron.neutron.mixin;

import dev.projectneutron.neutron.gametest.Awake;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestRunner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.BooleanSupplier;

/**
 * The game wakes only the few chunks of a test's own room. Whether the land beside it ran hung on where the test happened to stand, and every new test
 * moved the others. Now all land within {@link Awake#AROUND} blocks runs before a test begins, and until it ends.
 */
@Mixin(GameTestInfo.class)
abstract class GameTestInfoMixin {
    @Unique
    private BooleanSupplier neutron$runs;

    @Inject(method = "prepareTestStructure", at = @At("RETURN"))
    private void neutron$wake(CallbackInfoReturnable<GameTestInfo> info) {
        neutron$runs = Awake.around((GameTestInfo) (Object) this);
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void neutron$wait(GameTestRunner runner, CallbackInfo info) {
        if (neutron$runs != null) {
            if (neutron$runs.getAsBoolean()) {
                neutron$runs = null;
            } else {
                info.cancel(); // its time has not begun
            }
        }
    }
}
