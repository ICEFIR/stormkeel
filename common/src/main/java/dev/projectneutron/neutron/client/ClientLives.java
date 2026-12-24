package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.life.Scope;
import dev.projectneutron.neutron.life.ServerLives;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

import java.lang.ref.WeakReference;

/** Where the lifetimes of a client end. All on the render thread, so whatever lies on the graphics card can be freed there. */
final class ClientLives {
    private static WeakReference<ClientLevel> seen = new WeakReference<>(null);

    private ClientLives() {}

    static void register(IEventBus modEventBus) {
        // Registered first, so what others make of the new files comes after it.
        modEventBus.addListener(EventPriority.HIGHEST, (RegisterClientReloadListenersEvent event) ->
            event.registerReloadListener((ResourceManagerReloadListener) files -> ServerLives.ends(Scope.RESOURCES::end)));
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, (LevelEvent.Unload event) -> {
            if (event.getLevel() == Minecraft.getInstance().level) { // a ship may be a small world of its own
                endWorld();
            }
        });
        // A server that sends a player on to another one clears the world without a word.
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, (ClientTickEvent.Pre event) -> {
            ClientLevel now = Minecraft.getInstance().level;
            if (!seen.refersTo(now)) {
                ServerLives.ends(Scope.CLIENT_WORLD::end);
                seen = new WeakReference<>(now);
            }
        });
        // The world is still drawn once more after this, and unloaded then.
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, (GameShuttingDownEvent event) -> {
            if (Minecraft.getInstance().level == null) {
                endGame();
            }
        });
    }

    private static void endWorld() {
        ServerLives.ends(Scope.CLIENT_WORLD::end);
        if (!Minecraft.getInstance().isRunning()) {
            endGame();
        }
    }

    private static void endGame() {
        ServerLives.ends(Scope.RESOURCES::end);
        ServerLives.ends(Scope.GAME::end);
    }
}
