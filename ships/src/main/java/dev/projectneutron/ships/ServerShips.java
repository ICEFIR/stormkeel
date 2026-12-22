package dev.projectneutron.ships;

import dev.projectneutron.ships.NeutronShips;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.common.NeoForge;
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
    /**
     * What one player is sent per tick of ships that come into sight, over all ships and before compression: 1.3 MB a
     * second. The piece that uses it up is still sent whole, so one very full chunk can go beyond it.
     */
    static final int BYTES_PER_TICK = 64 * 1024;
    private static final String REGISTRY = "neutron_ships";
    /** Entities tick in the ship's chunks and in the ring around them, so nothing freezes on its way over the edge. */
    private static final int TICKET_DISTANCE = 3;
    private static final TicketType<Integer> TICKET = TicketType.create("neutron_ship", Integer::compare);

    @Nullable
    private static ServerShips instance;

    private final Map<Integer, ServerShip> ships = new LinkedHashMap<>();
    /** By identity: a player who respawns is a new object that equals the old one. */
    private final Map<ServerPlayer, ShipPlayer> players = new IdentityHashMap<>();
    private final MinecraftServer server;
    private ShipHostLevel host;
    private Registry registry;
    private final List<IntConsumer> removalListeners = new ArrayList<>();
    /** For tests: the most a player was sent of ships in one tick, and the largest single piece, in bytes. */
    int mostSent;
    int largestPiece;

    ServerShips(MinecraftServer server) {
        this.server = server;
    }

    public static void register() {
        NeoForge.EVENT_BUS.addListener(ServerShips::onStarting);
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> instance = null);
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Pre event) -> get().advance());
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post event) -> get().sync());
        NeoForge.EVENT_BUS.addListener(EntityTraffic::onJoinWorld);
        NeoForge.EVENT_BUS.addListener(EntityTraffic::onMount);
        NeoForge.EVENT_BUS.addListener(ShipPlayer::onPearl);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, ShipPlayer::onTravel); // Nobody may overrule this.
        NeoForge.EVENT_BUS.addListener(ShipPlayer::onSetSpawn);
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
        return add(id, world, size, new ShipPose(start, new Quaterniond(), pivot));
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
        ServerShip ship = new ServerShip(id, originOf(id), size, world, host, pose, tick());
        ships.put(id, ship);
        registry.setDirty();
        load(ship);
        return ship;
    }

    /** Loads the plot now and keeps its machines ticking. */
    public void load(ServerShip ship) {
        long start = System.nanoTime();
        for (ChunkPos chunk : ship.chunks()) {
            host.getChunkSource().addRegionTicket(TICKET, chunk, TICKET_DISTANCE, ship.id, true);
            host.getChunk(chunk.x, chunk.z);
        }
        long took = (System.nanoTime() - start) / 1_000_000;
        if (took > 50) {
            NeutronShips.LOGGER.info("Loading the {} chunks of ship {} held the server up for {} ms", ship.chunks().size(), ship.id, took);
        }
    }

    /** Lets the plot unload; its blocks stay on disk. */
    public void unload(ServerShip ship) {
        for (ChunkPos chunk : ship.chunks()) {
            host.getChunkSource().removeRegionTicket(TICKET, chunk, TICKET_DISTANCE, ship.id, true);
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

    /** Told the id of every ship that is gone for good, after it has gone. */
    public void onRemoved(IntConsumer listener) {
        removalListeners.add(listener);
    }

    /**
     * Takes a ship out of the game for good. Riders are set down safely, everything loose and all cargo goes into the
     * world where it is, menus close and the plot is given up. Its id is never used again, so what is left of the plot on
     * disk is never seen again. Not for use while the ships are being gone through.
     */
    public void remove(ServerShip ship) {
        if (ships.get(ship.id) != ship) {
            return;
        }
        List.copyOf(players.values()).forEach(player -> player.shipRemoved(ship));
        ShipUnloading.intoTheWorld(ship);
        for (ServerPlayer watcher : ship.watchers) {
            ShipNetwork.send(watcher, new ShipNetwork.RemoveShip(ship.id));
        }
        ship.watchers.clear();
        ship.unsent.clear();
        ship.unpaired.clear();
        ships.remove(ship.id);
        host.forget(ship);
        unload(ship);
        registry.setDirty();
        NeutronShips.LOGGER.info("Ship {} is gone", ship.id);
        removalListeners.forEach(listener -> listener.accept(ship.id));
    }

    List<ShipPlayer> riders(ServerShip ship) {
        return players.values().stream().filter(player -> player.ridden() == ship).toList();
    }

    private long tick() {
        return server.overworld().getGameTime();
    }

    private void advance() {
        for (ServerShip ship : ships.values()) {
            advance(ship);
        }
        players.values().removeIf(ShipPlayer::isGone);
        List.copyOf(players.values()).forEach(ShipPlayer::tick);
        EntityTraffic.tick(this);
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
                    ship.unsent.remove(player);
                    ship.unpaired.remove(player);
                }
                return gone;
            });
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (canWatch(player, ship) && ship.watchers.add(player)) {
                    ShipNetwork.send(player, new ShipNetwork.AddShip(ship.id, ship.origin, ship.size, ship.pose(), tick()));
                    stateOf(player);
                    ship.unsent.put(player, new ArrayDeque<>(ship.chunks()));
                }
            }
            ShipNetwork.MoveShip move = new ShipNetwork.MoveShip(
                ship.id, tick(), ship.pose().position(), new Quaternionf(ship.pose().rotation()), crewOf(ship)
            );
            for (ServerPlayer player : ship.watchers) {
                ShipNetwork.send(player, move);
            }
        }
        sendSnapshots();
        players.values().forEach(ShipPlayer::tellClient);
    }

    /**
     * A chunk is read when it is sent, so changes made while it waited are in it. The nearest ship goes first, whole:
     * nobody can board half a ship, and one in the distance must not hold up the boat beside you.
     */
    private void sendSnapshots() {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            List<ServerShip> waiting = ships.values().stream().filter(ship -> ship.unsent.containsKey(player) || ship.unpaired.containsKey(player))
                .sorted(Comparator.comparingDouble(ship -> ship.distanceTo(player.position()))).toList();
            int sent = 0;
            for (ServerShip ship : waiting) {
                sent += sendChunks(player, ship, BYTES_PER_TICK - sent);
                sent += sendEntities(player, ship, BYTES_PER_TICK - sent);
            }
            mostSent = Math.max(mostSent, sent);
        }
    }

    private int sendChunks(ServerPlayer player, ServerShip ship, int budget) {
        Deque<ChunkPos> chunks = ship.unsent.get(player);
        if (chunks == null) {
            return 0;
        }
        int sent = 0;
        for (Iterator<ChunkPos> it = chunks.iterator(); sent < budget && it.hasNext();) {
            ChunkPos chunk = it.next();
            // Until a chunk ticks, Minecraft forgets to pass on changes of its light, so a new ship would stay dark.
            if (!host.getChunkSource().isPositionTicking(chunk.toLong())) {
                continue;
            }
            it.remove();
            int size = ShipNetwork.sendMeasured(player, ship.id, new ClientboundLevelChunkWithLightPacket(
                host.getChunk(chunk.x, chunk.z), host.getLightEngine(), null, null
            ));
            largestPiece = Math.max(largestPiece, size);
            sent += size;
        }
        if (chunks.isEmpty()) {
            ship.unsent.remove(player);
            ship.unpaired.put(player, EntityTraffic.trackedAboard(this, ship));
        }
        return sent;
    }

    /** What came aboard meanwhile has been told to all watchers when it came; what left is skipped. */
    private int sendEntities(ServerPlayer player, ServerShip ship, int budget) {
        Deque<Integer> entities = ship.unpaired.get(player);
        if (entities == null) {
            return 0;
        }
        int sent = 0;
        while (sent < budget && !entities.isEmpty()) {
            int size = EntityTraffic.sendPairing(this, ship, player, entities.poll());
            largestPiece = Math.max(largestPiece, size);
            sent += size;
        }
        if (entities.isEmpty()) {
            ship.unpaired.remove(player);
        }
        return sent;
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
        return !player.isRemoved() && player.level().dimension() == ship.world && ship.distanceTo(player.position()) < WATCH_DISTANCE;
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
                add(saved.id, saved.world, saved.size, saved.pose);
            }
        }
        return registry;
    }

    /** What is known of a ship before its plot is loaded. */
    record Saved(int id, ResourceKey<Level> world, Vec3i size, ShipPose pose) {
        static Saved read(CompoundTag tag) {
            int[] size = tag.getIntArray("Size");
            return new Saved(
                tag.getInt("Id"), ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(tag.getString("World"))),
                new Vec3i(size[0], size[1], size[2]), readPose(tag)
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

    /** A loaded ship stands where it was saved. */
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
