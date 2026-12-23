package dev.projectneutron.ships;

import java.util.function.Supplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityInLevelCallback;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Runs vanilla or Create code with a player standing in the host level instead of the world. Reach checks, block
 * placement, wrenches and menus then see one level and ordinary coordinates, so none of them needs its own patch.
 */
public final class ShipFrame {
    /** Who acts aboard which ship right now. Server thread only. */
    @Nullable
    private static Frame current;

    private record Frame(ServerPlayer player, ServerShip ship) {}

    private ShipFrame() {}

    /** The ship this very player acts aboard at the moment, or null. Nobody else is affected by their frame. */
    @Nullable
    public static ServerShip current(ServerPlayer player) {
        return player.server.isSameThread() && current != null && current.player == player ? current.ship : null;
    }

    /**
     * The player reaches out from where their client showed them: a rider from their place on the deck, anyone else from
     * the world, seen from the ship as it was drawn at that moment.
     */
    public static void run(ServerPlayer player, ServerShip ship, Runnable action) {
        run(player, ship, () -> ShipPlayer.of(player).reachFrom(ship), action);
    }

    /** For contact with the deck, such as picking up items: the player's body stands upright on it. */
    static void runOnDeck(ServerPlayer player, ServerShip ship, Vec3 hostFeet, Runnable action) {
        run(player, ship, () -> Placement.atFeet(player, ship.host, hostFeet, player.getYRot() - ship.pose().yawDegrees()), action);
    }

    private static void run(ServerPlayer player, ServerShip ship, Supplier<Placement> place, Runnable action) {
        if (current(player) != null) {
            throw new IllegalStateException(player + " is already aboard " + current(player).id);
        }
        ShipPlayer state = ShipPlayer.of(player);
        Frame outer = current;
        ServerPlayerGameMode worldMode = player.gameMode;
        current = new Frame(player, ship);
        player.gameMode = state.gameModeOn(ship);
        try (Placement ignored = place.get()) {
            action.run();
        } finally {
            player.gameMode = worldMode;
            current = outer;
        }
        state.frameClosed(ship);
    }

    /** Runs code that acts on the world, not the ship, in the middle of a frame. Replies to it stay world packets. */
    static void outside(Runnable action) {
        Frame inner = current;
        current = null;
        try {
            action.run();
        } finally {
            current = inner;
        }
    }

    public static float yaw(Vec3 view) {
        return (float) Math.toDegrees(Math.atan2(-view.x, view.z));
    }

    public static float pitch(Vec3 view) {
        return (float) Math.toDegrees(-Math.asin(Math.clamp(view.y, -1, 1)));
    }

    /** Host position of the player's eye, for distance checks made outside a frame. */
    public static Vec3 hostEye(Entity entity, ShipPose pose) {
        return pose.toHost(entity.getEyePosition());
    }

    /** Swaps an entity's level, position and view, without telling the level's entity tracking, and puts them back. */
    public static final class Placement implements AutoCloseable {
        private final Entity entity;
        private final Level level;
        private final Level host;
        private final EntityInLevelCallback callback;
        private final Vec3 position;
        private final Vec3 oldPosition;
        private final float yaw;
        private final float pitch;
        private final float oldYaw;
        private final float oldPitch;
        private final float headYaw;
        private final float oldHeadYaw;

        private Placement(Entity entity, Level host, Vec3 hostFeet, float hostYaw, float hostPitch) {
            this.entity = entity;
            this.level = entity.level;
            this.host = host;
            this.callback = entity.levelCallback;
            this.position = entity.position();
            this.oldPosition = new Vec3(entity.xo, entity.yo, entity.zo);
            this.yaw = entity.getYRot();
            this.pitch = entity.getXRot();
            this.oldYaw = entity.yRotO;
            this.oldPitch = entity.xRotO;
            this.headYaw = entity.getYHeadRot();
            this.oldHeadYaw = entity instanceof LivingEntity living ? living.yHeadRotO : 0;
            entity.levelCallback = EntityInLevelCallback.NULL;
            entity.level = host;
            entity.setPos(hostFeet);
            entity.xo = hostFeet.x;
            entity.yo = hostFeet.y;
            entity.zo = hostFeet.z;
            turn(hostYaw, hostPitch, hostYaw, hostPitch, hostYaw, hostYaw);
        }

        /** The body, the head and last tick's values: a brush, for one, looks along last tick's head. */
        private void turn(float yaw, float pitch, float oldYaw, float oldPitch, float headYaw, float oldHeadYaw) {
            entity.setYRot(yaw);
            entity.setXRot(pitch);
            entity.yRotO = oldYaw;
            entity.xRotO = oldPitch;
            entity.setYHeadRot(headYaw);
            if (entity instanceof LivingEntity living) {
                living.yHeadRotO = oldHeadYaw;
            }
        }

        public static Placement atEye(Entity entity, Level host, ShipPose pose) {
            return atEye(entity, host, pose, hostEye(entity, pose));
        }

        /** The view turns with the pose; the eye is given. */
        static Placement atEye(Entity entity, Level host, ShipPose pose, Vec3 hostEye) {
            Vec3 feet = hostEye.subtract(0, entity.getEyeHeight(), 0);
            Vec3 view = pose.directionToHost(entity.getViewVector(1));
            return new Placement(entity, host, feet, yaw(view), pitch(view));
        }

        /** Stands the entity on the deck, upright in the ship's own frame. */
        public static Placement atFeet(Entity entity, Level host, Vec3 hostFeet, float hostYaw) {
            return new Placement(entity, host, hostFeet, hostYaw, entity.getXRot());
        }

        @Override
        public void close() {
            entity.levelCallback = callback;
            if (entity.level != host) {
                return; // The action sent the entity elsewhere; that position is already correct.
            }
            entity.levelCallback = EntityInLevelCallback.NULL;
            entity.level = level;
            entity.setPos(position);
            entity.xo = oldPosition.x;
            entity.yo = oldPosition.y;
            entity.zo = oldPosition.z;
            turn(yaw, pitch, oldYaw, oldPitch, headYaw, oldHeadYaw);
            entity.levelCallback = callback;
        }
    }
}
