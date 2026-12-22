package dev.projectneutron.neutron.client.mixin;

import dev.projectneutron.neutron.block.line.Joints;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Redraws every line whose joints a changed block can reach. The game itself redraws only one block around a change, so a line
 * two blocks away in the next chunk section would keep its old end. No block or event hook hears of a removed block here.
 */
@Mixin(ClientLevel.class)
abstract class ClientLevelMixin {
    @Shadow
    @Final
    private LevelRenderer levelRenderer;

    @Inject(method = "setBlocksDirty", at = @At("TAIL"))
    private void neutron$redrawLines(BlockPos pos, BlockState old, BlockState now, CallbackInfo info) {
        if (Joints.moved((ClientLevel) (Object) this, pos, old, now)) {
            int far = Joints.REACH - 1;   // the renderer adds one
            levelRenderer.setBlocksDirty(pos.getX() - far, pos.getY() - far, pos.getZ() - far, pos.getX() + far, pos.getY() + far, pos.getZ() + far);
        }
    }
}
