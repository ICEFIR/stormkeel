package dev.projectneutron.neutron.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.projectneutron.neutron.block.Turbines;
import dev.projectneutron.neutron.lab.NeutronLabService;
import dev.projectneutron.neutron.lab.PremadeShipBlueprints;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.List;

/**
 * Live `/neutron` server command tree calling directly into the Rust SIMD `NativeSimBridge`.
 *
 * Subcommands:
 * - `/neutron status`
 * - `/neutron trade <cityIdx> <commodityIdx> <qty> <isSell>`
 * - `/neutron drydock <shipIdx> <budget>`
 * - `/neutron armor-test <materialId> <damageKind> <angleDeg> <caliberMm> <penetration> <damage> [plate] [era]`
 * - `/neutron fire-control <targetDist> <targetSpeedX> <muzzleVel> [highArc]`
 * - `/neutron torpedo <torpedoId> <ciwsDamage> <ciwsPen>`
 * - `/neutron carrier <craftKind> <craftCount> <targetDist>`
 * - `/neutron aa-test <craftKind> <craftCount> <aaKind> <rangeM> <ecm>`
 * - `/neutron stress <hours>`
 */
public final class NeutronCommands {
    private NeutronCommands() {}

    public static void onRegisterCommands(RegisterCommandsEvent event) {
        register(event.getDispatcher());
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(
            Commands.literal("neutron")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("status").executes(ctx -> cmdStatus(ctx.getSource())))
                .then(Commands.literal("lab").executes(ctx -> cmdOpenLab(ctx.getSource())))
                .then(Commands.literal("spawn")
                    .then(Commands.argument("preset", StringArgumentType.word())
                        .executes(ctx -> cmdSpawnShip(
                            ctx.getSource(),
                            StringArgumentType.getString(ctx, "preset"),
                            0
                        ))
                        .then(Commands.argument("empireStyle", IntegerArgumentType.integer(0, 2))
                            .executes(ctx -> cmdSpawnShip(
                                ctx.getSource(),
                                StringArgumentType.getString(ctx, "preset"),
                                IntegerArgumentType.getInteger(ctx, "empireStyle")
                            )))))
                .then(Commands.literal("perf").executes(ctx -> cmdPerf(ctx.getSource())))
                .then(Commands.literal("lagcomp-test")
                    .then(Commands.argument("rewindTicks", IntegerArgumentType.integer(0, 20))
                        .executes(ctx -> cmdLagCompTest(
                            ctx.getSource(),
                            IntegerArgumentType.getInteger(ctx, "rewindTicks")
                        ))))
                .then(Commands.literal("trade")
                    .then(Commands.argument("cityIdx", IntegerArgumentType.integer(0, 15))
                        .then(Commands.argument("commodityIdx", IntegerArgumentType.integer(0, 9))
                            .then(Commands.argument("qty", IntegerArgumentType.integer(1, NativeSimBridge.MAX_TRADE_QTY))
                                .then(Commands.argument("isSell", BoolArgumentType.bool())
                                    .executes(ctx -> cmdTrade(
                                        ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "cityIdx"),
                                        IntegerArgumentType.getInteger(ctx, "commodityIdx"),
                                        IntegerArgumentType.getInteger(ctx, "qty"),
                                        BoolArgumentType.getBool(ctx, "isSell")
                                    )))))))
                .then(Commands.literal("drydock")
                    .then(Commands.argument("shipIdx", IntegerArgumentType.integer(0, NativeSimBridge.MAX_SHIPS - 1))
                        .then(Commands.argument("maxOps", IntegerArgumentType.integer(1, 32))
                            .executes(ctx -> cmdDrydock(
                                ctx.getSource(),
                                IntegerArgumentType.getInteger(ctx, "shipIdx"),
                                IntegerArgumentType.getInteger(ctx, "maxOps")
                            )))))
                .then(Commands.literal("armor-test")
                    .then(Commands.argument("materialId", IntegerArgumentType.integer(1, 6))
                        .then(Commands.argument("damageKind", IntegerArgumentType.integer(0, 5))
                            .then(Commands.argument("angleDeg", FloatArgumentType.floatArg(0.0f, 89.0f))
                                .then(Commands.argument("caliberMm", FloatArgumentType.floatArg(0.0f, 2000.0f))
                                    .then(Commands.argument("penetration", FloatArgumentType.floatArg(1.0f, 1000.0f))
                                        .then(Commands.argument("damage", FloatArgumentType.floatArg(1.0f, 50000.0f))
                                            .executes(ctx -> cmdArmorTest(
                                                ctx.getSource(),
                                                IntegerArgumentType.getInteger(ctx, "materialId"),
                                                IntegerArgumentType.getInteger(ctx, "damageKind"),
                                                FloatArgumentType.getFloat(ctx, "angleDeg"),
                                                FloatArgumentType.getFloat(ctx, "caliberMm"),
                                                FloatArgumentType.getFloat(ctx, "penetration"),
                                                FloatArgumentType.getFloat(ctx, "damage"),
                                                NativeSimBridge.PLATE_FULL,
                                                false
                                            ))
                                            .then(Commands.argument("plate", IntegerArgumentType.integer(0, 3))
                                                .then(Commands.argument("era", BoolArgumentType.bool())
                                                    .executes(ctx -> cmdArmorTest(
                                                        ctx.getSource(),
                                                        IntegerArgumentType.getInteger(ctx, "materialId"),
                                                        IntegerArgumentType.getInteger(ctx, "damageKind"),
                                                        FloatArgumentType.getFloat(ctx, "angleDeg"),
                                                        FloatArgumentType.getFloat(ctx, "caliberMm"),
                                                        FloatArgumentType.getFloat(ctx, "penetration"),
                                                        FloatArgumentType.getFloat(ctx, "damage"),
                                                        IntegerArgumentType.getInteger(ctx, "plate"),
                                                        BoolArgumentType.getBool(ctx, "era")
                                                    )))))))))))
                .then(Commands.literal("fire-control")
                    .then(Commands.argument("targetDist", FloatArgumentType.floatArg(10.0f, 2000.0f))
                        .then(Commands.argument("targetSpeedZ", FloatArgumentType.floatArg(-100.0f, 100.0f))
                            .then(Commands.argument("muzzleVel", FloatArgumentType.floatArg(20.0f, 800.0f))
                                .executes(ctx -> cmdFireControl(
                                    ctx.getSource(),
                                    FloatArgumentType.getFloat(ctx, "targetDist"),
                                    FloatArgumentType.getFloat(ctx, "targetSpeedZ"),
                                    FloatArgumentType.getFloat(ctx, "muzzleVel"),
                                    false
                                ))
                                .then(Commands.argument("highArc", BoolArgumentType.bool())
                                    .executes(ctx -> cmdFireControl(
                                        ctx.getSource(),
                                        FloatArgumentType.getFloat(ctx, "targetDist"),
                                        FloatArgumentType.getFloat(ctx, "targetSpeedZ"),
                                        FloatArgumentType.getFloat(ctx, "muzzleVel"),
                                        BoolArgumentType.getBool(ctx, "highArc")
                                    )))))))
                .then(Commands.literal("torpedo")
                    .then(Commands.argument("torpedoId", IntegerArgumentType.integer(1, 6))
                        .then(Commands.argument("ciwsDamage", FloatArgumentType.floatArg(0.0f, 5000.0f))
                            .then(Commands.argument("ciwsPen", FloatArgumentType.floatArg(1.0f, 500.0f))
                                .executes(ctx -> cmdTorpedo(
                                    ctx.getSource(),
                                    IntegerArgumentType.getInteger(ctx, "torpedoId"),
                                    FloatArgumentType.getFloat(ctx, "ciwsDamage"),
                                    FloatArgumentType.getFloat(ctx, "ciwsPen")
                                ))))))
                .then(Commands.literal("carrier")
                    .then(Commands.argument("craftKind", IntegerArgumentType.integer(1, 3))
                        .then(Commands.argument("craftCount", IntegerArgumentType.integer(1, 16))
                            .then(Commands.argument("targetDist", FloatArgumentType.floatArg(40.0f, 1200.0f))
                                .executes(ctx -> cmdCarrierLaunch(
                                    ctx.getSource(),
                                    IntegerArgumentType.getInteger(ctx, "craftKind"),
                                    IntegerArgumentType.getInteger(ctx, "craftCount"),
                                    FloatArgumentType.getFloat(ctx, "targetDist")
                                ))))))
                .then(Commands.literal("aa-test")
                    .then(Commands.argument("craftKind", IntegerArgumentType.integer(1, 3))
                        .then(Commands.argument("craftCount", IntegerArgumentType.integer(1, 32))
                            .then(Commands.argument("aaKind", IntegerArgumentType.integer(1, 8))
                                .then(Commands.argument("rangeM", FloatArgumentType.floatArg(10.0f, 700.0f))
                                    .then(Commands.argument("ecm", FloatArgumentType.floatArg(0.0f, 0.95f))
                                        .executes(ctx -> cmdAaTest(
                                            ctx.getSource(),
                                            IntegerArgumentType.getInteger(ctx, "craftKind"),
                                            IntegerArgumentType.getInteger(ctx, "craftCount"),
                                            IntegerArgumentType.getInteger(ctx, "aaKind"),
                                            FloatArgumentType.getFloat(ctx, "rangeM"),
                                            FloatArgumentType.getFloat(ctx, "ecm")
                                        ))))))))
                .then(Commands.literal("stress")
                    .then(Commands.argument("hours", IntegerArgumentType.integer(1, 24))
                        .executes(ctx -> cmdStress(
                            ctx.getSource(),
                            IntegerArgumentType.getInteger(ctx, "hours")
                        ))))
        );
    }

    private static int cmdStatus(CommandSourceStack src) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.isRunning()) {
            src.sendFailure(Component.literal("[Neutron] Native Rust SIMD bridge is offline."));
            return 0;
        }
        NativeSimBridge.StepSummary s = mgr.lastSummary();
        src.sendSuccess(
            () -> Component.literal(String.format(
                "[Neutron] ABI v%d | tick=%d | step=%dus | missiles=%d shields=%d fluids=%d | hash=0x%016x | shed=%d",
                s.abiVersion(),
                mgr.currentTick(),
                s.stepMicros(),
                s.activeMissiles(),
                s.activeShields(),
                s.activeFluidVessels(),
                s.stateHash(),
                mgr.totalDroppedCosmeticPackets()
            )),
            false
        );
        return 1;
    }

    private static int cmdOpenLab(CommandSourceStack src) {
        if (!(src.getEntity() instanceof ServerPlayer player)) {
            src.sendFailure(Component.literal("[Neutron Lab] /neutron lab must be run by an in-game player."));
            return 0;
        }
        NeutronLabService.sendOpenLabScreen(player);
        return 1;
    }

    private static int cmdSpawnShip(CommandSourceStack src, String presetId, int empireStyle) {
        PremadeShipBlueprints.Preset preset = PremadeShipBlueprints.Preset.byId(presetId);
        if (preset == null) {
            src.sendFailure(Component.literal(
                "[Neutron Spawn] Unknown preset '" + presetId + "'. Valid: skiff, destroyer, cruiser, drydock."
            ));
            return 0;
        }
        Vec3 pos = src.getPosition();
        BlockPos anchor = BlockPos.containing(pos.x, pos.y + 2.0, pos.z + 14.0);
        ServerPlayer actor = null;
        if (src.getEntity() instanceof ServerPlayer player) {
            actor = player;
            Vec3 look = player.getLookAngle();
            double horiz = Math.hypot(look.x, look.z);
            double dx = horiz > 1e-4 ? look.x / horiz : 0.0;
            double dz = horiz > 1e-4 ? look.z / horiz : 1.0;
            double extraNorthOffset = dz < -0.25 ? -(preset.lengthZ() + 4.0) : 0.0;
            anchor = BlockPos.containing(pos.x + dx * 14.0, pos.y + 2.0, pos.z + dz * 14.0 + extraNorthOffset);
        }
        PremadeShipBlueprints.SpawnResult r = PremadeShipBlueprints.spawn(
            src.getLevel(), anchor, preset, empireStyle, actor
        );
        if (!r.succeeded()) {
            src.sendFailure(Component.literal("[Neutron Spawn] Aborted: " + r.abortedReason()));
            return 0;
        }
        src.sendSuccess(
            () -> Component.literal(String.format(
                "[Neutron Spawn] Assembled %s at (%d, %d, %d) — %d blocks, %d shields, %d drydocks.",
                r.preset().displayName(),
                r.origin().getX(), r.origin().getY(), r.origin().getZ(),
                r.blocksPlaced(), r.shieldsRegistered(), r.drydocksRegistered()
            )),
            false
        );
        return 1;
    }

    private static int cmdPerf(CommandSourceStack src) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.isRunning()) {
            src.sendFailure(Component.literal("[Neutron Perf] Native Rust SIMD bridge is offline."));
            return 0;
        }
        NativeSimBridge.StepSummary s = mgr.lastSummary();
        src.sendSuccess(
            () -> Component.literal(String.format(
                "[Neutron Perf] ABI v%d | serverTick=%d simSteps=%d | lastStep=%dus | shieldsTracked=%d turbinesTracked=%d | blastsAtShields=%d shields=%dus (longest blast %dus) | shedCues=%d | nanSanitized=%d",
                s.abiVersion(),
                mgr.currentTick(),
                mgr.totalSimSteps(),
                s.stepMicros(),
                mgr.trackedShieldCount(),
                Turbines.count(),
                mgr.lastBlasts(),
                mgr.lastShieldMicros(),
                mgr.lastLongestBlastMicros(),
                mgr.totalDroppedCosmeticPackets(),
                s.nanSanitizedCount()
            )),
            false
        );
        return 1;
    }

    private static SubLevelAdapter.Anchor anchorOf(CommandSourceStack src) {
        return SubLevelAdapter.anchorOf(src.getLevel(), BlockPos.containing(src.getPosition()));
    }

    private static int cmdLagCompTest(CommandSourceStack src, int rewindTicks) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.isRunning()) {
            src.sendFailure(Component.literal("[Neutron LagComp] Native bridge offline."));
            return 0;
        }
        int tag = mgr.nextTag();
        List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(
            src.getLevel(),
            anchorOf(src),
            b -> {
                b.queueRecordShipPose(mgr.nextTag(), 0, 0.0f, 120.0f, 50.0f, 6.0f);
                b.queueLagCompRaycast(tag, 0, rewindTicks, 0.0f, 120.0f, 0.0f, 0.0f, 0.0f, 200.0f);
            }
        );
        for (NativeSimBridge.SimEvent ev : events) {
            if (ev.opcode() == NativeSimBridge.EVT_LAG_COMP_HIT_RESULT && ev.tagOrBloc() == tag) {
                src.sendSuccess(
                    () -> Component.literal(String.format(
                        "[Neutron LagComp] reqRewind=%dt clamped=%dt | hit=%s dist=%.1fm angle=%.1fdeg local=(%.1f,%.1f,%.1f)",
                        rewindTicks, ev.lagCompClampedRewindTicks(), ev.lagCompHit(),
                        ev.lagCompHitDistance(), ev.lagCompImpactAngleDeg(),
                        ev.lagCompShipLocalX(), ev.lagCompShipLocalY(), ev.lagCompShipLocalZ()
                    )),
                    false
                );
                return 1;
            }
        }
        src.sendFailure(Component.literal("[Neutron LagComp] No lag-comp hit result returned."));
        return 0;
    }

    private static int cmdTrade(CommandSourceStack src, int cityIdx, int commodityIdx, int qty, boolean isSell) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.isRunning()) {
            src.sendFailure(Component.literal("[Neutron] Native bridge offline."));
            return 0;
        }
        int tag = mgr.nextTag();
        List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(
            src.getLevel(),
            anchorOf(src),
            b -> b.queueMarketTrade(tag, cityIdx, commodityIdx, qty, 25, isSell)
        );
        for (NativeSimBridge.SimEvent ev : events) {
            if (ev.opcode() == NativeSimBridge.EVT_MARKET_TRADE_RESULT && ev.tagOrBloc() == tag) {
                src.sendSuccess(
                    () -> Component.literal(String.format(
                        "[Neutron Trade] city=%d commodity=%d qty=%d (%s) -> accepted=%s credits=%d stockLeft=%d",
                        cityIdx, commodityIdx, qty, isSell ? "SELL" : "BUY",
                        ev.accepted(), ev.primaryU64(), ev.remainingStock()
                    )),
                    false
                );
                return ev.accepted() ? 1 : 0;
            }
        }
        src.sendFailure(Component.literal("[Neutron Trade] No trade event returned (invalid city/commodity index)."));
        return 0;
    }

    private static int cmdDrydock(CommandSourceStack src, int shipIdx, int maxOps) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.isRunning()) {
            src.sendFailure(Component.literal("[Neutron] Native bridge offline."));
            return 0;
        }
        int tag = mgr.nextTag();
        List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(
            src.getLevel(),
            anchorOf(src),
            b -> b.queueDrydockRepairStep(tag, shipIdx, maxOps)
        );
        for (NativeSimBridge.SimEvent ev : events) {
            if (ev.opcode() == NativeSimBridge.EVT_DRYDOCK_PROGRESS && ev.tagOrBloc() == tag) {
                src.sendSuccess(
                    () -> Component.literal(String.format(
                        "[Neutron Drydock] ship=%d repaired=%.1f%% nodesRepaired=%d edgesReconnected=%d complete=%s",
                        shipIdx, ev.repairProgress() * 100.0f, ev.a(), ev.b(),
                        ev.repairCompleted()
                    )),
                    false
                );
                return 1;
            }
        }
        src.sendFailure(Component.literal("[Neutron Drydock] No drydock response for shipIdx=" + shipIdx));
        return 0;
    }

    private static int cmdArmorTest(
        CommandSourceStack src,
        int materialId,
        int damageKind,
        float angleDeg,
        float caliberMm,
        float penetration,
        float damage,
        int plate,
        boolean era
    ) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.isRunning()) {
            src.sendFailure(Component.literal("[Neutron] Native bridge offline."));
            return 0;
        }
        int tag = mgr.nextTag();
        List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(
            src.getLevel(),
            anchorOf(src),
            b -> b.queueEvalArmorPlateImpact(
                tag, materialId, damageKind, 0, plate, 15, era, false, false,
                angleDeg, caliberMm, penetration, damage, NativeSimBridge.NO_SHIP
            )
        );
        for (NativeSimBridge.SimEvent ev : events) {
            if (ev.opcode() == NativeSimBridge.EVT_ARMOR_IMPACT_RESULT && ev.tagOrBloc() == tag) {
                src.sendSuccess(
                    () -> Component.literal(String.format(
                        "[Neutron Armor] outcome=%d effMm=%.1f hullDmg=%.1f penDmg=%.1f spall=%.1f eraTriggered=%s durLoss=%d",
                        ev.armorOutcome(), ev.armorEffectiveThicknessMm(), ev.armorHullDamage(),
                        ev.armorPenetratingDamage(), ev.armorSpallDamage(), ev.armorEraTriggered(),
                        ev.armorDurabilityLoss()
                    )),
                    false
                );
                return 1;
            }
        }
        src.sendFailure(Component.literal("[Neutron Armor] No impact result returned."));
        return 0;
    }

    private static int cmdFireControl(
        CommandSourceStack src,
        float targetDist,
        float targetSpeedZ,
        float muzzleVel,
        boolean highArc
    ) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.isRunning()) {
            src.sendFailure(Component.literal("[Neutron] Native bridge offline."));
            return 0;
        }
        int tag = mgr.nextTag();
        List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(
            src.getLevel(),
            anchorOf(src),
            b -> b.queueSolveFireControl(
                tag, targetDist, 0.0f, 0.0f, 0.0f, 0.0f, targetSpeedZ, muzzleVel, 9.81f, highArc
            )
        );
        for (NativeSimBridge.SimEvent ev : events) {
            if (ev.opcode() == NativeSimBridge.EVT_FIRE_CONTROL_SOLUTION && ev.tagOrBloc() == tag) {
                if (!ev.fireControlSolvable()) {
                    src.sendFailure(Component.literal("[Neutron FireControl] Target out of ballistic envelope."));
                    return 0;
                }
                src.sendSuccess(
                    () -> Component.literal(String.format(
                        "[Neutron FireControl] %s yaw=%.2fdeg pitch=%.2fdeg flightTime=%.2fs",
                        highArc ? "HIGH-ARC" : "DIRECT",
                        Math.toDegrees(ev.fireControlYawRad()),
                        Math.toDegrees(ev.fireControlPitchRad()),
                        ev.fireControlFlightTimeSec()
                    )),
                    false
                );
                return 1;
            }
        }
        src.sendFailure(Component.literal("[Neutron FireControl] No ballistic solution returned."));
        return 0;
    }

    private static int cmdTorpedo(CommandSourceStack src, int torpedoId, float ciwsDamage, float ciwsPen) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.isRunning()) {
            src.sendFailure(Component.literal("[Neutron] Native bridge offline."));
            return 0;
        }
        int tag = mgr.nextTag();
        // Use nominal full HP by passing a high cap (Rust clamps to spec.armor_hp).
        List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(
            src.getLevel(),
            anchorOf(src),
            b -> b.queueEvalTorpedoIntercept(tag, torpedoId, 5000.0f, ciwsDamage, ciwsPen, 12.0f, NativeSimBridge.NO_SHIP)
        );
        for (NativeSimBridge.SimEvent ev : events) {
            if (ev.opcode() == NativeSimBridge.EVT_TORPEDO_STATUS && ev.tagOrBloc() == tag) {
                src.sendSuccess(
                    () -> Component.literal(String.format(
                        "[Neutron Torpedo] id=%d status=%d remHp=%.1f payload=%.1f shieldDrain=%.1f burrow=%d troops=%d",
                        ev.torpedoId(), ev.torpedoStatus(), ev.torpedoRemainingHp(), ev.torpedoPayloadDamage(),
                        ev.torpedoShieldDrainAura(), ev.torpedoBurrowBlocks(), ev.torpedoBoardingTroops()
                    )),
                    false
                );
                return 1;
            }
        }
        src.sendFailure(Component.literal("[Neutron Torpedo] No torpedo status returned."));
        return 0;
    }

    private static int cmdCarrierLaunch(CommandSourceStack src, int craftKind, int craftCount, float targetDist) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.isRunning()) {
            src.sendFailure(Component.literal("[Neutron] Native bridge offline."));
            return 0;
        }
        int tag = mgr.nextTag();
        List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(
            src.getLevel(),
            anchorOf(src),
            b -> b.queueLaunchStrikeWing(tag, craftKind, 0, craftCount, NativeSimBridge.NO_SHIP, targetDist, 0.0f, 0.0f)
        );
        for (NativeSimBridge.SimEvent ev : events) {
            if (ev.opcode() == NativeSimBridge.EVT_STRIKE_WING_STATUS
                && ev.tagOrBloc() == tag
                && ev.strikeWingPhase() == NativeSimBridge.STRIKE_PHASE_OUTBOUND) {
                src.sendSuccess(
                    () -> Component.literal(String.format(
                        "[Neutron Carrier] Launched wing slot=%d kind=%d craft=%d -> target=%.0fm (SoA zero-GC)",
                        ev.strikeWingSlot(), ev.strikeWingKind(), ev.strikeWingCraftAlive(), targetDist
                    )),
                    false
                );
                return 1;
            }
        }
        src.sendFailure(Component.literal("[Neutron Carrier] Squadron bank full or invalid craftKind."));
        return 0;
    }

    private static int cmdAaTest(
        CommandSourceStack src,
        int craftKind,
        int craftCount,
        int aaKind,
        float rangeM,
        float ecm
    ) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.isRunning()) {
            src.sendFailure(Component.literal("[Neutron] Native bridge offline."));
            return 0;
        }
        int tag = mgr.nextTag();
        List<NativeSimBridge.SimEvent> events = mgr.executeCommandBatch(
            src.getLevel(),
            anchorOf(src),
            b -> b.queueEvalAaEngagement(tag, craftKind, aaKind, craftCount, rangeM, 5.0f, ecm, 450.0f, NativeSimBridge.NO_SHIP)
        );
        for (NativeSimBridge.SimEvent ev : events) {
            if (ev.opcode() == NativeSimBridge.EVT_AA_ENGAGEMENT_RESULT && ev.tagOrBloc() == tag) {
                src.sendSuccess(
                    () -> Component.literal(String.format(
                        "[Neutron AA] destroyed=%d/%d surviving=%d payloadFrac=%.0f%% radarLock=%.2f flakBurst=%s",
                        ev.aaCraftDestroyed(), craftCount, ev.aaCraftSurviving(),
                        ev.aaPayloadDeliveredFrac() * 100.0f, ev.aaRadarLockQuality(), ev.aaFlakBurstTriggered()
                    )),
                    false
                );
                return 1;
            }
        }
        src.sendFailure(Component.literal("[Neutron AA] No AA engagement result returned."));
        return 0;
    }

    private static int cmdStress(CommandSourceStack src, int hours) {
        NeutronSimManager mgr = NeutronSimManager.getInstance();
        if (!mgr.isRunning()) {
            src.sendFailure(Component.literal("[Neutron] Native bridge offline."));
            return 0;
        }
        int tag = mgr.nextTag();
        mgr.executeCommandBatch(src.getLevel(), anchorOf(src), b -> b.queueStepMacroHours(tag, hours));
        NativeSimBridge.StepSummary s = mgr.lastSummary();
        src.sendSuccess(
            () -> Component.literal(String.format(
                "[Neutron Stress] Stepped %d macro hour(s) in %dus | hash=0x%016x",
                hours, s.stepMicros(), s.stateHash()
            )),
            false
        );
        return 1;
    }
}
