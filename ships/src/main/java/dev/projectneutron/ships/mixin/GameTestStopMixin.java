package dev.projectneutron.ships.mixin;

import dev.projectneutron.ships.TestWithShips;
import java.util.Collection;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestTicker;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameTestTicker.class)
abstract class GameTestStopMixin {
    @Shadow
    @Final
    private Collection<GameTestInfo> testInfos;

    @Inject(method = "clear", at = @At("HEAD"))
    private void neutron$stopShips(CallbackInfo info) {
        testInfos.forEach(test -> ((TestWithShips) test).neutron$stop());
    }
}
