package dev.projectneutron.ships;

import dev.projectneutron.ships.mixin.EntityAccessor;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.CommonHooks;
import org.jetbrains.annotations.Nullable;

/**
 * The only way in and out of a ship's level, and the list of what is on its way out. Each entity crosses alone, also when
 * it rides on another: it is written down, taken out of the level it was in, made anew in the other, and only when that
 * level itself has it does it mount or merge again. Minecraft's own change of dimension does those things before anyone has
 * agreed, and loses or doubles what is then refused.
 *
 * <p>Whatever leaves the ship is owned by this list from the tick in which it is written down until the world has it. If
 * something refuses it there, it stays in the list and is tried again. Nothing in the list ticks, so nothing in it ages.
 * What the ship's level refuses goes back into the world the same way.
 *
 * <p>The list is saved with the ship. The key of an entry is the entity's own id: if the world was saved with it and the
 * list was not saved without it, before a crash, it is found there and not made twice. What was picked up, or merged, or
 * has walked out of the loaded world by then is not found; that is the same gap Minecraft has between its own files.
 */
final class CargoLedger {
    /** Keeps the places where entries are to go loaded for as long as they wait. Ends by itself after two seconds. */
    private static final TicketType<ChunkPos> LANDING = TicketType.create("neutron_ship_landing", Comparator.comparingLong(ChunkPos::toLong), 40);
    /** Ticks between two attempts with what was refused. */
    static final int RETRY = 20;
    /** A hold full of small things must not hold up the server when it is emptied. */
    static final int PER_TICK = 200;

    /** Where something is, how fast, and which way it looks, in one of the two levels. */
    private record Place(Vec3 position, Vec3 speed, float yaw, float pitch) {
        static Place of(Entity entity) {
            return new Place(entity.position(), entity.getDeltaMovement(), entity.getYRot(), entity.getXRot());
        }

        Place toWorld(ServerShip ship) {
            ShipPose pose = ship.pose();
            return new Place(pose.toWorld(position), pose.directionToWorld(speed).add(ship.velocityAt(position)), yaw + pose.yawDegrees(), pitch);
        }

        Place toHost(ServerShip ship) {
            ShipPose pose = ship.pose();
            Vec3 aboard = pose.toHost(position);
            return new Place(aboard, pose.directionToHost(speed.subtract(ship.velocityAt(aboard))), yaw - pose.yawDegrees(), pitch);
        }

        void writeTo(CompoundTag tag) {
            ListTag look = new ListTag();
            look.add(FloatTag.valueOf(yaw));
            look.add(FloatTag.valueOf(pitch));
            tag.put("Pos", doubles(position));
            tag.put("Motion", doubles(speed));
            tag.put("Rotation", look);
        }

        private static ListTag doubles(Vec3 vector) {
            ListTag list = new ListTag();
            list.add(DoubleTag.valueOf(vector.x));
            list.add(DoubleTag.valueOf(vector.y));
            list.add(DoubleTag.valueOf(vector.z));
            return list;
        }
    }

    private static final class Entry {
        /** One entity as vanilla saves it, without passengers, at its place in the world. Never changed. */
        final CompoundTag entity;
        /** What it rode on. If that is there when this arrives, it mounts again, else it stands beside it. */
        @Nullable
        final UUID vehicle;
        /** It was refused aboard and never left the world, so it needs nobody's leave to be there again. */
        final boolean returning;
        /** For the first attempt only: a copy that also knows what is not saved, such as who threw it. */
        @Nullable
        Entity copy;
        boolean refused;
        long due;

        Entry(CompoundTag entity, @Nullable UUID vehicle, boolean returning) {
            this.entity = entity;
            this.vehicle = vehicle;
            this.returning = returning;
        }

        UUID id() {
            return entity.getUUID("UUID");
        }

        ChunkPos chunk() {
            ListTag pos = entity.getList("Pos", Tag.TAG_DOUBLE);
            return new ChunkPos(BlockPos.containing(pos.getDouble(0), pos.getDouble(1), pos.getDouble(2)));
        }
    }

    /** All that goes to one chunk. What was refused lines up behind everything that has not been tried since. */
    private static final class Landing {
        final Deque<Entry> ready = new ArrayDeque<>();
        final Deque<Entry> delayed = new ArrayDeque<>();
    }

    private final ServerShip ship;
    private final Runnable onChange;
    private final Map<UUID, Entry> entries = new LinkedHashMap<>();
    private final Map<ChunkPos, Landing> landings = new LinkedHashMap<>();
    /** Whom the ship's level has refused, and until when it is not asked again. */
    private final Map<UUID, Long> turnedAway = new HashMap<>();
    private long now;
    private boolean reported;

    CargoLedger(ServerShip ship, Runnable onChange) {
        this.ship = ship;
        this.onChange = onChange;
    }

    boolean isEmpty() {
        return entries.isEmpty();
    }

    /** Minecraft never saves a few kinds, such as fishing hooks and lightning. They cannot be written down. */
    static boolean canCross(Entity entity) {
        return entity.getSelfAndPassengers().allMatch(each -> each.getType().canSerialize());
    }

    // --- Out of the ship. ---

    /**
     * Takes an entity and all that ride on it out of the ship. Whether they may travel is asked later, for each on its own:
     * whoever waits for that waits in the list, not in the empty air beside the deck. Kinds that cannot cross end here, as
     * when the server stops.
     *
     * @param returning whether it comes from the world and has never been let into the ship's level
     */
    void take(Entity entity, boolean returning) {
        if (entity.isRemoved()) {
            return; // It has just left with what it rode on, and is no passenger any more.
        }
        ServerLevel world = ship.worldLevel();
        List<Entity> all = entity.getSelfAndPassengers().toList(); // Each after what it rides on.
        all.forEach(CargoLedger::untie);
        for (Entity each : all) {
            if (each.getType().canSerialize()) {
                Place place = Place.of(each).toWorld(ship);
                Entry entry = new Entry(write(each, place), each.getVehicle() == null ? null : each.getVehicle().getUUID(), returning);
                entry.copy = copy(each, world, place);
                put(entry);
            }
        }
        all.forEach(CargoLedger::leave);
    }

    // --- Into the ship. ---

    boolean mayTryToBoard(Entity entity) {
        return !turnedAway.containsKey(entity.getUUID());
    }

    /** Brings an entity and all that ride on it aboard. Whoever is refused at the door is back in the world in the same tick. */
    void board(Entity entity) {
        if (entity.isRemoved()) {
            return;
        }
        List<Entity> all = entity.getSelfAndPassengers().toList();
        if (!all.stream().allMatch(each -> CommonHooks.onTravelToDimension(each, ShipHostLevel.KEY))) {
            turnedAway.put(entity.getUUID(), now + RETRY);
            return;
        }
        all.forEach(CargoLedger::untie);
        List<Entry> written = new ArrayList<>();
        for (Entity each : all) {
            Place place = Place.of(each);
            Entry entry = new Entry(write(each, place), each.getVehicle() == null ? null : each.getVehicle().getUUID(), true);
            entry.copy = copy(each, ship.host, place.toHost(ship));
            written.add(entry);
        }
        all.forEach(CargoLedger::leave);
        for (Entry entry : written) {
            Entity copy = entry.copy;
            entry.copy = null; // It belongs to the ship's level.
            if (copy == null || !enters(copy, ship.host)) {
                turnedAway.put(entry.id(), now + RETRY);
                put(entry);
            } else {
                mount(copy, entry.vehicle, ship.host);
            }
        }
    }

    // --- Both. ---

    private static CompoundTag write(Entity entity, Place place) {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", EntityType.getKey(entity.getType()).toString());
        entity.saveWithoutId(tag);
        tag.remove("Passengers");
        place.writeTo(tag);
        return tag;
    }

    @Nullable
    private static Entity copy(Entity entity, ServerLevel level, Place place) {
        Entity copy = entity.getType().create(level);
        if (copy != null) {
            copy.restoreFrom(entity);
            copy.moveTo(place.position.x, place.position.y, place.position.z, place.yaw, place.pitch);
            copy.setDeltaMovement(place.speed);
        }
        return copy;
    }

    /** The knot or the hand at the other end stays behind, and the lead with it. The other end may not even be known yet. */
    private static void untie(Entity entity) {
        if (entity instanceof Leashable leashed && leashed.getLeashData() != null) {
            leashed.dropLeash(true, true);
            if (leashed.getLeashData() != null) {
                leashed.setLeashData(null);
                entity.spawnAtLocation(Items.LEAD);
            }
        }
    }

    private static void leave(Entity entity) {
        if (entity instanceof AbstractVillager trader) {
            trader.setTradingPlayer(null);
        }
        ((EntityAccessor) entity).neutron$leaveLevel();
    }

    /** Asks the level whether it has it, not the entity. */
    private static boolean enters(Entity entity, ServerLevel level) {
        if (entity instanceof ItemEntity || entity instanceof ExperienceOrb) {
            entity.tickCount = 1; // Not something a rider of a ship has just dropped, see EntityTraffic.
        }
        level.addFreshEntity(entity);
        // Removed at the door is not refused: that is how an item with an entity of its own turns into that.
        return level.getEntity(entity.getUUID()) == entity || entity.isRemoved();
    }

    private static void mount(Entity entity, @Nullable UUID vehicle, ServerLevel level) {
        Entity carrier = vehicle == null ? null : level.getEntity(vehicle);
        if (carrier != null && !entity.isRemoved()) {
            entity.startRiding(carrier, true);
        }
    }

    // --- The list. ---

    private void put(Entry entry) {
        if (entries.containsKey(entry.id())) { // Two with one id: someone has made a copy. Both count.
            entry.entity.putUUID("UUID", UUID.randomUUID());
            entry.copy = null;
        }
        entries.put(entry.id(), entry);
        landings.computeIfAbsent(entry.chunk(), chunk -> new Landing()).ready.add(entry);
        onChange.run();
    }

    /** Once per tick. */
    void deliver() {
        now++;
        turnedAway.values().removeIf(until -> until <= now);
        ServerLevel world = ship.worldLevel();
        int attempts = 0;
        for (ChunkPos chunk : List.copyOf(landings.keySet())) {
            Landing landing = landings.get(chunk);
            world.getChunkSource().addRegionTicket(LANDING, chunk, 2, chunk);
            while (!landing.delayed.isEmpty() && landing.delayed.peek().due <= now) {
                landing.ready.add(landing.delayed.poll());
            }
            // Entities are read from disk later than blocks. Until then nobody can say whether something is there already.
            if (attempts >= PER_TICK || landing.ready.isEmpty()
                || !world.areEntitiesLoaded(chunk.toLong()) || !world.getChunkSource().isPositionTicking(chunk.toLong())) {
                continue;
            }
            for (; attempts < PER_TICK && !landing.ready.isEmpty(); attempts++) {
                Entry entry = landing.ready.poll();
                if (arrives(entry, world)) {
                    entries.remove(entry.id());
                    onChange.run();
                } else {
                    report(entry, world);
                    entry.refused = true;
                    entry.due = now + RETRY;
                    landing.delayed.add(entry);
                }
            }
            landings.remove(chunk); // The others come first next time.
            if (!landing.ready.isEmpty() || !landing.delayed.isEmpty()) {
                landings.put(chunk, landing);
            }
        }
    }

    private void report(Entry entry, ServerLevel world) {
        if (entry.refused && !reported) {
            reported = true;
            NeutronShips.LOGGER.warn("Something keeps {} from ship {} out of {}. It is kept and tried again every second",
                entry.entity.getString("id"), ship.id, world.dimension().location());
        }
    }

    private boolean arrives(Entry entry, ServerLevel world) {
        Entity copy = entry.copy;
        entry.copy = null;
        if (world.getEntity(entry.id()) != null) {
            return true;
        }
        if (!entry.returning) {
            // Whoever forbids the journey is asked with the entity still in the ship's level, as with every change of dimension.
            Entity traveller = read(entry, ship.host);
            if (traveller == null || !CommonHooks.onTravelToDimension(traveller, world.dimension())) {
                return false;
            }
        }
        Entity arrived = copy != null ? copy : read(entry, world);
        if (arrived == null || !enters(arrived, world)) {
            return false;
        }
        mount(arrived, entry.vehicle, world);
        return true;
    }

    @Nullable
    private static Entity read(Entry entry, ServerLevel level) {
        return EntityType.loadEntityRecursive(entry.entity.copy(), level, each -> each);
    }

    // --- With the ship's own record. ---

    ListTag save() {
        ListTag list = new ListTag();
        for (Entry entry : entries.values()) {
            CompoundTag tag = new CompoundTag();
            tag.put("Entity", entry.entity);
            if (entry.vehicle != null) {
                tag.putUUID("Vehicle", entry.vehicle);
            }
            tag.putBoolean("Returning", entry.returning);
            list.add(tag);
        }
        return list;
    }

    void load(ListTag saved) {
        for (Tag each : saved) {
            CompoundTag tag = (CompoundTag) each;
            put(new Entry(tag.getCompound("Entity"), tag.hasUUID("Vehicle") ? tag.getUUID("Vehicle") : null, tag.getBoolean("Returning")));
        }
    }
}
