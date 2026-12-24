package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.compat.Ships;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.event.level.LevelEvent;

/**
 * How strongly the engines of each ship drive her: one number from 0 to 1, for everything aboard that turns with them. It is that of the
 * strongest {@link DriveControlEntity} aboard, each of which eases its own up and down and keeps it when the world is saved. So a ship
 * has none of her own that could get lost. The ground has no drive. Server thread only.
 */
public final class Drives {
    /** Machines hear of the drive in so many steps, so that easing it up tells the players twelve times and not at every tick. */
    static final int STEPS = 12;

    private static final Map<Level, Set<DriveControlEntity>> LOADED = Collections.synchronizedMap(new WeakHashMap<>());

    /** What was worked out for a tick, by ship. */
    private record Known(long tick, Map<Long, Integer> eased) {}

    private static final Map<Level, Known> KNOWN = new WeakHashMap<>();

    private Drives() {}

    static void add(DriveControlEntity control) {
        LOADED.computeIfAbsent(control.getLevel(), level -> new LinkedHashSet<>()).add(control);
    }

    static void remove(DriveControlEntity control) {
        Set<DriveControlEntity> here = LOADED.get(control.getLevel());
        if (here != null) {
            here.remove(control);
        }
    }

    /** The pace for a machine that stands there, in whole {@link #STEPS}. Anything above 0 is at least one step. */
    static double pace(ServerLevel level, BlockEntity machine) {
        Ships.Spot spot = machine.isRemoved() ? null : Ships.get().spotOf(level, machine);
        return spot == null || spot.ship() == Ships.GROUND ? 0 : step(eased(level).getOrDefault(spot.ship(), 0));
    }

    static double step(int eased) {
        return Math.ceilDiv(eased * STEPS, DriveControlEntity.FULL) / (double) STEPS;
    }

    private static Map<Long, Integer> eased(ServerLevel level) {
        Known known = KNOWN.get(level);
        if (known == null || known.tick != level.getGameTime()) {
            Map<Long, Integer> eased = new HashMap<>();
            for (DriveControlEntity control : LOADED.getOrDefault(level, Set.of())) {
                Ships.Spot spot = control.isRemoved() ? null : Ships.get().spotOf(level, control);
                if (spot != null) {
                    eased.merge(spot.ship(), control.eased(), Math::max);
                }
            }
            KNOWN.put(level, known = new Known(level.getGameTime(), eased));
        }
        return known.eased;
    }

    /** A block entity holds its level, so the maps must let go of both. */
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof Level level && !level.isClientSide) {
            LOADED.remove(level);
            KNOWN.remove(level);
        }
    }
}
