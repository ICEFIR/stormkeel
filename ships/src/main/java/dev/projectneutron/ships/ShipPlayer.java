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
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.entity.player.CanPlayerSleepEvent;
import net.neoforged.neoforge.event.entity.player.PlayerRespawnPositionEvent;
import net.neoforged.neoforge.event.entity.player.PlayerSetSpawnEvent;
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
    private static final String HELD_TAG = "neutron_ships:held";
    private static final double SAVED_UP = 10;
    /** In ticks. A server that stood still for longer than this will correct people, as vanilla does. */
    private static final double LONGEST_STALL = 100;
    /** What a player starts with, once: several steps may arrive in one tick. */
    private static final double AT_FIRST = 3;
    /** Requests a client may make per tick. An honest one makes one. */
    private static final double REQUEST_LIMIT = 1.2;
    /** How far the server's own end of a step may lie from the client's before the step is refused, as in vanilla. */
    private static final double MISS_SIDEWAYS = 0.25;
    private static final double MISS_UPWARD = 0.5;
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
    /** What the open menu belongs to, and what the packet being handled is about: a block or an entity of the ship. */
    @Nullable
    private BlockPos menuBlock;
    @Nullable
    private Entity menuEntity;
    @Nullable
    private BlockPos actingOnBlock;
    @Nullable
    private Entity actingOnEntity;
    @Nullable
    private ServerShip ridden;
    /** Where the rider stands, in host coordinates. Only the server writes this. */
    private Vec3 feet = Vec3.ZERO;
    /** Real time, in nanoseconds. A test sets its own, so that a busy machine cannot decide the result. */
    private LongSupplier clock = System::nanoTime;
    /** One account per player. Boarding, leaving and corrections draw from it and never fill it up. */
    private double walkBudget;
    private double fallBudget;
    private double requests;
    /** When the account was opened, the server ticks since then, and for how many ticks it has been credited. */
    private long opened;
    private long serverTicks;
    private double credited;
    private double lastHeight;
    private int hovered;
    /** Where a player without a ship is kept from falling, because there is no safe place for them yet. */
    @Nullable
    private Vec3 heldAt;
    @Nullable
    private Level heldIn;
    /** Counts the server's own decisions about where this player is. A request made before the newest one is ignored. */
    private int placement = ++lastPlacement;
    private boolean mustTellClient = true;
    /** How many ticks old the pose is that this player's client shows, by the newest packet. */
    private int lag;
    @Nullable
    private MarkPackets.State toldMark;
    @Nullable
    private Vec3 teleportedTo;

    ShipPlayer(ServerPlayer player) {
        this.player = player;
        useClock(System::nanoTime);
    }

    /** For tests: how often a rider could not be moved along because there was no land. */
    static int leftBehind;
    private static final TicketType<ChunkPos> LAND = TicketType.create("neutron_ship_rider", (a, b) -> Long.compare(a.toLong(), b.toLong()), 40);

    void useClock(LongSupplier clock) {
        this.clock = clock;
        walkBudget = AT_FIRST * SPEED_LIMIT;
        fallBudget = AT_FIRST * FALL_LIMIT;
        requests = AT_FIRST * REQUEST_LIMIT;
        opened = clock.getAsLong();
        serverTicks = 0;
        credited = 0;
    }

    static ShipPlayer of(ServerPlayer player) {
        return ServerShips.get().stateOf(player);
    }

    /** What the player was told last about the target of the ship they are aboard, or null. */
    @Nullable
    MarkPackets.State toldMark() {
        return toldMark;
    }

    void tellMark(MarkPackets.State now) {
        if (!now.equals(toldMark)) {
            toldMark = now;
            ShipNetwork.send(player, now);
        }
    }

    /** Whoever has left a ship hears that they see no target of hers any more. */
    void forgetMark() {
        if (toldMark != null && (ridden == null || ridden.id != toldMark.ship())) {
            if (!player.hasDisconnected()) {
                ShipNetwork.send(player, MarkPackets.State.nothing(toldMark.ship()));
            }
            toldMark = null;
        }
    }

    boolean isGone() {
        return player.isRemoved() || player.hasDisconnected();
    }

    /** Whether the player may touch the ship at all; how far they reach is decided aboard, by the usual checks. */
    boolean canActOn(ServerShip ship) {
        return ship.removal == null && !isGone() && player.isAlive() && player.level().dimension() == ship.world && ServerShips.get().byId(ship.id) == ship;
    }

    /**
     * The one answer to "may this player touch this block of a ship?": alive and in the ship's world, within reach as
     * measured aboard, and allowed at the place in the world where the block is now. Asked for every packet about a block
     * and again, every tick, for whatever takes time.
     */
    boolean mayTouch(ServerShip ship, BlockPos pos) {
        return mayTouch(ship, pos, 1); // The same grace as vanilla gives for delay.
    }

    /** Whoever has begun to write may step back a little, as in vanilla. */
    boolean mayWrite(ServerShip ship, BlockPos pos) {
        return mayTouch(ship, pos, 4);
    }

    private boolean mayTouch(ServerShip ship, BlockPos pos, double grace) {
        double reach = player.blockInteractionRange() + grace;
        return canActOn(ship) && ship.contains(pos) && new AABB(pos).distanceToSqr(hostEye(ship)) < reach * reach && ship.worldAllows(player, pos);
    }

    /** Where a thing or a creature aboard is in the world, that must be within the border as well. */
    boolean mayTouch(ServerShip ship, Entity target) {
        return canActOn(ship) && !target.isRemoved() && target.level() == ship.host && EntityTraffic.space(ship).inflate(1).contains(target.position())
            && reaches(ship, target) && ship.worldLevel().getWorldBorder().isWithinBounds(ship.pose().toWorld(target.position()));
    }

    /** The same for a thing or a creature aboard, with the grace vanilla gives for those. */
    private boolean reaches(ServerShip ship, Entity target) {
        double reach = player.entityInteractionRange() + 3;
        return target.getBoundingBox().distanceToSqr(hostEye(ship)) < reach * reach;
    }

    void tick() {
        serverTicks++;
        refillBudgets(1);
        if (ridden != null) {
            if (canRide(ridden)) {
                follow();
                stopHovering();
            } else {
                endRide();
            }
        } else if (hovered > 0) {
            hovered--; // Whoever leaves and boards again goes on hovering where they stopped.
        }
        if (heldAt != null) {
            hold();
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

    /** Where this player was shown the ship, for a click that has just come in. */
    ShipPose shownPose(ServerShip ship) {
        ShipPose shown = ship.poseAt(ship.tick() - lag);
        return shown == null ? ship.pose() : shown;
    }

    Vec3 hostEye(ServerShip ship) {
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
            if (mayTouch(ship, pos)) {
                ShipFrame.run(player, ship, aboard::tick);
            } else {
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

    /** Called before a packet about something aboard is handled, so that a menu it opens is known to belong to that. */
    void actOn(@Nullable BlockPos block, @Nullable Entity entity) {
        actingOnBlock = block;
        actingOnEntity = entity;
    }

    void openedMenu(AbstractContainerMenu opened) {
        menu = opened;
        menuShip = ShipFrame.current(player);
        menuBlock = menuShip == null ? null : actingOnBlock;
        menuEntity = menuShip == null ? null : actingOnEntity;
    }

    /** The same questions as when it was opened. The menu's own check only knows how far away the player is. */
    private boolean mayKeepOpen(ServerShip ship) {
        return canActOn(ship) && (menuBlock == null || ship.contains(menuBlock) && ship.worldAllows(player, menuBlock))
            && (menuEntity == null || mayTouch(ship, menuEntity));
    }

    /** Whether the player has a menu of this ship open. */
    boolean views(ServerShip ship) {
        return !isGone() && menuShip == ship && player.containerMenu == menu;
    }

    /** Nothing of the player may hold on to a ship that goes. */
    void shipRemoved(ServerShip ship) {
        if (views(ship)) {
            player.closeContainer();
        }
        if (menuShip == ship) {
            menu = null;
            menuShip = null;
            menuBlock = null;
            menuEntity = null;
        }
        if (usingOn == ship) {
            player.stopUsingItem();
            usingOn = null;
        }
        gameModes.remove(ship);
        if (ridden == ship && !isGone()) { // Who is gone finds out when they come back.
            Vec3 stood = ship.pose().toWorld(feet);
            endRide();
            sendHome(stood);
        }
    }

    /** Asked every tick and for every click: may it stay open, and does the menu itself agree, seen from the player's place aboard? */
    public static boolean isMenuValid(ServerPlayer player, AbstractContainerMenu menu, BooleanSupplier check) {
        ShipPlayer state = ServerShips.get().knows(player) ? of(player) : null;
        ServerShip ship = state != null && state.menu == menu ? state.menuShip : null;
        if (ship == null || ShipFrame.current(player) != null) {
            return check.getAsBoolean();
        }
        boolean[] valid = new boolean[1];
        if (state.mayKeepOpen(ship)) {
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

    /** Whether the client has been told where the player stands, for which it needs the whole ship first. */
    boolean isTold() {
        return !mustTellClient;
    }

    private boolean canRide(ServerShip ship) {
        return canActOn(ship) && !player.isPassenger() && !player.isSpectator() && (mustTellClient || ship.watchers.contains(player));
    }

    /** The server puts the player on the deck. The client hears of it once it has the whole ship to stand on. */
    void place(ServerShip ship, Vec3 hostFeet) {
        hovered = 0;
        put(ship, hostFeet);
    }

    /** Back to where the server last saw them. */
    private void correct() {
        put(ridden, feet);
    }

    private void put(ServerShip ship, Vec3 hostFeet) {
        ridden = ship;
        feet = hostFeet;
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
    private static void remember(ServerPlayer player, ServerShip ship, Vec3 hostFeet) {
        Vec3 local = hostFeet.subtract(Vec3.atLowerCornerOf(ship.origin));
        CompoundTag tag = new CompoundTag();
        tag.putInt("Ship", ship.id);
        tag.putDouble("X", local.x);
        tag.putDouble("Y", local.y);
        tag.putDouble("Z", local.z);
        player.getPersistentData().put(RIDE_TAG, tag);
    }

    /** The ship has flown on while the player was away, so the position vanilla saved is somewhere in the sky behind it. */
    static void resumeRide(ServerPlayer player) {
        if (player.getPersistentData().contains(HELD_TAG)) {
            player.getPersistentData().remove(HELD_TAG);
            player.setNoGravity(false);
            of(player).sendHome(player.position());
        }
        if (!player.getPersistentData().contains(RIDE_TAG)) {
            return;
        }
        CompoundTag tag = player.getPersistentData().getCompound(RIDE_TAG);
        player.getPersistentData().remove(RIDE_TAG);
        ServerShip ship = ServerShips.get().byId(tag.getInt("Ship"));
        ShipPlayer state = of(player);
        if (!player.isAlive()) {
            return; // They will respawn.
        }
        // Gone, on its way out, or in a dimension that is missing today: all the same for the one who stood on it.
        if (ship == null || !state.canActOn(ship) || !state.placeNear(ship, Vec3.atLowerCornerOf(ship.origin).add(tag.getDouble("X"), tag.getDouble("Y"), tag.getDouble("Z")))) {
            state.sendHome(player.position());
        }
    }

    // --- Nowhere to go. ---

    private void sendHome(Vec3 from) {
        boolean home = ShipReturn.home(player, from);
        if (home) {
            letGo();
        } else if (heldAt == null) {
            heldAt = player.position();
            heldIn = player.level();
            player.getPersistentData().putBoolean(HELD_TAG, true); // Saved with the player, who may leave meanwhile.
            player.setNoGravity(true); // Their client knows this one, so it does not let them fall either.
            NeutronShips.LOGGER.warn("There is nowhere to set {} down now. They stay at {} until there is", player, heldAt);
        }
    }

    /** Keeps the player where their ship was, and looks once a second whether there is a place for them. */
    private void hold() {
        if (ridden != null || !player.isAlive() || player.level() != heldIn || !player.position().closerThan(heldAt, 8)) {
            letGo(); // Something has moved them on: another ship, a command, death.
            return;
        }
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
        player.connection.aboveGroundTickCount = 0;
        if (!player.position().closerThan(heldAt, 0.1)) {
            player.connection.teleport(heldAt.x, heldAt.y, heldAt.z, player.getYRot(), player.getXRot());
        }
        if (serverTicks % 20 == 0) {
            sendHome(heldAt);
        }
    }

    private void letGo() {
        if (heldAt != null) {
            heldAt = null;
            heldIn = null;
            player.setNoGravity(false);
            player.getPersistentData().remove(HELD_TAG);
        }
    }

    boolean isHeld() {
        return heldAt != null;
    }


    /** At this place, or above it if something is in the way there: someone may have built meanwhile. */
    private boolean placeNear(ServerShip ship, Vec3 spot) {
        for (; deck(ship).contains(spot); spot = spot.add(0, 1, 0)) {
            if (ship.host.noCollision(null, player.getDimensions(player.getPose()).makeBoundingBox(spot).deflate(1.0E-5))) {
                place(ship, spot);
                return true;
            }
        }
        return false;
    }

    // --- No real player is ever in the host level. Whoever would get there is put aboard, or stays where they are. ---

    /** An ender pearl that hits a ship brings its owner aboard. Vanilla would move them into the host level. */
    static void onPearl(EntityTeleportEvent.EnderPearl event) {
        ServerPlayer player = event.getPlayer();
        if (!(event.getPearlEntity().level() instanceof ShipHostLevel)) {
            return;
        }
        event.setCanceled(true);
        Vec3 hit = event.getTarget();
        ServerShip ship = ServerShips.get().byHostPos(hit.x, hit.z);
        if (ship == null || !of(player).canActOn(ship)) {
            return;
        }
        player.stopRiding();
        if (!of(player).placeNear(ship, hit)) { // It hit the hull from outside.
            Vec3 world = ship.pose().toWorld(hit);
            player.teleportTo(world.x, world.y, world.z);
        }
        player.resetFallDistance();
        player.hurt(player.damageSources().fall(), event.getAttackDamage());
    }

    static void onTravel(EntityTravelToDimensionEvent event) {
        if (isHost(event.getDimension()) && event.getEntity() instanceof ServerPlayer player && !player.isFakePlayer()) {
            event.setCanceled(true);
        }
    }

    /** Nobody can sleep in a level where nobody is. Without this a bed would explode there, as in the Nether. */
    static void onSleep(CanPlayerSleepEvent event) {
        if (event.getLevel() instanceof ShipHostLevel) {
            event.setProblem(Player.BedSleepingProblem.NOT_POSSIBLE_HERE);
        }
    }

    static void onSetSpawn(PlayerSetSpawnEvent event) {
        if (isHost(event.getSpawnLevel())) {
            event.setCanceled(true);
        }
    }

    /** For spawn points set before, or by other means. */
    static void onRespawn(PlayerRespawnPositionEvent event) {
        if (event.getDimensionTransition().newLevel() instanceof ShipHostLevel) {
            ServerPlayer player = (ServerPlayer) event.getEntity();
            event.setDimensionTransition(DimensionTransition.missingRespawnBlock(player.server.overworld(), player, DimensionTransition.DO_NOTHING));
            event.setCopyOriginalSpawnPosition(false);
        }
    }

    /** A player whose save says that they are in the host level comes back aboard that ship, or at the world's spawn. */
    public static CompoundTag admit(ServerPlayer player, CompoundTag saved) {
        if (!saved.getString("Dimension").equals(ShipHostLevel.KEY.location().toString())) {
            return saved;
        }
        Vec3 there = player.position();
        ServerShip ship = ServerShips.get().byHostPos(there.x, there.z);
        CompoundTag corrected = saved.copy();
        Vec3 world = Vec3.atBottomCenterOf(player.server.overworld().getSharedSpawnPos());
        corrected.putString("Dimension", Level.OVERWORLD.location().toString());
        if (ship != null) {
            world = ship.pose().toWorld(there);
            corrected.putString("Dimension", ship.world.location().toString());
            remember(player, ship, there);
        }
        player.setPos(world); // Not moveTo: there is no connection yet.
        player.setOldPosAndRot();
        NeutronShips.LOGGER.warn("{} was saved among the ships' blocks and starts at {}", player, world);
        return corrected;
    }

    private static boolean isHost(ResourceKey<Level> level) {
        return level == ShipHostLevel.KEY;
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

    /**
     * Keeps the rider at their spot while the ship moves. To move an entity, Minecraft makes sure that the land there is loaded,
     * and the whole server waits for the disk. Ships only fly over land that is, so this should not happen; if it does, the
     * player follows a little later. Only the ship decides where they are aboard.
     */
    private void follow() {
        Vec3 at = ridden.pose().toWorld(feet);
        ChunkPos chunk = new ChunkPos(BlockPos.containing(at));
        var land = player.serverLevel().getChunkSource();
        if (land.getChunkNow(chunk.x, chunk.z) == null) {
            land.addRegionTicket(LAND, chunk, 0, chunk);
            leftBehind++;
            return;
        }
        carry();
    }

    /** To their spot at once, wherever that is. */
    private void carry() {
        moveTo(ridden.pose().toWorld(feet));
        player.serverLevel().getChunkSource().move(player);
        player.connection.aboveGroundTickCount = 0;
        remember(player, ridden, feet);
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
        refillBudgets(0);
        if (requests < 1) { // Each costs the server a look at the blocks around, however short the way.
            if (!claim.aboard() && ridden == ship) {
                correct(); // The next step will not repeat this one.
            }
            return;
        }
        requests--;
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
            correct();
        } else if (leaves) {
            NeutronShips.LOGGER.info("{} on ship {}: the client left at {}, it says aboard={}",
                player, ship.id, claimed.subtract(Vec3.atLowerCornerOf(ship.origin)), claim.aboard());
            Vec3 exit = feet;
            leave();
            moveTo(seen.toWorld(exit)); // The next world position is counted from there.
        }
    }

    /** A player may board where they already are, give or take a step. The client saw the ship where it was a few ticks ago. */
    private void board(ServerShip ship, @Nullable ShipPose seen, Vec3 claimed) {
        ServerShip from = ridden;
        Vec3 fromFeet = feet;
        Vec3 world = from == null ? player.position() : shownPose(from).toWorld(feet);
        if (seen != null && !ship.unsent.containsKey(player) && deck(ship).contains(claimed)
            && seen.toHost(world).distanceTo(claimed) < BOARDING_TOLERANCE && !isStuck(ship, claimed)) {
            ridden = ship;
            feet = seen.toHost(world);
            lastHeight = feet.y;
            if (walk(claimed)) { // The step aboard is a step like any other.
                return;
            }
            ridden = from;
            feet = fromFeet;
        }
        NeutronShips.LOGGER.info("{} may not board ship {} at {}, is at {}", player, ship.id, claimed, seen == null ? null : seen.toHost(world));
        if (ridden == null) {
            endRide();
        } else {
            correct(); // Still where they were.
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
    private void refillBudgets(int endedTicks) {
        // One clock for all: what has gone by since the account was opened, in real time or in server ticks if those are
        // ahead. Only what has not been credited yet is new, however often and wherever this is called.
        double gone = Math.max((clock.getAsLong() - opened) / 5.0E7, serverTicks);
        double ticks = Math.clamp(gone - credited, 0, LONGEST_STALL);
        credited = Math.max(credited, gone);
        walkBudget = refill(walkBudget, SPEED_LIMIT, ticks, endedTicks);
        fallBudget = refill(fallBudget, FALL_LIMIT, ticks, endedTicks);
        requests = refill(requests, REQUEST_LIMIT, ticks, endedTicks);
    }

    private static double refill(double budget, double limit, double ticks, int endedTicks) {
        double reserve = Math.max(SAVED_UP, ticks) * limit;
        return budget < reserve ? Math.min(reserve, budget + ticks * limit) : budget - endedTicks * limit;
    }

    /**
     * Vanilla's own test for a player's movement, made among the ship's blocks: speed, path and collision. The rider ends
     * where the server's own collision lets the step end, never where the client says: a clear place behind a floor or a
     * wall is no reason to let them through. Someone who is stuck in a block can still walk out of it: that one does not count
     * for the collision, all others do.
     */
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
        boolean leavesGround = !isSupported(ridden, to);
        Vec3[] end = new Vec3[1];
        ShipFrame.runOnDeck(player, ridden, feet, () -> {
            if (wasSupported && leavesGround && step.y > 0) {
                player.jumpFromGround();
            }
            player.move(MoverType.PLAYER, step);
            Vec3 miss = to.subtract(player.position());
            if (miss.horizontalDistance() > MISS_SIDEWAYS || Math.abs(miss.y) > MISS_UPWARD) {
                NeutronShips.LOGGER.info("{} moves into a block aboard {}: from {} to {}, stopped at {}", player, ridden.id, feet, to, player.position());
                return;
            }
            Vec3 moved = player.position().subtract(feet);
            boolean supported = isSupported(ridden, player.position());
            player.setOnGroundWithMovement(supported, moved);
            player.doCheckFallDamage(moved.x, moved.y, moved.z, supported);
            player.checkMovementStatistics(moved.x, moved.y, moved.z);
            end[0] = player.position();
        });
        if (end[0] == null) {
            return false;
        }
        feet = end[0];
        player.setOnGround(isSupported(ridden, feet));
        return true;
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
