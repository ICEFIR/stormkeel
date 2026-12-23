package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.compat.VoxelWalk;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Where bodies are in one level at the beginning of a tick, in cells of two blocks. However many shells fly through a place,
 * its bodies are asked for only once, and a shell looks only at those in the cells it flies through.
 */
final class NearBodies {
    /** Cells to a section, along each side. */
    private static final int CELLS = 8;
    private static final double CELL = 2.0;

    /** One body, with its box made larger by the thickness of a round. */
    record Body(int id, AABB box) {}

    /** Gives all bodies that touch a box. */
    interface Source {
        void bodiesIn(AABB box, Consumer<Body> to);
    }

    /** Is told of each body on a way, once. */
    interface Visitor {
        /** @param share of the way after which it is met; 0 if the way begins in it */
        void meets(int id, double share);

        /** @return whether bodies are still wanted that are met after this share of the way */
        boolean goesOn(double share);
    }

    private final Source source;
    private final LongSet known = new LongOpenHashSet();
    private final Long2ObjectMap<List<Body>> cells = new Long2ObjectOpenHashMap<>();
    private final IntSet seen = new IntOpenHashSet();
    private int lookedAt;
    private int asked;

    NearBodies(Source source) {
        this.source = source;
    }

    /** How many bodies all ways together have looked at so far. */
    int lookedAt() {
        return lookedAt;
    }

    /** How often the level was asked for bodies: once for each section, however many ways lead through it. */
    int asked() {
        return asked;
    }

    void look(Vec3 from, Vec3 to, Visitor visitor) {
        seen.clear();
        VoxelWalk.walk(from.scale(1.0 / CELL), to.scale(1.0 / CELL), (x, y, z, share) -> {
            if (!visitor.goesOn(share)) {
                return false;
            }
            int sectionX = Math.floorDiv(x, CELLS);
            int sectionY = Math.floorDiv(y, CELLS);
            int sectionZ = Math.floorDiv(z, CELLS);
            if (known.add(BlockPos.asLong(sectionX, sectionY, sectionZ))) {
                fill(sectionX * CELLS, sectionY * CELLS, sectionZ * CELLS);
            }
            List<Body> here = cells.get(BlockPos.asLong(x, y, z));
            if (here != null) {
                lookedAt += here.size();
                for (Body body : here) {
                    double met = entry(body.box, from, to);
                    if (met <= 1.0 && seen.add(body.id)) {
                        visitor.meets(body.id, met);
                    }
                }
            }
            return true;
        });
    }

    /** Puts the bodies of one section into its cells, each into all that it touches. */
    private void fill(int x, int y, int z) {
        AABB section = new AABB(x * CELL, y * CELL, z * CELL, (x + CELLS) * CELL, (y + CELLS) * CELL, (z + CELLS) * CELL);
        asked++;
        source.bodiesIn(section, body -> {
            AABB box = body.box;
            for (int cx = first(box.minX, x); cx <= last(box.maxX, x); cx++) {
                for (int cy = first(box.minY, y); cy <= last(box.maxY, y); cy++) {
                    for (int cz = first(box.minZ, z); cz <= last(box.maxZ, z); cz++) {
                        cells.computeIfAbsent(BlockPos.asLong(cx, cy, cz), cell -> new ArrayList<>()).add(body);
                    }
                }
            }
        });
    }

    private static int first(double low, int section) {
        return Math.max(section, (int) Math.floor(low / CELL));
    }

    private static int last(double high, int section) {
        return Math.min(section + CELLS - 1, (int) Math.floor(high / CELL));
    }

    /** After which share of the way it enters the box, 0 if it begins inside, or infinity. */
    static double entry(AABB box, Vec3 from, Vec3 to) {
        double in = 0.0;
        double out = 1.0;
        for (int axis = 0; axis < 3; axis++) {
            double at = axis == 0 ? from.x : axis == 1 ? from.y : from.z;
            double way = (axis == 0 ? to.x : axis == 1 ? to.y : to.z) - at;
            double low = axis == 0 ? box.minX : axis == 1 ? box.minY : box.minZ;
            double high = axis == 0 ? box.maxX : axis == 1 ? box.maxY : box.maxZ;
            if (way == 0.0) {
                if (at < low || at > high) {
                    return Double.POSITIVE_INFINITY;
                }
                continue;
            }
            double a = (low - at) / way;
            double b = (high - at) / way;
            in = Math.max(in, Math.min(a, b));
            out = Math.min(out, Math.max(a, b));
        }
        return in <= out ? in : Double.POSITIVE_INFINITY;
    }
}
