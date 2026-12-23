package dev.projectneutron.neutron.client.module;

import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.jetbrains.annotations.Nullable;

/** What the crosshair is on. The only place where the ghosts of modules ask the game for it, so that another ship engine can put its own level and places here. */
record Sight(Level level, BlockHitResult hit) {
    static @Nullable Sight now() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level != null && mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK ? new Sight(mc.level, hit) : null;
    }
}
