package dev.projectneutron.neutron.mixin;

import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.util.RandomSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * The game puts its tests at a random place up to 15 million blocks out, where a ship may fall through the ground. Ours stand near the middle, always at
 * the same place, away from the spawn.
 */
@Mixin(GameTestServer.class)
abstract class GameTestServerMixin {
    @Redirect(method = "startTests", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/RandomSource;nextIntBetweenInclusive(II)I"), require = 2)
    private int neutron$nearTheMiddle(RandomSource random, int least, int most) {
        return -3000;
    }
}
