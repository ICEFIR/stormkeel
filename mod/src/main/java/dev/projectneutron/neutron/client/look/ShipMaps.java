package dev.projectneutron.neutron.client.look;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * The maps of the ships nearby, one for each in her own frame, so that a ship that turns needs no new one. All of them share one
 * {@link MapRoom}: a ship that does not fit gets coarser cells, and one that fits not even so gets no map and casts no shadow.
 */
final class ShipMaps {
    /** So many ships cast shadows, first those that look the largest: a fleet has many small pieces nearby. */
    static final int SHIPS = 8;
    private static final double FAR = 512.0;
    /** So long, in nanoseconds, blocks may be read in one frame at least. */
    static final long READS = 400_000L;
    /** Where frames take long there are few of them, so each may read this share of the time since the last, up to {@link #MOST_READS}: else shadows come late just there. */
    private static final int SHARE = 25;
    static final long MOST_READS = 2_000_000L;
    /** The same until all chunks of all ships are gone through again. */
    static final long AGAIN = 250_000_000L;
    /** So long, in nanoseconds, maps wait unused, as when the watcher dives. Then they go, for meanwhile nobody sees which ships have gone. */
    static final long WAITS = 5_000_000_000L;
    /** So far beyond her blocks, in blocks, a map may reach for the sake of wings and barrels. */
    private static final int BEYOND = 48;

    /**
     * A ship as she is at a refresh.
     *
     * @param self    the ship itself: another one with the same name is new
     * @param low     the lowest and {@code high} the highest block she may have where she is stored
     * @param columns her chunks by their place
     * @param things  what is drawn aboard without being a block; asked only for ships that get a map
     * @param aboard  from a place in the world to the same place where she is stored, as she stands when it is asked
     */
    record Ship(UUID id, Object self, BlockPos low, BlockPos high, Map<Long, ShipMap.Column> columns, Supplier<List<DrawnThing>> things, UnaryOperator<Vec3> aboard) {}

    /** One ship as the shadow step needs her in this frame. {@code size}: of her map, in cells. {@code indoors}: whether the watcher stands in one of her rooms, 0 to 1. */
    record Seen(int cells, int coarse, Vector3f size, Matrix4f toCells, float indoors) {}

    private record Known(Object self, ShipMap map) {}

    private final MapCard card;
    private final int widest;
    private final LongSupplier clock;
    private final DrawnPart.Room partRoom = new DrawnPart.Room(MapRoom.PARTS);
    private final Map<UUID, Known> maps = new HashMap<>();
    private @Nullable Object level;
    private List<Ship> ships = List.of();
    private long next;
    /** When the last frame was, and how long this one may read. */
    private long last;
    private long reads = READS;
    private boolean fresh = true;
    private boolean due;
    private boolean sends;
    private int turn;

    ShipMaps(MapCard card, int widest, LongSupplier clock) {
        this.card = card;
        this.widest = widest;
        this.clock = clock;
    }

    /** Another level, or none: what is held belongs to the one before and goes. To be told before anything else, also when no shadow is wanted. */
    void at(@Nullable Object now) {
        if (level != now) {
            release();
            level = now;
        }
    }

    /** To be told in each frame that wants no shadows, though the level is the same. */
    void pause() {
        if (!(maps.isEmpty() && ships.isEmpty()) && clock.getAsLong() - last >= WAITS) {
            release();
        }
    }

    /** How many sections of drawn parts are free. */
    int layersLeft() {
        return partRoom.left();
    }

    /** Whether nothing of any level is held. */
    boolean isEmpty() {
        return maps.isEmpty() && ships.isEmpty() && level == null;
    }

    /** Whether the next {@link #look} will make or fill maps, so that the card has to be asked for faults. To be asked before each. */
    boolean asks() {
        due = fresh || clock.getAsLong() - next >= 0;
        sends = due || maps.values().stream().anyMatch(known -> known.map.hasWork());
        return sends;
    }

    /**
     * Brings the maps up to date. Binds textures of three dimensions on the active unit.
     *
     * @param all  every ship there is; asked four times a second
     * @param view from the world, seen from the eye, into the camera's space
     */
    List<Seen> look(Supplier<List<Ship>> all, Vec3 eye, Matrix4f view) {
        long start = clock.getAsLong();
        reads = fresh ? READS : Math.clamp((start - last) / SHARE, READS, MOST_READS);
        last = start;
        if (due) {
            due = false;
            next = start + AGAIN;
            fresh = false;
            refresh(all.get(), eye);
        }
        read(start);
        Matrix4f back = new Matrix4f(view).invert();
        List<Seen> seen = new ArrayList<>();
        for (Ship ship : ships) {
            Known known = maps.get(ship.id);
            if (known != null) {
                ShipMap map = known.map;
                seen.add(new Seen(map.cells, map.coarse, new Vector3f(map.bits.wide, map.bits.high, map.bits.deep).mul(2.0f), toCells(ship, map, eye).mul(back), Shelter.of(map.bits, toCells(ship, map, eye))));
            }
        }
        return seen;
    }

    private void refresh(List<Ship> all, Vec3 eye) {
        ships = all.stream().filter(ship -> away(ship, eye) <= FAR)
            .sorted(Comparator.comparingDouble(ship -> (away(ship, eye) + 16.0) / extent(ship))).limit(SHIPS).toList();
        Set<UUID> wanted = new HashSet<>();
        Map<UUID, Hull> hulls = new HashMap<>();
        ships.forEach(ship -> {
            wanted.add(ship.id);
            hulls.put(ship.id, Hull.of(ship));
        });
        for (Ship ship : ships) {
            Known known = maps.get(ship.id);
            Hull hull = hulls.get(ship.id);
            if (known != null && (known.self != ship.self || !known.map.holds(hull.low, hull.high))) {
                wanted.remove(ship.id);
            }
        }
        List.copyOf(maps.keySet()).stream().filter(id -> !wanted.contains(id)).forEach(id -> maps.remove(id).map.delete());
        for (Ship ship : ships) {
            Known known = maps.get(ship.id);
            Hull hull = hulls.get(ship.id);
            if (known == null) {
                int[] size = ShipMap.size(hull.low, hull.high);
                long taken = maps.values().stream().mapToLong(one -> one.map.room).sum();
                int scale = MapRoom.scale(size[0], size[1], size[2], MapRoom.ALL - taken, widest);
                if (scale == 0) {
                    continue;
                }
                known = new Known(ship.self, new ShipMap(card, partRoom, hull.low, hull.high, scale));
                maps.put(ship.id, known);
            }
            known.map.refresh(ship.columns, hull.things, hull.low, hull.high);
        }
    }

    /** The ships take turns, and each frame another one begins: however much one of them has to be read, the last gets on too. */
    private void read(long start) {
        List<ShipMap> all = ships.stream().map(ship -> maps.get(ship.id)).filter(known -> known != null).map(Known::map).toList();
        int idle = 0;
        while (idle < all.size()) {
            turn = (turn + 1) % all.size();
            idle = all.get(turn).work(sends, start) ? 0 : idle + 1;
            if (clock.getAsLong() - start >= reads) {
                break;
            }
        }
        if (sends) {
            card.check("a ship's map");
        }
    }

    /** Her drawn things, and the box of them and her blocks. */
    private record Hull(List<DrawnThing> things, BlockPos low, BlockPos high) {
        static Hull of(Ship ship) {
            List<DrawnThing> things = ship.things.get();
            BlockPos low = ship.low, high = ship.high, far = new BlockPos(BEYOND, BEYOND, BEYOND);
            for (DrawnThing thing : things) {
                AABB box = thing.box();
                low = BlockPos.min(low, BlockPos.containing(box.minX, box.minY, box.minZ));
                high = BlockPos.max(high, BlockPos.containing(box.maxX, box.maxY, box.maxZ));
            }
            return new Hull(things, BlockPos.max(low, ship.low.subtract(far)), BlockPos.min(high, ship.high.offset(far)));
        }
    }

    private static double extent(Ship ship) {
        return Vec3.atLowerCornerOf(ship.high.subtract(ship.low)).length() + 1.0;
    }

    private static double away(Ship ship, Vec3 eye) {
        return Math.sqrt(AABB.encapsulatingFullBlocks(ship.low, ship.high).distanceToSqr(ship.aboard.apply(eye)));
    }

    /** Worked out in doubles, and counted from the map's corner before it becomes a float, for ships are stored millions of blocks away. */
    private static Matrix4f toCells(Ship ship, ShipMap map, Vec3 eye) {
        Vec3 start = ship.aboard.apply(eye), from = start.subtract(Vec3.atLowerCornerOf(map.zero));
        Vec3 x = ship.aboard.apply(eye.add(1, 0, 0)).subtract(start), y = ship.aboard.apply(eye.add(0, 1, 0)).subtract(start), z = ship.aboard.apply(eye.add(0, 0, 1)).subtract(start);
        return new Matrix4f().scaling(2.0f / map.scale).mul(new Matrix4f(
            (float) x.x, (float) x.y, (float) x.z, 0.0f, (float) y.x, (float) y.y, (float) y.z, 0.0f,
            (float) z.x, (float) z.y, (float) z.z, 0.0f, (float) from.x, (float) from.y, (float) from.z, 1.0f));
    }

    /** Holds nothing any more: no map, no chunk, no level. The next look reads all ships anew. */
    void release() {
        List<Known> gone = List.copyOf(maps.values());
        maps.clear();
        ships = List.of();
        level = null;
        fresh = true;
        gone.forEach(known -> known.map.delete());
    }
}
