package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.sim.NativeSimBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

/**
 * Compact toggleable client-only HUD overlay (`Dist.CLIENT`) showing live Stormkeel
 * 3D shield dome, drydock wireframe, and interpolated actor telemetry during playtesting.
 * Defaults to OFF so Survival players only see it when explicitly enabled in `/neutron lab`.
 */
public final class NeutronLabHudOverlay {
    private static volatile boolean enabled = false;

    private NeutronLabHudOverlay() {}

    public static boolean isEnabled() {
        return enabled;
    }

    public static void toggleEnabled() {
        enabled = !enabled;
    }

    public static void onRenderGuiPost(RenderGuiEvent.Post event) {
        if (!enabled) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.options.hideGui) {
            return;
        }
        int shields = NeutronClientRenderer.activeShieldCount();
        int drydocks = NeutronClientRenderer.activeDrydockCount();
        int actors = NeutronClientRenderer.activeActorCount();
        if (shields == 0 && drydocks == 0 && actors == 0) {
            return;
        }

        GuiGraphics g = event.getGuiGraphics();
        String line1 = "NEUTRON LAB [ABI v" + NativeSimBridge.ABI_VERSION + "]";
        String line2 = String.format("Shields: %d | Drydocks: %d | Actors: %d", shields, drydocks, actors);
        int w = Math.max(mc.font.width(line1), mc.font.width(line2)) + 12;
        int x = 8;
        int y = 8;
        g.fill(x, y, x + w, y + 28, 0x9010141C);
        g.drawString(mc.font, line1, x + 6, y + 4, 0xFFF2C94C, true);
        g.drawString(mc.font, line2, x + 6, y + 15, 0xFF8BE9FD, true);
    }
}
