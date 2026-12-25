package dev.projectneutron.neutron.compat;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.life.Full;
import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.LimitedMap;
import dev.projectneutron.neutron.life.ServerLives;
import dev.ryanhcode.sable.api.SubLevelHelper;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelObserver;
import dev.ryanhcode.sable.api.sublevel.ticket.SubLevelLoadingTicketType;
import dev.ryanhcode.sable.platform.SableEventPlatform;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Mth;
import net.minecraft.util.Unit;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Keeps a ship whole and there while a player is aboard or near, however long she is, and lets her go when nobody is.
 *
 * <p>Sable puts a ship away as soon as any land under her is out of the range in which the world lives, and brings her back only when all of it
 * is in range. A ship longer than that range would vanish from under the feet of whoever stands at her end. So each ship holds a ticket of
 * Sable's from the moment she appears until nobody has been near for a while. For ships that are away the watch remembers where they lie and
 * has the land there loaded when somebody comes, for else a long one would only return to a player at her middle.
 *
 * <p>One watch for each level. It looks at each ship by herself and only every few ticks, each in another one, and asks for land only when a ship
 * comes to new land. So its cost grows with the ships and never with their pairs, and not with the size of one that hangs still.
 */
public final class ShipWatch extends SavedData {
    private static final String FILE = "neutron_ship_watch";
    private static final SubLevelLoadingTicketType<Unit> SOMEBODY_NEAR = SubLevelLoadingTicketType.create(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "somebody_near"), Unit.CODEC);
    /** Ticks between two looks at the same ship. */
    private static final int LOOK = 10;
    /** So many ticks land is held that was asked for, and after so many it is asked for again. */
    private static final int HOLD = 200, AGAIN = 100;
    private static final TicketType<ChunkPos> LAND = TicketType.create("neutron_ship_land", (a, b) -> Long.compare(a.toLong(), b.toLong()), HOLD);
    /** A ship is let go when for so many ticks nobody was near. It also spans the time between the start of a server and the first player. */
    static final int ALONE = 200;
    /** So many blocks farther than one has to come for a ship one may go before she is let go, so that nothing flips at the edge. */
    static final int SLACK = 64;
    /** Land is loaded for the way of so many ticks ahead of a flying ship, at most so many blocks. */
    private static final int AHEAD = 60, AHEAD_MOST = 64;
    /** A ship whose land does not come on, or who does not come although it is there, is asked for during so many ticks, then not for as many, and so on. */
    static final int PATIENCE = 1200;
    /** Far more ships than a world ever has, here or away. One more is not watched, and Sable alone sees to her. */
    private static final int MOST_SHIPS = 1 << 16;

    /** Where a ship lies, seen from above, in chunks. */
    public record Land(int x0, int z0, int x1, int z1) {
        /** No ship is wider in chunks, for blocks more than about a thousand from her anchor are lost and she may lie askew; and how far out a world goes. */
        private static final int WIDEST = 192, EDGE = 30_000_000 >> 4;

        static Land under(AABB box) {
            return new Land(Mth.floor(box.minX - 1) >> 4, Mth.floor(box.minZ - 1) >> 4, Mth.floor(box.maxX + 1) >> 4, Mth.floor(box.maxZ + 1) >> 4);
        }

        /** False for what no ship can cover: a damaged file may say anything, and nobody may try to load that. */
        boolean isSound() {
            return x0 >= -EDGE && z0 >= -EDGE && x1 <= EDGE && z1 <= EDGE && x0 <= x1 && z0 <= z1 && x1 - x0 < WIDEST && z1 - z0 < WIDEST;
        }

        long chunks() {
            return (x1 - x0 + 1L) * (z1 - z0 + 1L);
        }

        /** Blocks from a place to this land along x or z, whichever is more, as the range in which the world lives is counted. */
        double away(Vec3 from) {
            double x = Math.max((x0 << 4) - from.x, from.x - (x1 + 1 << 4)), z = Math.max((z0 << 4) - from.z, from.z - (z1 + 1 << 4));
            return Math.max(0, Math.max(x, z));
        }

        boolean near(List<Vec3> people, int reach) {
            for (Vec3 one : people) {
                if (away(one) <= reach) {
                    return true;
                }
            }
            return false;
        }

        boolean has(int x, int z) {
            return x >= x0 && x <= x1 && z >= z0 && z <= z1;
        }

        long count(Predicate<ChunkPos> each) {
            long[] found = {0};
            all(at -> {
                found[0] += each.test(at) ? 1 : 0;
                return true;
            });
            return found[0];
        }

        /** Whether it holds for all chunks; it stops at the first for which it does not. */
        boolean all(Predicate<ChunkPos> each) {
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) {
                    if (!each.test(new ChunkPos(x, z))) {
                        return false;
                    }
                }
            }
            return true;
        }
    }

    /** Land that is held because the watch asked for it, in all worlds of a server together, each chunk once however many ships want it. */
    static final class Asked {
        /** With so many nobody looks ahead any more. What lies under a ship herself is had all the same. */
        static final int MOST = 4096;
        /** No server could hold so much land at once. A chunk that is refused is asked for again later. */
        private static final int EVER = 1 << 20;

        private record Place(Object world, long chunk) {}

        /** Until when each one is held, the oldest first: whatever is asked for again goes to the end. */
        private final LimitedMap<Place, Long> until;

        Asked(Lifetime life) {
            until = new LimitedMap<>(life, EVER, Full.refuseNew());
        }

        /** @return false if there is no room left for it, and then it must not be asked for */
        boolean ask(Object world, long chunk, long now, boolean ownPlace) {
            Place place = new Place(world, chunk);
            if (size(now) >= MOST && !ownPlace && until.get(place) == null) {
                return false;
            }
            until.remove(place);
            return until.put(place, now + HOLD);
        }

        int size(long now) {
            while (until.size() > 0) {
                Map.Entry<Place, Long> oldest = until.view().entrySet().iterator().next();
                if (oldest.getValue() >= now) {
                    break;
                }
                until.remove(oldest.getKey());
            }
            return until.size();
        }

        /** For tests: what is remembered, with whatever has run out and was not looked at since. */
        int records() {
            return until.size();
        }
    }

    private static final class Here {
        private final ServerSubLevel ship;
        private long near;
        private boolean held;
        /** Where her middle was at the last look, and what land was asked for on her way, and when. */
        private @Nullable Vec3 middle;
        private @Nullable Land ahead;
        private long asked;
        /** Those with whom she comes and goes, herself too. Known from the moment she is let go. */
        private Set<UUID> tied = Set.of();

        private Here(ServerSubLevel ship, long now) {
            this.ship = ship;
            near = now;
        }
    }

    /** A ship that is away. */
    public record Lies(Land land, Set<UUID> tied) {}

    static final class Away {
        private final Lies lies;
        /** Ticks of the game: until when somebody wants her, since when, and when her land was last asked for, first to be there and then to live. */
        private long wanted = Long.MIN_VALUE, since, there, alive;
        /** So many chunks of her land were there at the last look. They may become fewer first, if she has only just been put away. */
        private long loaded;

        Away(Lies lies) {
            this.lies = lies;
        }

        /** Whether anything is asked for her now: somebody wants her, and it is not the time of rest after so many ticks in vain. */
        boolean isTried(long now) {
            if (now > wanted || (now - since) / PATIENCE % 2 == 1) {
                loaded = 0;   // it is let go meanwhile
                return false;
            }
            return true;
        }

        /** What to ask of her land: first that it is there, and that it lives only once all of it is there. No other ship has a say in it. */
        Set<Step> next(long now, long there) {
            if (there > loaded) {   // the land of a large ship takes its time, and as long as it comes she is not given up
                since = now;
            }
            loaded = there;
            Set<Step> all = EnumSet.noneOf(Step.class);
            if (now - this.there >= AGAIN) {
                this.there = now;
                all.add(Step.THERE);
            }
            if (now - alive >= AGAIN && there == lies.land.chunks()) {
                alive = now;
                all.add(Step.ALIVE);
            }
            return all;
        }
    }

    enum Step { THERE, ALIVE }

    private final Lifetime life;
    private final LimitedMap<UUID, Here> here;
    private final LimitedMap<UUID, Away> away;
    /** Of the whole server; only that of the overworld is used. */
    private final Asked asked;

    /** @param life that of the level */
    ShipWatch(Lifetime life) {
        this.life = life;
        here = new LimitedMap<>(life, MOST_SHIPS, Full.refuseNew());
        away = new LimitedMap<>(life, MOST_SHIPS, Full.refuseNew());
        asked = new Asked(life);
    }

    /** To be called once, before any world is opened. */
    public static void register() {
        SableEventPlatform.INSTANCE.onSubLevelContainerReady((level, container) -> {
            if (level instanceof ServerLevel serverLevel) {
                container.addObserver(new SubLevelObserver() {
                    @Override
                    public void onSubLevelAdded(SubLevel ship) {
                        of(serverLevel).arrive((ServerSubLevelContainer) container, (ServerSubLevel) ship, serverLevel.getGameTime());
                    }

                    @Override
                    public void onSubLevelRemoved(SubLevel ship, SubLevelRemovalReason reason) {
                        of(serverLevel).leave((ServerSubLevel) ship, reason);
                    }
                });
            }
        });
    }

    public static ShipWatch of(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(new Factory<>(() -> new ShipWatch(ServerLives.of(level)), (tag, registries) -> load(ServerLives.of(level), tag)), FILE);
    }

    /** Somebody steers this ship from afar: for the watch they are aboard. To be called in every tick in which it is so. */
    public static void steered(ServerLevel level, UUID ship) {
        Here one = of(level).here.get(ship);
        if (one != null) {
            one.near = level.getGameTime();
        }
    }

    /** Before the level ticks, so before the land round a player who has just gone somewhere else is let go. */
    public static void onLevelTick(LevelTickEvent.Pre event) {
        if (event.getLevel() instanceof ServerLevel level && SubLevelContainer.getContainer(level) instanceof ServerSubLevelContainer container) {
            of(level).tick(level, container);
        }
    }

    /** Whether the watch knows of this ship, here or away. */
    public boolean knows(UUID ship) {
        return here.get(ship) != null || away.get(ship) != null;
    }

    private void arrive(ServerSubLevelContainer container, ServerSubLevel ship, long now) {
        away.remove(ship.getUniqueId());
        Here one = new Here(ship, now);
        if (!here.put(ship.getUniqueId(), one)) {
            return;   // whoever is not watched must not hold a ticket, for nobody would take it back
        }
        hold(container, one);
        setDirty();   // a save may come before the next look
    }

    private static void hold(ServerSubLevelContainer container, Here one) {
        if (!one.held) {
            container.addForceLoadTicket(one.ship, SOMEBODY_NEAR, Unit.INSTANCE);
            one.held = true;
        }
    }

    /** Her box in the world. Until her first tick she has none ready, and a save may come before that. */
    private static AABB box(ServerSubLevel ship) {
        if (ship.boundingBox().toMojang().getSize() == 0) {
            ship.updateBoundingBox();
        }
        return ship.boundingBox().toMojang();
    }

    private void leave(ServerSubLevel ship, SubLevelRemovalReason reason) {
        Here one = here.get(ship.getUniqueId());
        here.remove(ship.getUniqueId());
        if (reason == SubLevelRemovalReason.UNLOADED) {
            remember(ship.getUniqueId(), new Lies(Land.under(box(ship)), one == null ? Set.of() : one.tied));
        }
        setDirty();
    }

    /** A ship lies there, away. What no ship can cover is not believed, for a damaged file may say anything. */
    public void remember(UUID ship, Lies lies) {
        Land land = lies.land;
        if (!land.isSound()) {
            Neutron.LOGGER.warn("The ship {} is said to lie where none can, {}. She is left alone, and comes back when all land under her lives", ship, land);
            return;
        }
        if (land.chunks() > Asked.MOST) {
            Neutron.LOGGER.warn("The ship {} is very large: {} chunks have to be loaded round {}, {} before she comes back", ship, land.chunks(), land.x0 << 4, land.z0 << 4);
        }
        if (!away.put(ship, new Away(lies)) && !life.isClosed()) {
            Neutron.LOGGER.warn("The ship {} is not remembered, for {} are away already", ship, away.size());
        }
    }

    /** Has a chunk loaded and held for a while, and with `around` 1 brought to life as well. */
    private static boolean ask(ServerLevel level, ChunkPos at, int around, long now, boolean ownPlace) {
        boolean may = of(level.getServer().overworld()).asked.ask(level.dimension(), at.toLong(), now, ownPlace);
        if (may) {
            level.getChunkSource().addRegionTicket(LAND, at, around, at);
        }
        return may;
    }

    private void tick(ServerLevel level, ServerSubLevelContainer container) {
        long now = level.getGameTime();
        asked.size(now);   // forgets what has run out, also when nobody asks any more
        List<ServerSubLevel> ships = container.getAllSubLevels();
        if (ships.isEmpty() && away.size() == 0) {
            return;
        }
        if (ships.size() != here.size()) {   // some were there before anybody listened
            for (ServerSubLevel ship : ships) {
                if (here.get(ship.getUniqueId()) == null) {
                    arrive(container, ship, now);
                }
            }
        }
        List<Vec3> people = level.players().stream().map(p -> SubLevelAdapter.outOfPlot(level, p.position())).toList();
        int reach = reach(level);
        for (Here one : here.view().values()) {
            if (isTurn(one.ship.getUniqueId(), now) && !one.ship.isRemoved()) {
                look(level, container, one, people, reach, now);
            }
        }
        for (Map.Entry<UUID, Away> one : away.view().entrySet()) {
            if (isTurn(one.getKey(), now)) {
                look(level, one.getKey(), one.getValue(), people, reach, now);
            }
        }
        setDirty();   // the ships that are here have moved, and are saved where they are
    }

    private static boolean isTurn(UUID ship, long now) {
        return Math.floorMod(now + ship.hashCode(), LOOK) == 0;
    }

    /** From so far a ship is seen to: as soon as any land under her lives because of a player, all of it has to. */
    static int reach(ServerLevel level) {
        return level.getServer().getPlayerList().getSimulationDistance() + 2 << 4;
    }

    private static void look(ServerLevel level, ServerSubLevelContainer container, Here one, List<Vec3> people, int reach, long now) {
        AABB box = box(one.ship);
        Land land = Land.under(box);
        if (land.near(people, one.held ? reach + SLACK : reach)) {
            one.near = now;
        }
        if (now - one.near <= ALONE) {
            hold(container, one);
            ahead(level, one, box, land, now);
        } else if (one.held) {
            one.tied = tied(one.ship);
            container.removeForceLoadTicket(one.ship, SOMEBODY_NEAR, Unit.INSTANCE);
            one.held = false;
            one.middle = null;
        }
    }

    private static Set<UUID> tied(ServerSubLevel ship) {
        return SubLevelHelper.getLoadingDependencyChain(ship).stream().map(SubLevel::getUniqueId).collect(Collectors.toUnmodifiableSet());
    }

    /** The land a ship is about to reach is loaded beside the game. Without that the server would stand still until it is there. */
    private static void ahead(ServerLevel level, Here one, AABB box, Land land, long now) {
        Vec3 middle = box.getCenter(), last = one.middle;
        one.middle = middle;
        if (last == null) {
            return;
        }
        Vec3 way = middle.subtract(last).scale((double) AHEAD / LOOK);
        Land next = Land.under(box.expandTowards(Mth.clamp(way.x, -AHEAD_MOST, AHEAD_MOST), 0, Mth.clamp(way.z, -AHEAD_MOST, AHEAD_MOST)));
        Land known = one.ahead != null && now - one.asked < AGAIN ? one.ahead : null;
        if (next.equals(land) || next.equals(known) || !next.isSound()) {
            return;
        }
        if (!next.all(at -> land.has(at.x, at.z) || known != null && known.has(at.x, at.z) || ask(level, at, 0, now, false))) {
            return;   // no room; it is tried again at the next look
        }
        if (known == null) {
            one.asked = now;
        }
        one.ahead = next;
    }

    /** Has the land loaded where a ship lies that somebody is near to. Only when all of it is there does it come to life, and with it the ship. */
    private void look(ServerLevel level, UUID id, Away one, List<Vec3> people, int reach, long now) {
        Land land = one.lies.land;
        if (land.near(people, reach)) {
            want(one, now);
            for (UUID other : one.lies.tied) {   // they come together or not at all, and one may lie farther off
                if (away.get(other) instanceof Away tied) {
                    want(tied, now);
                }
            }
        }
        if (!one.isTried(now)) {
            return;
        }
        ServerChunkCache chunks = level.getChunkSource();
        for (Step step : one.next(now, land.count(at -> chunks.getChunkNow(at.x, at.z) != null))) {
            land.all(at -> ask(level, at, step == Step.ALIVE ? 1 : 0, now, true));
        }
        if ((now - one.since) % (2 * PATIENCE) >= PATIENCE - LOOK) {   // the last look before the rest
            Neutron.LOGGER.warn("The ship {} does not come back to chunk {}, {}; it is tried again after a while", id, land.x0, land.z0);
        }
    }

    static void want(Away one, long now) {
        if (now > one.wanted) {   // nobody did, for a while at least
            one.since = now;
            one.loaded = 0;
            one.there = one.alive = now - AGAIN;
        }
        one.wanted = now + 2 * LOOK;
    }

    // --- Where every ship lies, for the next start: whichever are here then are away ------------------------------------------

    /** Once the level is unloaded the lists are empty, and that must never be written over what was saved. */
    @Override
    public boolean isDirty() {
        return super.isDirty() && !life.isClosed();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        Map<UUID, Lies> all = away();
        here.view().forEach((id, one) -> {
            Land land = Land.under(box(one.ship));
            if (!one.ship.isRemoved() && land.isSound()) {
                all.put(id, new Lies(land, tied(one.ship)));
            }
        });
        ListTag ships = new ListTag();
        all.forEach((id, lies) -> {
            CompoundTag one = new CompoundTag();
            one.putUUID("ship", id);
            one.putIntArray("land", new int[] {lies.land.x0, lies.land.z0, lies.land.x1, lies.land.z1});
            ListTag tied = new ListTag();
            lies.tied.stream().filter(other -> !other.equals(id)).forEach(other -> tied.add(NbtUtils.createUUID(other)));
            if (!tied.isEmpty()) {
                one.put("tied", tied);
            }
            ships.add(one);
        });
        tag.put("ships", ships);
        return tag;
    }

    /** What makes no sense in the file is left out, and the rest is kept. Such a ship still comes back to a player at her middle. */
    static ShipWatch load(Lifetime life, CompoundTag tag) {
        ShipWatch watch = new ShipWatch(life);
        for (Tag each : tag.getList("ships", Tag.TAG_COMPOUND)) {
            CompoundTag one = (CompoundTag) each;
            int[] at = one.getIntArray("land");
            if (one.hasUUID("ship") && at.length == 4) {
                Set<UUID> tied = one.getList("tied", Tag.TAG_INT_ARRAY).stream().filter(t -> ((IntArrayTag) t).size() == 4).map(NbtUtils::loadUUID).collect(Collectors.toUnmodifiableSet());
                watch.remember(one.getUUID("ship"), new Lies(new Land(at[0], at[1], at[2], at[3]), tied));
            }
        }
        return watch;
    }

    /** What is away, and where. */
    Map<UUID, Lies> away() {
        Map<UUID, Lies> all = new HashMap<>();
        away.view().forEach((id, one) -> all.put(id, one.lies));
        return all;
    }
}
