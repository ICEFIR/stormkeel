package dev.projectneutron.neutron.client.look;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;

/** Whether the eye is in a liquid, of whatever mod. Also the game tests ask it, on a server: nothing here may need a client. */
public final class Immersion {
    private Immersion() {}

    /**
     * Word for word the question that NeoForge asks before it lets a liquid lay its fog (ClientHooks.onFogRender): of the level, at the block of the eye
     * in the world. So both see the same pond or none, also aboard a ship.
     */
    public static boolean isBelowSurface(BlockGetter level, Vec3 eye) {
        BlockPos at = BlockPos.containing(eye);
        FluidState liquid = level.getFluidState(at);
        return !liquid.isEmpty() && eye.y < at.getY() + liquid.getHeight(level, at);
    }
}
