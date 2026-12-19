package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.net.NetworkBudgetManager;
import dev.projectneutron.neutron.net.NeutronBattleSnapshotPayload;
import dev.projectneutron.neutron.net.NeutronSimEventsPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Server-authoritative runtime host for the Rust SIMD simulation bridge (`ABI_VERSION = 9`).
 *
 * Manages lifecycle (`ServerStartedEvent` -> `ServerTickEvent.Post` -> `ServerStoppingEvent`),
 * atomic Overworld `SavedData` UTF-8 TOML snapshots, Overworld player bubble hydration, bounded
 * dimension+subLevel-keyed diegetic block state, per-player interaction throttling, and a shared
 * per-tick 4-tier byte budget (`P0` critical always preserved, `P3` shed first, D-004, D-008).
 */
public final class NeutronSimManager {
    public static final int DEFAULT_PLAYER_BYTES_PER_TICK = 4096;
    public static final int MAX_TRACKED_BLOCKS = 4096;
    public static final int BLOCK_INTERACT_COOLDOWN_TICKS = 4;
    private static final int INPUT_BUFFER_BYTES = 131_072;
    private static final int OUTPUT_BUFFER_BYTES = 131_072;
    private static final int PAYLOAD_HEADER_BYTES = 12;
    private static final int BUBBLE_UPDATE_INTERVAL_TICKS = 10;
    private static final int SNAPSHOT_FLUSH_INTERVAL_TICKS = 600;
    private static final float BUBBLE_HYDRATE_RADIUS = 256.0f;
    private static final float BUBBLE_DEHYDRATE_RADIUS = 320.0f;
    private static final float FIXED_TICK_DT = 0.05f;

    private static final NeutronSimManager INSTANCE = new NeutronSimManager();

    public record BudgetedBatch(NeutronSimEventsPayload payload, int shedCount) {}

    public record BlockKey(ResourceKey<Level> dimension, long subLevelId, BlockPos pos) {
        public BlockKey {
            pos = pos.immutable();
        }
    }

    private volatile SubLevelAdapter subLevelAdapter = SubLevelAdapter.VANILLA_FALLBACK;
    private NativeSimBridge bridge;
    private NeutronWorldSavedData savedData;
    /** Strictly monotonic 20 Hz server tick counter (never incremented by command batches). */
    private long serverTickCounter = 0L;
    /** Total command/physics step sequence counter for diagnostics. */
    private long simStepCounter = 0L;
    private int remainingTickBytes = DEFAULT_PLAYER_BYTES_PER_TICK;
    private int nextCommandTag = 1;
    private int registeredCanonicalShips = 0;
    private long totalShedCues = 0L;
    private NativeSimBridge.StepSummary lastSummary =
        new NativeSimBridge.StepSummary(NativeSimBridge.ABI_VERSION, NativeSimBridge.STATUS_INVALID_WORLD, 0, 0, 0, 0, 0, 0, 0L);

    private final List<NeutronSimEventsPayload.AudioCueDto> tickAudioStaging = new ArrayList<>(48);
    private final List<NeutronSimEventsPayload.VfxCueDto> tickVfxStaging = new ArrayList<>(64);
    private final List<NativeSimBridge.SimEvent> lastTickEvents = new ArrayList<>(64);

    public record DrydockHoloState(float progressFrac, int empireStyle) {}

    private final Map<BlockKey, Integer> shieldProjectorModes = createBoundedLruMap(MAX_TRACKED_BLOCKS);
    private final Map<BlockKey, Boolean> turbineValveStates = createBoundedLruMap(MAX_TRACKED_BLOCKS);
    private final Map<BlockKey, DrydockHoloState> drydockHoloZones =
        createBoundedLruMap(NeutronBattleSnapshotPayload.MAX_DRYDOCK_HOLOS);
    private final Map<UUID, Long> playerLastInteractTick = new HashMap<>();

    private NeutronSimManager() {}

    public static NeutronSimManager getInstance() {
        return INSTANCE;
    }

    private static <V> Map<BlockKey, V> createBoundedLruMap(int maxEntries) {
        return new LinkedHashMap<>(Math.min(64, maxEntries), 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<BlockKey, V> eldest) {
                return size() > maxEntries;
            }
        };
    }

    public SubLevelAdapter subLevelAdapter() {
        return subLevelAdapter;
    }

    public void setSubLevelAdapter(SubLevelAdapter adapter) {
        if (adapter != null) {
            this.subLevelAdapter = adapter;
        }
    }

    public boolean isRunning() {
        return bridge != null;
    }

    public long currentTick() {
        return serverTickCounter;
    }

    public long totalSimSteps() {
        return simStepCounter;
    }

    public int nextTag() {
        int t = nextCommandTag++;
        if (nextCommandTag <= 0) {
            nextCommandTag = 1;
        }
        return t;
    }

    public NativeSimBridge.StepSummary lastSummary() {
        return lastSummary;
    }

    public long totalDroppedCosmeticPackets() {
        return totalShedCues;
    }

    /**
     * Server-side per-player interaction rate limiter preventing right-click spam from flooding
     * the sim bridge or client audio channels (D-004, D-008).
     */
    public boolean allowPlayerInteraction(UUID playerId, int cooldownTicks) {
        if (playerId == null || cooldownTicks <= 0) {
            return true;
        }
        Long last = playerLastInteractTick.get(playerId);
        if (last != null && (serverTickCounter - last) < cooldownTicks) {
            return false;
        }
        playerLastInteractTick.put(playerId, serverTickCounter);
        return true;
    }

    public int cycleShieldType(ResourceKey<Level> dimension, long subLevelId, BlockPos pos) {
        BlockKey key = new BlockKey(dimension, subLevelId, pos);
        int next = (shieldProjectorModes.getOrDefault(key, 0) + 1) % 5;
        shieldProjectorModes.put(key, next);
        return next;
    }

    public void registerShieldProjector(ResourceKey<Level> dimension, long subLevelId, BlockPos pos, int shieldType) {
        int clamped = Math.max(0, Math.min(4, shieldType));
        shieldProjectorModes.put(new BlockKey(dimension, subLevelId, pos), clamped);
    }

    public void removeShieldProjector(ResourceKey<Level> dimension, long subLevelId, BlockPos pos) {
        shieldProjectorModes.remove(new BlockKey(dimension, subLevelId, pos));
    }

    public void registerDrydockHolo(
        ResourceKey<Level> dimension,
        long subLevelId,
        BlockPos pos,
        float progressFrac,
        int empireStyle
    ) {
        float clampedProg = Float.isFinite(progressFrac) ? Math.max(0.0f, Math.min(1.0f, progressFrac)) : 0.0f;
        int clampedEmp = Math.max(0, Math.min(3, empireStyle));
        drydockHoloZones.put(new BlockKey(dimension, subLevelId, pos), new DrydockHoloState(clampedProg, clampedEmp));
    }

    public void removeDrydockHolo(ResourceKey<Level> dimension, long subLevelId, BlockPos pos) {
        drydockHoloZones.remove(new BlockKey(dimension, subLevelId, pos));
    }

    public boolean toggleValveClosed(ResourceKey<Level> dimension, long subLevelId, BlockPos pos) {
        BlockKey key = new BlockKey(dimension, subLevelId, pos);
        boolean next = !turbineValveStates.getOrDefault(key, false);
        turbineValveStates.put(key, next);
        return next;
    }

    public boolean removeTurbineValve(ResourceKey<Level> dimension, long subLevelId, BlockPos pos) {
        BlockKey key = new BlockKey(dimension, subLevelId, pos);
        turbineValveStates.remove(key);
        return drydockHoloZones.remove(key) != null;
    }

    public int ensureCanonicalShipRegistered(long subLevelId, int empireStyle) {
        if (bridge == null) {
            return -1;
        }
        if (registeredCanonicalShips == 0) {
            bridge.queueRegisterCanonicalShip(nextTag(), subLevelId, empireStyle);
            registeredCanonicalShips = 1;
        }
        return 0;
    }

    public void onServerStarted(ServerStartedEvent event) {
        closeInternal();
        MinecraftServer server = event.getServer();
        ServerLevel overworld = server.overworld();
        this.savedData = NeutronWorldSavedData.getOrCreate(overworld);

        try {
            this.bridge = new NativeSimBridge(INPUT_BUFFER_BYTES, OUTPUT_BUFFER_BYTES);
            String existingToml = savedData.snapshotToml();
            if (existingToml != null && !existingToml.isEmpty()) {
                int status = bridge.importWorldSnapshot(existingToml);
                if (status == NativeSimBridge.STATUS_OK) {
                    NeutronMod.LOGGER.info(
                        "Restored Stormkeel Rust macro-world snapshot ({} UTF-8 bytes, ABI v{})",
                        savedData.snapshotByteLength(),
                        NativeSimBridge.ABI_VERSION
                    );
                } else {
                    NeutronMod.LOGGER.warn(
                        "Stored Neutron snapshot returned status {}; starting fresh canonical world",
                        status
                    );
                }
            } else {
                NeutronMod.LOGGER.info(
                    "Initialized fresh Stormkeel Rust SIMD world (ABI v{})",
                    NativeSimBridge.ABI_VERSION
                );
            }
            // Register default canonical flagship graph slot 0 for immediate drydock/damage testing.
            ensureCanonicalShipRegistered(1L, 0);
        } catch (Throwable t) {
            NeutronMod.LOGGER.error(
                "Failed to initialize Stormkeel Rust native sim bridge; running in degraded no-sim mode",
                t
            );
            closeInternal();
        }
    }

    public void onServerTickPost(ServerTickEvent.Post event) {
        serverTickCounter++;
        remainingTickBytes = DEFAULT_PLAYER_BYTES_PER_TICK;
        if (bridge == null) {
            return;
        }
        MinecraftServer server = event.getServer();

        if (serverTickCounter % BUBBLE_UPDATE_INTERVAL_TICKS == 0) {
            // Strictly scope Overworld macro-world bubble hydration to Overworld players (no Nether/End bleed).
            for (ServerPlayer player : server.overworld().players()) {
                bridge.queuePlayerBubblePos(
                    nextTag(),
                    (float) player.getX(),
                    (float) player.getY(),
                    (float) player.getZ(),
                    BUBBLE_HYDRATE_RADIUS,
                    BUBBLE_DEHYDRATE_RADIUS
                );
            }
        }

        stepAndDispatch(server.overworld(), FIXED_TICK_DT, 0);

        if (serverTickCounter % SNAPSHOT_FLUSH_INTERVAL_TICKS == 0 && savedData != null) {
            flushSnapshotSafe();
        }
    }

    public void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            sendDimensionSnapshotToPlayer(player);
        }
    }

    public void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            sendDimensionSnapshotToPlayer(player);
        }
    }

    public void broadcastDimensionSnapshot(ServerLevel level) {
        if (level == null || level.players().isEmpty()) {
            return;
        }
        NeutronBattleSnapshotPayload snap = buildDimensionSnapshot(level.dimension());
        for (ServerPlayer player : level.players()) {
            PacketDistributor.sendToPlayer(player, snap);
        }
    }

    public void sendDimensionSnapshotToPlayer(ServerPlayer player) {
        if (player == null) {
            return;
        }
        NeutronBattleSnapshotPayload snap = buildDimensionSnapshot(player.level().dimension());
        PacketDistributor.sendToPlayer(player, snap);
    }

    public NeutronBattleSnapshotPayload buildDimensionSnapshot(ResourceKey<Level> dimension) {
        List<NeutronBattleSnapshotPayload.ShieldDomeDto> domes = new ArrayList<>();
        for (Map.Entry<BlockKey, Integer> entry : shieldProjectorModes.entrySet()) {
            BlockKey key = entry.getKey();
            if (!key.dimension().equals(dimension)) {
                continue;
            }
            if (domes.size() >= NeutronBattleSnapshotPayload.MAX_SHIELD_DOMES) {
                break;
            }
            BlockPos p = key.pos();
            domes.add(new NeutronBattleSnapshotPayload.ShieldDomeDto(
                key.subLevelId(),
                p.getX() + 0.5f,
                p.getY() + 0.5f,
                p.getZ() + 0.5f,
                7.5f,
                entry.getValue(),
                1.0f
            ));
        }
        List<NeutronBattleSnapshotPayload.DrydockHoloDto> holos = new ArrayList<>();
        for (Map.Entry<BlockKey, DrydockHoloState> entry : drydockHoloZones.entrySet()) {
            BlockKey key = entry.getKey();
            if (!key.dimension().equals(dimension)) {
                continue;
            }
            if (holos.size() >= NeutronBattleSnapshotPayload.MAX_DRYDOCK_HOLOS) {
                break;
            }
            BlockPos p = key.pos();
            DrydockHoloState st = entry.getValue();
            holos.add(new NeutronBattleSnapshotPayload.DrydockHoloDto(
                key.subLevelId(),
                p.getX() + 0.5f,
                p.getY() + 0.5f,
                p.getZ() + 0.5f,
                st.progressFrac(),
                st.empireStyle()
            ));
        }
        return new NeutronBattleSnapshotPayload(serverTickCounter, true, domes, holos);
    }

    public int trackedShieldCount() {
        return shieldProjectorModes.size();
    }

    public int trackedValveCount() {
        return turbineValveStates.size();
    }

    public int trackedDrydockCount() {
        return drydockHoloZones.size();
    }

    public void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() != null) {
            playerLastInteractTick.remove(event.getEntity().getUUID());
        }
    }

    public void onServerStopping(ServerStoppingEvent event) {
        if (bridge != null && savedData != null) {
            flushSnapshotSafe();
        }
        closeInternal();
    }

    /**
     * Execute a server-thread synchronous command batch immediately (used by `/neutron` commands
     * and diegetic blocks/items) with `FLAG_COMMANDS_ONLY` so global physics time is NOT accelerated,
     * broadcasting any emitted VFX/Audio cues ONLY to players in `targetLevel` within the shared
     * per-tick byte budget.
     */
    public List<NativeSimBridge.SimEvent> executeCommandBatch(
        ServerLevel targetLevel,
        java.util.function.Consumer<NativeSimBridge> commandWriter
    ) {
        if (bridge == null || targetLevel == null) {
            return List.of();
        }
        commandWriter.accept(bridge);
        stepAndDispatch(targetLevel, 0.0f, NativeSimBridge.FLAG_COMMANDS_ONLY);
        return List.copyOf(lastTickEvents);
    }

    private void stepAndDispatch(ServerLevel targetLevel, float dtSeconds, int flags) {
        simStepCounter++;
        lastSummary = bridge.stepTick(serverTickCounter, dtSeconds, flags);
        lastTickEvents.clear();
        tickAudioStaging.clear();
        tickVfxStaging.clear();

        int evCount = bridge.lastEventCount();
        for (int i = 0; i < evCount; i++) {
            NativeSimBridge.SimEvent ev = bridge.readEvent(i);
            lastTickEvents.add(ev);
            if (ev.opcode() == NativeSimBridge.EVT_AUDIO_EMIT) {
                tickAudioStaging.add(new NeutronSimEventsPayload.AudioCueDto(
                    ev.audioSoundId(),
                    ev.audioPriority(),
                    ev.audioEmpireStyle(),
                    ev.primaryU64(),
                    ev.posX(),
                    ev.posY(),
                    ev.posZ(),
                    ev.audioGain(),
                    ev.audioPitch(),
                    ev.audioMuffle(),
                    ev.audioDelayTicks()
                ));
            } else if (ev.opcode() == NativeSimBridge.EVT_VFX_EMIT) {
                tickVfxStaging.add(new NeutronSimEventsPayload.VfxCueDto(
                    ev.vfxKind(),
                    ev.vfxEmpireStyle(),
                    ev.primaryU64(),
                    ev.posX(),
                    ev.posY(),
                    ev.posZ(),
                    ev.vfxIntensity()
                ));
            }
        }

        if (tickAudioStaging.isEmpty() && tickVfxStaging.isEmpty()) {
            return;
        }

        // Strictly scope broadcasts to players in the originating dimension (no cross-dimension bleed).
        List<ServerPlayer> players = targetLevel.players();
        if (players.isEmpty()) {
            return;
        }

        BudgetedBatch batch = buildBudgetedBatch(remainingTickBytes, serverTickCounter, tickAudioStaging, tickVfxStaging);
        if (batch.shedCount() > 0) {
            totalShedCues += (long) batch.shedCount() * players.size();
        }
        NeutronSimEventsPayload payload = batch.payload();
        if (!payload.audioCues().isEmpty() || !payload.vfxCues().isEmpty()) {
            remainingTickBytes = Math.max(0, remainingTickBytes - payload.estimatedWireBytes());
            for (ServerPlayer player : players) {
                PacketDistributor.sendToPlayer(player, payload);
            }
        }
    }

    /**
     * Zero-string-allocation 4-tier byte-budget packer (D-008):
     * - Deducts the 12-byte `NeutronSimEventsPayload` header up front.
     * - Strictly processes `P0_CRITICAL -> P1_GAMEPLAY -> P2_CORRECTION -> P3_COSMETIC`.
     * - Never drops any `P0_CRITICAL` cue (up to protocol max); sheds lower-tier cues cleanly.
     */
    public static BudgetedBatch buildBudgetedBatch(
        int maxBytesPerTick,
        long tick,
        List<NeutronSimEventsPayload.AudioCueDto> audioCues,
        List<NeutronSimEventsPayload.VfxCueDto> vfxCues
    ) {
        int aLimit = Math.min(audioCues.size(), NeutronSimEventsPayload.MAX_AUDIO_CUES_PER_PACKET);
        int vLimit = Math.min(vfxCues.size(), NeutronSimEventsPayload.MAX_VFX_CUES_PER_PACKET);
        int remaining = Math.max(0, maxBytesPerTick - PAYLOAD_HEADER_BYTES);

        List<NeutronSimEventsPayload.AudioCueDto> outAudio = new ArrayList<>(Math.min(aLimit, 16));
        List<NeutronSimEventsPayload.VfxCueDto> outVfx = new ArrayList<>(Math.min(vLimit, 16));
        int shed = (audioCues.size() - aLimit) + (vfxCues.size() - vLimit);

        for (NetworkBudgetManager.Priority prio : NetworkBudgetManager.Priority.values()) {
            boolean isCritical = (prio == NetworkBudgetManager.Priority.P0_CRITICAL);

            for (int i = 0; i < aLimit; i++) {
                NeutronSimEventsPayload.AudioCueDto a = audioCues.get(i);
                if (mapAudioPriority(a.priority()) != prio) {
                    continue;
                }
                if (isCritical || NeutronSimEventsPayload.AUDIO_CUE_WIRE_BYTES <= remaining) {
                    outAudio.add(a);
                    remaining = Math.max(0, remaining - NeutronSimEventsPayload.AUDIO_CUE_WIRE_BYTES);
                } else {
                    shed++;
                }
            }

            for (int i = 0; i < vLimit; i++) {
                NeutronSimEventsPayload.VfxCueDto v = vfxCues.get(i);
                if (mapVfxPriority(v.vfxKind()) != prio) {
                    continue;
                }
                if (isCritical || NeutronSimEventsPayload.VFX_CUE_WIRE_BYTES <= remaining) {
                    outVfx.add(v);
                    remaining = Math.max(0, remaining - NeutronSimEventsPayload.VFX_CUE_WIRE_BYTES);
                } else {
                    shed++;
                }
            }
        }

        return new BudgetedBatch(new NeutronSimEventsPayload(tick, outAudio, outVfx), shed);
    }

    private static NetworkBudgetManager.Priority mapAudioPriority(int audioPrio) {
        return switch (audioPrio) {
            case NativeSimBridge.AUDIO_PRIORITY_P0_CRITICAL -> NetworkBudgetManager.Priority.P0_CRITICAL;
            case NativeSimBridge.AUDIO_PRIORITY_P1_COMBAT -> NetworkBudgetManager.Priority.P1_GAMEPLAY;
            case NativeSimBridge.AUDIO_PRIORITY_P2_SHIP_LOOP -> NetworkBudgetManager.Priority.P2_CORRECTION;
            default -> NetworkBudgetManager.Priority.P3_COSMETIC;
        };
    }

    private static NetworkBudgetManager.Priority mapVfxPriority(int vfxKind) {
        return switch (vfxKind) {
            case NativeSimBridge.VFX_ERA_COUNTER_BLAST,
                 NativeSimBridge.VFX_EMP_SPARK,
                 NativeSimBridge.VFX_FLAK_AIRBURST,
                 NativeSimBridge.VFX_CARRIER_LAUNCH -> NetworkBudgetManager.Priority.P1_GAMEPLAY;
            case NativeSimBridge.VFX_RICOCHET_SPARKS,
                 NativeSimBridge.VFX_WELDING_ARC,
                 NativeSimBridge.VFX_BLOCK_MATERIALIZE -> NetworkBudgetManager.Priority.P2_CORRECTION;
            default -> NetworkBudgetManager.Priority.P3_COSMETIC;
        };
    }

    private void flushSnapshotSafe() {
        try {
            String snap = bridge.exportWorldSnapshot();
            savedData.updateSnapshot(snap);
        } catch (Throwable t) {
            NeutronMod.LOGGER.error("Failed to export Stormkeel macro-world snapshot", t);
        }
    }

    private void closeInternal() {
        if (bridge != null) {
            try {
                bridge.close();
            } catch (Throwable t) {
                NeutronMod.LOGGER.warn("Error closing NativeSimBridge", t);
            }
            bridge = null;
        }
        savedData = null;
        serverTickCounter = 0L;
        simStepCounter = 0L;
        remainingTickBytes = DEFAULT_PLAYER_BYTES_PER_TICK;
        registeredCanonicalShips = 0;
        totalShedCues = 0L;
        tickAudioStaging.clear();
        tickVfxStaging.clear();
        lastTickEvents.clear();
        shieldProjectorModes.clear();
        turbineValveStates.clear();
        drydockHoloZones.clear();
        playerLastInteractTick.clear();
    }
}
