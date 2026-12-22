package dev.projectneutron.neutron.client.mixin;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import dev.projectneutron.neutron.sim.NeutronWorldSavedData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Says so when the simulation of a world cannot go on, before anything of the world is opened. Without this the server refuses to
 * start and takes the whole game down with it. This has to be a mixin: NeoForge has no event before a world is opened.
 */
@Mixin(WorldOpenFlows.class)
abstract class WorldOpenFlowsMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "openWorldLoadLevelData", at = @At("HEAD"), cancellable = true)
    private void neutron$checkSimulation(LevelStorageSource.LevelStorageAccess world, Runnable back, CallbackInfo info) {
        NeutronSimManager.Refused refused = NeutronSimManager.check(NeutronWorldSavedData.file(world.getLevelPath(LevelResource.ROOT)));
        if (refused != null) {
            NeutronMod.LOGGER.error("World {} is not opened", world.getLevelId(), refused);
            world.safeClose();
            String file = NeutronWorldSavedData.file(minecraft.getLevelSource().getBaseDir().getFileName().resolve(world.getLevelId())).toString();
            minecraft.setScreen(new AlertScreen(back, Component.translatable("neutron.world_refused.title"), Component.translatable("neutron.world_refused.message", file, refused.reason)));
            info.cancel();
        }
    }
}
