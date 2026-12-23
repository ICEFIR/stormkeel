package dev.projectneutron.neutron.lab;

import dev.projectneutron.neutron.block.Turbines;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.net.NeutronLabActionPayload;
import dev.projectneutron.neutron.net.NeutronOpenLabPayload;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;

/**
 * Server-authoritative executor for the in-game Dev/Creative Neutron Test Lab UI and
 * automated `GameTest` scenarios.
 *
 * All client packet requests are strictly authorized (`hasPermissions(2)`) and
 * rate-limited on the server before placing blocks or stepping the Rust SIMD bridge (D-004, D-008).
 */
public final class NeutronLabService {
    public static final int LAB_SPAWN_COOLDOWN_TICKS = 40;
    public static final int LAB_DEMO_COOLDOWN_TICKS = 10;

    public record LabActionResult(boolean success, String summary) {}

    private NeutronLabService() {}

    public static void sendOpenLabScreen(ServerPlayer player) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        NativeSimBridge.StepSummary s = mgr.lastSummary();
        PacketDistributor.sendToPlayer(
            player,
            new NeutronOpenLabPayload(
                s.abiVersion(),
                mgr.currentTick(),
                Math.max(0, s.stepMicros()),
                mgr.trackedShieldCount(),
                Turbines.drydocks()
            )
        );
    }

    public static void handlePlayerAction(ServerPlayer player, NeutronLabActionPayload payload) {
        // Strictly align with `/neutron` permission level 2 so non-op Creative players cannot bypass op gates.
        if (!player.hasPermissions(2)) {
            player.displayClientMessage(
                Component.literal("[Neutron Lab] Requires Operator permission (level 2)."),
                true
            );
            return;
        }
        boolean isSpawn = payload.actionId() <= NeutronLabActionPayload.ACTION_SPAWN_DRYDOCK;
        int cooldown = isSpawn ? LAB_SPAWN_COOLDOWN_TICKS : LAB_DEMO_COOLDOWN_TICKS;
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.allowPlayerInteraction(player.getUUID(), cooldown)) {
            return;
        }

        Vec3 look = player.getLookAngle();
        double horizLen = Math.hypot(look.x, look.z);
        double dirX = horizLen > 1e-4 ? look.x / horizLen : 0.0;
        double dirZ = horizLen > 1e-4 ? look.z / horizLen : 1.0;
        PremadeShipBlueprints.Preset preset = presetForAction(payload.actionId());
        double extraNorthOffset = (preset != null && dirZ < -0.25) ? -(preset.lengthZ() + 4.0) : 0.0;
        BlockPos anchor = BlockPos.containing(
            player.getX() + dirX * 14.0,
            player.getY() + 2.0,
            player.getZ() + dirZ * 14.0 + extraNorthOffset
        );

        LabActionResult res = executeAction(
            player.serverLevel(),
            anchor,
            payload.actionId(),
            payload.empireStyle(),
            player
        );
        player.displayClientMessage(Component.literal(res.summary()), false);
    }

    private static PremadeShipBlueprints.Preset presetForAction(int actionId) {
        return switch (actionId) {
            case NeutronLabActionPayload.ACTION_SPAWN_SKIFF -> PremadeShipBlueprints.Preset.GUNBOAT_SKIFF;
            case NeutronLabActionPayload.ACTION_SPAWN_DESTROYER -> PremadeShipBlueprints.Preset.AA_FLAK_DESTROYER;
            case NeutronLabActionPayload.ACTION_SPAWN_CRUISER -> PremadeShipBlueprints.Preset.BEAM_CRUISER;
            case NeutronLabActionPayload.ACTION_SPAWN_DRYDOCK -> PremadeShipBlueprints.Preset.DRYDOCK_SLIPWAY;
            default -> null;
        };
    }

    public static LabActionResult executeAction(
        ServerLevel level,
        BlockPos anchor,
        int actionId,
        int empireStyle
    ) {
        return executeAction(level, anchor, actionId, empireStyle, null);
    }

    public static LabActionResult executeAction(
        ServerLevel level,
        BlockPos anchor,
        int actionId,
        int empireStyle,
        ServerPlayer actor
    ) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        int style = Math.max(0, Math.min(2, empireStyle));

        switch (actionId) {
            case NeutronLabActionPayload.ACTION_SPAWN_SKIFF -> {
                PremadeShipBlueprints.SpawnResult r = PremadeShipBlueprints.spawn(
                    level, anchor, PremadeShipBlueprints.Preset.GUNBOAT_SKIFF, style, actor
                );
                return new LabActionResult(r.succeeded(), formatSpawn(r));
            }
            case NeutronLabActionPayload.ACTION_SPAWN_DESTROYER -> {
                PremadeShipBlueprints.SpawnResult r = PremadeShipBlueprints.spawn(
                    level, anchor, PremadeShipBlueprints.Preset.AA_FLAK_DESTROYER, style, actor
                );
                return new LabActionResult(r.succeeded(), formatSpawn(r));
            }
            case NeutronLabActionPayload.ACTION_SPAWN_CRUISER -> {
                PremadeShipBlueprints.SpawnResult r = PremadeShipBlueprints.spawn(
                    level, anchor, PremadeShipBlueprints.Preset.BEAM_CRUISER, style, actor
                );
                return new LabActionResult(r.succeeded(), formatSpawn(r));
            }
            case NeutronLabActionPayload.ACTION_SPAWN_DRYDOCK -> {
                PremadeShipBlueprints.SpawnResult r = PremadeShipBlueprints.spawn(
                    level, anchor, PremadeShipBlueprints.Preset.DRYDOCK_SLIPWAY, style, actor
                );
                return new LabActionResult(r.succeeded(), formatSpawn(r));
            }
            default -> {
                if (!mgr.isRunning()) {
                    return new LabActionResult(false, "[Neutron Lab] Native Rust SIMD bridge is offline.");
                }
                return executeSimScenario(level, anchor, actionId, style, mgr);
            }
        }
    }

    private static LabActionResult executeSimScenario(
        ServerLevel level,
        BlockPos anchor,
        int actionId,
        int style,
        NeutronSimManager mgr
    ) {
        float ax = anchor.getX() + 0.5f;
        float ay = anchor.getY() + 2.0f;
        float az = anchor.getZ() + 0.5f;

        SubLevelAdapter.Anchor origin = SubLevelAdapter.anchorOf(level, anchor);

        return switch (actionId) {
            case NeutronLabActionPayload.ACTION_DEMO_SWARM_SALVO -> {
                List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(level, origin, b -> {
                    b.queueEmitAudioCue(
                        NativeSimBridge.SOUND_SWARM_MISSILE_LAUNCH,
                        NativeSimBridge.AUDIO_PRIORITY_P1_COMBAT,
                        style, SubLevelAdapter.MAIN_WORLD_SUBLEVEL_ID,
                        ax, ay, az, 1.15f, 1.0f, 0.0f, 0
                    );
                    b.queueSolveFireControl(
                        mgr.nextTag(), 180.0f, 12.0f, 45.0f, 0.0f, 0.0f, 18.0f, 220.0f, 9.81f, true
                    );
                    b.queueEmitAudioCue(
                        NativeSimBridge.SOUND_AA_FLAK_AIRBURST,
                        NativeSimBridge.AUDIO_PRIORITY_P1_COMBAT,
                        style, SubLevelAdapter.MAIN_WORLD_SUBLEVEL_ID,
                        ax + 12.0f, ay + 6.0f, az + 12.0f, 0.95f, 1.05f, 0.15f, 4
                    );
                });
                yield new LabActionResult(
                    true,
                    String.format("[Neutron Lab] Curving Salvo of 8 Missiles fired (%d sim events emitted).", events.size())
                );
            }
            case NeutronLabActionPayload.ACTION_DEMO_CARRIER_VS_AA -> {
                int launchTag = mgr.nextTag();
                int aaTag = mgr.nextTag();
                List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(level, origin, b -> {
                    b.queueLaunchStrikeWing(launchTag, NativeSimBridge.CRAFT_TORPEDO_BOMBER, style, 6, NativeSimBridge.NO_SHIP, 260.0f, 12.0f, 0.0f);
                    b.queueEvalAaEngagement(aaTag, NativeSimBridge.CRAFT_TORPEDO_BOMBER, NativeSimBridge.AA_FLAK_HEVT, 6, 180.0f, 5.0f, 0.15f, 450.0f, NativeSimBridge.NO_SHIP);
                });
                int destroyed = 0;
                int surviving = 6;
                for (NativeSimBridge.SimEvent ev : events) {
                    if (ev.opcode() == NativeSimBridge.EVT_AA_ENGAGEMENT_RESULT && ev.tagOrBloc() == aaTag) {
                        destroyed = ev.aaCraftDestroyed();
                        surviving = ev.aaCraftSurviving();
                    }
                }
                yield new LabActionResult(
                    true,
                    String.format("[Neutron Lab] Carrier 6x Torpedo Bombers vs Dual-Purpose Flak -> %d shot down, %d surviving.", destroyed, surviving)
                );
            }
            case NeutronLabActionPayload.ACTION_DEMO_PIPE_BREACH -> {
                mgr.ensureCanonicalShipRegistered(SubLevelAdapter.MAIN_WORLD_SUBLEVEL_ID, style);
                int hitTag = mgr.nextTag();
                List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(level, origin, b ->
                    b.queueShipLocalizedHit(hitTag, 0, 2.0f, 0.0f, 0.0f, 3.0f, 45.0f)
                );
                int leaks = 0;
                for (NativeSimBridge.SimEvent ev : events) {
                    if (ev.opcode() == NativeSimBridge.EVT_SHIP_DAMAGE_REPORT && ev.tagOrBloc() == hitTag) {
                        leaks = ev.activeLeaks();
                    }
                }
                yield new LabActionResult(
                    true,
                    String.format("[Neutron Lab] Localized Honey/Steam Pipe Breach on Ship #0 -> activeLeaks=%d (use Isolation Valve!).", leaks)
                );
            }
            case NeutronLabActionPayload.ACTION_DEMO_ISOLATION_VALVE -> {
                mgr.ensureCanonicalShipRegistered(SubLevelAdapter.MAIN_WORLD_SUBLEVEL_ID, style);
                int tag = mgr.nextTag();
                List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(level, origin, b ->
                    b.queueShipToggleValve(tag, 0, 1, true)
                );
                yield new LabActionResult(
                    true,
                    String.format("[Neutron Lab] Emergency Isolation Valve CLOSED on Ship #0 (%d events).", events.size())
                );
            }
            case NeutronLabActionPayload.ACTION_DEMO_DRYDOCK_REPAIR -> {
                mgr.ensureCanonicalShipRegistered(SubLevelAdapter.MAIN_WORLD_SUBLEVEL_ID, style);
                int tag = mgr.nextTag();
                List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(level, origin, b ->
                    b.queueDrydockRepairStep(tag, 0, 12)
                );
                float pct = 0.0f;
                boolean complete = false;
                for (NativeSimBridge.SimEvent ev : events) {
                    if (ev.opcode() == NativeSimBridge.EVT_DRYDOCK_PROGRESS && ev.tagOrBloc() == tag) {
                        pct = ev.repairProgress() * 100.0f;
                        complete = ev.repairCompleted();
                    }
                }
                // Do not leak orphaned air-anchored holos; drydock holos are owned by spawned slipways.
                yield new LabActionResult(
                    true,
                    String.format("[Neutron Lab] Drydock Blueprint Weld -> %.0f%% repaired (complete=%s).", pct, complete)
                );
            }
            case NeutronLabActionPayload.ACTION_DEMO_TORPEDO_CIWS -> {
                int tag = mgr.nextTag();
                List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(level, origin, b ->
                    b.queueEvalTorpedoIntercept(tag, NativeSimBridge.TORPEDO_GREAT_SIEGE_2000, 2000.0f, 450.0f, 40.0f, 18.0f, NativeSimBridge.NO_SHIP)
                );
                float remHp = 0.0f;
                float payloadDmg = 0.0f;
                for (NativeSimBridge.SimEvent ev : events) {
                    if (ev.opcode() == NativeSimBridge.EVT_TORPEDO_STATUS && ev.tagOrBloc() == tag) {
                        remHp = ev.torpedoRemainingHp();
                        payloadDmg = ev.torpedoPayloadDamage();
                    }
                }
                yield new LabActionResult(
                    true,
                    String.format("[Neutron Lab] 2000mm GREAT Torpedo vs CIWS -> remHp=%.0f payload=%.0f.", remHp, payloadDmg)
                );
            }
            case NeutronLabActionPayload.ACTION_DEMO_ARMOR_RANGE -> {
                int tag = mgr.nextTag();
                List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(level, origin, b ->
                    b.queueEvalArmorPlateImpact(
                        tag, NativeSimBridge.MATERIAL_SOLID_RUNIC_STEEL, NativeSimBridge.DMG_KINETIC_AP,
                        style, NativeSimBridge.PLATE_FULL, 15, true, true, false,
                        55.0f, 400.0f, 320.0f, 1800.0f, NativeSimBridge.NO_SHIP
                    )
                );
                float effMm = 0.0f;
                boolean era = false;
                float hullDmg = 0.0f;
                for (NativeSimBridge.SimEvent ev : events) {
                    if (ev.opcode() == NativeSimBridge.EVT_ARMOR_IMPACT_RESULT && ev.tagOrBloc() == tag) {
                        effMm = ev.armorEffectiveThicknessMm();
                        era = ev.armorEraTriggered();
                        hullDmg = ev.armorHullDamage();
                    }
                }
                yield new LabActionResult(
                    true,
                    String.format("[Neutron Lab] 400mm AP @ 55deg vs Dwarven Steel+ERA -> eff=%.0fmm era=%s hullDmg=%.0f.", effMm, era, hullDmg)
                );
            }
            case NeutronLabActionPayload.ACTION_DEMO_LAG_COMP -> {
                int rayTag = mgr.nextTag();
                List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(level, origin, b -> {
                    b.queueRecordShipPose(mgr.nextTag(), 0, 0.0f, 120.0f, 50.0f, 6.0f);
                    b.queueLagCompRaycast(rayTag, 0, 3, 0.0f, 120.0f, 0.0f, 0.0f, 0.0f, 200.0f);
                });
                boolean hit = false;
                int clamped = 0;
                float dist = 0.0f;
                for (NativeSimBridge.SimEvent ev : events) {
                    if (ev.opcode() == NativeSimBridge.EVT_LAG_COMP_HIT_RESULT && ev.tagOrBloc() == rayTag) {
                        hit = ev.lagCompHit();
                        clamped = ev.lagCompClampedRewindTicks();
                        dist = ev.lagCompHitDistance();
                    }
                }
                yield new LabActionResult(
                    true,
                    String.format("[Neutron Lab] Server Lag-Comp Raycast (150ms rewind=%dt) -> hit=%s dist=%.1fm.", clamped, hit, dist)
                );
            }
            default -> new LabActionResult(false, "[Neutron Lab] Unknown lab actionId=" + actionId);
        };
    }

    private static String formatSpawn(PremadeShipBlueprints.SpawnResult r) {
        if (!r.succeeded()) {
            return "[Neutron Lab] Spawn aborted: " + (r.abortedReason() != null ? r.abortedReason() : "no blocks placed");
        }
        return String.format(
            "[Neutron Lab] Spawned %s at (%d, %d, %d) — %d blocks, %d shield dome(s), %d drydock(s).",
            r.preset().displayName(),
            r.origin().getX(), r.origin().getY(), r.origin().getZ(),
            r.blocksPlaced(), r.shieldsRegistered(), r.drydocksRegistered()
        );
    }
}
