package dev.projectneutron.neutron.module;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

/** All machines of a level by squares of the map, as they are in this tick. Somebody far from any of them asks one square and is done. */
final class MachineNear {
    /** Added to the room of a machine, for its ship may go on after it was measured, and people may be looked for so far away. */
    static final double FAR = 8;
    private static final int SQUARE = 32, MOST_SQUARES = 1024;
    private static final Map<Level, MachineNear> OF = Collections.synchronizedMap(new WeakHashMap<>());
    private static final MachineNear NOTHING = new MachineNear(List.of());

    private final Map<Long, List<MachineBody>> squares = new HashMap<>();
    private final List<MachineBody> everywhere = new ArrayList<>();

    private MachineNear(List<MachineBody> all) {
        for (MachineBody body : all) {
            if (body.room() == null) {
                continue;
            }
            AABB room = body.room().inflate(FAR);   // never beyond the world, see `MachineBody.room`
            int x0 = square(room.minX), x1 = square(room.maxX), z0 = square(room.minZ), z1 = square(room.maxZ);
            if ((x1 - x0 + 1L) * (z1 - z0 + 1L) > MOST_SQUARES) {
                everywhere.add(body);
                continue;
            }
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) {
                    squares.computeIfAbsent(ChunkPos.asLong(x, z), k -> new ArrayList<>()).add(body);
                }
            }
        }
    }

    private static int square(double at) {
        return Mth.floor(at / SQUARE);
    }

    static void set(Level level, List<MachineBody> all) {
        if (all.isEmpty()) {
            OF.remove(level);
        } else {
            OF.put(level, new MachineNear(all));
        }
    }

    static void forget(Level level) {
        OF.remove(level);
    }

    /** All that may touch this area now. It must not reach further than {@link #FAR} to the sides of its middle. */
    static List<MachineBody> about(Level level, AABB area) {
        return OF.getOrDefault(level, NOTHING).about(area);
    }

    private List<MachineBody> about(AABB area) {
        List<MachineBody> here = squares.getOrDefault(ChunkPos.asLong(square(area.getCenter().x), square(area.getCenter().z)), List.of());
        if (here.isEmpty() && everywhere.isEmpty()) {
            return here;
        }
        List<MachineBody> out = new ArrayList<>(here);
        out.addAll(everywhere);
        out.removeIf(body -> body.foot().isRemoved() || !body.here() || body.room() == null || !body.room().inflate(FAR).intersects(area));
        return out;
    }
}
