package dev.projectneutron.neutron.module;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

/**
 * All feet of machines that are loaded, by level. The world writes a chunk only if something in it has changed, and a joint that runs changes
 * nothing. So a foot whose joints have moved is written once more right before its chunk goes, and when the server stops.
 */
public final class MachineFeet {
    private static final Map<Level, Set<MachineFootEntity>> LOADED = Collections.synchronizedMap(new WeakHashMap<>());

    private MachineFeet() {}

    static void add(MachineFootEntity foot) {
        LOADED.computeIfAbsent(foot.getLevel(), level -> new LinkedHashSet<>()).add(foot);
    }

    static void remove(MachineFootEntity foot) {
        Set<MachineFootEntity> here = LOADED.get(foot.getLevel());
        if (here != null) {
            here.remove(foot);
        }
    }

    static List<MachineFootEntity> of(Level level) {
        Set<MachineFootEntity> here = LOADED.get(level);
        return here == null || here.isEmpty() ? List.of() : List.copyOf(here);
    }

    /** The game writes the chunk after this. */
    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (!event.getLevel().isClientSide() && event.getChunk().getBlockEntitiesPos().stream().anyMatch(at -> event.getChunk().getBlockEntity(at) instanceof MachineFootEntity foot && foot.joints().moved())) {
            event.getChunk().setUnsaved(true);
        }
    }

    public static void onServerStopping(ServerStoppingEvent event) {
        event.getServer().getAllLevels().forEach(level -> of(level).stream().filter(foot -> foot.joints().moved()).forEach(foot -> level.blockEntityChanged(foot.getBlockPos())));
    }

    /** A foot holds its level, so the map must let go of both. */
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof Level level) {
            LOADED.remove(level);
        }
    }
}
