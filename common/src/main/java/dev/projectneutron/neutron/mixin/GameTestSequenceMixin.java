package dev.projectneutron.neutron.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.projectneutron.neutron.Neutron;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestSequence;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * A test that has failed does nothing more. The game only notes the failure and goes on with the next steps of the same tick, so what they built stood in the
 * place of the tests that came after. And whatever goes wrong in a step fails that test: only a failed check did, all else ended the server and every later test with it.
 */
@Mixin(GameTestSequence.class)
abstract class GameTestSequenceMixin {
    @Shadow
    @Final
    GameTestInfo parent;

    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE", target = "Ljava/util/Iterator;hasNext()Z"))
    private boolean neutron$goesOn(boolean hasNext) {
        return hasNext && !parent.hasFailed();
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Ljava/lang/Runnable;run()V"))
    private void neutron$failsAlone(Runnable step, Operation<Void> run) {
        try {
            run.call(step);
        } catch (GameTestAssertException e) {
            throw e; // the game's own way to say that a step has to wait
        } catch (RuntimeException | AssertionError e) {
            Neutron.LOGGER.error("{} went wrong", parent.getTestName(), e);
            parent.fail(e);
        }
    }
}
