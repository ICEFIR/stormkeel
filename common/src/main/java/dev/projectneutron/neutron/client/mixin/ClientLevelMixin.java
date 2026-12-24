package dev.projectneutron.neutron.client.mixin;

import dev.projectneutron.neutron.block.ForgeStreamBlock;
import dev.projectneutron.neutron.block.VeilSteps;
import dev.projectneutron.neutron.block.VeilglassBlock;
import dev.projectneutron.neutron.block.line.Joints;
import dev.projectneutron.neutron.compat.Surroundings;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Redraws the lines whose joints a changed block can reach, the row of a lava stream, whose lanes hang on its width, and veilglass whose slants hang on what stands two blocks away; for any other change it does nothing. The game redraws only one block
 * around a change, so a line two blocks away in the next chunk section would keep its old end, and a stream its old lanes. This has to be a mixin: NeoForge's
 * block events fire on the server only, and on the client a block hears of its own arrival but not of its removal.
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
        for (BlockState state : old == now ? new BlockState[0] : new BlockState[] {old, now}) {
            if (state.getBlock() instanceof ForgeStreamBlock) {
                boolean alongX = ForgeStreamBlock.across(state.getValue(ForgeStreamBlock.FACING)).getAxis() == Direction.Axis.X;
                int x = alongX ? ForgeStreamBlock.SIGHT - 1 : 0, z = alongX ? 0 : ForgeStreamBlock.SIGHT - 1;
                levelRenderer.setBlocksDirty(pos.getX() - x, pos.getY(), pos.getZ() - z, pos.getX() + x, pos.getY(), pos.getZ() + z);
            }
        }
        if (old != now) {
            ClientLevel level = (ClientLevel) (Object) this;
            VeilSteps.redraw(at -> Surroundings.state(level, pos, at).getBlock() instanceof VeilglassBlock, pos,
                at -> levelRenderer.setBlocksDirty(at.getX(), at.getY(), at.getZ(), at.getX(), at.getY(), at.getZ()));
        }
    }
}
