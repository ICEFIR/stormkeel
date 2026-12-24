package dev.projectneutron.ships.client;

import com.simibubi.create.content.redstone.link.LinkRenderer;
import com.simibubi.create.foundation.blockEntity.behaviour.filtering.FilteringRenderer;
import com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueRenderer;
import dev.projectneutron.ships.HelmPackets;
import dev.projectneutron.ships.MarkPackets;
import dev.projectneutron.ships.ShipNetwork;
import dev.projectneutron.ships.ShipPose;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundSignUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.jetbrains.annotations.Nullable;

/** All ships this client knows, what the crosshair points at, and packet routing between world and ship. */
public final class ClientShips {
    private static final Map<Integer, ClientShip> SHIPS = new LinkedHashMap<>();
    /** Ship whose block entities are ticking right now, for code that only knows a block position. */
    @Nullable
    private static ClientShip ticking;
    @Nullable
    private static Target target;
    /**
     * Which ship a screen belongs to. Kept by screen: when one replaces another, the new one is announced first, and the old
     * one then still sends what was written in it.
     */
    private static final Map<Screen, ClientShip> SCREENS = new WeakHashMap<>();
    private static boolean advanced;
    /** Ship of the block being mined; null for the world. */
    @Nullable
    private static ClientShip miningOn;
    /** Ship the item in use was first used on; null for the world. */
    @Nullable
    private static ClientShip usingOn;
    /** Screens a ship block asked for that have not opened yet. */
    private static final Map<Screen, ClientShip> REQUESTED_SCREENS = new WeakHashMap<>();
    /** Those whose ship has gone meanwhile. They must not open: what they send would mean the world. */
    private static final Set<Screen> CANCELLED_SCREENS = Collections.newSetFromMap(new WeakHashMap<>());
    /** A ship block or an entity aboard under the crosshair; the hit is in host coordinates. */
    public record Target(ClientShip ship, HitResult hit) {}

    private ClientShips() {}

    /** Whether the player reaches this block, seen from their place aboard. */
    public static boolean reaches(ShipClientLevel level, BlockPos pos, double grace) {
        return SHIPS.values().stream().anyMatch(ship -> ship.level == level
            && ClientFrame.call(ship, null, () -> Minecraft.getInstance().player.canInteractWithBlock(pos, grace)));
    }

    @Nullable
    private static ClientShip shipOfScreen() {
        Screen screen = Minecraft.getInstance().screen;
        return screen == null ? null : SCREENS.get(screen);
    }

    public static void register() {
        ShipNetwork.clientHandler = ClientShips::handle;
        NeoForge.EVENT_BUS.addListener((EntityTickEvent.Pre event) -> {
            if (event.getEntity() == Minecraft.getInstance().player) {
                advance();
            }
        });
        NeoForge.EVENT_BUS.addListener((EntityTickEvent.Post event) -> {
            if (event.getEntity() instanceof RemotePlayer player) {
                advance(); // Another player may tick before our own.
                SHIPS.values().forEach(ship -> ship.placeCrew(player));
            }
        });
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> afterTick());
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> clear());
        NeoForge.EVENT_BUS.addListener((ScreenEvent.Opening event) -> {
            if (CANCELLED_SCREENS.remove(event.getNewScreen())) {
                event.setCanceled(true);
                return;
            }
            ClientShip requestedBy = REQUESTED_SCREENS.remove(event.getNewScreen());
            ClientShip opener = requestedBy != null ? requestedBy : ClientFrame.current();
            if (opener != null) {
                SCREENS.put(event.getNewScreen(), opener);
            }
        });
        NeoForge.EVENT_BUS.addListener(ShipRenderer::onRenderStage);
        NeoForge.EVENT_BUS.addListener(ShipSound::onPlay);
        TwoPlayersClient.registerIfRequested();
    }

    static Iterable<ClientShip> all() {
        return SHIPS.values();
    }

    @Nullable
    static ClientShip byId(int id) {
        return SHIPS.get(id);
    }

    @Nullable
    public static Target target() {
        return target;
    }

    private static void handle(CustomPacketPayload payload, IPayloadContext context) {
        Minecraft minecraft = Minecraft.getInstance();
        switch (payload) {
            case ShipNetwork.AddShip add -> {
                remove(add.id());
                SHIPS.put(add.id(), new ClientShip(add, minecraft.level, minecraft.getConnection()));
            }
            case ShipNetwork.RemoveShip gone -> remove(gone.id());
            case ShipNetwork.MoveShip move -> {
                ClientShip ship = SHIPS.get(move.id());
                if (ship != null) {
                    ship.receive(move);
                }
            }
            case HelmPackets.State state -> HelmControls.receive(state);
            case MarkPackets.State state -> MarkControls.receive(state);
            case ShipNetwork.Ride ride -> {
                ShipRiding.receive(minecraft.player, SHIPS.get(ride.id()), ride);
            }
            case ShipNetwork.ToClient inShip -> {
                ClientShip ship = SHIPS.get(inShip.id());
                if (ship != null) {
                    @SuppressWarnings("unchecked")
                    Packet<ClientGamePacketListener> packet = (Packet<ClientGamePacketListener>) inShip.packet();
                    ClientFrame.run(ship, null, () -> packet.handle(minecraft.getConnection()));
                }
            }
            default -> throw new IllegalArgumentException("Unexpected payload " + payload.type().id());
        }
    }

    private static void remove(int id) {
        ClientShip ship = SHIPS.remove(id);
        if (ship != null) {
            REQUESTED_SCREENS.entrySet().removeIf(request -> request.getValue() == ship && CANCELLED_SCREENS.add(request.getKey()));
            if (shipOfScreen() == ship) {
                Minecraft.getInstance().setScreen(null); // What it still sends while it closes is dropped, see address.
            }
            ship.mesh.close();
            ship.level.free();
            NeoForge.EVENT_BUS.post(new LevelEvent.Unload(ship.level)); // Frees Flywheel's engine for this level.
            if (target != null && target.ship == ship) {
                target = null;
            }
            if (miningOn == ship) {
                miningOn = null;
            }
            if (usingOn == ship) {
                usingOn = null;
            }
            ShipRiding.shipRemoved(ship);
        }
    }

    private static void clear() {
        for (Integer id : SHIPS.keySet().toArray(Integer[]::new)) {
            remove(id);
        }
    }

    private static boolean paused() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.level == null || minecraft.player == null || minecraft.isPaused();
    }

    /**
     * Moves ships to this tick's pose. This must happen after vanilla has handled input, which still aims from where
     * the player stood at the end of the last tick, and before the player moves with the deck.
     */
    private static void advance() {
        if (!advanced) {
            advanced = true;
            SHIPS.values().forEach(ClientShip::advance);
        }
    }

    private static void afterTick() {
        if (paused()) {
            return;
        }
        advance(); // In case the player did not tick, for example as a passenger.
        advanced = false;
        ClientLevel world = Minecraft.getInstance().level;
        for (ClientShip ship : SHIPS.values()) {
            ship.level.setGameTime(world.getGameTime());
            ship.level.setDayTime(world.getDayTime());
            ticking = ship;
            try {
                ship.level.tickEntities(); // Also ticks block entities.
            } finally {
                ticking = null;
            }
            NeoForge.EVENT_BUS.post(new LevelTickEvent.Post(() -> true, ship.level)); // Ticks Flywheel visuals.
            ship.level.updateLight();
            ship.relight(world.getGameTime());
        }
        if (target != null) {
            // These draw Create's value boxes for the block under the crosshair.
            ClientFrame.run(target.ship, target.hit, () -> {
                FilteringRenderer.tick();
                ScrollValueRenderer.tick();
                LinkRenderer.tick();
            });
        }
        ShipRiding.sendPosition();
    }

    /** Maps the position of a ticking ship block to where it is drawn; other positions pass through. */
    public static BlockPos drawnPosition(BlockPos pos) {
        return ticking == null ? pos : BlockPos.containing(ticking.pose().toWorld(Vec3.atCenterOf(pos)));
    }

    // --- Crosshair. ---

    /** Called after vanilla has picked a world target; keeps the ship block if it is nearer. */
    public static void pick(float partialTick) {
        Minecraft minecraft = Minecraft.getInstance();
        target = null;
        Entity camera = minecraft.getCameraEntity();
        if (camera == null || minecraft.player == null) {
            return;
        }
        Vec3 eye = camera.getEyePosition(partialTick);
        Vec3 end = eye.add(camera.getViewVector(partialTick).scale(minecraft.player.blockInteractionRange()));
        double nearest = ClientShip.isHit(minecraft.hitResult) ? minecraft.hitResult.getLocation().distanceTo(eye) : Double.MAX_VALUE;
        for (ClientShip ship : SHIPS.values()) {
            ShipPose pose = ship.pose(partialTick);
            HitResult hit = ship.pick(minecraft.player, eye, end, pose);
            double distance = hit.getLocation().distanceTo(pose.toHost(eye));
            if (ClientShip.isHit(hit) && distance < nearest) {
                nearest = distance;
                target = new Target(ship, hit);
            }
        }
        if (target != null) {
            minecraft.hitResult = BlockHitResult.miss(end, Direction.UP, BlockPos.containing(end));
            minecraft.crosshairPickEntity = null;
        }
    }

    /** Runs input handling and overlays against the ship when the crosshair is on one. */
    public static <T> T aimed(Supplier<T> action) {
        return target == null ? action.get() : ClientFrame.call(target.ship, target.hit, action);
    }

    /**
     * As {@link #aimed}, for the attack key. The game remembers the block being mined by position only, so when the
     * crosshair moves between ship and world, the old block is given up first, in its own level.
     */
    public static <T> T mine(Supplier<T> action) {
        ClientShip aimedAt = target == null ? null : target.ship;
        if (aimedAt != miningOn) {
            if (miningOn != null) {
                ClientFrame.run(miningOn, null, Minecraft.getInstance().gameMode::stopDestroyBlock);
            } else {
                Minecraft.getInstance().gameMode.stopDestroyBlock();
            }
            miningOn = aimedAt;
        }
        return aimed(action);
    }

    /** Remembers where the player starts to use an item. */
    public static void startUsing() {
        usingOn = ClientFrame.current();
    }

    /** Runs a later step of using an item where the use began. */
    public static void whileUsing(Runnable step) {
        if (usingOn == null || ClientFrame.current() != null || !Minecraft.getInstance().player.isUsingItem()) {
            step.run();
        } else {
            ClientFrame.run(usingOn, null, step);
        }
    }

    /** Create opens its screens one task later, when the frame that asked for them is gone. */
    public static void requestScreen(Screen screen) {
        if (ClientFrame.current() != null) {
            REQUESTED_SCREENS.put(screen, ClientFrame.current());
        }
    }

    // --- Outgoing packets. ---

    /**
     * Addresses a packet to the ship if it is about one of the ship's blocks. Everything else stays a world packet.
     *
     * @return null if the ship it is about is gone, and nobody may get it
     */
    @Nullable
    public static Packet<?> address(Packet<?> packet) {
        // A sign's text comes from its screen as that closes, even if a packet of another ship has just opened the next one.
        ClientShip ship = packet instanceof ServerboundSignUpdatePacket ? shipOfScreen() : ClientFrame.current();
        if (ship == null && packet instanceof ServerboundCustomPayloadPacket) {
            ship = shipOfScreen();
        }
        if (ship == null) {
            return packet;
        }
        BlockPos block = ShipNetwork.targetOf(packet);
        if (SHIPS.get(ship.id) != ship) {
            return block == null ? packet : null;
        }
        boolean aboutShip = packet instanceof ServerboundUseItemPacket || packet instanceof ServerboundInteractPacket
            || block != null && ship.contains(block);
        return aboutShip ? new ServerboundCustomPayloadPacket(new ShipNetwork.ToServer(ship.id, ship.poseTick(), packet)) : packet;
    }
}
