package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.net.NeutronLabActionPayload;
import dev.projectneutron.neutron.net.NeutronOpenLabPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Client-only Dev/Creative Neutron Test Lab UI (`/neutron lab`, `Dist.CLIENT` only).
 *
 * Uses native NeoForge 1.21.1 `Screen` + `Button` widgets (zero external UI mod dependencies).
 * Every action transmits a server-validated `NeutronLabActionPayload` so the server remains
 * 100% authoritative over spawns, damage, shields, and Rust SIMD steps (D-004, D-008).
 */
public final class NeutronLabScreen extends Screen {
    private static final String[] EMPIRE_NAMES = {
        "Empire: Solaric (Human)",
        "Empire: Koldrun (Dwarf)",
        "Empire: Ilora (Ilora)"
    };

    private final NeutronOpenLabPayload snapshot;
    private int selectedEmpire = 0;
    private Button empireButton;
    private Button hudToggleButton;

    public NeutronLabScreen(NeutronOpenLabPayload snapshot) {
        super(Component.literal("Stormkeel — Test Lab (v0.10-alpha)"));
        this.snapshot = snapshot;
    }

    public static void openFromPayload(NeutronOpenLabPayload payload) {
        Minecraft.getInstance().setScreen(new NeutronLabScreen(payload));
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        int top = Math.max(36, this.height / 2 - 110);
        int colW = 164;
        int gap = 10;
        int leftX = cx - colW - (gap / 2);
        int rightX = cx + (gap / 2);
        int rowH = 22;

        // Top controls: Empire palette selector + Telemetry HUD toggle
        this.empireButton = this.addRenderableWidget(
            Button.builder(Component.literal(EMPIRE_NAMES[selectedEmpire]), btn -> {
                selectedEmpire = (selectedEmpire + 1) % EMPIRE_NAMES.length;
                btn.setMessage(Component.literal(EMPIRE_NAMES[selectedEmpire]));
            }).bounds(leftX, top, colW, 20).build()
        );
        this.hudToggleButton = this.addRenderableWidget(
            Button.builder(hudButtonLabel(), btn -> {
                NeutronLabHudOverlay.toggleEnabled();
                btn.setMessage(hudButtonLabel());
            }).bounds(rightX, top, colW, 20).build()
        );

        int y = top + 28;
        // Left column: Premade Playable Ships & Drydock
        addActionButton(leftX, y, colW, "Spawn: Gunboat Skiff", NeutronLabActionPayload.ACTION_SPAWN_SKIFF);
        addActionButton(leftX, y + rowH, colW, "Spawn: AA Flak Destroyer", NeutronLabActionPayload.ACTION_SPAWN_DESTROYER);
        addActionButton(leftX, y + rowH * 2, colW, "Spawn: Beam Cruiser", NeutronLabActionPayload.ACTION_SPAWN_CRUISER);
        addActionButton(leftX, y + rowH * 3, colW, "Spawn: Drydock Slipway", NeutronLabActionPayload.ACTION_SPAWN_DRYDOCK);
        addActionButton(leftX, y + rowH * 4 + 6, colW, "Scenario: Pipe Breach", NeutronLabActionPayload.ACTION_DEMO_PIPE_BREACH);
        addActionButton(leftX, y + rowH * 5 + 6, colW, "Scenario: Isolation Valve", NeutronLabActionPayload.ACTION_DEMO_ISOLATION_VALVE);

        // Right column: Live Combat & Sim Demos
        addActionButton(rightX, y, colW, "Demo: Swarm Missile Salvo", NeutronLabActionPayload.ACTION_DEMO_SWARM_SALVO);
        addActionButton(rightX, y + rowH, colW, "Demo: Carrier Wing vs AA", NeutronLabActionPayload.ACTION_DEMO_CARRIER_VS_AA);
        addActionButton(rightX, y + rowH * 2, colW, "Demo: 2000mm Torp vs CIWS", NeutronLabActionPayload.ACTION_DEMO_TORPEDO_CIWS);
        addActionButton(rightX, y + rowH * 3, colW, "Demo: 400mm AP vs ERA", NeutronLabActionPayload.ACTION_DEMO_ARMOR_RANGE);
        addActionButton(rightX, y + rowH * 4 + 6, colW, "Demo: Drydock Weld Step", NeutronLabActionPayload.ACTION_DEMO_DRYDOCK_REPAIR);
        addActionButton(rightX, y + rowH * 5 + 6, colW, "Demo: 150ms Lag-Comp Ray", NeutronLabActionPayload.ACTION_DEMO_LAG_COMP);

        this.addRenderableWidget(
            Button.builder(Component.literal("Close Lab"), btn -> this.onClose())
                .bounds(cx - 60, y + rowH * 6 + 14, 120, 20)
                .build()
        );
    }

    private void addActionButton(int x, int y, int width, String label, int actionId) {
        this.addRenderableWidget(
            Button.builder(Component.literal(label), btn -> {
                PacketDistributor.sendToServer(new NeutronLabActionPayload(actionId, selectedEmpire));
                this.onClose();
            }).bounds(x, y, width, 20).build()
        );
    }

    private static Component hudButtonLabel() {
        return Component.literal("Lab HUD: " + (NeutronLabHudOverlay.isEnabled() ? "ON" : "OFF"));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        int cx = this.width / 2;
        int top = Math.max(36, this.height / 2 - 110);
        graphics.drawCenteredString(this.font, this.title, cx, top - 24, 0xFFF2C94C);
        String telemetry = String.format(
            "Rust SIMD ABI v%d | Tick %d | Step %dus | Shields: %d | Drydocks: %d",
            snapshot.abiVersion(),
            snapshot.serverTick(),
            snapshot.lastStepMicros(),
            snapshot.trackedShields(),
            snapshot.trackedDrydocks()
        );
        graphics.drawCenteredString(this.font, telemetry, cx, top - 12, 0xFF8BE9FD);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
