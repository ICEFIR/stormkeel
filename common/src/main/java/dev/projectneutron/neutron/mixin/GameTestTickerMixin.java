package dev.projectneutron.neutron.mixin;

import dev.projectneutron.neutron.gametest.Awake;
import net.minecraft.gametest.framework.GameTestTicker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tests that somebody stops never hear that they are over, so their land is let go here. */
@Mixin(GameTestTicker.class)
abstract class GameTestTickerMixin {
    @Inject(method = "clear", at = @At("HEAD"))
    private void neutron$letGo(CallbackInfo info) {
        Awake.letGo();
    }
}
