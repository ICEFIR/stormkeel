package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.NeutronConfig;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.life.Full;
import dev.projectneutron.neutron.life.Keeper;
import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.LimitedMap;
import dev.projectneutron.neutron.life.Scope;
import dev.projectneutron.neutron.net.NetworkBudgetManager;
import dev.projectneutron.neutron.net.NeutronCloudsPayload;
import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import dev.projectneutron.neutron.net.NeutronSimEventsPayload;
import dev.projectneutron.neutron.net.PlayerSyncState;
import dev.projectneutron.neutron.net.ShieldSync;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.minecraft.ReportedException;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtException;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.io.EOFException;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;
import java.util.function.LongPredicate;
import java.util.function.Supplier;
import java.util.zip.ZipException;

/**
 * Server-authoritative runtime host for the Rust SIMD simulation bridge.
 *
 * Manages lifecycle (`ServerAboutToStartEvent` -> `ServerTickEvent` -> `ServerStoppedEvent`),
 * the simulation's part of the level's save, Overworld player bubble hydration, the
 * loaded blocks with synced state, per-player interaction throttling, and a per-player
 * per-tick 4-tier byte budget (`P0` critical always preserved, `P3` shed first, D-004, D-008).
 */
public final class NeutronSimManager {
    public static final int DEFAULT_PLAYER_BYTES_PER_TICK = 4096;
    public static final int BLOCK_INTERACT_COOLDOWN_TICKS = 4;
    static final int MOST_PLAYERS = 4096;
    private static final int INPUT_BUFFER_BYTES = 131_072;
    private static final int OUTPUT_BUFFER_BYTES = 262_144; // twice the input: each command about a shield may answer
    private static final int PAYLOAD_HEADER_BYTES = 12;
    private static final int BUBBLE_UPDATE_INTERVAL_TICKS = 10;
    private static final float BUBBLE_HYDRATE_RADIUS = 256.0f;
    private static final float BUBBLE_DEHYDRATE_RADIUS = 320.0f;
    private static final float FIXED_TICK_DT = 0.05f;

    private static final NeutronSimManager INSTANCE = new NeutronSimManager();

    public record BudgetedBatch(NeutronSimEventsPayload payload, int shedCount) {}

    private NativeSimBridge bridge;
    private NeutronWorldSavedData savedData;
    private final WorldClock worldClock = new WorldClock();
    /** Strictly monotonic 20 Hz server tick counter (never incremented by command batches). */
    private long serverTickCounter = 0L;
    /** For a question about shields as they stand now. */
    static final long NOW = Long.MAX_VALUE;
    private long order;
    /** Total command/physics step sequence counter for diagnostics. */
    private long simStepCounter = 0L;
    private int nextCommandTag = 1;
    private int registeredCanonicalShips = 0;
    private long totalShedCues = 0L;
    private static final NativeSimBridge.StepSummary NO_SUMMARY =
        new NativeSimBridge.StepSummary(NativeSimBridge.ABI_VERSION, NativeSimBridge.STATUS_INVALID_WORLD, 0, 0, 0, 0, 0, 0, 0L);
    private NativeSimBridge.StepSummary lastSummary = NO_SUMMARY;

    private final List<NeutronSimEventsPayload.AudioCueDto> tickAudioStaging = new ArrayList<>(48);
    private final List<NeutronSimEventsPayload.VfxCueDto> tickVfxStaging = new ArrayList<>(64);
    private final List<NativeSimBridge.SimEvent> lastTickEvents = new ArrayList<>(64);

    private final ShieldSystem shields = new ShieldSystem(this);
    /** Most blocks that all rounds together break in a tick. */
    public static final int MOST_BROKEN = FlightSystem.MOST_BROKEN;
    public static final int MOST_OF_A_SHIP = FlightSystem.MOST_OF_A_SHIP;
    private final FlightSystem flights = new FlightSystem(this);
    private final Map<ResourceKey<Level>, List<NeutronSimEventsPayload.AudioCueDto>> soundsToPlay = new HashMap<>();
    /** What else players are told of in every tick. */
    private final List<BiConsumer<ServerPlayer, PlayerSyncState>> alsoTold = new ArrayList<>();
    /** What each player was told, all in one lifetime with room for so many. */
    private record Players(Lifetime life, LimitedMap<UUID, PlayerSyncState> known) {
        Players(Lifetime life) {
            this(life, new LimitedMap<>(life, MOST_PLAYERS, Full.refuseNew(), PlayerSyncState::close));
        }
    }

    private final Keeper<Players> playerSync = new Keeper<>(Scope.SERVER, "players", MOST_PLAYERS + 1, Players::new);
    private final Map<UUID, Long> playerLastInteractTick = new HashMap<>();

    private NeutronSimManager() {}

    public static NeutronSimManager getInstance() {
        return INSTANCE;
    }

    /** The running simulation. */
    public @Nullable NativeSimBridge bridge() {
        return bridge;
    }

    public boolean isRunning() {
        return bridge != null;
    }

    public long currentTick() {
        return serverTickCounter;
    }

    public long totalSimSteps() {
        return simStepCounter;
    }

    public int nextTag() {
        int t = nextCommandTag++;
        if (nextCommandTag <= 0) {
            nextCommandTag = 1;
        }
        return t;
    }

    public NativeSimBridge.StepSummary lastSummary() {
        return lastSummary;
    }

    /** Events of the last tick or command batch. */
    public List<NativeSimBridge.SimEvent> lastEvents() {
        return List.copyOf(lastTickEvents);
    }

    public long totalDroppedCosmeticPackets() {
        return totalShedCues;
    }

    /**
     * Server-side per-player interaction rate limiter preventing right-click spam from flooding
     * the sim bridge or client audio channels (D-004, D-008).
     */
    public boolean allowPlayerInteraction(UUID playerId, int cooldownTicks) {
        if (playerId == null || cooldownTicks <= 0) {
            return true;
        }
        Long last = playerLastInteractTick.get(playerId);
        if (last != null && (serverTickCounter - last) < cooldownTicks) {
            return false;
        }
        playerLastInteractTick.put(playerId, serverTickCounter);
        return true;
    }

    /** A projector was loaded, tuned, or got another speed. */
    public void updateShield(ShieldSource source) {
        shields.update(source);
    }

    public void removeShield(ShieldSource source) {
        shields.remove(source);
    }

    /** Whether the server already holds as many shields as it can. */
    public boolean isShieldRefused(ShieldSource source) {
        return shields.isRefused(source);
    }

    /**
     * The one way for a block to influence shields: while it stands, they recharge faster by this share ({@code 0.5} is
     * half as fast again). On a ship it helps every shield of that ship, on the ground those near by. All bonuses add up
     * to the limit in {@code shields.toml}; there is no way to make a shield weaker.
     *
     * <p>Report again when the block is loaded or its bonus changes, and 0 when it goes. A ship that goes takes its
     * blocks' reports along.
     */
    public void reportShieldBonus(BlockEntity block, float bonus) {
        shields.report(block, bonus);
    }

    /**
     * Every shield that something could touch which flies straight from one place in the world to another in this tick, on
     * the ground and on ships that move and turn. Whether it does, Rust decides. For use before anything moves in the tick;
     * the visitor may not ask for another way.
     *
     * <p>The shields come in no order. Whoever calls sorts the hits along the whole flight, those at the same moment by the
     * number of the shield, stops at the first shield that absorbs, and never sends the same hit twice: nobody else notices.
     */
    public void shieldsNear(ServerLevel level, Vec3 start, Vec3 end, ShieldVisitor visitor) {
        shields.near(level, start, end, serverTickCounter, visitor);
    }

    /**
     * Fires a round with the next tick. What becomes of it, {@link Launch#after} is told. False if too many wait already;
     * then nothing comes of it.
     */
    public boolean launch(Launch launch) {
        return isRunning() && flights.launch(launch);
    }

    /** Takes back a wish to fire that has not been met yet. */
    public void cancel(Launch launch) {
        flights.cancel(launch);
    }

    /** Launches one self-steering missile with the next tick. False if too many wait already. */
    public boolean launchMissile(MissileLaunch launch) {
        return isRunning() && flights.launchMissile(launch);
    }

    /** Takes back a pending missile launch that has not fired yet. */
    public void cancelMissile(MissileLaunch launch) {
        flights.cancelMissile(launch);
    }

    /** What happened to rounds in the air in this tick that somebody at this place can see. */
    public NeutronFlightsPayload flightNews(ResourceKey<Level> dimension, Vec3 eye) {
        return flights.newsFor(dimension, eye);
    }

    public int roundsInTheAir() {
        return flights.inTheAir();
    }

    /** Whether blocks that rounds have broken still wait for their turn: {@link #MOST_BROKEN} of them go in a tick. */
    public boolean isBreakingBlocks() {
        return flights.isBreaking();
    }

    /** How many blocks that rounds have broken still stand and wait for their turn. */
    public int blocksStillToBreak() {
        return flights.stillToBreak();
    }

    /** What the search for bodies in the way of rounds did in the last tick. */
    public FlightWork lastFlightWork() {
        return flights.lastWork();
    }

    /** The microseconds that rounds in the air took in the last tick, without the part of Rust. */
    public long lastFlightMicros() {
        return flights.lastWorkMicros();
    }

    /** Lets everybody near hear one of our sounds, by its number in {@link NativeSimBridge}, at a place in the world. */
    public void sound(ServerLevel level, int sound, Vec3 at, float gain, float pitch) {
        soundsToPlay.computeIfAbsent(level.dimension(), d -> new ArrayList<>()).add(new NeutronSimEventsPayload.AudioCueDto(
            sound, NativeSimBridge.AUDIO_PRIORITY_P1_COMBAT, NativeSimBridge.EMPIRE_INDEPENDENT, Ships.GROUND,
            (float) at.x, (float) at.y, (float) at.z, gain, pitch, 0.0f, 0
        ));
    }

    /** Gives a projector the exact strength and waits of its shield, for a save. */
    public void keepExactShield(ShieldSource source) {
        shields.keepExact(source);
    }

    /** Explosions that asked shields in the last tick, and the microseconds that everything about shields took in it. */
    public int lastBlasts() {
        return shields.lastBlasts();
    }

    public long lastShieldMicros() {
        return shields.lastWorkMicros();
    }

    /** The part of {@link #lastShieldMicros} that the slowest explosion took. */
    public long lastLongestBlastMicros() {
        return shields.lastLongestMicros();
    }

    /** The time this thread itself works on some explosions, and for shields in it. While other programs have its processor it does not count. */
    public ExplosionMeter.Result measureExplosions(Runnable explosions) {
        return shields.measure(ManagementFactory.getThreadMXBean()::getCurrentThreadCpuTime, explosions);
    }

    /** Before anything moves in this tick: changes, then shots, then time. */
    public void onServerTickPre(ServerTickEvent.Pre event) {
        serverTickCounter++;
        if (bridge == null) {
            return;
        }
        MinecraftServer server = event.getServer();
        // No war begins while everyone is away, nor while the game is frozen: stepped ticks run normally, but do not count.
        if (server.getPlayerCount() > 0 && server.tickRateManager().runsNormally() && !server.tickRateManager().isFrozen()) {
            tickWorldClock(NeutronConfig.WORLD_SPEED_PERCENT.get());
        }

        if (serverTickCounter % BUBBLE_UPDATE_INTERVAL_TICKS == 0) {
            // Strictly scope Overworld macro-world bubble hydration to Overworld players (no Nether/End bleed).
            for (ServerPlayer player : server.overworld().players()) {
                bridge.queuePlayerBubblePos(
                    nextTag(),
                    (float) player.getX(),
                    (float) player.getY(),
                    (float) player.getZ(),
                    BUBBLE_HYDRATE_RADIUS,
                    BUBBLE_DEHYDRATE_RADIUS
                );
            }
        }
        // What runsNormally says here is still about the tick before: the game looks at it only after this event.
        boolean runs = !server.tickRateManager().isFrozen() || server.tickRateManager().isSteppingForward();
        bridge.begin();
        try {
            long start = System.nanoTime();
            if (flights.inTheAir() > 0) {
                shields.noteWhoStands();
            }
            shields.shapeShips(serverTickCounter);
            shields.queueChanges(bridge);
            shields.queueShots(bridge, serverTickCounter);
            shields.addWork(System.nanoTime() - start);
            flights.queue(bridge, runs);
            stepAndDispatch(server.overworld(), FIXED_TICK_DT, 0);
            shields.endBatch();
        } finally {
            bridge.end();
        }
        flights.carryOut(runs);
    }

    /** More than one slab holds. What is queued goes off without passing time, and the order stays. */
    void sendFullBatch() {
        stepAndDispatch(null, 0.0f, NativeSimBridge.FLAG_COMMANDS_ONLY);
        shields.endBatch();
    }

    public void onEntityTickPre(EntityTickEvent.Pre event) {
        if (event.getEntity() instanceof Projectile shot && !shot.level().isClientSide && shields.mustWait(shot, serverTickCounter)) {
            event.setCanceled(true);
        }
    }

    /** What a shield shelters is not hit, even if somebody before it was. */
    public void onProjectileImpact(ProjectileImpactEvent event) {
        if (!event.getProjectile().level().isClientSide && shields.isSheltered(event.getProjectile(), event.getRayTraceResult())) {
            event.setCanceled(true);
        }
    }

    public void onEntityTickPost(EntityTickEvent.Post event) {
        if (event.getEntity() instanceof Projectile shot && !shot.level().isClientSide) {
            shields.afterFlight(shot);
        }
    }

    public void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            shields.beforeSaving(event.getChunk());
            flights.forget(level, event.getChunk().getPos());
        }
    }

    public void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            flights.forget(level, null);
        }
    }

    /** Another block stands there now, also if it looks the same as the one before the last. */
    public void onBlockReplaced(ServerLevel level, BlockPos pos) {
        flights.replaced(level, pos);
    }

    /**
     * Rust tells what it decided in the order it did, and that is worked off when all of it has been told. A decision that was noted with this number
     * is still asked about the shields that stood then, though a later hit may have broken one of them meanwhile.
     */
    long order() {
        return order;
    }

    /** A shield has just broken: whoever asked for a number before this had it standing. */
    long nextOrder() {
        return ++order;
    }

    /**
     * The shields that stood then and had this place in the world inside, by number.
     *
     * @param time  of this tick, from 0 to 1: a ship that flies takes her shield with her
     * @param order see {@link #order}, or {@link #NOW}
     */
    void shieldsRound(ServerLevel level, Vec3 at, double time, long order, IntConsumer visitor) {
        shields.round(level, at, time, order, serverTickCounter, visitor);
    }

    /**
     * Whether a shield that stood then keeps a blow from a place of the world.
     *
     * @param time       of this tick, from 0 to 1, at which the blow comes
     * @param order      see {@link #order}, or {@link #NOW}
     * @param cameThrough what {@link #shieldsRound} said of the place where the blow is, when it came
     */
    boolean isSheltered(ServerLevel level, Vec3 place, double time, long order, IntSet cameThrough) {
        return shields.covers(level, place, time, order, cameThrough, serverTickCounter);
    }

    public void onServerStopping(ServerStoppingEvent event) {
        shields.beforeLastSave();
    }

    public void onEntityJoin(EntityJoinLevelEvent event) {
        shields.track(event.getEntity());
    }

    public void onEntityLeave(EntityLeaveLevelEvent event) {
        shields.untrack(event.getEntity());
    }

    public void onExplosion(ExplosionEvent.Detonate event) {
        if (event.getLevel() instanceof ServerLevel level) {
            shields.shelter(level, event.getExplosion(), event.getAffectedBlocks(), event.getAffectedEntities());
        }
    }

    /** Drop everything tracked for a ship that is being removed or unloaded. */
    public void releaseShip(long shipId) {
        shields.releaseShip(shipId);
    }

    public int ensureCanonicalShipRegistered(long subLevelId, int empireStyle) {
        if (bridge == null) {
            return -1;
        }
        if (registeredCanonicalShips == 0) {
            bridge.queueRegisterCanonicalShip(nextTag(), subLevelId, empireStyle);
            registeredCanonicalShips = 1;
        }
        return 0;
    }

    /** Before any level is loaded, so that a world whose simulation is refused stays exactly as it is. */
    public void onServerAboutToStart(ServerAboutToStartEvent event) {
        load(NeutronWorldSavedData.file(event.getServer()));
    }

    void load(Path file) {
        load(file, NeutronSimManager::newBridge);
    }

    /** Go on with the stored simulation, or start a new one if there is no file. */
    void load(Path file, Supplier<NativeSimBridge> library) {
        bridge = open(file, library, worldClock);
        if (bridge == null) {
            return;
        }
        shields.start();
        NativeSimBridge.WorldState state = bridge.worldState();
        serverTickCounter = state.tick();
        registeredCanonicalShips = state.ships();
        Neutron.LOGGER.info(
            "Simulation runs from tick {} with {} ships, hash {} (ABI v{})",
            state.tick(), state.ships(), Long.toHexString(state.hash()), NativeSimBridge.ABI_VERSION
        );
        // Register default canonical flagship graph slot 0 for immediate drydock/damage testing.
        ensureCanonicalShipRegistered(Ships.GROUND, 0);
    }

    /** Why a server would not start with this world, or `null` if it would. Lets go of a refused world, so that its folder is free. */
    public static @Nullable Refused check(LevelStorageSource.LevelStorageAccess world) {
        Refused refused = check(NeutronWorldSavedData.file(world.getLevelPath(LevelResource.ROOT)));
        if (refused != null) {
            world.safeClose();
        }
        return refused;
    }

    static @Nullable Refused check(Path file) {
        if (Files.notExists(file)) {
            return null;
        }
        try (NativeSimBridge fine = open(file, NeutronSimManager::newBridge, new WorldClock())) {
            return null;
        } catch (Refused e) {
            return e;
        }
    }

    private static NativeSimBridge newBridge() {
        return new NativeSimBridge(INPUT_BUFFER_BYTES, OUTPUT_BUFFER_BYTES);
    }

    /**
     * The stored simulation, a new one if there is no file, or `null` for a new world without the library. Throws if
     * there is a file that cannot go on, whatever the reason, because the next save would otherwise replace it.
     * The clock is set to where the stored world stands in its hour.
     */
    private static @Nullable NativeSimBridge open(Path file, Supplier<NativeSimBridge> library, WorldClock clock) {
        NeutronWorldSavedData.Stored stored;
        try {
            stored = NeutronWorldSavedData.read(file);
        } catch (IOException | RuntimeException e) {
            throw new Refused(file, Reason.of(e), e);
        }
        NativeSimBridge opened;
        try {
            opened = library.get();
        } catch (RuntimeException | LinkageError e) {
            if (stored != null) {
                throw new Refused(file, Reason.NO_LIBRARY, e);
            }
            Neutron.LOGGER.error("The native simulation cannot start; this new world runs without it", e);
            return null;
        }
        try {
            if (stored != null) {
                opened.importWorldSnapshot(stored.world());
                clock.set(stored.clock());
            }
            return opened;
        } catch (RuntimeException | LinkageError e) {
            opened.close();
            throw new Refused(file, e instanceof LinkageError ? Reason.NO_LIBRARY : Reason.DAMAGED, e);
        }
    }

    /** What a player is told. Only these, because players show such screens to others and an exception can name private folders. */
    public enum Reason {
        CUT_OFF, DAMAGED, NO_LIBRARY, UNREADABLE;

        private static Reason of(Exception why) {
            return switch (why) {
                case EOFException e -> CUT_OFF;
                case ZipException e -> DAMAGED;
                case IllegalArgumentException e -> DAMAGED;
                case ReportedException e -> DAMAGED;
                case NbtException e -> DAMAGED;
                default -> UNREADABLE;
            };
        }

        public Component text() {
            return Component.translatable("neutron.world_refused." + name().toLowerCase(Locale.ROOT));
        }
    }

    /** A stored simulation that cannot go on. The message says everything and is for the log only. */
    public static final class Refused extends IllegalStateException {
        private final Path file;
        public final Reason reason;

        private Refused(Path file, Reason reason, Throwable why) {
            super(
                "The saved simulation in " + file.toAbsolutePath().normalize() + " cannot be used: " + rootMessage(why)
                    + ". The world does not start, and nothing in it was changed. Without this file the simulation starts"
                    + " anew: cities, politics and ship damage are then lost. To do that, move the file away.",
                why
            );
            this.file = file.toAbsolutePath().normalize();
            this.reason = reason;
        }

        /** The file as seen from the game's folder, or only its name if it lies elsewhere. */
        public String fileIn(Path gameFolder) {
            Path folder = gameFolder.toAbsolutePath().normalize();
            return (file.startsWith(folder) ? folder.relativize(file) : file.getFileName()).toString();
        }

        private static String rootMessage(Throwable why) {
            Throwable root = why;
            while (root.getCause() != null) {
                root = root.getCause();
            }
            return Objects.requireNonNullElse(root.getMessage(), root.toString());
        }
    }

    public void onServerStarted(ServerStartedEvent event) {
        saveWith(NeutronWorldSavedData.getOrCreate(event.getServer().overworld()));
    }

    /** From now on every save of the level holds the state of the simulation. */
    void saveWith(NeutronWorldSavedData data) {
        if (bridge != null) {
            savedData = data;
            data.follow(() -> new NeutronWorldSavedData.Stored(bridge.exportWorldSnapshot(), worldClock.progress()));
        }
    }

    /** After the world's tick each player is told once what it changed. */
    public void onServerTickPost(ServerTickEvent.Post event) {
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            syncPlayer(player);
        }
        for (ServerLevel level : event.getServer().getAllLevels()) {
            tickAudioStaging.clear();
            tickVfxStaging.clear();
            shields.sound(level, tickAudioStaging, tickVfxStaging);
            tickAudioStaging.addAll(soundsToPlay.getOrDefault(level.dimension(), List.of()));
            sendCues(level);
        }
        if (flights.clouds.ifMade() instanceof Clouds hanging) {
            event.getServer().getPlayerList().getPlayers().forEach(player -> tellOfSmoke(player, hanging));
        }
        soundsToPlay.clear();
        shields.endSync();
        flights.endSync();
    }

    /** One tick with somebody on the server. The next step moves the living world if an hour is full. */
    void tickWorldClock(int speedPercent) {
        if (worldClock.tick(speedPercent) && !bridge.queueStepMacroHours(nextTag(), 1)) {
            Neutron.LOGGER.warn("An hour of the living world was lost: too many commands in one tick");
        }
    }

    /** How far the living world is into its next hour. */
    public long worldClockProgress() {
        return worldClock.progress();
    }

    /** A new connection knows nothing. The next tick sends what it needs. */
    public void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        playerSync.get().known.remove(event.getEntity().getUUID());
    }

    /**
     * For other parts of a mod that tell players something: is asked for each player in every tick, right after they were told
     * of their ships. It may only speak of ships they know, and has to {@link PlayerSyncState#spend} what it sends.
     */
    public void tellPlayersToo(BiConsumer<ServerPlayer, PlayerSyncState> teller) {
        alsoTold.add(teller);
    }

    /** Null for whoever comes when there is no room for more. They are told nothing. */
    private @Nullable PlayerSyncState syncStateOf(UUID player) {
        Players all = playerSync.get();
        if (all.known.get(player) == null && all.known.size() < MOST_PLAYERS) {
            all.known.put(player, new PlayerSyncState(all.life));
        }
        return all.known.get(player);
    }

    /** Start a player's tick: first the ships they track, then what there is to tell of them. */
    private void syncPlayer(ServerPlayer player) {
        PlayerSyncState sync = syncStateOf(player.getUUID());
        if (sync == null) {
            return;
        }
        sync.beginTick(DEFAULT_PLAYER_BYTES_PER_TICK);
        introduce(player, sync.syncShips(Ships.get().seenBy(player)));

        ResourceKey<Level> dimension = player.level().dimension();
        alsoTold.forEach(teller -> teller.accept(player, sync));
        NeutronShieldsPayload shieldNews = shieldNews(sync, dimension, player.getEyePosition());
        if (shieldNews != null) {
            sync.spend(shieldNews.wireBytes());
            PacketDistributor.sendToPlayer(player, shieldNews);
        }
        NeutronFlightsPayload flown = flightNews(dimension, player.getEyePosition()).within(sync.remainingBytes() * 3 / 4, player.getEyePosition());
        if (!flown.isEmpty()) {
            sync.spend(flown.wireBytes());
            PacketDistributor.sendToPlayer(player, flown);
            if (flights.clouds.ifMade() instanceof Clouds hanging) {
                hanging.sent(player.getUUID(), flown.rounds());
            }
        }
    }

    /** Last of all, out of what is left: smoke that hangs there already is only to be looked at. */
    private void tellOfSmoke(ServerPlayer player, Clouds hanging) {
        PlayerSyncState sync = syncStateOf(player.getUUID());
        if (sync == null) {
            return;
        }
        NeutronCloudsPayload old = new NeutronCloudsPayload(hanging.newsFor(player.getUUID(), player.level().dimension(), player.getEyePosition(), NeutronCloudsPayload.fitting(sync.remainingBytes() / 4)));
        if (!old.clouds().isEmpty()) {
            sync.spend(old.wireBytes());
            PacketDistributor.sendToPlayer(player, old);
        }
    }

    /**
     * What a player who looks from there has to be told about shields now, or null. Breaks first, the rest as far as this tick's
     * bytes go. A quarter stays free for sounds and sparks.
     */
    public @Nullable NeutronShieldsPayload shieldNews(PlayerSyncState sync, ResourceKey<Level> dimension, Vec3 eye) {
        ShieldSync told = sync.shields();
        if (sync.needsShields(dimension, eye) || shields.isStale(dimension)) {
            told.see(shields.domes(dimension, sync::knows, eye));
        }
        shields.eachNews(dimension, eye, told::changed, told::hit);
        return told.next(sync.remainingBytes() * 3 / 4, shields::dome);
    }

    /** Raised shields in a dimension, on terrain and on the ships that pass the filter, however far off. */
    public List<NeutronShieldsPayload.Dome> shieldDomes(ResourceKey<Level> dimension, LongPredicate visibleShips) {
        return shields.domes(dimension, visibleShips, null);
    }

    private static void introduce(ServerPlayer player, PlayerSyncState.ShipNews news) {
        if (!news.isEmpty()) {
            Ships.get().introduce(player, news.more(), news.noLonger());
        }
    }

    /** Loaded projectors with a raised shield. */
    public int trackedShieldCount() {
        return shields.count();
    }

    public void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() != null) {
            if (flights.clouds.ifMade() instanceof Clouds hanging) {
                hanging.forget(event.getEntity().getUUID());
            }
            playerLastInteractTick.remove(event.getEntity().getUUID());
            playerSync.get().known.remove(event.getEntity().getUUID());
        }
    }

    /** Also if they come back in the same tick, their game has made its world anew. */
    public void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (flights.clouds.ifMade() instanceof Clouds hanging) {
            hanging.forget(event.getEntity().getUUID());
        }
    }

    /** The server's last save comes after `ServerStoppingEvent`, so the simulation has to live until this one. */
    public void onServerStopped(ServerStoppedEvent event) {
        close();
    }

    /**
     * Execute a server-thread synchronous command batch immediately (used by `/neutron` commands
     * and diegetic blocks/items) with `FLAG_COMMANDS_ONLY` so global physics time is NOT accelerated,
     * broadcasting any emitted VFX/Audio cues ONLY to players in `targetLevel`, within each
     * player's tick budget. Effects that belong to no mounted ship start at the centre of the `origin` block.
     */
    public List<NativeSimBridge.SimEvent> executeCommandBatch(
        ServerLevel targetLevel,
        Ships.Spot origin,
        java.util.function.Consumer<NativeSimBridge> commandWriter
    ) {
        if (bridge == null || targetLevel == null) {
            return List.of();
        }
        BlockPos at = origin.block();
        bridge.begin();
        try {
            return executeCommandBatch(targetLevel, origin, at, commandWriter);
        } finally {
            bridge.end();
        }
    }

    private List<NativeSimBridge.SimEvent> executeCommandBatch(
        ServerLevel targetLevel, Ships.Spot origin, BlockPos at, java.util.function.Consumer<NativeSimBridge> commandWriter
    ) {
        shields.queueChanges(bridge);
        bridge.queueSetEffectOrigin(origin.ship(), at.getX() + 0.5f, at.getY() + 0.5f, at.getZ() + 0.5f);
        commandWriter.accept(bridge);
        stepAndDispatch(targetLevel, 0.0f, NativeSimBridge.FLAG_COMMANDS_ONLY);
        return List.copyOf(lastTickEvents);
    }

    private void stepAndDispatch(ServerLevel targetLevel, float dtSeconds, int flags) {
        simStepCounter++;
        lastSummary = bridge.stepTick(serverTickCounter, dtSeconds, flags);
        lastTickEvents.clear();
        tickAudioStaging.clear();
        tickVfxStaging.clear();

        int evCount = bridge.lastEventCount();
        for (int i = 0; i < evCount; i++) {
            NativeSimBridge.SimEvent ev = bridge.readEvent(i);
            lastTickEvents.add(ev);
            if (ev.opcode() == NativeSimBridge.EVT_AUDIO_EMIT) {
                tickAudioStaging.add(new NeutronSimEventsPayload.AudioCueDto(
                    ev.audioSoundId(),
                    ev.audioPriority(),
                    ev.audioEmpireStyle(),
                    ev.primaryU64(),
                    ev.posX(),
                    ev.posY(),
                    ev.posZ(),
                    ev.audioGain(),
                    ev.audioPitch(),
                    ev.audioMuffle(),
                    ev.audioDelayTicks()
                ));
            } else if (ev.opcode() == NativeSimBridge.EVT_VFX_EMIT) {
                tickVfxStaging.add(new NeutronSimEventsPayload.VfxCueDto(
                    ev.vfxKind(),
                    ev.vfxEmpireStyle(),
                    ev.primaryU64(),
                    ev.posX(),
                    ev.posY(),
                    ev.posZ(),
                    ev.vfxIntensity()
                ));
            } else {
                long start = System.nanoTime();
                shields.accept(ev);
                shields.addWork(System.nanoTime() - start);
                flights.accept(ev);
            }
        }
        if (lastSummary.statusCode() == NativeSimBridge.STATUS_EVENT_OVERFLOW) {
            Neutron.LOGGER.warn("The simulation had more to tell than fits into one answer; what shields decided came first and is whole");
        }
        sendCues(targetLevel);
    }

    /** Strictly scope broadcasts to players in the originating dimension (no cross-dimension bleed). */
    private void sendCues(@Nullable ServerLevel level) {
        if (level != null && !(tickAudioStaging.isEmpty() && tickVfxStaging.isEmpty())) {
            for (ServerPlayer player : level.players()) {
                sendCues(player);
            }
        }
    }

    /** Send the staged cues a player can place, introducing ships they track but have not been told about. */
    private void sendCues(ServerPlayer player) {
        PlayerSyncState sync = syncStateOf(player.getUUID());
        if (sync == null) {
            return;
        }
        Set<Long> critical = new LinkedHashSet<>();
        Set<Long> other = new LinkedHashSet<>();
        for (NeutronSimEventsPayload.AudioCueDto cue : tickAudioStaging) {
            if (!sync.knows(cue.subLevelId())) {
                boolean isCritical = mapAudioPriority(cue.priority()) == NetworkBudgetManager.Priority.P0_CRITICAL;
                (isCritical ? critical : other).add(cue.subLevelId());
            }
        }
        for (NeutronSimEventsPayload.VfxCueDto cue : tickVfxStaging) {
            if (!sync.knows(cue.subLevelId())) {
                other.add(cue.subLevelId());
            }
        }
        if (!critical.isEmpty() || !other.isEmpty()) {
            introduce(player, sync.introduceShips(critical, other, Ships.get().seenBy(player)));
        }

        BudgetedBatch batch = buildBudgetedBatch(
            sync.remainingBytes(),
            serverTickCounter,
            tickAudioStaging.stream().filter(cue -> sync.knows(cue.subLevelId())).toList(),
            tickVfxStaging.stream().filter(cue -> sync.knows(cue.subLevelId())).toList()
        );
        totalShedCues += batch.shedCount();
        NeutronSimEventsPayload payload = batch.payload();
        if (!payload.audioCues().isEmpty() || !payload.vfxCues().isEmpty()) {
            sync.spend(payload.estimatedWireBytes());
            PacketDistributor.sendToPlayer(player, payload);
        }
    }

    /**
     * Zero-string-allocation 4-tier byte-budget packer (D-008):
     * - Deducts the 12-byte `NeutronSimEventsPayload` header up front.
     * - Strictly processes `P0_CRITICAL -> P1_GAMEPLAY -> P2_CORRECTION -> P3_COSMETIC`.
     * - Never drops any `P0_CRITICAL` cue (up to protocol max); sheds lower-tier cues cleanly.
     */
    public static BudgetedBatch buildBudgetedBatch(
        int maxBytesPerTick,
        long tick,
        List<NeutronSimEventsPayload.AudioCueDto> audioCues,
        List<NeutronSimEventsPayload.VfxCueDto> vfxCues
    ) {
        int aLimit = Math.min(audioCues.size(), NeutronSimEventsPayload.MAX_AUDIO_CUES_PER_PACKET);
        int vLimit = Math.min(vfxCues.size(), NeutronSimEventsPayload.MAX_VFX_CUES_PER_PACKET);
        int remaining = Math.max(0, maxBytesPerTick - PAYLOAD_HEADER_BYTES);

        List<NeutronSimEventsPayload.AudioCueDto> outAudio = new ArrayList<>(Math.min(aLimit, 16));
        List<NeutronSimEventsPayload.VfxCueDto> outVfx = new ArrayList<>(Math.min(vLimit, 16));
        int shed = (audioCues.size() - aLimit) + (vfxCues.size() - vLimit);

        for (NetworkBudgetManager.Priority prio : NetworkBudgetManager.Priority.values()) {
            boolean isCritical = (prio == NetworkBudgetManager.Priority.P0_CRITICAL);

            for (int i = 0; i < aLimit; i++) {
                NeutronSimEventsPayload.AudioCueDto a = audioCues.get(i);
                if (mapAudioPriority(a.priority()) != prio) {
                    continue;
                }
                if (isCritical || NeutronSimEventsPayload.AUDIO_CUE_WIRE_BYTES <= remaining) {
                    outAudio.add(a);
                    remaining = Math.max(0, remaining - NeutronSimEventsPayload.AUDIO_CUE_WIRE_BYTES);
                } else {
                    shed++;
                }
            }

            for (int i = 0; i < vLimit; i++) {
                NeutronSimEventsPayload.VfxCueDto v = vfxCues.get(i);
                if (mapVfxPriority(v.vfxKind()) != prio) {
                    continue;
                }
                if (isCritical || NeutronSimEventsPayload.VFX_CUE_WIRE_BYTES <= remaining) {
                    outVfx.add(v);
                    remaining = Math.max(0, remaining - NeutronSimEventsPayload.VFX_CUE_WIRE_BYTES);
                } else {
                    shed++;
                }
            }
        }

        return new BudgetedBatch(new NeutronSimEventsPayload(tick, outAudio, outVfx), shed);
    }

    private static NetworkBudgetManager.Priority mapAudioPriority(int audioPrio) {
        return switch (audioPrio) {
            case NativeSimBridge.AUDIO_PRIORITY_P0_CRITICAL -> NetworkBudgetManager.Priority.P0_CRITICAL;
            case NativeSimBridge.AUDIO_PRIORITY_P1_COMBAT -> NetworkBudgetManager.Priority.P1_GAMEPLAY;
            case NativeSimBridge.AUDIO_PRIORITY_P2_SHIP_LOOP -> NetworkBudgetManager.Priority.P2_CORRECTION;
            default -> NetworkBudgetManager.Priority.P3_COSMETIC;
        };
    }

    private static NetworkBudgetManager.Priority mapVfxPriority(int vfxKind) {
        return switch (vfxKind) {
            case NativeSimBridge.VFX_ERA_COUNTER_BLAST,
                 NativeSimBridge.VFX_EMP_SPARK,
                 NativeSimBridge.VFX_FLAK_AIRBURST,
                 NativeSimBridge.VFX_CARRIER_LAUNCH -> NetworkBudgetManager.Priority.P1_GAMEPLAY;
            case NativeSimBridge.VFX_RICOCHET_SPARKS,
                 NativeSimBridge.VFX_WELDING_ARC,
                 NativeSimBridge.VFX_BLOCK_MATERIALIZE -> NetworkBudgetManager.Priority.P2_CORRECTION;
            default -> NetworkBudgetManager.Priority.P3_COSMETIC;
        };
    }

    private void closeBridge() {
        if (savedData != null) {
            savedData.follow(null);
            savedData = null;
        }
        if (bridge != null) {
            try {
                bridge.close();
            } catch (Throwable t) {
                Neutron.LOGGER.warn("Error closing NativeSimBridge", t);
            }
            bridge = null;
        }
    }

    /** Forget everything of this server. In single player the next world starts in the same process. */
    void close() {
        if (bridge != null) {
            try {
                NativeSimBridge.WorldState state = bridge.worldState();
                Neutron.LOGGER.info(
                    "Simulation ends at tick {} with {} ships, hash {}", state.tick(), state.ships(), Long.toHexString(state.hash())
                );
            } catch (RuntimeException e) { // only words for the log: all else has to end all the same
                Neutron.LOGGER.warn("The simulation cannot say how it ends", e);
            }
        }
        closeBridge();
        lastSummary = NO_SUMMARY;
        worldClock.set(0L);
        serverTickCounter = 0L;
        simStepCounter = 0L;
        playerSync.end();
        registeredCanonicalShips = 0;
        totalShedCues = 0L;
        tickAudioStaging.clear();
        tickVfxStaging.clear();
        lastTickEvents.clear();
        shields.clear();
        flights.clear();
        soundsToPlay.clear();
        playerLastInteractTick.clear();
    }
}
