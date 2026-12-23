package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.net.NeutronBattleSnapshotPayload;
import dev.projectneutron.neutron.net.PlayerSyncState;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.LongPredicate;

/** The loaded turbines, and what players are told of the drydock holograms at them. Server thread only. */
public final class Turbines {
    /** What a player was told last, and of which state of things. */
    static final class Told {
        private ResourceKey<Level> dimension;
        private int turbineChanges = -1;
        private int shipChanges = -1;
        private List<NeutronBattleSnapshotPayload.DrydockHoloDto> holos = List.of();

        /** Whether anything may be different for a player who is now in this dimension. Asks once. */
        boolean isStale(ResourceKey<Level> now, int turbines, int ships) {
            boolean stale = now != dimension || turbines != turbineChanges || ships != shipChanges;
            dimension = now;
            turbineChanges = turbines;
            shipChanges = ships;
            return stale;
        }

        /** Whether it is anything new. */
        boolean change(List<NeutronBattleSnapshotPayload.DrydockHoloDto> next) {
            boolean isNew = !next.equals(holos);
            holos = next;
            return isNew;
        }
    }

    /**
     * Each with the anchor it had when it was added. The anchor names the owning ship, so a turbine stays that ship's until
     * it is removed, whoever takes over its plot.
     */
    private static final Map<ViscousTurbineBlockEntity, SubLevelAdapter.Anchor> LOADED = new LinkedHashMap<>();
    /** By connection: who joins again has a new state, and knows nothing. */
    private static final Map<PlayerSyncState, Told> TOLD = new WeakHashMap<>();
    /** Goes up with every change of a turbine, a hologram or their ship. */
    private static int changes;

    private Turbines() {}

    static void add(ViscousTurbineBlockEntity turbine) {
        if (turbine.getLevel() instanceof ServerLevel level) {
            SubLevelAdapter.Anchor anchor = SubLevelAdapter.anchorOf(level, turbine);
            if (anchor != null) {
                LOADED.put(turbine, anchor);
                changes++;
            }
        }
    }

    static void remove(ViscousTurbineBlockEntity turbine) {
        if (LOADED.remove(turbine) != null) {
            changes++;
        }
    }

    /** Forgets all of a ship that is being removed or unloaded. */
    public static void releaseShip(long shipId) {
        if (LOADED.values().removeIf(anchor -> anchor.subLevelId() == shipId)) {
            changes++;
        }
    }

    /** Forgets everything of this server. In single player the next world starts in the same process. */
    public static void clear() {
        LOADED.clear();
        TOLD.clear();
        changes++;
    }

    public static int count() {
        return LOADED.size();
    }

    public static int drydocks() {
        return (int) LOADED.keySet().stream().filter(turbine -> turbine.drydockHolo() != null).count();
    }

    /** Tells a player of the holograms they can see, if those are others than before. */
    public static void tell(ServerPlayer player, PlayerSyncState sync) {
        ResourceKey<Level> dimension = player.level().dimension();
        Told told = TOLD.computeIfAbsent(sync, s -> new Told());
        if (told.isStale(dimension, changes, sync.shipChanges())) {
            NeutronBattleSnapshotPayload snapshot = snapshot(dimension, sync::knows);
            if (told.change(snapshot.drydockHolos())) {
                sync.spend(snapshot.wireBytes());
                PacketDistributor.sendToPlayer(player, snapshot);
            }
        }
    }

    /** Drydock holograms in a dimension, on terrain and on the ships that pass the filter. */
    public static NeutronBattleSnapshotPayload snapshot(ResourceKey<Level> dimension, LongPredicate visibleShips) {
        List<NeutronBattleSnapshotPayload.DrydockHoloDto> holos = new ArrayList<>();
        for (Map.Entry<ViscousTurbineBlockEntity, SubLevelAdapter.Anchor> entry : LOADED.entrySet()) {
            if (holos.size() >= NeutronBattleSnapshotPayload.MAX_DRYDOCK_HOLOS) {
                break;
            }
            SubLevelAdapter.Anchor anchor = entry.getValue();
            ViscousTurbineBlockEntity.DrydockHolo holo = entry.getKey().drydockHolo();
            if (holo == null
                || !entry.getKey().getLevel().dimension().equals(dimension)
                || !visibleShips.test(anchor.subLevelId())) {
                continue;
            }
            BlockPos p = anchor.localPos();
            holos.add(new NeutronBattleSnapshotPayload.DrydockHoloDto(
                anchor.subLevelId(),
                p.getX() + 0.5f,
                p.getY() + 0.5f,
                p.getZ() + 0.5f,
                holo.progressFrac(),
                holo.empireStyle()
            ));
        }
        return new NeutronBattleSnapshotPayload(NeutronSimManager.getInstance().currentTick(), true, holos);
    }
}
