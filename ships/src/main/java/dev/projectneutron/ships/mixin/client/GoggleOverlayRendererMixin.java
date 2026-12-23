package dev.projectneutron.ships.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.simibubi.create.content.equipment.goggles.GoggleOverlayRenderer;
import dev.projectneutron.ships.client.ClientShips;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;

/** Engineer's goggles read the ship block under the crosshair. */
@Mixin(value = GoggleOverlayRenderer.class, remap = false)
abstract class GoggleOverlayRendererMixin {
    @WrapMethod(method = "renderOverlay")
    private static void neutron$readShipBlock(GuiGraphics graphics, DeltaTracker delta, Operation<Void> original) {
        ClientShips.aimed(() -> original.call(graphics, delta));
    }
}
