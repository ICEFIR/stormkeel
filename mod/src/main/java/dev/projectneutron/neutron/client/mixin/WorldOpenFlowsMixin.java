package dev.projectneutron.neutron.client.mixin;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Says so when the simulation of a world cannot go on, before the game loads any of its data; only the lock on its folder is taken by
 * then, and given back. Without this the server refuses to start and takes the whole game down with it. This has to be a mixin:
 * NeoForge has no event this early.
 */
@Mixin(WorldOpenFlows.class)
abstract class WorldOpenFlowsMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "openWorldLoadLevelData", at = @At("HEAD"), cancellable = true)
    private void neutron$checkSimulation(LevelStorageSource.LevelStorageAccess world, Runnable back, CallbackInfo info) {
        NeutronSimManager.Refused refused = NeutronSimManager.check(world);
        if (refused != null) {
            Neutron.LOGGER.error("World {} is not opened", world.getLevelId(), refused);
            if (Boolean.getBoolean("neutron.endIfRefused")) {
                System.exit(1); // nobody sits before the screen; an error thrown here the game takes for a broken resource pack, and goes on
            }
            Component message = Component.translatable("neutron.world_refused.message", refused.fileIn(minecraft.gameDirectory.toPath()), refused.reason.text());
            minecraft.setScreen(new AlertScreen(back, Component.translatable("neutron.world_refused.title"), message));
            info.cancel();
        }
    }
}
