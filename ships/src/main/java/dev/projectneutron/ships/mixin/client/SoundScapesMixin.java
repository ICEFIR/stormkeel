package dev.projectneutron.ships.mixin.client;

import com.simibubi.create.foundation.sound.SoundScapes;
import dev.projectneutron.ships.client.ClientShips;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Create's machine hum takes a bare block position: give it the drawn one. */
@Mixin(value = SoundScapes.class, remap = false)
abstract class SoundScapesMixin {
    @ModifyVariable(method = "play", at = @At("HEAD"), argsOnly = true)
    private static BlockPos neutron$humAtDrawnPosition(BlockPos pos) {
        return ClientShips.drawnPosition(pos);
    }
}
