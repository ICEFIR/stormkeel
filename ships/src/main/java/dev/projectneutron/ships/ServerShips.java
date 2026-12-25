package dev.projectneutron.ships;

import dev.projectneutron.neutron.life.ServerLives;
import dev.projectneutron.neutron.ship.Slipway;
import dev.projectneutron.ships.NeutronShips;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Quaternionf;

/** All ships of a running server: creates the host level, hands out plots, moves ships and keeps watchers in step. */
public final class ServerShips {
    /**
     * Each ship owns a square plot this many blocks wide, in one row along X. The hull stays {@link #PLOT_MARGIN} away
     * from every side, so whatever happens just beside a hull still belongs to that ship and to no other. Whatever these numbers become, at
     * least one empty chunk column must lie between two hulls: chunks are saved, sent and lit whole.
     */
    static final int PLOT_BLOCKS = 1024;
    public static final int PLOT_MARGIN = 64;
    static final int DECK_Y = 64;
    private static final double WATCH_DISTANCE = 256;
    private static final String REGISTRY = "neutron_ships";
    /** Entities tick in the ship's chunks and in the ring around them, so nothing freezes on its way over the edge. */
    private static final int TICKET_DISTANCE = 3;
    /** Belongs to one {@link ServerShip}, not to its number: another that has come back with the same number has tickets of its own. */
    private static final TicketType<Long> TICKET = TicketType.create("neutron_ship", Long::compare);


    @Nullable
    private static ServerShips instance;

    private final Map<Integer, ServerShip> ships = new LinkedHashMap<>();
    /** By identity: a player who respawns is a new object that equals the old one. */
    private final Map<ServerPlayer, ShipPlayer> players = new IdentityHashMap<>();
    /** The engine worlds, one per dimension in which a ship has been launched. */
    private final Map<ResourceKey<Level>, ShipFleet> fleets = new LinkedHashMap<>();
    /** For measurements: nanoseconds of the last tick for finding what was cut off, for reading hulls and how much of that went into the engine, for the engine's step, and for taking crushed blocks out. */
    record Spent(long loose, long read, long inserted, long step, long crushed) {}

    Spent spent = new Spent(0, 0, 0, 0, 0);
    private final HullBlocks.Budget readingBudget = new HullBlocks.Budget();
    final Slipway slipway = new Slipway();
    private final ShipTargets targets = new ShipTargets(this);
    private final MinecraftServer server;
    private ShipHostLevel host;
    private Registry registry;
    private final List<IntConsumer> removalListeners = new ArrayList<>();
    final ShipFeed feed = new ShipFeed(this);

    ServerShips(MinecraftServer server) {
        this.server = server;
    }

    public static void register() {
        NeoForge.EVENT_BUS.addListener(ServerShips::onStarting);
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> {
            ServerShips stopped = instance;
            instance = null;
            if (stopped != null) { // Null if the server never came as far as starting.
                stopped.fleets.values().forEach(ShipFleet::close);
                stopped.slipway.close();
            }
        });
        NeoForge.EVENT_BUS.addListener((LevelEvent.Unload event) -> {
            if (instance != null && event.getLevel() instanceof ServerLevel level) {
                instance.closeFleet(level);
            }
        });
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent event) -> FlightCommand.register(event.getDispatcher()));
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Pre event) -> get().advance());
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post event) -> get().sync());
        NeoForge.EVENT_BUS.addListener(EntityTraffic::onJoinWorld);
        NeoForge.EVENT_BUS.addListener(EntityTraffic::onMount);
        NeoForge.EVENT_BUS.addListener(ShipPlayer::onPearl);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, ShipPlayer::onTravel); // Nobody may overrule this.
        NeoForge.EVENT_BUS.addListener(ShipPlayer::onSetSpawn);
        NeoForge.EVENT_BUS.addListener(ShipPlayer::onSleep);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, ShipPlayer::onRespawn);
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent event) -> ShipPlayer.resumeRide((ServerPlayer) event.getEntity()));
        NeoForge.EVENT_BUS.addListener((PlayerContainerEvent.Open event) -> {
            if (event.getEntity() instanceof ServerPlayer player && (ShipFrame.current(player) != null || get().knows(player))) {
                get().stateOf(player).openedMenu(event.getContainer());
            }
        });
    }

    public static ServerShips get() {
        if (instance == null) {
            throw new IllegalStateException("No server is running");
        }
        return instance;
    }

    @SuppressWarnings("deprecation") // NeoForge offers no other way to add a level at run time.
    private static void onStarting(ServerStartingEvent event) {
        MinecraftServer server = event.getServer();
        ServerShips ships = new ServerShips(server);
        instance = ships;
        ships.host = ShipHostLevel.create(server, ships);
        server.forgeGetWorldMap().put(ShipHostLevel.KEY, ships.host);
        server.markWorldsDirty();
        NeoForge.EVENT_BUS.post(new LevelEvent.Load(ships.host));
        ships.registry = ships.host.getDataStorage().computeIfAbsent(
            new SavedData.Factory<>(ships::newRegistry, (tag, registries) -> (Registry) ships.loadRegistry(tag, registries)), REGISTRY
        );
    }

    public ShipHostLevel host() {
        return host;
    }

    public boolean any() {
        return !ships.isEmpty();
    }

    public Collection<ServerShip> all() {
        return ships.values();
    }

    @Nullable
    public ServerShip byId(int id) {
        return ships.get(id);
    }

    /** The ship whose plot holds this column. Blocks have a tighter limit, see {@link ServerShip#contains}. */
    @Nullable
    public ServerShip byHostPos(double x, double z) {
        return z < 0 || z >= PLOT_BLOCKS ? null : ships.get(Math.floorDiv((int) Math.floor(x), PLOT_BLOCKS));
    }

    /** Whether a chunk holds part of a hull's box; no other chunk of the host level can hold a block. */
    public boolean isHull(ChunkPos chunk) {
        ServerShip ship = byHostPos(chunk.getMinBlockX(), chunk.getMinBlockZ());
        return ship != null && chunk.getMaxBlockX() >= ship.origin.getX() && chunk.getMinBlockX() < ship.origin.getX() + ship.size.getX()
            && chunk.getMaxBlockZ() >= ship.origin.getZ() && chunk.getMinBlockZ() < ship.origin.getZ() + ship.size.getZ();
    }

    /** The host level's chunk broadcasts go to the ship's relay instead of real players. */
    public List<ServerPlayer> relayFor(ChunkPos chunk) {
        ServerShip ship = byHostPos(chunk.getMinBlockX(), chunk.getMinBlockZ());
        return ship == null || ship.watchers.isEmpty() ? List.of() : List.of(ship.relay);
    }

    public ServerShip create(ResourceKey<Level> world, Vec3 start, Vec3i size) {
        int id = registry.nextId++;
        Vec3 pivot = Vec3.atLowerCornerOf(originOf(id)).add(size.getX() / 2.0, 0, size.getZ() / 2.0);
        ServerShip ship = add(id, world, size, new ShipPose(start, new Quaterniond(), pivot));
        load(ship);
        return ship;
    }

    /** For tests: the number of the next new ship. Those from there on are newer than this call. */
    public int nextId() {
        return registry.nextId;
    }

    static BlockPos originOf(int id) {
        return new BlockPos(id * PLOT_BLOCKS + PLOT_MARGIN, DECK_Y, PLOT_MARGIN);
    }

    private ServerShip add(int id, ResourceKey<Level> world, Vec3i size, ShipPose pose) {
        int widest = PLOT_BLOCKS - 2 * PLOT_MARGIN;
        int highest = host.getMaxBuildHeight() - DECK_Y;
        if (Math.min(size.getX(), Math.min(size.getY(), size.getZ())) < 1
            || size.getX() > widest || size.getZ() > widest || size.getY() > highest) {
            throw new IllegalArgumentException("Ship size " + size + " does not fit a plot of " + widest + " x " + highest + " x " + widest);
        }
        ServerShip ship = new ServerShip(id, originOf(id), size, world, host, pose, tick(), () -> registry.setDirty());
        ships.put(id, ship);
        registry.setDirty();
        return ship;
    }

    /** Loads the plot now and keeps its machines ticking. */
    public void load(ServerShip ship) {
        if (ships.get(ship.id) != ship) {
            return; // From before a restart. Nobody would ever give these tickets back.
        }
        ship.loaded = true;
        long start = System.nanoTime();
        for (ChunkPos chunk : ship.chunks()) {
            host.getChunkSource().addRegionTicket(TICKET, chunk, TICKET_DISTANCE, ship.ticket, true);
            ((ShipChunk) host.getChunk(chunk.x, chunk.z)).neutron$setHull(true);
        }
        long took = (System.nanoTime() - start) / 1_000_000;
        if (took > 50) {
            NeutronShips.LOGGER.info("Loading the {} chunks of ship {} held the server up for {} ms", ship.chunks().size(), ship.id, took);
        }
    }

    /** Lets the plot unload; its blocks stay on disk. A ship in flight stops first: nothing aboard would go along any more. */
    public void unload(ServerShip ship) {
        land(ship);
        ship.loaded = false;
        if (ships.get(ship.id) == ship) { // not one from before a restart, whose number another one has now
            ServerLives.endShip(ship.id);
        }
        for (ChunkPos chunk : ship.chunks()) {
            host.getChunkSource().removeRegionTicket(TICKET, chunk, TICKET_DISTANCE, ship.ticket, true);
        }
    }

    /**
     * Puts a player on the deck. The client is told the deck position, not a world position: by the time a teleport
     * arrives, a ship at 15 m/s is somewhere else.
     */
    public void board(ServerPlayer player, ServerShip ship, Vec3 hostFeet) {
        stateOf(player).place(ship, hostFeet);
    }

    ShipPlayer stateOf(ServerPlayer player) {
        return players.computeIfAbsent(player, ShipPlayer::new);
    }

    /** Whether the player has had anything to do with a ship. */
    boolean knows(ServerPlayer player) {
        return players.containsKey(player);
    }

    /** Those who have a menu of this ship open. They stand in the world, where the host level does not find them. */
    public List<ServerPlayer> viewers(BlockPos pos) {
        ServerShip ship = byHostPos(pos.getX(), pos.getZ());
        return players.values().stream().filter(player -> ship != null && player.views(ship)).map(ShipPlayer::player).toList();
    }

    /** Whether this player may still write on the sign they have opened. */
    public boolean mayWrite(UUID writer, BlockPos pos) {
        ServerShip ship = byHostPos(pos.getX(), pos.getZ());
        ServerPlayer player = server.getPlayerList().getPlayer(writer);
        return ship != null && player != null && ShipPlayer.of(player).mayWrite(ship, pos);
    }

    /** Told the id of every ship that is removed, at once: nothing may count on it any more. */
    public void onRemoved(IntConsumer listener) {
        removalListeners.add(listener);
    }

    /**
     * Takes a ship out of the game for good. It is gone for the players at once: riders are set down safely, menus close
     * and nobody sees it any more. Its cargo, creatures and loose things then go into the world where they are, which may
     * take a while, also over a restart. When the last has arrived, the ship is forgotten.
     */
    public void remove(ServerShip ship) {
        if (ships.get(ship.id) != ship || ship.removal != null) {
            return;
        }
        ship.helm.release();
        ship.mark.release();
        ship.removal = new ShipRemoval(ship, false);
        land(ship);
        registry.setDirty();
        List.copyOf(players.values()).forEach(player -> player.shipRemoved(ship));
        for (ServerPlayer watcher : ship.watchers) {
            ShipNetwork.send(watcher, new ShipNetwork.RemoveShip(ship.id));
        }
        ship.watchers.clear();
        ship.unsent.clear();
        ship.unpaired.clear();
        removalListeners.forEach(listener -> listener.accept(ship.id));
        ServerLives.endShip(ship.id);
        load(ship); // It may have been asleep, and what is on disk cannot leave.
    }

    private void finishRemovals() {
        for (ServerShip ship : List.copyOf(ships.values())) {
            if (ship.removal == null) {
                continue;
            }
            if (ship.removal.empty()) {
                // At once and in one file: that it is empty, and all that was in it. Whatever happens now, nothing of it is
                // looked for in the plot again, and the plot's own chunks are only written after this.
                registry.setDirty();
                host.getDataStorage().save();
                for (ChunkPos chunk : ship.chunks()) {
                    if (host.getChunkSource().getChunkNow(chunk.x, chunk.z) instanceof ShipChunk hull) {
                        hull.neutron$setHull(false); // What still stands there is for nobody.
                    }
                }
                unload(ship);
            }
            if (ship.removal.isEmptied() && ship.cargo.isEmpty()) {
                ships.remove(ship.id);
                host.forget(ship);
                registry.setDirty();
                NeutronShips.LOGGER.info("Ship {} is gone", ship.id);
            }
        }
    }

    List<ShipPlayer> riders(ServerShip ship) {
        return players.values().stream().filter(player -> player.ridden() == ship).toList();
    }

    private long tick() {
        return server.overworld().getGameTime();
    }

    /**
     * Lets the engine move the ship from the next tick on, or a large one as soon as its blocks are read. Gives the reason if
     * that cannot be; then it stands still.
     */
    @Nullable
    public String launch(ServerShip ship, Course course) {
        if (ships.get(ship.id) != ship || ship.removal != null) {
            return "this ship is gone"; // Or on its way out: nobody sees it any more.
        }
        String closed = openFleet(ship.world);
        return closed != null ? closed : fleets.get(ship.world).launch(ship, course, ships.values(), tick());
    }

    /** What would stop any launch in this dimension now, or null. Asked before somebody builds a ship for nothing. */
    @Nullable
    String whyNoLaunch(ResourceKey<Level> dimension) {
        String closed = openFleet(dimension);
        return closed != null ? closed : fleets.get(dimension).whyNoLaunch();
    }

    /** This level goes. Its ships stand where they are, and if the dimension comes back it is another level with another engine. */
    void closeFleet(ServerLevel level) {
        ShipFleet fleet = fleets.get(level.dimension());
        if (fleet != null && fleet.ground.level == level) {
            fleets.remove(level.dimension());
            fleet.close();
        }
    }

    @Nullable
    private String openFleet(ResourceKey<Level> dimension) {
        ServerLevel level = server.getLevel(dimension);
        if (level == null) {
            return "this dimension is not loaded";
        }
        try {
            fleets.computeIfAbsent(dimension, world -> new ShipFleet(readingBudget, slipway, level));
            return null;
        } catch (LinkageError | IllegalStateException | UnsupportedOperationException missing) { // No library for this machine, or an old one.
            NeutronShips.LOGGER.error("The ship engine cannot start", missing);
            return "the ship engine cannot start: " + missing.getMessage();
        }
    }

    /** False if the ship is not flying. Only this very ship counts, not another that has come back with the same number. */
    public boolean steer(ServerShip ship, Course course) {
        ShipFleet fleet = fleets.get(ship.world);
        return fleet != null && fleet.steer(ship, course);
    }

    /** Our ships as weapons see them. */
    public ShipsForWeapons forWeapons() {
        return targets;
    }

    /** These blocks have been taken out of the level. Which of them it ever had, the engine knows best. */
    void tellEngine(ServerShip ship, List<BlockPos> gone) {
        ShipFleet fleet = fleets.get(ship.world);
        if (fleet != null) {
            fleet.damage(ship, gone);
        }
    }

    boolean push(ServerShip ship, Vec3 hostPoint, Vec3 worldImpulse) {
        ShipFleet fleet = fleets.get(ship.world);
        return fleet != null && fleet.push(ship, hostPoint, worldImpulse);
    }

    /** Every change of a block, in every level. */
    public static void blockChanged(ServerLevel level, BlockPos pos, BlockState before, BlockState now) {
        ShipFleet fleet = instance == null || instance.fleets.isEmpty() ? null : instance.fleets.get(level.dimension());
        if (fleet != null) {
            fleet.ground.changed(pos, before, now);
        }
    }

    /** All shots of a tick together, before the engine moves on. Those at a ship that was unloaded since wait until it is back. */
    private void dropLoose() {
        for (ServerShip ship : ships.values()) {
            if (!ship.holes.isEmpty() && ship.loaded && ship.removal == null) {
                List<BlockPos> holes = List.copyOf(ship.holes);
                ship.holes.clear();
                ship.changed();
                ShipTargets.dropLoose(ship, holes);
            }
        }
    }

    /** A ship of which hardly a block is left ends in the engine, and is taken out of the game with its last blocks. */
    private void applyDamage(ShipFleet fleet) {
        fleet.takeBrokenOff().forEach(ShipTargets::breakOff);
        fleet.takeEnded().forEach(this::remove);
    }

    /** Takes the ship out of the engine, if it is in it. It stands where it is. */
    private void land(ServerShip ship) {
        ShipFleet fleet = fleets.get(ship.world);
        if (fleet != null) {
            fleet.remove(ship);
        }
    }

    @Nullable
    ShipFleet fleet(ResourceKey<Level> world) {
        return fleets.get(world);
    }

    private void advance() {
        long start = System.nanoTime();
        dropLoose();
        long loose = System.nanoTime();
        readingBudget.nextTick();
        ships.values().forEach(ship -> ship.helm.tick());
        players.values().forEach(ShipPlayer::forgetMark);
        ships.values().forEach(ship -> ship.mark.tick());
        for (ShipFleet fleet : fleets.values()) {
            String failure = fleet.step(ships.values(), tick());
            if (failure != null) {
                server.getPlayerList().getPlayers().stream().filter(player -> server.getPlayerList().isOp(player.getGameProfile()))
                    .forEach(player -> player.sendSystemMessage(Component.literal(failure)));
            }
        }
        for (ServerShip ship : ships.values()) {
            advance(ship);
        }
        if (tick() % 40 == 0) {
            players.values().stream().filter(player -> player.ridden() != null && fleets.containsKey(player.ridden().world)).forEach(player -> {
                Component held = fleets.get(player.ridden().world).whatHolds(player.ridden());
                if (held != null) {
                    player.player().displayClientMessage(held, true);
                }
            });
        }
        long moved = System.nanoTime();
        fleets.values().forEach(this::applyDamage);
        long read = fleets.values().stream().mapToLong(fleet -> fleet.spentReading).sum();
        spent = new Spent(loose - start, read, fleets.values().stream().mapToLong(fleet -> fleet.spentInserting).sum(), moved - loose - read, System.nanoTime() - moved);
        players.values().removeIf(ShipPlayer::isGone);
        List.copyOf(players.values()).forEach(ShipPlayer::tick);
        EntityTraffic.tick(this);
        ships.values().forEach(ship -> ship.cargo.deliver());
        finishRemovals();
    }

    private void advance(ServerShip ship) {
        ShipPose before = ship.pose();
        ship.advance(tick() + 1);
        if (ship.pose() != before) {
            registry.setDirty(); // A restart must find it where it is now.
        }
    }

    /** For tests: whether a step of this ship alone, right after a save, is reason enough for the next one. */
    boolean isSavedAfterAStep(ServerShip ship) {
        registry.setDirty(false);
        try {
            advance(ship);
            return registry.isDirty();
        } finally {
            registry.setDirty();
        }
    }

    private void sync() {
        for (ServerShip ship : ships.values()) {
            ship.watchers.removeIf(player -> {
                boolean gone = player.hasDisconnected() || player.isRemoved() || !canWatch(player, ship);
                if (gone && !player.hasDisconnected()) {
                    NeutronShips.LOGGER.info("Ship {} at {} is out of sight of {}", ship.id, ship.pose().position(), player);
                    ShipNetwork.send(player, new ShipNetwork.RemoveShip(ship.id));
                }
                if (gone) {
                    feed.forget(ship, player);
                }
                return gone;
            });
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (canWatch(player, ship) && ship.watchers.add(player)) {
                    ShipNetwork.send(player, new ShipNetwork.AddShip(ship.id, ship.origin, ship.size, ship.pose(), tick()));
                    stateOf(player);
                    feed.watch(ship, player);
                }
            }
            ShipNetwork.MoveShip move = new ShipNetwork.MoveShip(
                ship.id, tick(), ship.pose().position(), new Quaternionf(ship.pose().rotation()), crewOf(ship)
            );
            for (ServerPlayer player : ship.watchers) {
                feed.live(player, move);
            }
        }
        feed.sendWaiting(server.getPlayerList().getPlayers(), ships.values());
        players.values().forEach(ShipPlayer::tellClient);
    }

    private List<ShipNetwork.CrewMember> crewOf(ServerShip ship) {
        List<ShipNetwork.CrewMember> crew = new ArrayList<>();
        for (ShipPlayer rider : riders(ship)) {
            Vec3 local = rider.feet().subtract(Vec3.atLowerCornerOf(ship.origin));
            crew.add(new ShipNetwork.CrewMember(rider.player().getId(), (float) local.x, (float) local.y, (float) local.z));
        }
        return crew;
    }

    /** The dead stay in the player list until they respawn. */
    private static boolean canWatch(ServerPlayer player, ServerShip ship) {
        return ship.removal == null && !player.isRemoved() && player.level().dimension() == ship.world && ship.distanceTo(player.position()) < WATCH_DISTANCE;
    }

    // --- Persistence. ---

    private Registry newRegistry() {
        return new Registry();
    }

    SavedData loadRegistry(CompoundTag tag, HolderLookup.Provider registries) {
        registry = new Registry();
        registry.nextId = tag.getInt("NextId");
        for (Tag entry : tag.getList("Ships", Tag.TAG_COMPOUND)) {
            Saved saved = Saved.read((CompoundTag) entry);
            if (server.getLevel(saved.world) == null) {
                NeutronShips.LOGGER.warn("Ship {} is in {}, which does not exist at the moment. It is kept, but not loaded", saved.id, saved.world.location());
                registry.asleep.add((CompoundTag) entry);
            } else {
                restore(saved);
            }
        }
        return registry;
    }

    ServerShip restore(Saved saved) {
        ServerShip ship = add(saved.id, saved.world, saved.size, saved.pose);
        ship.trial = saved.trial;
        ship.cargo.load(saved.cargo);
        Arrays.stream(saved.holes).mapToObj(BlockPos::of).forEach(ship.holes::add);
        ship.removal = saved.removing ? new ShipRemoval(ship, saved.emptied) : null;
        if (!saved.emptied) {
            load(ship);
        }
        return ship;
    }

    /** Forgets a ship that nobody has seen yet, and that holds nothing. Tests use it for what a stop of the server does. */
    void drop(ServerShip ship) {
        unload(ship);
        ships.remove(ship.id, ship);
        host.forget(ship);
        registry.setDirty();
    }

    /** What is known of a ship before its plot is loaded. The plot of one that has been emptied is never loaded again. */
    record Saved(int id, ResourceKey<Level> world, Vec3i size, ShipPose pose, boolean trial, boolean removing, boolean emptied, ListTag cargo, long[] holes) {
        static Saved read(CompoundTag tag) {
            int[] size = tag.getIntArray("Size");
            return new Saved(
                tag.getInt("Id"), ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(tag.getString("World"))),
                new Vec3i(size[0], size[1], size[2]), readPose(tag), tag.getBoolean("Trial"), tag.getBoolean("Removing"),
                tag.getBoolean("Emptied"), tag.getList("Cargo", Tag.TAG_COMPOUND), tag.getLongArray("Holes")
            );
        }
    }

    /** For tests. */
    CompoundTag save() {
        return registry.save(new CompoundTag(), server.registryAccess());
    }

    /** For tests: saves as an autosave does, and reads what a fresh start of the server would find. */
    List<Saved> saveAndRead() {
        host.getDataStorage().save();
        IOUtilities.waitUntilIOWorkerComplete(); // NeoForge writes on another thread.
        Path file = server.storageSource.getDimensionPath(ShipHostLevel.KEY).resolve("data").resolve(REGISTRY + ".dat");
        try {
            return NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()).getCompound("data").getList("Ships", Tag.TAG_COMPOUND).stream()
                .map(entry -> Saved.read((CompoundTag) entry)).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void putDoubles(CompoundTag tag, String name, double... values) {
        ListTag list = new ListTag();
        for (double value : values) {
            list.add(DoubleTag.valueOf(value));
        }
        tag.put(name, list);
    }

    /** A loaded ship stands where it was saved until somebody launches it again. */
    private static ShipPose readPose(CompoundTag tag) {
        ListTag at = tag.getList("Position", Tag.TAG_DOUBLE);
        ListTag turn = tag.getList("Rotation", Tag.TAG_DOUBLE);
        ListTag pivot = tag.getList("Pivot", Tag.TAG_DOUBLE);
        return new ShipPose(
            new Vec3(at.getDouble(0), at.getDouble(1), at.getDouble(2)),
            new Quaterniond(turn.getDouble(0), turn.getDouble(1), turn.getDouble(2), turn.getDouble(3)),
            new Vec3(pivot.getDouble(0), pivot.getDouble(1), pivot.getDouble(2))
        );
    }

    /** Which plots exist. Block data itself is saved by the host level as ordinary chunks. */
    private final class Registry extends SavedData {
        private int nextId;
        /** Ships of dimensions that do not exist now, for example because a mod is missing. Kept as they were saved. */
        private final List<CompoundTag> asleep = new ArrayList<>();

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            ListTag list = new ListTag();
            for (ServerShip ship : ships.values()) {
                CompoundTag entry = new CompoundTag();
                entry.putInt("Id", ship.id);
                entry.putString("World", ship.world.location().toString());
                entry.putBoolean("Trial", ship.trial);
                if (ship.removal != null) {
                    entry.putBoolean("Removing", true);
                    entry.putBoolean("Emptied", ship.removal.isEmptied());
                }
                if (!ship.cargo.isEmpty()) {
                    entry.put("Cargo", ship.cargo.save());
                }
                if (!ship.holes.isEmpty()) {
                    entry.putLongArray("Holes", ship.holes.stream().mapToLong(BlockPos::asLong).toArray());
                }
                entry.putIntArray("Size", new int[] {ship.size.getX(), ship.size.getY(), ship.size.getZ()});
                ShipPose pose = ship.pose();
                Quaterniond turn = pose.rotation();
                putDoubles(entry, "Position", pose.position().x, pose.position().y, pose.position().z);
                putDoubles(entry, "Rotation", turn.x, turn.y, turn.z, turn.w);
                putDoubles(entry, "Pivot", pose.pivot().x, pose.pivot().y, pose.pivot().z);
                list.add(entry);
            }
            list.addAll(asleep);
            tag.putInt("NextId", nextId);
            tag.put("Ships", list);
            return tag;
        }
    }
}
