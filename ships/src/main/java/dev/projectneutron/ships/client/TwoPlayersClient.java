package dev.projectneutron.ships.client;

import dev.projectneutron.ships.NeutronShips;
import dev.projectneutron.ships.TwoPlayers;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** The two clients of {@link TwoPlayers}. Alice hosts the world and stands still; Bob joins her and walks up and down the deck. */
final class TwoPlayersClient {
    private static final String ROLE = System.getProperty("neutron.ships.player", "");
    private static final int PORT = Integer.getInteger("neutron.ships.port", 0);
    private static final String WORLD = "two-players";
    /** Between two attempts to join; also how long Bob stays away. */
    private static final int RETRY_TICKS = 60;

    private final Minecraft minecraft = Minecraft.getInstance();
    private boolean creating;
    private volatile TwoPlayers script;
    /** The script has run through and the client is about to act on it. */
    private volatile boolean ending;
    private TwoPlayers.Left left;
    private boolean joinedOnce;
    private int waited = RETRY_TICKS;
    private double target = 11.2;

    static void registerIfRequested() {
        TwoPlayersClient client = new TwoPlayersClient();
        if (ROLE.equals("Alice")) {
            NeoForge.EVENT_BUS.addListener((ClientTickEvent.Pre event) -> client.host());
            NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post event) -> {
                if (client.script != null && client.script.tick() && !client.ending) {
                    client.ending = true;
                    client.minecraft.execute(client::end);
                }
            });
        } else if (ROLE.equals("Bob")) {
            NeoForge.EVENT_BUS.addListener((ClientTickEvent.Pre event) -> client.visit());
            NeoForge.EVENT_BUS.addListener((ClientChatReceivedEvent.System event) -> {
                if (event.getMessage().getString().equals(TwoPlayers.RECONNECT)) {
                    client.minecraft.execute(() -> client.minecraft.disconnect(new TitleScreen()));
                }
            });
        }
    }

    private boolean atMenu() {
        minecraft.options.pauseOnLostFocus = false;
        minecraft.options.renderDistance().set(8);
        return minecraft.level == null && minecraft.screen != null && minecraft.getOverlay() == null;
    }

    private void host() {
        if (!creating && atMenu()) {
            creating = true;
            LevelSettings settings = new LevelSettings(
                "two players", GameType.CREATIVE, false, Difficulty.PEACEFUL, true, new GameRules(), WorldDataConfiguration.DEFAULT
            );
            minecraft.createWorldOpenFlows().createFreshLevel(
                WORLD, settings, new WorldOptions(1, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions(),
                new TitleScreen()
            );
        }
        IntegratedServer server = minecraft.getSingleplayerServer();
        if (script == null && minecraft.player != null && server != null) {
            server.setUsesAuthentication(false); // Development clients have no account.
            if (!server.publishServer(GameType.CREATIVE, true, PORT)) {
                NeutronShips.LOGGER.error("TWO PLAYERS FAILED: port {} cannot be opened", PORT);
                minecraft.stop();
                return;
            }
            script = left == null ? new TwoPlayers(server) : new TwoPlayers(server, left);
        }
    }

    /** The first time: closes the world, which stops the server, and opens it again. The second time: done. */
    private void end() {
        if (script.hasFailed()) {
            minecraft.stop();
            return;
        }
        if (left != null) {
            NeutronShips.LOGGER.info("TWO PLAYERS PASSED");
            minecraft.stop();
            return;
        }
        List<ClientShip> seen = new ArrayList<>();
        ClientShips.all().forEach(seen::add);
        minecraft.level.disconnect(); // As the pause menu does it: the host leaving is what stops the server.
        minecraft.disconnect(new TitleScreen()); // Returns when the server has saved and stopped.
        if (seen.isEmpty() || !seen.stream().allMatch(ship -> ship.level.isClosed())) {
            NeutronShips.LOGGER.error("TWO PLAYERS FAILED: a ship that is gone still holds memory of the graphics card, of {}", seen.size());
            minecraft.stop();
            return;
        }
        NeutronShips.LOGGER.info("TWO PLAYERS ok: the server has stopped, and the client let go of the ship");
        left = script.left();
        script = null;
        ending = false;
        minecraft.createWorldOpenFlows().openWorld(WORLD, minecraft::stop);
    }

    private void visit() {
        if (minecraft.player != null) {
            joinedOnce = true;
            waited = 0;
            walk();
        } else if (atMenu() && (minecraft.screen instanceof TitleScreen || minecraft.screen instanceof DisconnectedScreen || !joinedOnce && !(minecraft.screen instanceof ConnectScreen))
            && ++waited > RETRY_TICKS) {
            waited = 0;
            String address = "127.0.0.1:" + PORT;
            ConnectScreen.startConnecting(
                new TitleScreen(), minecraft, ServerAddress.parseString(address), new ServerData("Alice", address, ServerData.Type.OTHER), false, null
            );
        }
    }

    /** With the ordinary keys, between the gun and the stern. */
    private void walk() {
        ClientShip ship = ShipRiding.ship();
        minecraft.options.keyUp.setDown(ship != null);
        if (ship == null) {
            return;
        }
        Vec3 feet = ShipRiding.hostFeet().subtract(Vec3.atLowerCornerOf(ship.origin));
        if (Math.abs(target - feet.z) < 0.3) {
            target = target > 9 ? 6.8 : 11.2;
        }
        float yaw = (float) Math.toDegrees(Mth.atan2(feet.x - 3.5, target - feet.z));
        minecraft.player.setYRot(ship.pose().yawDegrees() + yaw);
    }
}
