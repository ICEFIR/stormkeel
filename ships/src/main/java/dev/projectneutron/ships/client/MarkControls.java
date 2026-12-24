package dev.projectneutron.ships.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.projectneutron.neutron.life.Keeper;
import dev.projectneutron.neutron.life.Scope;
import dev.projectneutron.ships.MarkPackets;
import dev.projectneutron.ships.NeutronShips;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector4f;
import org.lwjgl.glfw.GLFW;

/** Clicks of whoever may mark a target, and the small red sign over it. The sign is only a help and can be switched off. */
public final class MarkControls {
    static final KeyMapping SHOW = new KeyMapping("key.neutron_ships.show_mark", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_M, "key.categories.neutron_ships");
    private static final int RED = 0xffe04050;
    private static final int SIZE = 4;
    /** From the edge of the screen, for a target that is not in the picture. */
    private static final int MARGIN = 14;

    private static final Keeper<Sign> SIGN = new Keeper<>(Scope.CLIENT_WORLD, "sign over the target", 0, life -> new Sign());
    private static boolean shown = true;

    /** Of the world the player is in now. */
    private static final class Sign {
        /** What the server said last about the ship the player is aboard. */
        @Nullable
        MarkPackets.State state;
        /** Where the target lies in the picture being drawn, or null without one. */
        @Nullable
        Vector4f onScreen;
        double distance;
        boolean drawn;
    }

    private MarkControls() {}

    public static void register(IEventBus modBus) {
        modBus.addListener((RegisterKeyMappingsEvent event) -> event.register(SHOW));
        modBus.addListener((RegisterGuiLayersEvent event) -> event.registerAbove(
            VanillaGuiLayers.CROSSHAIR, ResourceLocation.fromNamespaceAndPath(NeutronShips.MOD_ID, "mark"), MarkControls::draw));
        NeoForge.EVENT_BUS.addListener((RenderLevelStageEvent event) -> findOnScreen(event));
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> {
            while (SHOW.consumeClick()) {
                shown = !shown;
                if (Minecraft.getInstance().player != null) {
                    Minecraft.getInstance().player.displayClientMessage(Component.translatable(shown ? "message.neutron_ships.mark_shown" : "message.neutron_ships.mark_hidden"), true);
                }
            }
        });
    }

    /** Whether the sign stands in the picture that was drawn last. */
    static boolean isDrawn() {
        return SIGN.ifMade() != null && SIGN.ifMade().drawn;
    }

    @Nullable
    static MarkPackets.State state() {
        return SIGN.ifMade() == null ? null : SIGN.ifMade().state;
    }

    static void receive(MarkPackets.State now) {
        MarkPackets.State state = state();
        if (now.atRing() || now.target() != MarkPackets.NOTHING || state != null && state.ship() == now.ship()) {
            SIGN.get().state = now; // Of a ship left behind the last word may come after the first of the next one.
        }
    }

    /** Whether the left button marks and breaks nothing: at the ring and at the wheel. */
    public static boolean marks() {
        ClientShip ship = ShipRiding.ship();
        MarkPackets.State state = state();
        return ship != null && (HelmControls.hasWheel() || state != null && state.atRing() && state.ship() == ship.id);
    }

    /** The left button went down. Asked before the player is turned into the frame of a ship. Whether it was a click for this. */
    public static boolean click() {
        if (!marks()) {
            return false;
        }
        ClientShip ship = ShipRiding.ship();
        LocalPlayer player = Minecraft.getInstance().player;
        PacketDistributor.sendToServer(new MarkPackets.Look(ship.id, ship.poseTick(), player.getYRot(), player.getXRot()));
        return true;
    }

    private static void findOnScreen(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        Sign sign = SIGN.ifMade();
        if (sign == null) {
            return;
        }
        sign.onScreen = null;
        MarkPackets.State state = sign.state;
        if (state == null || state.target() == MarkPackets.NOTHING || !shown || ShipRiding.ship() == null || ShipRiding.ship().id != state.ship()) {
            return;
        }
        Vec3 at = state.place();
        if (state.target() != MarkPackets.WORLD) {
            ClientShip target = ClientShips.byId(state.target());
            if (target == null) {
                return; // Not here yet, or just gone; the server says so in a moment.
            }
            at = target.pose(event.getPartialTick().getGameTimeDeltaPartialTick(false)).toWorld(at);
        }
        Vec3 seen = at.subtract(event.getCamera().getPosition());
        sign.distance = seen.length();
        sign.onScreen = new Matrix4f(event.getProjectionMatrix()).mul(event.getModelViewMatrix()).transform(new Vector4f((float) seen.x, (float) seen.y, (float) seen.z, 1));
    }

    private static void draw(GuiGraphics graphics, DeltaTracker delta) {
        Minecraft minecraft = Minecraft.getInstance();
        Sign sign = SIGN.ifMade();
        if (sign == null) {
            return;
        }
        sign.drawn = sign.onScreen != null && !minecraft.options.hideGui;
        if (!sign.drawn) {
            return;
        }
        Vector2f at = OnScreen.of(sign.onScreen);
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        int left = Math.clamp(Math.round((at.x + 1) / 2 * width), MARGIN, width - MARGIN);
        int top = Math.clamp(Math.round((1 - at.y) / 2 * height), MARGIN, height - MARGIN);
        for (int row = -SIZE; row <= SIZE; row++) { // A hollow diamond, so that the target stays visible.
            int half = SIZE - Math.abs(row);
            graphics.fill(left - half, top + row, left - half + 1, top + row + 1, RED);
            graphics.fill(left + half, top + row, left + half + 1, top + row + 1, RED);
        }
        graphics.drawCenteredString(minecraft.font, Component.translatable("mark.neutron_ships.distance", Math.round(sign.distance)), left, top + SIZE + 3, RED);
    }
}
