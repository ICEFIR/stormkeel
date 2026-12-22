package dev.projectneutron.ships;

import java.util.Comparator;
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
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.CommonHooks;

/**
 * What has left a ship and is not in the world yet. Whatever leaves is written down here and taken out of the ship's level
 * in the same tick; from then on this list alone owns it. It is made anew in the world where it was to go, and struck off
 * once the world has it. If something refuses it there, the entry stays and is tried again. Nothing in the list ticks, so
 * nothing in it ages.
 *
 * <p>The list is saved with the ship. The key of an entry is the entity's own id: if the world was saved with it and the
 * list was not saved without it, before a crash, it is found there and not made twice. What was picked up, or merged, or
 * has walked out of the loaded world by then is not found; that is the same gap Minecraft has between its own files.
 */
final class CargoLedger {
    /** Keeps the place where an entry is to go loaded for as long as the entry waits. Ends by itself after two seconds. */
    private static final TicketType<ChunkPos> LANDING = TicketType.create("neutron_ship_landing", Comparator.comparingLong(ChunkPos::toLong), 40);
    /** Ticks between two attempts with what was refused. */
    private static final int RETRY = 20;
    /** A hold full of small things must not hold up the server when it is emptied. */
    private static final int PER_TICK = 200;

    private static final class Entry {
        /** As vanilla saves it, with its passengers, but with places and speeds in the world. Never changed. */
        final CompoundTag entity;
        int wait;
        boolean refused;

        Entry(CompoundTag entity) {
            this.entity = entity;
        }

        Vec3 position() {
            ListTag pos = entity.getList("Pos", Tag.TAG_DOUBLE);
            return new Vec3(pos.getDouble(0), pos.getDouble(1), pos.getDouble(2));
        }
    }

    private final ServerShip ship;
    private final Runnable onChange;
    private final Map<UUID, Entry> entries = new LinkedHashMap<>();
    private boolean reported;

    CargoLedger(ServerShip ship, Runnable onChange) {
        this.ship = ship;
        this.onChange = onChange;
    }

    boolean isEmpty() {
        return entries.isEmpty();
    }

    /** Takes an entity out of the ship, with all that ride on it. False for the few kinds that Minecraft never saves. */
    boolean take(Entity entity) {
        entity.getSelfAndPassengers().toList().forEach(each -> {
            if (each instanceof Leashable leashed) {
                leashed.dropLeash(true, true); // The knot or the hand at its other end stays behind.
            }
        });
        CompoundTag tag = new CompoundTag();
        if (!entity.save(tag)) {
            return false;
        }
        toWorld(tag);
        put(tag);
        // This reason is the one that neither drops what is inside nor saves it here.
        entity.getSelfAndPassengers().toList().forEach(each -> each.remove(Entity.RemovalReason.CHANGED_DIMENSION));
        return true;
    }

    /** Something that is nowhere any more, written down with places in the world. */
    void put(CompoundTag entity) {
        entries.put(entity.getUUID("UUID"), new Entry(entity));
        onChange.run();
    }

    private void toWorld(CompoundTag tag) {
        ShipPose pose = ship.pose();
        ListTag pos = tag.getList("Pos", Tag.TAG_DOUBLE);
        ListTag motion = tag.getList("Motion", Tag.TAG_DOUBLE);
        ListTag turn = tag.getList("Rotation", Tag.TAG_FLOAT);
        Vec3 aboard = new Vec3(pos.getDouble(0), pos.getDouble(1), pos.getDouble(2));
        Vec3 speed = new Vec3(motion.getDouble(0), motion.getDouble(1), motion.getDouble(2));
        tag.put("Pos", doubles(pose.toWorld(aboard)));
        tag.put("Motion", doubles(pose.directionToWorld(speed).add(ship.velocityAt(aboard))));
        ListTag turned = new ListTag();
        turned.add(FloatTag.valueOf(turn.getFloat(0) + pose.yawDegrees()));
        turned.add(FloatTag.valueOf(turn.getFloat(1)));
        tag.put("Rotation", turned);
        tag.getList("Passengers", Tag.TAG_COMPOUND).forEach(passenger -> toWorld((CompoundTag) passenger));
    }

    private static ListTag doubles(Vec3 vector) {
        ListTag list = new ListTag();
        list.add(DoubleTag.valueOf(vector.x));
        list.add(DoubleTag.valueOf(vector.y));
        list.add(DoubleTag.valueOf(vector.z));
        return list;
    }

    /** Once per tick. */
    void deliver() {
        if (entries.isEmpty()) {
            return;
        }
        ServerLevel world = ship.worldLevel();
        int attempts = 0;
        for (Entry entry : List.copyOf(entries.values())) {
            ChunkPos chunk = new ChunkPos(BlockPos.containing(entry.position()));
            world.getChunkSource().addRegionTicket(LANDING, chunk, 2, chunk);
            // Entities are read from disk later than blocks. Until then nobody can say whether it is there already.
            if (entry.wait-- > 0 || attempts >= PER_TICK || !world.areEntitiesLoaded(chunk.toLong()) || !world.getChunkSource().isPositionTicking(chunk.toLong())) {
                continue;
            }
            attempts++;
            if (arrives(entry, world)) {
                entries.remove(entry.entity.getUUID("UUID"), entry);
                onChange.run();
            } else {
                entry.wait = RETRY - 1;
                if (entry.refused && !reported) {
                    reported = true;
                    NeutronShips.LOGGER.warn("Something keeps {} from ship {} out of {}. It is kept and tried again every second",
                        entry.entity.getString("id"), ship.id, world.dimension().location());
                }
                entry.refused = true;
            }
        }
    }

    private boolean arrives(Entry entry, ServerLevel world) {
        if (world.getEntity(entry.entity.getUUID("UUID")) != null) {
            return true;
        }
        // Whoever forbids the journey is asked with the entity still in the ship's level, as with every change of dimension.
        Entity traveller = EntityType.loadEntityRecursive(entry.entity.copy(), ship.host, each -> each);
        if (traveller == null || !traveller.getSelfAndPassengers().allMatch(each -> CommonHooks.onTravelToDimension(each, world.dimension()))) {
            return false;
        }
        Entity arrived = EntityType.loadEntityRecursive(entry.entity.copy(), world, each -> each);
        return arrived != null && admit(arrived, world);
    }

    /** Asks the world whether it has it, not the entity. A passenger that is refused alone goes on waiting alone. */
    private boolean admit(Entity entity, ServerLevel world) {
        if (entity instanceof ItemEntity || entity instanceof ExperienceOrb) {
            entity.tickCount = 1; // Not something a rider of another ship has just dropped, see EntityTraffic.
        }
        world.addFreshEntity(entity);
        if (world.getEntity(entity.getUUID()) != entity) {
            // Removed at the door is not refused: that is how an item with an entity of its own turns into that.
            return entity.isRemoved();
        }
        for (Entity passenger : List.copyOf(entity.getPassengers())) {
            if (!admit(passenger, world)) {
                passenger.stopRiding();
                CompoundTag tag = new CompoundTag();
                if (passenger.save(tag)) {
                    put(tag);
                }
            }
        }
        return true;
    }

    // --- With the ship's own record. ---

    ListTag save() {
        ListTag list = new ListTag();
        entries.values().forEach(entry -> list.add(entry.entity));
        return list;
    }

    void load(ListTag saved) {
        saved.forEach(entity -> entries.put(((CompoundTag) entity).getUUID("UUID"), new Entry((CompoundTag) entity)));
    }
}
