package dev.projectneutron.ships.mixin.client;

import dev.projectneutron.ships.client.ClientShips;
import net.createmod.catnip.gui.ScreenOpener;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Remembers which ship a Create screen belongs to, so that its packets reach the ship. */
@Mixin(value = ScreenOpener.class, remap = false)
abstract class ScreenOpenerMixin {
    @Inject(method = "openScreen", at = @At("HEAD"))
    private static void neutron$rememberShip(Screen screen, CallbackInfo ci) {
        ClientShips.requestScreen(screen);
    }
}
