package dev.projectneutron.ships.client;

import dev.projectneutron.ships.NeutronShips;
import dev.projectneutron.ships.ShipFrame;
import dev.projectneutron.ships.ShipNetwork;
import dev.projectneutron.ships.ShipPose;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * Walking on a moving deck. While aboard, the player's true position is the one on the deck; vanilla movement runs
 * there unchanged, so steps, friction, ladders and slabs work, and "down" is the deck's down, so nobody slides.
 */
public final class ShipRiding {
    @Nullable
    private static ClientShip ship;
    private static Vec3 hostFeet = Vec3.ZERO;
    private static float lastShipYaw;
    /** World position we left the player at; if it changed since, something else moved them. */
    private static Vec3 lastWorld = Vec3.ZERO;

    /** The server's last word on where the rider stands; it ignores requests made before the client heard it. */
    private static int placement;

    private ShipRiding() {}

    @Nullable
    static ClientShip ship() {
        return ship;
    }

    static int placement() {
        return placement;
    }

    static Vec3 hostFeet() {
        return hostFeet;
    }

    /** Wraps the local player's movement for one tick. */
    public static void travel(LocalPlayer player, Runnable vanillaTravel) {
        if (ship != null && !player.position().equals(lastWorld)) {
            NeutronShips.LOGGER.info("Moved off ship {}: left at {}, now at {}", ship.id, lastWorld, player.position());
            leave(); // Teleported.
        }
        if (ship == null) {
            vanillaTravel.run();
            board(player);
            return;
        }
        float yaw = ship.pose().yawDegrees();
        turnWithShip(player, yaw);
        Vec3 velocity = player.getDeltaMovement();
        player.setDeltaMovement(rotateYaw(velocity, -yaw));
        try (ShipFrame.Placement ignored = ShipFrame.Placement.atFeet(player, ship.level, hostFeet, player.getYRot() - yaw)) {
            vanillaTravel.run();
            hostFeet = player.position();
        }
        player.setDeltaMovement(rotateYaw(player.getDeltaMovement(), yaw));
        player.setPos(ship.pose().toWorld(hostFeet));
        lastWorld = player.position();
        if (!deck(ship).inflate(1).contains(hostFeet)) {
            NeutronShips.LOGGER.info("Walked or fell off ship {} at {}, {} chunks known", ship.id,
                hostFeet.subtract(Vec3.atLowerCornerOf(ship.origin)), ship.level.getChunkSource().getLoadedChunksCount());
            player.setDeltaMovement(player.getDeltaMovement().add(ship.velocityAt(hostFeet)));
            leave();
        }
    }

    private static void turnWithShip(LocalPlayer player, float yaw) {
        float turn = net.minecraft.util.Mth.wrapDegrees(yaw - lastShipYaw);
        lastShipYaw = yaw;
        player.setYRot(player.getYRot() + turn);
    }

    /** The space a rider may be in: the ship's box plus head room above it. */
    private static AABB deck(ClientShip ship) {
        return ship.bounds().expandTowards(0, 2, 0);
    }

    private static void board(LocalPlayer player) {
        if (player.isPassenger() || player.isSpectator()) {
            return;
        }
        for (ClientShip candidate : ClientShips.all()) {
            ShipPose pose = candidate.pose();
            Vec3 feet = pose.toHost(player.position());
            if (deck(candidate).contains(feet)) {
                board(player, candidate, feet);
                return;
            }
        }
    }

    /** From here on the player's position on the deck decides where they are in the world. */
    static void board(LocalPlayer player, ClientShip target, Vec3 feet) {
        if (ship != null && ship != target) {
            leave();
        }
        if (ship == null) { // From now on speed counts from the deck. A rider who is only put elsewhere has done this already.
            player.setDeltaMovement(player.getDeltaMovement().subtract(target.velocityAt(feet)));
        }
        ship = target;
        hostFeet = feet;
        lastWorld = player.position();
        lastShipYaw = target.pose().yawDegrees();
    }

    /** The server puts the player on a deck, or tells them that they are not on one. */
    static void receive(LocalPlayer player, @Nullable ClientShip target, ShipNetwork.Ride ride) {
        placement = ride.placement();
        if (ride.aboard() && target != null) {
            boolean corrected = ship == target;
            player.setPos(target.pose().toWorld(ride.hostFeet()));
            board(player, target, ride.hostFeet());
            if (!corrected) {
                player.setDeltaMovement(Vec3.ZERO); // Put there at rest. Whoever jumps aboard keeps their speed, as board() works it out.
            }
        } else {
            ship = null;
        }
    }

    private static void send(boolean aboard) {
        PacketDistributor.sendToServer(new ShipNetwork.Ride(ship.id, aboard, hostFeet, ship.poseTick(), placement));
    }

    private static void leave() {
        send(false);
        ship = null;
    }

    static void shipRemoved(ClientShip removed) {
        if (ship == removed) {
            ship = null;
        }
    }

    static void sendPosition() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (ship == null) {
            return;
        }
        if (player.isPassenger() || player.isSpectator() || player.isDeadOrDying()) {
            leave();
            return;
        }
        send(true);
    }

    private static Vec3 rotateYaw(Vec3 v, float degrees) {
        return v.yRot(-degrees * net.minecraft.util.Mth.DEG_TO_RAD);
    }
}
