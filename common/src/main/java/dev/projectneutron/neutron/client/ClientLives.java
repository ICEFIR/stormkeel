package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.projectneutron.neutron.life.Leftovers;
import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.Scope;
import dev.projectneutron.neutron.life.ServerLives;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

/** Where the lifetimes of a client end. All on the render thread, so whatever lies on the graphics card can be freed there. */
public final class ClientLives {
    private ClientLives() {}

    public static void register(IEventBus modEventBus) {
        // Registered first, so what others make of the new files comes after it.
        modEventBus.addListener(EventPriority.HIGHEST, (RegisterClientReloadListenersEvent event) -> { // on the render thread
            Scope.GAME.belongsHere();
            Scope.RESOURCES.belongsHere();
            Scope.CLIENT_WORLD.belongsHere();
            event.registerReloadListener((ResourceManagerReloadListener) files -> ServerLives.ends(Scope.RESOURCES::end));
        });
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, (LevelEvent.Unload event) -> {
            if (event.getLevel() == Minecraft.getInstance().level) { // a ship may be a small world of its own
                endWorld();
            }
        });
        // Older versions of NeoForge say nothing when a server sends the player on to another one. There is no world for a while then.
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, (ClientTickEvent.Pre event) -> {
            if (Minecraft.getInstance().level == null) {
                ServerLives.ends(Scope.CLIENT_WORLD::end);
            }
        });
        if (Lifetime.IS_TEST) {
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, (ClientTickEvent.Post event) -> Leftovers.clientTicked(Minecraft.getInstance().level));
        }
        // One picture is still drawn after this, and with a world there are more: that one is unloaded later. What somebody asks for in between
        // goes with the process.
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, (GameShuttingDownEvent event) -> {
            if (Minecraft.getInstance().level == null) {
                RenderSystem.recordRenderCall(ClientLives::endGame);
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
