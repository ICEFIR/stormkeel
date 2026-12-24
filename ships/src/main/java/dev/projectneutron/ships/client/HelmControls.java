package dev.projectneutron.ships.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.projectneutron.ships.HelmPackets;
import dev.projectneutron.ships.NeutronShips;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.Input;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.Locale;

/** While the player has a ship's wheel, the keys go to the ship, the feet stay where they are, and bars show what is asked for. */
public final class HelmControls {
    private static final KeyMapping BY_HAND = new KeyMapping("key.neutron_ships.by_hand", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R, "key.categories.neutron_ships");
    private static final int WIDE = 80;
    /** Of the letters elsewhere on the screen. */
    private static final float SMALL = 0.75f;
    /** Ticks for which the keys are named after somebody took the wheel. */
    private static final int EXPLAINED = 200;

    /** What the server said last, or null without a wheel. */
    @Nullable
    private static HelmPackets.State state;
    private static boolean byHand;
    private static int sent;
    private static int ticksSinceSent;
    private static int ticksAtWheel;

    private HelmControls() {}

    public static void register(IEventBus modBus) {
        modBus.addListener((RegisterKeyMappingsEvent event) -> event.register(BY_HAND));
        modBus.addListener((RegisterGuiLayersEvent event) -> event.registerAbove(
            VanillaGuiLayers.HOTBAR, ResourceLocation.fromNamespaceAndPath(NeutronShips.MOD_ID, "helm"), HelmControls::draw));
        NeoForge.EVENT_BUS.addListener((MovementInputUpdateEvent event) -> steer(event.getInput()));
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> state = null);
    }

    static boolean hasWheel() {
        return state != null;
    }

    static void receive(HelmPackets.State now) {
        if (!now.yours()) {
            if (state != null && state.ship() == now.ship()) {
                state = null;
            }
            return;
        }
        if (state == null || state.ship() != now.ship()) {
            byHand = false;
            sent = -1; // Tell it all at once.
            ticksAtWheel = 0;
            while (BY_HAND.consumeClick()) {
                // Pressed before there was a wheel to switch.
            }
        }
        state = now;
    }

    private static void steer(Input input) {
        if (state == null) {
            return;
        }
        if (ShipRiding.ship() == null || ShipRiding.ship().id != state.ship()) {
            state = null;
            return;
        }
        ticksAtWheel++;
        while (BY_HAND.consumeClick()) {
            byHand = !byHand;
        }
        int down = (input.up ? HelmPackets.AHEAD : 0) | (input.down ? HelmPackets.ASTERN : 0) | (input.left ? HelmPackets.PORT : 0)
            | (input.right ? HelmPackets.STARBOARD : 0) | (input.jumping ? HelmPackets.UP : 0)
            | (Minecraft.getInstance().screen == null && Minecraft.getInstance().options.keySprint.isDown() ? HelmPackets.DOWN : 0)
            | (input.shiftKeyDown ? HelmPackets.LEAVE : 0) | (byHand ? HelmPackets.BY_HAND : 0);
        if (down != sent || ++ticksSinceSent >= HelmPackets.REPEAT) {
            sent = down;
            ticksSinceSent = 0;
            PacketDistributor.sendToServer(new HelmPackets.Keys(state.ship(), (byte) down));
        }
        input.up = false;
        input.down = false;
        input.left = false;
        input.right = false;
        input.jumping = false;
        input.shiftKeyDown = false;
        input.forwardImpulse = 0;
        input.leftImpulse = 0;
    }

    private static void draw(GuiGraphics graphics, DeltaTracker delta) {
        Minecraft minecraft = Minecraft.getInstance();
        if (state == null || minecraft.options.hideGui) {
            return;
        }
        Font font = minecraft.font;
        Options options = minecraft.options;
        graphics.pose().pushPose();
        graphics.pose().translate(8, graphics.guiHeight() - 24 - 84 * SMALL, 0); // Clear of the hotbar.
        graphics.pose().scale(SMALL, SMALL, 1);
        int left = 0;
        int y = 0;
        Component mode = Component.translatable(state.byHand() ? "helm.neutron_ships.by_hand" : "helm.neutron_ships.by_wish").append(", ").append(
            state.generation() == 0 ? Component.translatable("helm.neutron_ships.no_control") : Component.translatable("helm.neutron_ships.generation", state.generation()));
        graphics.drawString(font, mode, left, y, 0xffffffff);
        bar(graphics, font, "helm.neutron_ships.ahead", state.ahead(), left, y + 12);
        bar(graphics, font, "helm.neutron_ships.turn", state.turn(), left, y + 24);
        bar(graphics, font, "helm.neutron_ships.climb", state.climb(), left, y + 36);
        graphics.drawString(font, Component.translatable("helm.neutron_ships.speed", String.format(Locale.ROOT, "%.1f", state.speed())), left, y + 48, 0xffffffff);
        if (ticksAtWheel < EXPLAINED) {
            graphics.drawString(font, Component.translatable("helm.neutron_ships.keys", options.keyJump.getTranslatedKeyMessage(), options.keySprint.getTranslatedKeyMessage(),
                BY_HAND.getTranslatedKeyMessage(), options.keyShift.getTranslatedKeyMessage()), left, y + 72, 0xffb0b0b0);
        }
        state.drive().ifPresent(drive -> graphics.drawString(font, Component.translatable("helm.neutron_ships.drive", percent(drive.lift()), percent(drive.push()),
            percent(drive.turn()), String.format(Locale.ROOT, "%.1f", drive.reserve()), Math.round(drive.kilowatts())), left, y + 60, drive.reserve() < 1 ? 0xffff6050 : 0xffffffff));
        graphics.pose().popPose();
    }

    private static int percent(float share) {
        return Math.round(100 * share);
    }

    /** From the middle to either side. */
    private static void bar(GuiGraphics graphics, Font font, String name, float value, int left, int y) {
        graphics.drawString(font, Component.translatable(name), left, y, 0xffffffff);
        int from = left + 40;
        int middle = from + WIDE / 2;
        int to = middle + Math.round(value * WIDE / 2);
        graphics.fill(from, y, from + WIDE, y + 8, 0x90000000);
        graphics.fill(Math.min(middle, to), y + 1, Math.max(middle, to), y + 7, 0xffe0a040);
        graphics.fill(middle, y, middle + 1, y + 8, 0xffffffff);
    }
}
