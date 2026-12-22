package dev.projectneutron.ships;

import dev.projectneutron.ships.NeutronShips;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * What the server knows about one player's dealings with ships: where they ride, and every action that outlives the
 * packet that began it. Each such action remembers its ship, and each of its later ticks runs aboard that ship.
 */
public final class ShipPlayer {
    /** Fastest walk aboard the server accepts, in blocks per tick, and how much of it a late client may save up. */
    private static final double SPEED_LIMIT = 1;
    /** Nothing falls faster than this in the game. */
    private static final double FALL_LIMIT = 4;
    /** A rider in the air for this long without sinking is made to fall. A jump or a stalled connection takes less. */
    private static final int HOVER_TICKS = 40;
    private static final String RIDE_TAG = "neutron_ride";
    private static final double SAVED_UP = 10;
    /** In ticks. A server that stood still for longer than this will correct people, as vanilla does. */
    private static final double LONGEST_STALL = 100;
    /** What a rider starts with: several steps may arrive in one tick. */
    private static final double AT_FIRST = 3;
    private static final double BOARDING_TOLERANCE = 1;
    private static int lastPlacement;

    private final ServerPlayer player;
    /** Mining state per ship. Vanilla keeps one level per game mode object, so the world's object is never reused here. */
    private final Map<ServerShip, ServerPlayerGameMode> gameModes = new HashMap<>();
    @Nullable
    private ServerShip usingOn;
    @Nullable
    private AbstractContainerMenu menu;
    @Nullable
    private ServerShip menuShip;
    @Nullable
    private ServerShip ridden;
    /** Where the rider stands, in host coordinates. Only the server writes this. */
    private Vec3 feet = Vec3.ZERO;
    /** Real time, in nanoseconds. A test sets its own, so that a busy machine cannot decide the result. */
    LongSupplier clock = System::nanoTime;
    private double walkBudget;
    private double fallBudget;
    private long lastRefill;
    private double lastHeight;
    private int hovered;
    /** Counts the server's own decisions about where this player is. A request made before the newest one is ignored. */
    private int placement = ++lastPlacement;
    private boolean mustTellClient = true;
    /** How many ticks old the pose is that this player's client shows, by the newest packet. */
    private int lag;
    @Nullable
    private Vec3 teleportedTo;

    ShipPlayer(ServerPlayer player) {
        this.player = player;
    }

    static ShipPlayer of(ServerPlayer player) {
        return ServerShips.get().stateOf(player);
    }

    boolean isGone() {
        return player.isRemoved() || player.hasDisconnected();
    }

    /** Whether the player may touch the ship at all; how far they reach is decided aboard, by the usual checks. */
    boolean canActOn(ServerShip ship) {
        return !isGone() && player.isAlive() && player.level().dimension() == ship.world && ServerShips.get().byId(ship.id) == ship;
    }

    void tick() {
        if (ridden != null) {
            if (canRide(ridden)) {
                refillBudgets(1);
                carry();
                stopHovering();
            } else {
                endRide();
            }
        }
        tickMining();
    }

    // --- Where the player acts from. ---

    /** Takes note of the pose a packet was made for. Returns whether an action by someone beside the ship can use it. */
    boolean noticePose(ServerShip ship, long poseTick) {
        if (ship.poseAt(poseTick) == null) {
            return ridden == ship; // A rider's place does not depend on the pose.
        }
        lag = (int) (ship.tick() - poseTick);
        return true;
    }

    private ShipPose shownPose(ServerShip ship) {
        ShipPose shown = ship.poseAt(ship.tick() - lag);
        return shown == null ? ship.pose() : shown;
    }

    private Vec3 hostEye(ServerShip ship) {
        ShipPose shown = shownPose(ship);
        return ridden == ship
            ? feet.add(shown.directionToHost(new Vec3(0, player.getEyeHeight(), 0)))
            : ShipFrame.hostEye(player, shown);
    }

    ShipFrame.Placement reachFrom(ServerShip ship) {
        return ShipFrame.Placement.atEye(player, ship.host, shownPose(ship), hostEye(ship));
    }

    boolean isBeside(ServerShip ship) {
        return ship.hostBounds().inflate(player.blockInteractionRange() + 1).contains(hostEye(ship));
    }

    // --- Mining. ---

    /** The game mode object to use while the player acts aboard this ship. */
    ServerPlayerGameMode gameModeOn(ServerShip ship) {
        ServerPlayerGameMode aboard = gameModes.computeIfAbsent(ship, key -> {
            ServerPlayerGameMode created = new ServerPlayerGameMode(player);
            created.setLevel(ship.host);
            return created;
        });
        aboard.gameModeForPlayer = player.gameMode.getGameModeForPlayer();
        return aboard;
    }

    /** Goes on with blocks that are still being mined. Out of reach, or off the ship's world, mining ends. */
    private void tickMining() {
        for (Iterator<Map.Entry<ServerShip, ServerPlayerGameMode>> it = gameModes.entrySet().iterator(); it.hasNext();) {
            Map.Entry<ServerShip, ServerPlayerGameMode> entry = it.next();
            ServerShip ship = entry.getKey();
            ServerPlayerGameMode aboard = entry.getValue();
            if (!aboard.hasDelayedDestroy && !aboard.isDestroyingBlock) {
                it.remove();
                continue;
            }
            BlockPos pos = aboard.hasDelayedDestroy ? aboard.delayedDestroyPos : aboard.destroyPos;
            boolean[] mined = new boolean[1];
            if (canActOn(ship)) {
                ShipFrame.run(player, ship, () -> {
                    if (player.canInteractWithBlock(pos, 1)) {
                        aboard.tick();
                        mined[0] = true;
                    }
                });
            }
            if (!mined[0]) {
                ship.host.destroyBlockProgress(player.getId(), pos, -1);
                it.remove();
            }
        }
    }

    // --- Items that are used over time: brushes, bows, food. ---

    /** Called when the player starts to use an item, aboard or not. */
    public static void startUsing(ServerPlayer player) {
        ServerShip ship = ShipFrame.current(player);
        if (ship != null || ServerShips.get().knows(player)) {
            of(player).usingOn = ship;
        }
    }

    /** Runs a later step of using an item where the use began. */
    public static void whileUsing(ServerPlayer player, Runnable step) {
        ServerShip ship = player.isUsingItem() && ServerShips.get().knows(player) ? of(player).usingOn : null;
        if (ship == null || ShipFrame.current(player) != null) {
            step.run();
        } else if (of(player).canActOn(ship)) {
            ShipFrame.run(player, ship, step);
        } else {
            player.stopUsingItem();
        }
    }

    // --- Menus: the reach check runs every tick, long after the frame that opened the menu has closed. ---

    void openedMenu(AbstractContainerMenu opened) {
        menu = opened;
        menuShip = ShipFrame.current(player);
    }

    /** Runs a menu's own reach check, and nothing else, from where the player stands aboard. */
    public static boolean isMenuValid(ServerPlayer player, AbstractContainerMenu menu, BooleanSupplier check) {
        ShipPlayer state = ServerShips.get().knows(player) ? of(player) : null;
        ServerShip ship = state != null && state.menu == menu ? state.menuShip : null;
        if (ship == null || ShipFrame.current(player) != null) {
            return check.getAsBoolean();
        }
        boolean[] valid = new boolean[1];
        if (state.canActOn(ship)) {
            ShipFrame.run(player, ship, () -> valid[0] = check.getAsBoolean());
        }
        return valid[0];
    }

    // --- Riding. The server owns the rider's place on the deck; the client asks to board and to walk. ---

    ServerPlayer player() {
        return player;
    }

    @Nullable
    ServerShip ridden() {
        return ridden;
    }

    Vec3 feet() {
        return feet;
    }

    int placement() {
        return placement;
    }

    private boolean canRide(ServerShip ship) {
        return canActOn(ship) && !player.isPassenger() && !player.isSpectator() && (mustTellClient || ship.watchers.contains(player));
    }

    /** The server puts the player on the deck. The client hears of it once it has the whole ship to stand on. */
    void place(ServerShip ship, Vec3 hostFeet) {
        ridden = ship;
        feet = hostFeet;
        startBudgets();
        hovered = 0;
        lastHeight = hostFeet.y;
        placement = ++lastPlacement;
        mustTellClient = true;
        carry();
        player.setOnGround(isSupported(ship, hostFeet));
    }

    void tellClient() {
        if (!mustTellClient) {
            return;
        }
        if (ridden == null) {
            mustTellClient = false;
            ShipNetwork.send(player, new ShipNetwork.Ride(ShipNetwork.Ride.NO_SHIP, false, Vec3.ZERO, 0, placement));
        } else if (ridden.watchers.contains(player) && !ridden.unsent.containsKey(player)) {
            mustTellClient = false;
            ShipNetwork.send(player, new ShipNetwork.Ride(ridden.id, true, feet, 0, placement));
        }
    }

    /** The server ends the ride; whatever the client still has under way about it no longer counts. */
    void endRide() {
        if (ridden != null) {
            NeutronShips.LOGGER.info("{} on ship {}: the server ended the ride: alive={} mayAct={} watches={}",
                player, ridden.id, player.isAlive(), canActOn(ridden), ridden.watchers.contains(player));
        }
        leave();
        placement = ++lastPlacement;
        mustTellClient = true;
    }

    private void leave() {
        ridden = null;
        player.getPersistentData().remove(RIDE_TAG);
    }

    // --- Leaving the game aboard and coming back. ---

    /** Kept with the player's own data, so both are saved in the same file at the same moment. */
    private void rememberRide() {
        Vec3 local = feet.subtract(Vec3.atLowerCornerOf(ridden.origin));
        CompoundTag tag = new CompoundTag();
        tag.putInt("Ship", ridden.id);
        tag.putDouble("X", local.x);
        tag.putDouble("Y", local.y);
        tag.putDouble("Z", local.z);
        player.getPersistentData().put(RIDE_TAG, tag);
    }

    /** The ship has flown on while the player was away, so the position vanilla saved is somewhere in the sky behind it. */
    static void resumeRide(ServerPlayer player) {
        if (!player.getPersistentData().contains(RIDE_TAG)) {
            return;
        }
        CompoundTag tag = player.getPersistentData().getCompound(RIDE_TAG);
        player.getPersistentData().remove(RIDE_TAG);
        ServerShip ship = ServerShips.get().byId(tag.getInt("Ship"));
        ShipPlayer state = of(player);
        if (ship == null || !state.canActOn(ship)) {
            return;
        }
        Vec3 spot = Vec3.atLowerCornerOf(ship.origin).add(tag.getDouble("X"), tag.getDouble("Y"), tag.getDouble("Z"));
        for (; deck(ship).contains(spot); spot = spot.add(0, 1, 0)) { // Someone may have built where the player stood.
            if (ship.host.noCollision(null, player.getDimensions(player.getPose()).makeBoundingBox(spot).deflate(1.0E-5))) {
                state.place(ship, spot);
                return;
            }
        }
    }

    // --- Support. ---

    /** Whether the rider stands on something. The server looks for itself; the client's own word is not used. */
    private boolean isSupported(ServerShip ship, Vec3 at) {
        AABB soles = player.getDimensions(player.getPose()).makeBoundingBox(at).setMaxY(at.y).setMinY(at.y - 0.05).deflate(1.0E-5, 0, 1.0E-5);
        return !ship.host.noCollision(player, soles);
    }

    /** Vanilla kicks players who stay in the air. A rider is let down to the deck instead, or off the ship. */
    private void stopHovering() {
        boolean sinking = feet.y < lastHeight - 0.03125;
        lastHeight = feet.y;
        if (sinking || mustTellClient || player.mayFly() || player.hasEffect(MobEffects.LEVITATION) || player.isFallFlying() || touchesBlock()) {
            hovered = 0;
        } else if (++hovered > HOVER_TICKS) {
            letDown();
        }
    }

    private boolean touchesBlock() {
        AABB near = player.getDimensions(player.getPose()).makeBoundingBox(feet).inflate(0.0625).expandTowards(0, -0.55, 0);
        return BlockPos.betweenClosedStream(near).anyMatch(pos -> ridden.contains(pos) && !ridden.host.getBlockState(pos).isAir());
    }

    private void letDown() {
        ServerShip ship = ridden;
        double[] drop = new double[1];
        double bottom = ship.origin.getY() - feet.y - 1;
        ShipFrame.runOnDeck(player, ship, feet, () -> {
            drop[0] = Entity.collideBoundingBox(player, new Vec3(0, bottom, 0), player.getBoundingBox(), ship.host, List.of()).y;
            if (drop[0] > bottom) {
                player.doCheckFallDamage(0, drop[0], 0, false);
                player.doCheckFallDamage(0, 0, 0, true);
            }
        });
        if (drop[0] > bottom) {
            place(ship, feet.add(0, drop[0], 0));
        } else {
            Vec3 below = ship.pose().toWorld(feet.add(0, bottom, 0));
            player.connection.teleport(below.x, below.y, below.z, player.getYRot(), player.getXRot()); // Ends the ride.
        }
    }

    /** Keeps the rider at their spot while the ship moves. */
    private void carry() {
        moveTo(ridden.pose().toWorld(feet));
        player.serverLevel().getChunkSource().move(player);
        player.connection.aboveGroundTickCount = 0;
        rememberRide();
    }

    private void moveTo(Vec3 world) {
        player.absMoveTo(world.x, world.y, world.z);
        player.connection.resetPosition();
    }

    /** The space a rider may be in: the ship's box plus head room above it. */
    private static AABB deck(ServerShip ship) {
        return ship.hostBounds().expandTowards(0, 2, 0);
    }

    void handle(ShipNetwork.Ride claim) {
        ServerShip ship = ServerShips.get().byId(claim.id());
        Vec3 claimed = claim.hostFeet();
        if (ship == null || claim.placement() != placement || mustTellClient || !ship.watchers.contains(player) || !canRide(ship)
            || !Double.isFinite(claimed.x) || !Double.isFinite(claimed.y) || !Double.isFinite(claimed.z)) {
            return;
        }
        ShipPose seen = ship.poseAt(claim.poseTick());
        noticePose(ship, claim.poseTick());
        if (ridden != ship) {
            if (claim.aboard()) {
                board(ship, seen, claimed);
            }
            return;
        }
        boolean leaves = !claim.aboard() || !deck(ship).inflate(1).contains(claimed);
        if (leaves && seen == null || !walk(claimed)) {
            place(ship, feet); // Back to where the server last saw them.
        } else if (leaves) {
            NeutronShips.LOGGER.info("{} on ship {}: the client left at {}, it says aboard={}",
                player, ship.id, claimed.subtract(Vec3.atLowerCornerOf(ship.origin)), claim.aboard());
            leave();
            moveTo(seen.toWorld(claimed)); // The next world position is counted from there.
        }
    }

    /** A player may board where they already are. The client saw the ship where it was a few ticks ago. */
    private void board(ServerShip ship, @Nullable ShipPose seen, Vec3 claimed) {
        Vec3 world = ridden == null ? player.position() : shownPose(ridden).toWorld(feet);
        if (seen != null && !ship.unsent.containsKey(player) && deck(ship).contains(claimed)
            && seen.toHost(world).distanceTo(claimed) < BOARDING_TOLERANCE && !isStuck(ship, claimed)) {
            ridden = ship;
            feet = claimed;
            lastHeight = claimed.y;
            hovered = 0;
            startBudgets();
        } else {
            NeutronShips.LOGGER.info("{} may not board ship {} at {}, is at {}", player, ship.id, claimed, seen == null ? null : seen.toHost(world));
            if (ridden == null) {
                endRide();
            } else {
                place(ridden, feet); // Still where they were.
            }
        }
    }

    /** Inside a block. A little overlap is allowed, because the world let them stand where the hull now is. */
    private boolean isStuck(ServerShip ship, Vec3 at) {
        return !ship.host.noCollision(null, player.getDimensions(player.getPose()).makeBoundingBox(at).deflate(0.2));
    }

    /**
     * Follows the clock and not the server's ticks: after a stall of the server, the steps that honest clients took
     * meanwhile all arrive at once. What a stall gave on top of the usual reserve is taken back over the next ticks.
     */
    private void refillBudgets(int atLeast) {
        long now = clock.getAsLong();
        double ticks = Math.clamp((now - lastRefill) / 5.0E7, atLeast, LONGEST_STALL);
        lastRefill = now;
        double reserve = Math.max(SAVED_UP, ticks);
        if (walkBudget < reserve * SPEED_LIMIT) {
            walkBudget = Math.min(reserve * SPEED_LIMIT, walkBudget + ticks * SPEED_LIMIT);
        } else {
            walkBudget -= atLeast * SPEED_LIMIT;
        }
        if (fallBudget < reserve * FALL_LIMIT) {
            fallBudget = Math.min(reserve * FALL_LIMIT, fallBudget + ticks * FALL_LIMIT);
        } else {
            fallBudget -= atLeast * FALL_LIMIT;
        }
    }

    private void startBudgets() {
        walkBudget = AT_FIRST * SPEED_LIMIT;
        fallBudget = AT_FIRST * FALL_LIMIT;
        lastRefill = clock.getAsLong();
    }

    /** Vanilla's own test for a player's movement, made among the ship's blocks: speed, path and collision. */
    private boolean walk(Vec3 to) {
        refillBudgets(0);
        Vec3 step = to.subtract(feet);
        double fall = Math.max(0, -step.y);
        double distance = step.add(0, fall, 0).length();
        // A client sends a packet per tick. What a stalled server owes it covers many steps, never one long one.
        if (distance > Math.min(walkBudget, SAVED_UP * SPEED_LIMIT) || fall > Math.min(fallBudget, SAVED_UP * FALL_LIMIT)) {
            NeutronShips.LOGGER.info("{} moves too fast aboard {}: {} with {} left, falls {} with {} left", player, ridden.id, distance, walkBudget, fall, fallBudget);
            return false;
        }
        walkBudget -= distance;
        fallBudget -= fall;
        boolean wasSupported = isSupported(ridden, feet);
        boolean supported = isSupported(ridden, to);
        boolean[] accepted = new boolean[1];
        ShipFrame.runOnDeck(player, ridden, feet, () -> {
            AABB before = player.getBoundingBox();
            boolean wasFree = ridden.host.noCollision(player, before);
            if (wasSupported && !supported && step.y > 0) {
                player.jumpFromGround();
            }
            player.move(MoverType.PLAYER, step);
            Vec3 miss = to.subtract(player.position());
            boolean blocked = !player.isCreative() && miss.horizontalDistanceSqr() > 0.0625;
            if (!player.noPhysics && (blocked && wasFree || runsIntoSomethingNew(before, to))) {
                NeutronShips.LOGGER.info("{} moves into a block aboard {}: from {} to {}, stopped at {}", player, ridden.id, feet, to, player.position());
                return;
            }
            player.setPos(to);
            player.setOnGroundWithMovement(supported, step);
            player.doCheckFallDamage(step.x, step.y, step.z, supported);
            player.checkMovementStatistics(step.x, step.y, step.z);
            accepted[0] = true;
        });
        if (accepted[0]) {
            feet = to;
            player.setOnGround(supported);
        }
        return accepted[0];
    }

    private boolean runsIntoSomethingNew(AABB before, Vec3 to) {
        AABB after = player.getDimensions(player.getPose()).makeBoundingBox(to).deflate(1.0E-5);
        VoxelShape old = Shapes.create(before.deflate(1.0E-5));
        for (VoxelShape shape : ridden.host.getCollisions(player, after)) {
            if (!Shapes.joinIsNotEmpty(shape, old, BooleanOp.AND)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isRiding(ServerPlayer player) {
        return ServerShips.get().knows(player) && of(player).ridden != null;
    }

    /** A rider's movement packets still turn the head; their position comes from the deck. */
    public static boolean turnRider(ServerPlayer player, float yaw, float pitch) {
        if (!isRiding(player)) {
            return false;
        }
        if (Float.isFinite(yaw) && Float.isFinite(pitch)) {
            player.absRotateTo(Mth.wrapDegrees(yaw), Mth.wrapDegrees(pitch));
        }
        return true;
    }

    /**
     * Called for every teleport. One made aboard, by chorus fruit for example, names a place on the ship and is
     * carried out when the frame closes. Any other ends the ride. Returns whether the teleport has been dealt with.
     */
    public static boolean teleported(ServerPlayer player, double x, double y, double z) {
        if (!ServerShips.get().knows(player)) {
            return false;
        }
        ShipPlayer state = of(player);
        if (ShipFrame.current(player) == null) {
            state.endRide();
            return false;
        }
        player.setPos(x, y, z); // What asked for the teleport checks next whether the player fits there.
        state.teleportedTo = player.position();
        return true;
    }

    void frameClosed(ServerShip ship) {
        if (teleportedTo != null) {
            Vec3 to = teleportedTo;
            teleportedTo = null;
            if (canActOn(ship) && deck(ship).contains(to)) {
                place(ship, to);
            }
        }
    }
}
