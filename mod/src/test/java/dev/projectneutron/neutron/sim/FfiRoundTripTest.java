package dev.projectneutron.neutron.sim;

import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.HashMap;
import dev.projectneutron.neutron.net.ShellFlight;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end Java <-> Rust JNI round-trip tests proving zero-copy direct ByteBuffer stepping,
 * batched macro/market/salvage/bubble commands, negative-input guards, overflow surfacing,
 * and atomic SavedData snapshot parity (D-002, D-014).
 */
class FfiRoundTripTest {
    @Test
    void stepsNativeRustWorldViaDirectByteBuffer() {
        try (NativeSimBridge bridge = new NativeSimBridge(4096, 4096)) {
            NativeSimBridge.StepSummary first = bridge.stepTick(1L, 0.05f, 0);
            NativeSimBridge.StepSummary second = bridge.stepTick(2L, 0.05f, 0);

            assertEquals(NativeSimBridge.ABI_VERSION, first.abiVersion());
            assertEquals(NativeSimBridge.STATUS_OK, first.statusCode());
            assertEquals(0, first.nanSanitizedCount());
            assertEquals(NativeSimBridge.STATUS_OK, second.statusCode());
            assertNotEquals(first.stateHash(), second.stateHash(), "advancing tick must advance state hash");
        }
    }

    @Test
    void rejectsInvalidSignedArgumentsAndMalformedSnapshots() {
        try (NativeSimBridge bridge = new NativeSimBridge(4096, 4096)) {
            assertFalse(bridge.queueStepMacroHours(1, -1));
            assertFalse(bridge.queueStepMacroHours(1, 0));
            assertFalse(bridge.queueMarketTrade(2, -1, 0, 5, 0, false));
            assertFalse(bridge.queueMarketTrade(2, 0, -1, 5, 0, false));
            assertFalse(bridge.queueMarketTrade(2, 0, 1, -5, 0, true));
            assertFalse(bridge.queueMarketTrade(2, 0, 1, NativeSimBridge.MAX_TRADE_QTY + 1, 0, true));
            assertFalse(bridge.queueEvalSalvage(3, -1L, 1.0f, true));

            NativeSimBridge.WorldState before = bridge.worldState();
            byte[] stored = bridge.exportWorldSnapshot();
            for (byte[] bad : new byte[][] {null, {}, "not a snapshot at all".getBytes(StandardCharsets.UTF_8), Arrays.copyOf(stored, stored.length / 2)}) {
                String why = assertThrows(IllegalStateException.class, () -> bridge.importWorldSnapshot(bad)).getMessage();
                assertFalse(why.isBlank());
            }
            assertEquals(before, bridge.worldState(), "a refused snapshot changes nothing");
        }
    }

    @Test
    void surfacesEventBufferOverflowExplicitly() {
        // Output buffer fits header (40B) + 1 event (32B) = 72B, while we queue 2 salvage events.
        try (NativeSimBridge bridge = new NativeSimBridge(4096, 72)) {
            assertTrue(bridge.queueEvalSalvage(1, 10_000L, 0.8f, true));
            assertTrue(bridge.queueEvalSalvage(2, 10_000L, 0.8f, true));
            NativeSimBridge.StepSummary summary = bridge.stepTick(1L, 0.05f, 0);
            assertEquals(NativeSimBridge.STATUS_EVENT_OVERFLOW, summary.statusCode());
            assertEquals(1, summary.eventCount());
            assertEquals(1, bridge.lastEventCount());
        }
    }

    @Test
    void batchedMacroMarketSalvageBubbleAndSnapshotRoundTripOverJni() {
        try (NativeSimBridge primary = new NativeSimBridge(8192, 8192);
             NativeSimBridge restored = new NativeSimBridge(8192, 8192)) {
            assertTrue(primary.queueStepMacroHours(1, 4));
            assertTrue(primary.queueMarketTrade(10, 0, 1, 20, 900, false)); // Allied buy 20 Honey in the Solaric trade capital
            assertTrue(primary.queueMarketTrade(11, 0, 1, 20, 900, true));  // Sell 20 Honey back immediately
            assertTrue(primary.queueEvalSalvage(20, 65_000L, 0.80f, true));  // EMP capture
            assertTrue(primary.queueEvalSalvage(21, 65_000L, 0.15f, false)); // Vaporized
            assertTrue(primary.queuePlayerBubblePos(30, 0.0f, 72.0f, 0.0f, 4000.0f, 4500.0f));

            NativeSimBridge.StepSummary step = primary.stepTick(1L, 0.05f, 0);
            assertEquals(NativeSimBridge.STATUS_OK, step.statusCode());
            assertEquals(0, step.nanSanitizedCount());
            assertTrue(step.eventCount() >= 5, "expected trade, salvage, and hydrate events");

            long buyCost = 0L;
            long sellRefund = 0L;
            long empPayout = 0L;
            long vapPayout = 0L;
            boolean sawHydrate = false;

            for (int i = 0; i < primary.lastEventCount(); i++) {
                NativeSimBridge.SimEvent ev = primary.readEvent(i);
                if (ev.opcode() == NativeSimBridge.EVT_MARKET_TRADE_RESULT && ev.tagOrBloc() == 10) {
                    assertTrue(ev.accepted());
                    assertFalse(ev.isSell());
                    buyCost = ev.primaryU64();
                } else if (ev.opcode() == NativeSimBridge.EVT_MARKET_TRADE_RESULT && ev.tagOrBloc() == 11) {
                    assertTrue(ev.accepted());
                    assertTrue(ev.isSell());
                    sellRefund = ev.primaryU64();
                } else if (ev.opcode() == NativeSimBridge.EVT_SALVAGE_RESULT && ev.tagOrBloc() == 20) {
                    assertTrue(ev.empBonus());
                    empPayout = ev.primaryU64();
                } else if (ev.opcode() == NativeSimBridge.EVT_SALVAGE_RESULT && ev.tagOrBloc() == 21) {
                    assertFalse(ev.empBonus());
                    vapPayout = ev.primaryU64();
                } else if (ev.opcode() == NativeSimBridge.EVT_HYDRATE_FLEET_ACTOR) {
                    sawHydrate = true;
                }
            }

            assertTrue(buyCost > 0L && sellRefund > 0L);
            assertTrue(sellRefund < buyCost, "same-station buy+sell over JNI must never print Credits");
            assertTrue(empPayout > vapPayout * 8L, "EMP intact capture must strongly outpay vaporized scrap");
            assertTrue(sawHydrate, "player inside convoy bubble should trigger EVT_HYDRATE_FLEET_ACTOR");

            // Leaving bubble should dehydrate hydrated actors cleanly.
            assertTrue(primary.queuePlayerBubblePos(31, 50_000.0f, 72.0f, 50_000.0f, 256.0f, 384.0f));
            NativeSimBridge.StepSummary leaveStep = primary.stepTick(2L, 0.05f, 0);
            assertEquals(NativeSimBridge.STATUS_OK, leaveStep.statusCode());
            boolean sawDehydrate = false;
            for (int i = 0; i < primary.lastEventCount(); i++) {
                if (primary.readEvent(i).opcode() == NativeSimBridge.EVT_DEHYDRATE_FLEET_ACTOR) {
                    sawDehydrate = true;
                    break;
                }
            }
            assertTrue(sawDehydrate, "player leaving convoy bubble should trigger EVT_DEHYDRATE_FLEET_ACTOR");

            // Pre-step restored world + queue stale command to verify import clears prior events/queue cleanly.
            assertTrue(restored.queueEvalSalvage(99, 5_000L, 0.5f, false));
            restored.stepTick(1L, 0.05f, 0);
            assertEquals(1, restored.lastEventCount());
            assertTrue(restored.queueStepMacroHours(98, 5));

            restored.importWorldSnapshot(primary.exportWorldSnapshot());
            assertEquals(primary.worldState(), restored.worldState());
            assertEquals(0, restored.lastEventCount(), "snapshot import must clear stale Java event count");

            assertTrue(primary.queueStepMacroHours(40, 2));
            assertTrue(restored.queueStepMacroHours(40, 2));
            NativeSimBridge.StepSummary s1 = primary.stepTick(3L, 0.05f, 0);
            NativeSimBridge.StepSummary s2 = restored.stepTick(3L, 0.05f, 0);
            assertEquals(s1.stateHash(), s2.stateHash(), "post-snapshot JNI steps must be bit-identical");
        }
    }

    @Test
    void partialFailureIsolationValveAndAnimatedDrydockRepairWithVfxOverJni() {
        try (NativeSimBridge bridge = new NativeSimBridge(8192, 8192)) {
            assertFalse(bridge.queueRegisterCanonicalShip(1, -1L, 1));
            assertFalse(bridge.queueRegisterCanonicalShip(1, 77L, -1));
            assertFalse(bridge.queueShipLocalizedHit(2, -1, 0f, 0f, 0f, 3f, 100f));
            assertFalse(bridge.queueShipLocalizedHit(2, 0, Float.NaN, 0f, 0f, 3f, 100f));
            assertFalse(bridge.queueShipLocalizedHit(2, 0, 0f, 0f, 0f, Float.POSITIVE_INFINITY, 100f));
            assertFalse(bridge.queueShipToggleValve(2, 0, -1, true));
            assertFalse(bridge.queueDrydockRepairStep(3, 0, 0));
            assertFalse(bridge.queueDrydockRepairStep(3, 0, 33));

            // Register Koldrun (= 1) canonical cruiser, then strike Port Turret (7) & honey pipe.
            assertTrue(bridge.queueRegisterCanonicalShip(1, 77L, 1));
            assertTrue(bridge.queueShipLocalizedHit(2, 0, -7.0f, 2.0f, 5.0f, 3.0f, 250.0f));
            NativeSimBridge.StepSummary dmgStep = bridge.stepTick(1L, 0.05f, 0);
            assertEquals(NativeSimBridge.STATUS_OK, dmgStep.statusCode());

            boolean sawDamageReport = false;
            boolean sawHoneyLeakVfx = false;
            boolean sawHoneyLeakAudio = false;
            for (int i = 0; i < bridge.lastEventCount(); i++) {
                NativeSimBridge.SimEvent ev = bridge.readEvent(i);
                if (ev.opcode() == NativeSimBridge.EVT_SHIP_DAMAGE_REPORT && ev.tagOrBloc() == 2) {
                    assertEquals(77L, ev.primaryU64());
                    assertTrue(ev.activeLeaks() >= 1, "port hit should trigger pressurized honey leak");
                    assertFalse(ev.becameDerelict());
                    sawDamageReport = true;
                } else if (ev.opcode() == NativeSimBridge.EVT_VFX_EMIT
                    && ev.vfxKind() == NativeSimBridge.VFX_HONEY_LEAK) {
                    assertEquals(1, ev.vfxEmpireStyle());
                    sawHoneyLeakVfx = true;
                } else if (ev.opcode() == NativeSimBridge.EVT_AUDIO_EMIT
                    && ev.audioSoundId() == NativeSimBridge.SOUND_HONEY_LEAK_LOOP) {
                    assertEquals(77L, ev.primaryU64());
                    sawHoneyLeakAudio = true;
                }
            }
            assertTrue(sawDamageReport);
            assertTrue(sawHoneyLeakVfx);
            assertTrue(sawHoneyLeakAudio, "breached honey pipe must emit spatial honey leak audio");

            // Tick 2: Crank Port Isolation Valve (node 5) closed -> verify P0 ValveCrank audio + 0 leaks!
            assertTrue(bridge.queueShipToggleValve(3, 0, 5, true));
            assertTrue(bridge.queueShipLocalizedHit(4, 0, 50.0f, 0.0f, 50.0f, 1.0f, 0.0f));
            NativeSimBridge.StepSummary valveStep = bridge.stepTick(2L, 0.05f, 0);
            assertEquals(NativeSimBridge.STATUS_OK, valveStep.statusCode());
            boolean sawSealed = false;
            boolean sawValveAudio = false;
            for (int i = 0; i < bridge.lastEventCount(); i++) {
                NativeSimBridge.SimEvent ev = bridge.readEvent(i);
                if (ev.opcode() == NativeSimBridge.EVT_SHIP_DAMAGE_REPORT && ev.tagOrBloc() == 4) {
                    assertEquals(0, ev.activeLeaks(), "closing isolation valve must seal honey leak over JNI");
                    sawSealed = true;
                } else if (ev.opcode() == NativeSimBridge.EVT_AUDIO_EMIT
                    && ev.audioSoundId() == NativeSimBridge.SOUND_VALVE_CRANK) {
                    assertEquals(NativeSimBridge.AUDIO_PRIORITY_P0_CRITICAL, ev.audioPriority());
                    sawValveAudio = true;
                }
            }
            assertTrue(sawSealed);
            assertTrue(sawValveAudio, "cranking isolation valve must emit P0 ValveCrank audio");

            // Multi-wave animated Blueprint Drydock repair (max_ops = 1) restores turret, pipes, then reopens valve!
            boolean completed = false;
            boolean sawScanWave = false;
            boolean sawMaterialize = false;
            boolean sawDwarfRepairAudio = false;
            boolean sawCompleteHorn = false;
            for (int wave = 0; wave < 12 && !completed; wave++) {
                assertTrue(bridge.queueDrydockRepairStep(10 + wave, 0, 1));
                NativeSimBridge.StepSummary repStep = bridge.stepTick(3L + wave, 0.05f, 0);
                assertEquals(NativeSimBridge.STATUS_OK, repStep.statusCode());
                for (int i = 0; i < bridge.lastEventCount(); i++) {
                    NativeSimBridge.SimEvent ev = bridge.readEvent(i);
                    if (ev.opcode() == NativeSimBridge.EVT_DRYDOCK_PROGRESS) {
                        completed = ev.repairCompleted();
                    } else if (ev.opcode() == NativeSimBridge.EVT_VFX_EMIT) {
                        if (ev.vfxKind() == NativeSimBridge.VFX_BLUEPRINT_SCAN_WAVE) {
                            sawScanWave = true;
                        } else if (ev.vfxKind() == NativeSimBridge.VFX_BLOCK_MATERIALIZE) {
                            sawMaterialize = true;
                        }
                    } else if (ev.opcode() == NativeSimBridge.EVT_AUDIO_EMIT) {
                        if (ev.audioSoundId() == NativeSimBridge.SOUND_DRYDOCK_REPAIR_DWARF) {
                            sawDwarfRepairAudio = true;
                        } else if (ev.audioSoundId() == NativeSimBridge.SOUND_DRYDOCK_COMPLETE_HORN) {
                            assertEquals(NativeSimBridge.AUDIO_PRIORITY_P0_CRITICAL, ev.audioPriority());
                            sawCompleteHorn = true;
                        }
                    }
                }
            }
            assertTrue(completed, "animated blueprint drydock repair should complete cleanly over JNI");
            assertTrue(sawScanWave, "drydock repair must emit BlueprintScanWave VFX");
            assertTrue(sawMaterialize, "drydock repair must emit BlockMaterialize VFX");
            assertTrue(sawDwarfRepairAudio, "Dwarven drydock must emit Dwarven forge repair audio");
            assertTrue(sawCompleteHorn, "completed drydock must emit P0 shipyard completion horn");

            // Core reactor strike disables ship into a Sable Derelict ready for boarding!
            assertTrue(bridge.queueShipLocalizedHit(50, 0, 0.0f, 0.0f, -4.0f, 3.0f, 400.0f));
            NativeSimBridge.StepSummary derelictStep = bridge.stepTick(20L, 0.05f, 0);
            assertEquals(NativeSimBridge.STATUS_OK, derelictStep.statusCode());
            boolean becameDerelict = false;
            boolean sawDerelictGroan = false;
            for (int i = 0; i < bridge.lastEventCount(); i++) {
                NativeSimBridge.SimEvent ev = bridge.readEvent(i);
                if (ev.opcode() == NativeSimBridge.EVT_SHIP_DAMAGE_REPORT && ev.tagOrBloc() == 50) {
                    becameDerelict = ev.becameDerelict();
                } else if (ev.opcode() == NativeSimBridge.EVT_AUDIO_EMIT
                    && ev.audioSoundId() == NativeSimBridge.SOUND_HULL_DERELICT_GROAN) {
                    assertEquals(NativeSimBridge.AUDIO_PRIORITY_P0_CRITICAL, ev.audioPriority());
                    sawDerelictGroan = true;
                }
            }
            assertTrue(becameDerelict, "destroying reactor core must transition ship to Sable derelict");
            assertTrue(sawDerelictGroan, "derelict transition must emit P0 hull groan audio");
        }
    }

    @Test
    void spatialAudioCoalescingLeviathanThunderAndPriorityBudgetOverJni() {
        try (NativeSimBridge bridge = new NativeSimBridge(8192, 8192)) {
            // Invalid audio parameters must be rejected on the Java side before hitting JNI.
            assertFalse(bridge.queueEmitAudioCue(0, 0, 0, 0L, 0f, 0f, 0f, 1f, 1f, 0f, 0));
            assertFalse(bridge.queueEmitAudioCue(99, 0, 0, 0L, 0f, 0f, 0f, 1f, 1f, 0f, 0));
            assertFalse(bridge.queueEmitAudioCue(NativeSimBridge.SOUND_RAILGUN_FIRE, 1, 0, -1L, 0f, 0f, 0f, 1f, 1f, 0f, 0));
            assertFalse(bridge.queueEmitAudioCue(NativeSimBridge.SOUND_RAILGUN_FIRE, 1, 0, 0L, Float.NaN, 0f, 0f, 1f, 1f, 0f, 0));
            assertFalse(bridge.queueEmitAudioCue(NativeSimBridge.SOUND_RAILGUN_FIRE, 1, 0, 0L, 0f, 0f, 0f, 1f, 1f, 0f, 256));

            // packAudioParams NaN/Inf fallbacks must match Rust (gain=128, pitch=85, muffle=0).
            assertEquals((128 << 24) | (85 << 16), NativeSimBridge.packAudioParams(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0));

            // High-bit 64-bit subLevelId (bit 31 set) verifies unsigned int split/reconstruct across JNI.
            final long highBitSubLevel = 0x1234_5678_8000_0055L;

            // Fire 12 clustered swarm missiles + 1 Leviathan cannon + 1 P0 Shield Overload Shatter + boundary extreme cue.
            for (int i = 0; i < 12; i++) {
                assertTrue(bridge.queueEmitAudioCue(
                    NativeSimBridge.SOUND_SWARM_MISSILE_LAUNCH,
                    NativeSimBridge.AUDIO_PRIORITY_P1_COMBAT,
                    0,
                    highBitSubLevel,
                    2.0f + i * 0.1f,
                    5.0f,
                    0.0f,
                    0.95f,
                    1.0f,
                    0.0f,
                    0
                ));
            }
            assertTrue(bridge.queueEmitAudioCue(
                NativeSimBridge.SOUND_LEVIATHAN_CANNON,
                NativeSimBridge.AUDIO_PRIORITY_P0_CRITICAL,
                1,
                highBitSubLevel,
                1.5f,
                4.0f,
                10.0f,
                1.4f,
                0.95f,
                0.0f,
                0
            ));
            assertTrue(bridge.queueEmitAudioCue(
                NativeSimBridge.SOUND_SHIELD_OVERLOAD_SHATTER,
                NativeSimBridge.AUDIO_PRIORITY_P0_CRITICAL,
                2,
                highBitSubLevel,
                -3.0f,
                2.5f,
                7.25f,
                2.0f,
                2.0f,
                1.0f,
                255
            ));

            NativeSimBridge.StepSummary step = bridge.stepTick(1L, 0.05f, 0);
            assertEquals(NativeSimBridge.STATUS_OK, step.statusCode());
            assertEquals(0, step.nanSanitizedCount());

            int swarmCount = 0;
            boolean sawCloseLeviathan = false;
            boolean sawDistantLeviathan = false;
            boolean sawShatter = false;
            int prevPriority = -1;

            for (int i = 0; i < bridge.lastEventCount(); i++) {
                NativeSimBridge.SimEvent ev = bridge.readEvent(i);
                assertEquals(NativeSimBridge.EVT_AUDIO_EMIT, ev.opcode());
                assertEquals(highBitSubLevel, ev.primaryU64(), "64-bit subLevelId with bit 31 set must survive JNI intact");
                assertTrue(ev.audioPriority() >= prevPriority, "events must drain strictly P0 -> P1 -> P2 -> P3");
                prevPriority = ev.audioPriority();

                if (ev.audioSoundId() == NativeSimBridge.SOUND_SWARM_MISSILE_LAUNCH) {
                    assertEquals(swarmCount, ev.audioDelayTicks(), "swarm ripple should stagger 0, 1, 2 ticks");
                    swarmCount++;
                } else if (ev.audioSoundId() == NativeSimBridge.SOUND_LEVIATHAN_CANNON) {
                    assertEquals(1, ev.audioEmpireStyle());
                    assertEquals(1.5f, ev.posX(), 0.001f);
                    assertEquals(4.0f, ev.posY(), 0.001f);
                    assertEquals(10.0f, ev.posZ(), 0.001f);
                    assertEquals(1.4f, ev.audioGain(), 0.02f);
                    assertEquals(0.95f, ev.audioPitch(), 0.02f);
                    sawCloseLeviathan = true;
                } else if (ev.audioSoundId() == NativeSimBridge.SOUND_LEVIATHAN_DISTANT) {
                    assertTrue(ev.audioDelayTicks() >= 8, "distant Leviathan thunder must arrive delayed");
                    assertTrue(ev.audioMuffle() > 0.5f, "distant Leviathan thunder must be muffled");
                    sawDistantLeviathan = true;
                } else if (ev.audioSoundId() == NativeSimBridge.SOUND_SHIELD_OVERLOAD_SHATTER) {
                    assertEquals(NativeSimBridge.AUDIO_PRIORITY_P0_CRITICAL, ev.audioPriority());
                    assertEquals(2, ev.audioEmpireStyle());
                    assertEquals(-3.0f, ev.posX(), 0.001f);
                    assertEquals(2.5f, ev.posY(), 0.001f);
                    assertEquals(7.25f, ev.posZ(), 0.001f);
                    assertEquals(2.0f, ev.audioGain(), 0.02f);
                    assertEquals(2.0f, ev.audioPitch(), 0.02f);
                    assertEquals(1.0f, ev.audioMuffle(), 0.02f);
                    assertEquals(255, ev.audioDelayTicks());
                    sawShatter = true;
                }
            }

            assertEquals(3, swarmCount, "12 clustered swarm launches must coalesce into 3 staggered ripple voices");
            assertTrue(sawCloseLeviathan);
            assertTrue(sawDistantLeviathan);
            assertTrue(sawShatter);

            // Empty next tick must clear previous audio cues completely.
            NativeSimBridge.StepSummary quiet = bridge.stepTick(2L, 0.05f, 0);
            assertEquals(NativeSimBridge.STATUS_OK, quiet.statusCode());
            assertEquals(0, quiet.eventCount(), "audio coalescer must clear cleanly between ticks");

            // Flood 60 spaced cues across priorities -> verify hard 48-event per-tick voice cap over JNI.
            for (int i = 0; i < 60; i++) {
                assertTrue(bridge.queueEmitAudioCue(
                    NativeSimBridge.SOUND_RAILGUN_FIRE,
                    NativeSimBridge.AUDIO_PRIORITY_P1_COMBAT,
                    0,
                    0L,
                    i * 25.0f,
                    0.0f,
                    0.0f,
                    1.0f,
                    1.0f,
                    0.0f,
                    0
                ));
            }
            NativeSimBridge.StepSummary flood = bridge.stepTick(3L, 0.05f, 0);
            assertEquals(NativeSimBridge.STATUS_OK, flood.statusCode());
            assertEquals(48, flood.eventCount(), "per-tick spatial audio budget must cap output at 48 cues");
        }
    }

    @Test
    void materialArmorSlopingRicochetOvermatchAndResistanceOverJni() {
        try (NativeSimBridge bridge = new NativeSimBridge(8192, 8192)) {
            // Reject invalid material/kind/empire/shipIdx/negative/NaN inputs on Java side.
            assertFalse(bridge.queueEvalArmorImpact(1, 0, NativeSimBridge.DMG_KINETIC_AP, 1, 45f, 380f, 64f, 100f, -1));
            assertFalse(bridge.queueEvalArmorImpact(1, 2, 99, 1, 45f, 380f, 64f, 100f, -1));
            assertFalse(bridge.queueEvalArmorImpact(1, 2, NativeSimBridge.DMG_KINETIC_AP, 5, 45f, 380f, 64f, 100f, -1));
            assertFalse(bridge.queueEvalArmorImpact(1, 2, NativeSimBridge.DMG_KINETIC_AP, 1, 45f, 380f, 64f, 100f, -2));
            assertFalse(bridge.queueEvalArmorImpact(1, 2, NativeSimBridge.DMG_KINETIC_AP, 1, -5f, 380f, 64f, 100f, -1));
            assertFalse(bridge.queueEvalArmorImpact(1, 2, NativeSimBridge.DMG_KINETIC_AP, 1, 95f, 380f, 64f, 100f, -1));
            assertFalse(bridge.queueEvalArmorImpact(1, 2, NativeSimBridge.DMG_KINETIC_AP, 1, 45f, -1f, 64f, 100f, -1));
            assertFalse(bridge.queueEvalArmorImpact(1, 2, NativeSimBridge.DMG_KINETIC_AP, 1, 45f, 380f, -1f, 100f, -1));
            assertFalse(bridge.queueEvalArmorImpact(1, 2, NativeSimBridge.DMG_KINETIC_AP, 1, 45f, 380f, 64f, -1f, -1));
            assertFalse(bridge.queueEvalArmorImpact(1, 2, NativeSimBridge.DMG_KINETIC_AP, 1, Float.NaN, 380f, 64f, 100f, -1));

            // Register Dwarven ship 0 with full 64-bit high-bit Sable subLevelId to verify zero truncation!
            final long highSub = 0x1234_5678_8000_0055L;
            assertTrue(bridge.queueRegisterCanonicalShip(1, highSub, 1));

            // 1) 68-deg grazing 380mm AP vs Runic-Steel on ship 0 -> RICOCHET + VFX + Audio with full 64-bit subLevelId!
            assertTrue(bridge.queueEvalArmorImpact(
                101, NativeSimBridge.MATERIAL_SOLID_RUNIC_STEEL, NativeSimBridge.DMG_KINETIC_AP, 1,
                68.0f, 380.0f, 64.0f, 100.0f, 0
            ));
            // 2) 74-deg grazing 800mm Leviathan vs Light Timber-Brass -> OVERMATCHED!
            assertTrue(bridge.queueEvalArmorImpact(
                102, NativeSimBridge.MATERIAL_LIGHT_TIMBER_BRASS, NativeSimBridge.DMG_KINETIC_AP, 1,
                74.0f, 800.0f, 115.0f, 250.0f, -1
            ));
            // 3) HE missile vs Runic-Steel vs Spaced Honey-Composite -> Honey slashes blast & spall!
            assertTrue(bridge.queueEvalArmorImpact(
                103, NativeSimBridge.MATERIAL_SOLID_RUNIC_STEEL, NativeSimBridge.DMG_EXPLOSIVE_HE, 0,
                0.0f, 160.0f, 36.0f, 100.0f, -1
            ));
            assertTrue(bridge.queueEvalArmorImpact(
                104, NativeSimBridge.MATERIAL_SPACED_HONEY_COMPOSITE, NativeSimBridge.DMG_EXPLOSIVE_HE, 0,
                0.0f, 160.0f, 36.0f, 100.0f, -1
            ));
            // 4) Spell-Prism Beam vs Ablative Crystal-Ceramic at 45 deg -> REFLECTED + RicochetSparks VFX!
            assertTrue(bridge.queueEvalArmorImpact(
                105, NativeSimBridge.MATERIAL_ABLATIVE_CRYSTAL_CERAMIC, NativeSimBridge.DMG_ENERGY_BEAM, 2,
                45.0f, 0.0f, 52.0f, 100.0f, -1
            ));
            // 5) EMP Pulse vs Faraday Copper-Weave -> STOPPED!
            assertTrue(bridge.queueEvalArmorImpact(
                106, NativeSimBridge.MATERIAL_FARADAY_COPPER_WEAVE, NativeSimBridge.DMG_EMP_PULSE, 0,
                0.0f, 140.0f, 26.0f, 100.0f, -1
            ));
            // 6) Railgun at 62 deg penetrates Runic-Steel (+10 deg tolerance), 89 deg boundary ricochets, Arcane hits steel!
            assertTrue(bridge.queueEvalArmorImpact(
                107, NativeSimBridge.MATERIAL_SOLID_RUNIC_STEEL, NativeSimBridge.DMG_KINETIC_RAILGUN, 0,
                62.0f, 180.0f, 140.0f, 100.0f, -1
            ));
            assertTrue(bridge.queueEvalArmorImpact(
                108, NativeSimBridge.MATERIAL_SOLID_RUNIC_STEEL, NativeSimBridge.DMG_KINETIC_RAILGUN, 0,
                89.0f, 180.0f, 140.0f, 100.0f, -1
            ));
            assertTrue(bridge.queueEvalArmorImpact(
                109, NativeSimBridge.MATERIAL_SOLID_RUNIC_STEEL, NativeSimBridge.DMG_ARCANE_ENERGY, 2,
                0.0f, 120.0f, 34.0f, 100.0f, -1
            ));

            NativeSimBridge.StepSummary step = bridge.stepTick(1L, 0.05f, 0);
            assertEquals(NativeSimBridge.STATUS_OK, step.statusCode());
            assertEquals(0, step.nanSanitizedCount());

            boolean sawRicochet = false;
            boolean sawShipRicochetVfx = false;
            boolean sawReflectVfx = false;
            boolean sawShipRicochetAudio = false;
            boolean sawOvermatch = false;
            float heSteelSpall = -1f;
            float heHoneySpall = -1f;
            boolean sawBeamReflect = false;
            boolean sawFaradayStop = false;
            boolean sawRailPen62 = false;
            boolean sawRailRic89 = false;
            boolean sawArcanePen = false;

            for (int i = 0; i < bridge.lastEventCount(); i++) {
                NativeSimBridge.SimEvent ev = bridge.readEvent(i);
                if (ev.opcode() == NativeSimBridge.EVT_ARMOR_IMPACT_RESULT) {
                    switch (ev.tagOrBloc()) {
                        case 101 -> {
                            assertEquals(NativeSimBridge.ARMOR_OUTCOME_RICOCHET, ev.armorOutcome());
                            assertEquals(0.0f, ev.armorPenetratingDamage(), 0.001f);
                            assertTrue(ev.armorEffectiveThicknessMm() > 600.0f);
                            sawRicochet = true;
                        }
                        case 102 -> {
                            assertEquals(NativeSimBridge.ARMOR_OUTCOME_OVERMATCHED, ev.armorOutcome());
                            assertTrue(ev.armorPenetratingDamage() > 180.0f);
                            sawOvermatch = true;
                        }
                        case 103 -> heSteelSpall = ev.armorSpallDamage();
                        case 104 -> heHoneySpall = ev.armorSpallDamage();
                        case 105 -> {
                            assertEquals(NativeSimBridge.ARMOR_OUTCOME_REFLECTED, ev.armorOutcome());
                            sawBeamReflect = true;
                        }
                        case 106 -> {
                            assertEquals(NativeSimBridge.ARMOR_OUTCOME_STOPPED, ev.armorOutcome());
                            sawFaradayStop = true;
                        }
                        case 107 -> {
                            assertEquals(NativeSimBridge.ARMOR_OUTCOME_PENETRATED, ev.armorOutcome());
                            sawRailPen62 = true;
                        }
                        case 108 -> {
                            assertEquals(NativeSimBridge.ARMOR_OUTCOME_RICOCHET, ev.armorOutcome());
                            sawRailRic89 = true;
                        }
                        case 109 -> {
                            assertEquals(NativeSimBridge.ARMOR_OUTCOME_PENETRATED, ev.armorOutcome());
                            assertTrue(ev.armorHullDamage() > 70.0f);
                            sawArcanePen = true;
                        }
                    }
                } else if (ev.opcode() == NativeSimBridge.EVT_VFX_EMIT
                    && ev.vfxKind() == NativeSimBridge.VFX_RICOCHET_SPARKS) {
                    if (ev.primaryU64() == highSub) {
                        assertEquals(1, ev.vfxEmpireStyle());
                        sawShipRicochetVfx = true;
                    } else if (ev.vfxEmpireStyle() == 2 && ev.primaryU64() == 0L) {
                        sawReflectVfx = true;
                    }
                } else if (ev.opcode() == NativeSimBridge.EVT_AUDIO_EMIT
                    && ev.audioSoundId() == NativeSimBridge.SOUND_ARMOR_RICOCHET
                    && ev.primaryU64() == highSub) {
                    sawShipRicochetAudio = true;
                }
            }

            assertTrue(sawRicochet);
            assertTrue(sawShipRicochetVfx, "ricochet VFX must preserve full 64-bit ship subLevelId");
            assertTrue(sawReflectVfx, "beam reflection must emit Ilora RicochetSparks VFX");
            assertTrue(sawShipRicochetAudio, "ricochet audio must preserve full 64-bit ship subLevelId");
            assertTrue(sawOvermatch);
            assertTrue(heSteelSpall > 0f && heHoneySpall >= 0f && heHoneySpall < heSteelSpall * 0.25f);
            assertTrue(sawBeamReflect);
            assertTrue(sawFaradayStop);
            assertTrue(sawRailPen62, "railgun +10 deg tolerance must penetrate Runic-Steel at 62 deg");
            assertTrue(sawRailRic89, "railgun at 89 deg extreme graze must ricochet");
            assertTrue(sawArcanePen);
        }
    }

    @Test
    void subBlockPlatesEraReactiveAndTandemCounterplayOverJni() {
        try (NativeSimBridge bridge = new NativeSimBridge(8192, 8192)) {
            assertFalse(bridge.queueEvalArmorPlateImpact(
                1, NativeSimBridge.MATERIAL_SOLID_RUNIC_STEEL, NativeSimBridge.DMG_KINETIC_AP, 1,
                99, 15, true, false, false, 0f, 380f, 64f, 100f, -1
            ));

            final long shipSub = 0x0001_0002_8000_0099L;
            assertTrue(bridge.queueRegisterCanonicalShip(1, shipSub, 1));

            // 1) Armed ERA on Runic-Steel stops non-tandem 380mm AP & fires EraCounterBlast VFX + EraDetonate SFX!
            assertTrue(bridge.queueEvalArmorPlateImpact(
                201, NativeSimBridge.MATERIAL_SOLID_RUNIC_STEEL, NativeSimBridge.DMG_KINETIC_AP, 1,
                NativeSimBridge.PLATE_FULL, 15, true, true, false,
                0.0f, 380.0f, 64.0f, 140.0f, 0
            ));
            // 2) Tandem Bunker-Buster pops ERA and still penetrates Runic-Steel cleanly!
            assertTrue(bridge.queueEvalArmorPlateImpact(
                202, NativeSimBridge.MATERIAL_SOLID_RUNIC_STEEL, NativeSimBridge.DMG_KINETIC_AP, 1,
                NativeSimBridge.PLATE_FULL, 15, true, true, true,
                0.0f, 380.0f, 64.0f, 140.0f, 0
            ));
            // 3) Quarter-plate Runic-Steel (0.25x = 65mm) & breached durability=0 plate pass-through!
            assertTrue(bridge.queueEvalArmorPlateImpact(
                203, NativeSimBridge.MATERIAL_SOLID_RUNIC_STEEL, NativeSimBridge.DMG_KINETIC_AP, 1,
                NativeSimBridge.PLATE_QUARTER, 15, false, false, false,
                0.0f, 120.0f, 40.0f, 80.0f, 0
            ));
            assertTrue(bridge.queueEvalArmorPlateImpact(
                207, NativeSimBridge.MATERIAL_SOLID_RUNIC_STEEL, NativeSimBridge.DMG_KINETIC_AP, 1,
                NativeSimBridge.PLATE_FULL, 0, true, false, false,
                0.0f, 120.0f, 40.0f, 80.0f, 0
            ));
            NativeSimBridge.StepSummary step = bridge.stepTick(1L, 0.05f, 0);
            assertEquals(NativeSimBridge.STATUS_OK, step.statusCode());
            assertEquals(0, step.nanSanitizedCount());

            boolean sawEraStop = false;
            boolean sawTandemPen = false;
            boolean sawQuarterThickness = false;
            boolean sawBreachedPass = false;
            boolean sawEraVfx = false;
            boolean sawEraAudio = false;

            for (int i = 0; i < bridge.lastEventCount(); i++) {
                NativeSimBridge.SimEvent ev = bridge.readEvent(i);
                if (ev.opcode() == NativeSimBridge.EVT_ARMOR_IMPACT_RESULT) {
                    switch (ev.tagOrBloc()) {
                        case 201 -> {
                            assertTrue(ev.armorEraTriggered());
                            assertEquals(NativeSimBridge.ARMOR_OUTCOME_STOPPED, ev.armorOutcome());
                            assertTrue(ev.armorDurabilityLoss() >= 1);
                            sawEraStop = true;
                        }
                        case 202 -> {
                            assertTrue(ev.armorEraTriggered());
                            assertEquals(NativeSimBridge.ARMOR_OUTCOME_PENETRATED, ev.armorOutcome());
                            sawTandemPen = true;
                        }
                        case 203 -> {
                            assertEquals(65.0f, ev.armorEffectiveThicknessMm(), 0.5f);
                            sawQuarterThickness = true;
                        }
                        case 207 -> {
                            assertFalse(ev.armorEraTriggered());
                            assertEquals(NativeSimBridge.ARMOR_OUTCOME_PENETRATED, ev.armorOutcome());
                            assertEquals(80.0f, ev.armorPenetratingDamage(), 0.01f);
                            sawBreachedPass = true;
                        }
                    }
                } else if (ev.opcode() == NativeSimBridge.EVT_VFX_EMIT
                    && ev.vfxKind() == NativeSimBridge.VFX_ERA_COUNTER_BLAST
                    && ev.primaryU64() == shipSub) {
                    sawEraVfx = true;
                } else if (ev.opcode() == NativeSimBridge.EVT_AUDIO_EMIT && ev.primaryU64() == shipSub) {
                    if (ev.audioSoundId() == NativeSimBridge.SOUND_ERA_DETONATE) {
                        sawEraAudio = true;
                    }
                }
            }

            assertTrue(sawEraStop, "armed ERA must stop non-tandem 380mm AP");
            assertTrue(sawTandemPen, "tandem warhead must defeat ERA and penetrate");
            assertTrue(sawQuarterThickness, "quarter-plate Runic-Steel must report 0.25x (65mm) thickness");
            assertTrue(sawBreachedPass, "breached durability=0 plate must pass damage cleanly without triggering ERA");
            assertTrue(sawEraVfx, "ERA detonation must emit EraCounterBlast VFX with full 64-bit subLevelId");
            assertTrue(sawEraAudio, "ERA detonation must emit EraDetonate audio with full 64-bit subLevelId");
        }
    }

    @Test
    void shieldsTakeHitsAndTellTheirStateOverJni() {
        try (NativeSimBridge bridge = new NativeSimBridge(8192, 8192)) {
            BlockPos block = new BlockPos(20_000_001, 2, -19_999_997);
            Vec3 center = Vec3.atCenterOf(block);
            ShieldCommands out = bridge.shields();
            int room = out.room();
            out.clearAll();
            out.place(7, 5, true, block, ShieldSource.Maker.PROJECTOR, NativeSimBridge.SHIELD_TYPE_KINETIC_DEFLECTOR);
            out.restore(7, 0.5f, 1.0f, 1.5f, 0.0f, false);
            out.power(7, 1.0f);
            out.helper(8, 5, true, BlockPos.ZERO, 0.5f);
            // Along the edge of the dome, so that gold makes it bounce.
            out.shot(11, NativeSimBridge.DMG_KINETIC_AP, 10.0f, 1.0f);
            out.path(7, new Vec3(-20.0, 7.0, 0.0), new Vec3(20.0, 7.0, 0.0));
            assertEquals(room - 7, out.room());
            assertEquals(-1, bridge.mirrorIndex(7));
            NativeSimBridge.StepSummary step = bridge.stepTick(1L, 0.0f, NativeSimBridge.FLAG_COMMANDS_ONLY);
            assertEquals(0, step.nanSanitizedCount());
            assertEquals(1, step.activeShields());

            NativeSimBridge.SimEvent hit = bridge.readEvent(0);
            assertEquals(NativeSimBridge.EVT_SHIELD_HIT, hit.opcode(), "what was decided comes first");
            assertEquals(11, hit.tagOrBloc());
            assertEquals(7, hit.shieldId());
            assertTrue(hit.shieldBounced());
            assertEquals(7.5f, hit.posY(), 0.001f);
            assertEquals(0.5f - Math.sqrt(7.5 * 7.5 - 49.0) / 40.0, hit.shieldHitTime(), 0.0001f);
            int at = bridge.mirrorIndex(7);
            assertEquals(570.0f, bridge.mirrorFullStrength(at));
            assertEquals(280.0f, bridge.mirrorStrength(at));
            assertEquals(3.0f, bridge.mirrorQuietSeconds(at));
            assertFalse(bridge.mirrorBroken(at));

            // An explosion beside it, by the narrow way.
            ShieldCommands now = bridge.shieldsNow();
            now.blast(12, 8.0f, 1.0e6f);
            now.blastAt(7, block, center.add(0.0, 0.0, 8.5));
            assertEquals(1, bridge.sendShieldsNow());
            assertEquals(NativeSimBridge.EVT_SHIELD_HIT, bridge.factOpcode(0));
            assertEquals(12, bridge.factTag(0));
            assertEquals(7, bridge.factShield(0));
            assertEquals(NativeSimBridge.SHIELD_BROKE, bridge.factFlags(0));
            assertEquals(8.0f, bridge.factZ(0), 0.001f);
            assertTrue(bridge.mirrorBroken(at));
            assertEquals(6.0f, bridge.mirrorBrokenSeconds(at));
            assertEquals(0, bridge.sendShieldsNow(), "nothing is asked twice");

            now.remove(7);
            bridge.sendShieldsNow();
            assertEquals(-1, bridge.mirrorIndex(7));
        }
    }

    /** One round, far out and below zero: where it is told, what it is told to have found, and what it does with it. */
    @Test
    void aRoundFliesAndBreaksABlockOverJni() {
        try (NativeSimBridge bridge = new NativeSimBridge(8192, 8192)) {
            FlightCommands out = new FlightCommands(bridge.shields());
            Vec3 muzzle = new Vec3(-20_000_000.75, -3.25, 29_999_000.5);
            out.launch(9, 4, muzzle, new Vec3(-2.0, 0.0, 0.0), 1, 1);
            out.launch(10, 4, muzzle, new Vec3(-2.0, 0.0, 0.0), 77, 1);
            assertEquals(1, bridge.stepTick(1L, 0.05f, 0).nanSanitizedCount(), "only the gun that does not exist is refused");
            NativeSimBridge.SimEvent launched = bridge.readEvent(0);
            assertEquals(NativeSimBridge.EVT_LAUNCHED, launched.opcode());
            assertEquals(9, launched.tagOrBloc());
            assertTrue(launched.posX() > 0.0f, "the gun is pushed");
            float speed = -launched.posY();
            assertTrue(speed > 50.0f, "it flies with " + speed);
            assertEquals(-1, (int) bridge.readEvent(1).primaryU64());
            NativeSimBridge.SimEvent at = bridge.readEvent(2);
            NativeSimBridge.SimEvent way = bridge.readEvent(3);
            assertEquals(NativeSimBridge.EVT_FLIGHT, at.opcode());
            assertEquals(NativeSimBridge.EVT_FLIGHT_WAY, way.opcode());
            assertEquals(launched.primaryU64(), at.primaryU64());
            assertEquals(new BlockPos(-20_000_001, -4, 29_999_000), new BlockPos(at.a(), at.b(), at.c()));
            assertEquals(0.25f, Float.intBitsToFloat((int) way.primaryU64()));
            assertEquals(0.75f, Float.intBitsToFloat((int) (way.primaryU64() >>> 32)));
            assertEquals(0.5f, way.posX());
            assertEquals(-speed * 0.05f, way.posY(), 0.001f);
            assertEquals(1 << 16 | 1 << 8 | 1, at.d(), "gun, shell, and that it has not left the gun");

            int slot = (int) at.primaryU64();
            int generation = (int) (at.primaryU64() >>> 32);
            BlockPos block = new BlockPos(-20_000_004, -4, 29_999_000);
            out.look(slot, generation, 1.0, false);
            out.block(4, block, new Armour(Armour.LIGHT_HULL, Armour.FULL_PLATE), false, new Vec3(1.0, 0.0, 0.0), 0.5);
            out.block(4, block.west(), new Armour(2, Armour.FULL_PLATE), false, new Vec3(1.0, 0.0, 0.0), 0.625);
            out.body(31, 0.25);
            assertEquals(0, bridge.stepTick(2L, 0.05f, 0).nanSanitizedCount());
            NativeSimBridge.SimEvent body = bridge.readEvent(0);
            assertEquals(NativeSimBridge.EVT_BODY_HIT, body.opcode());
            assertEquals(31, body.tagOrBloc());
            NativeSimBridge.SimEvent broken = bridge.readEvent(1);
            assertEquals(NativeSimBridge.EVT_BLOCK_BROKEN, broken.opcode());
            assertEquals(4, broken.tagOrBloc());
            assertEquals(at.primaryU64(), broken.primaryU64());
            assertEquals(block, new BlockPos(broken.a(), broken.b(), broken.c()));
            assertEquals(NativeSimBridge.EVT_FLIGHT_OVER, bridge.readEvent(2).opcode());
            assertEquals(3, bridge.lastEventCount(), "nothing flies any more");
        }
    }

    /** What a client flies without being told must be what Rust flies. */
    @Test
    void aClientFliesAShellAsRustDoes() {
        try (NativeSimBridge bridge = new NativeSimBridge(8192, 8192)) {
            FlightCommands out = new FlightCommands(bridge.shields());
            out.launch(9, 1, new Vec3(1_000_000.5, 200.0, -7.25), new Vec3(3.0, 1.0, -2.0), 1, 1);
            Vec3 at = null;
            Vec3 speed = null;
            for (int tick = 1; tick <= 200; tick++) {
                bridge.stepTick(tick, 0.05f, 0);
                NativeSimBridge.SimEvent place = bridge.readEvent(bridge.lastEventCount() - 2);
                NativeSimBridge.SimEvent way = bridge.readEvent(bridge.lastEventCount() - 1);
                assertEquals(NativeSimBridge.EVT_FLIGHT_WAY, way.opcode());
                Vec3 told = new Vec3(
                    place.a() + (double) Float.intBitsToFloat((int) way.primaryU64()), place.b() + (double) Float.intBitsToFloat((int) (way.primaryU64() >>> 32)), place.c() + (double) way.posX()
                );
                if (at == null) {
                    at = told;
                    speed = ShellFlight.speed(new Vec3(way.posY(), way.posZ(), Float.intBitsToFloat(way.d())));
                }
                assertEquals(0.0, at.distanceTo(told), 0.02, "after " + tick + " ticks");
                at = at.add(ShellFlight.way(speed));
                speed = ShellFlight.after(speed);
                out.look((int) place.primaryU64(), (int) (place.primaryU64() >>> 32), 1.0, false);
            }
        }
    }

    @Test
    void theGameReadsTheNumbersRustHas() {
        ShieldTuning tuning = ShieldTuning.SHIPPED;
        assertTrue(tuning.radius(ShieldSource.Maker.PROJECTOR) > 0.0f && tuning.fullSpeedRpm() > 0.0f && tuning.stressPerRpm() > 0.0f && tuning.blastPerBlock() > 0.0f);
    }

    @Test
    void skyTorpedoesApheCloseFusesAndBallisticFireControlOverJni() {
        try (NativeSimBridge bridge = new NativeSimBridge(8192, 8192)) {
            assertFalse(bridge.queueSolveFireControl(1, 100f, 0f, 0f, 0f, 0f, 0f, 0.5f, 9.81f, false));
            assertFalse(bridge.queueEvalTorpedoIntercept(1, 0, 100f, 50f, 20f, 10f, -1));
            assertFalse(bridge.queueEvalShellFuse(1, 0, 100f, 200f, 0f, 1f, 1f));

            final long shipSub = 0x0003_0004_8000_0077L;
            assertTrue(bridge.queueRegisterCanonicalShip(1, shipSub, 0));

            // 1) Fire-control ballistic intercept (low-arc, high-arc, g=0 railgun lead, and out-of-range unsolvable)!
            assertTrue(bridge.queueSolveFireControl(301, 220f, 25f, 90f, -20f, -2.5f, -22f, 95f, 9.81f, false));
            assertTrue(bridge.queueSolveFireControl(302, 220f, 25f, 90f, -20f, -2.5f, -22f, 95f, 9.81f, true));
            assertTrue(bridge.queueSolveFireControl(309, 100f, 0f, 0f, -100f, 0f, 0f, 100f, 0.0f, false));
            assertTrue(bridge.queueSolveFireControl(310, 5000f, 0f, 0f, 0f, 0f, 0f, 50f, 9.81f, false));

            // 2) Armored GREAT 2000mm Torpedo shrugs off light CIWS; Light 300mm dies (emitting FlakIntercept on shipSub);
            //    Boarding Pod breaches; Astral Rift emits shield-drain aura within 24m!
            assertTrue(bridge.queueEvalTorpedoIntercept(303, NativeSimBridge.TORPEDO_GREAT_SIEGE_2000, 480f, 60f, 16f, 40f, 0));
            assertTrue(bridge.queueEvalTorpedoIntercept(304, NativeSimBridge.TORPEDO_LIGHT_ANTISHIP_300, 35f, 60f, 16f, 40f, 0));
            assertTrue(bridge.queueEvalTorpedoIntercept(305, NativeSimBridge.TORPEDO_BOARDING_ASSAULT_POD, 190f, 15f, 20f, 2.0f, 0));
            assertTrue(bridge.queueEvalTorpedoIntercept(311, NativeSimBridge.TORPEDO_ELF_ASTRAL_RIFT, 85f, 0f, 0f, 18.0f, 0));

            // 3) APHE arms on 260mm steel (citadel burst), over-pens 50mm skiff; HE-VT close-fuse & Timed Flak airburst!
            assertTrue(bridge.queueEvalShellFuse(306, NativeSimBridge.SHELL_APHE_BASE_FUSE, 150f, 260f, 0.0f, 1.5f, 1.5f));
            assertTrue(bridge.queueEvalShellFuse(307, NativeSimBridge.SHELL_APHE_BASE_FUSE, 150f, 50f, 0.0f, 1.5f, 1.5f));
            assertTrue(bridge.queueEvalShellFuse(308, NativeSimBridge.SHELL_HE_VT_PROXIMITY, 120f, 0.0f, 5.0f, 2.0f, 0.0f));
            assertTrue(bridge.queueEvalShellFuse(312, NativeSimBridge.SHELL_FLAK_TIMED, 100f, 0.0f, 4.0f, 2.45f, 2.50f));

            // 4) Emit new TorpedoLaunch & RadarPing SFX over JNI
            assertTrue(bridge.queueEmitAudioCue(NativeSimBridge.SOUND_TORPEDO_LAUNCH, NativeSimBridge.AUDIO_PRIORITY_P0_CRITICAL, 0, shipSub, 0f, 0f, 0f, 1.1f, 1.0f, 0f, 0));
            assertTrue(bridge.queueEmitAudioCue(NativeSimBridge.SOUND_RADAR_PING, NativeSimBridge.AUDIO_PRIORITY_P1_COMBAT, 0, shipSub, 0f, 0f, 0f, 0.8f, 1.0f, 0f, 0));

            NativeSimBridge.StepSummary step = bridge.stepTick(1L, 0.05f, 0);
            assertEquals(NativeSimBridge.STATUS_OK, step.statusCode());
            assertEquals(0, step.nanSanitizedCount());

            float lowFlightT = 0f;
            float highFlightT = 0f;
            boolean sawZeroGrav = false;
            boolean sawUnsolvable = false;
            boolean sawGigFlying = false;
            boolean sawLightKilled = false;
            boolean sawBoardingBreach = false;
            boolean sawRiftAura = false;
            boolean sawFlakAudioOnShip = false;
            boolean sawTorpAudio = false;
            boolean sawRadarAudio = false;
            boolean sawApheCitadel = false;
            boolean sawApheOverpen = false;
            boolean sawCloseFuseAirburst = false;
            boolean sawTimedFlak = false;

            for (int i = 0; i < bridge.lastEventCount(); i++) {
                NativeSimBridge.SimEvent ev = bridge.readEvent(i);
                if (ev.opcode() == NativeSimBridge.EVT_FIRE_CONTROL_SOLUTION) {
                    switch (ev.tagOrBloc()) {
                        case 301 -> {
                            assertTrue(ev.fireControlSolvable());
                            lowFlightT = ev.fireControlFlightTimeSec();
                        }
                        case 302 -> {
                            assertTrue(ev.fireControlSolvable());
                            highFlightT = ev.fireControlFlightTimeSec();
                        }
                        case 309 -> {
                            assertTrue(ev.fireControlSolvable());
                            assertEquals(0.5f, ev.fireControlFlightTimeSec(), 0.01f);
                            sawZeroGrav = true;
                        }
                        case 310 -> {
                            assertFalse(ev.fireControlSolvable());
                            sawUnsolvable = true;
                        }
                    }
                } else if (ev.opcode() == NativeSimBridge.EVT_TORPEDO_STATUS) {
                    switch (ev.tagOrBloc()) {
                        case 303 -> {
                            assertEquals(NativeSimBridge.TORPEDO_GREAT_SIEGE_2000, ev.torpedoId());
                            assertEquals(NativeSimBridge.TORPEDO_STATUS_FLYING, ev.torpedoStatus());
                            assertEquals(0, ev.torpedoBurrowBlocks());
                            assertTrue(ev.torpedoRemainingHp() > 450f);
                            sawGigFlying = true;
                        }
                        case 304 -> {
                            assertEquals(NativeSimBridge.TORPEDO_STATUS_INTERCEPTED, ev.torpedoStatus());
                            assertEquals(0f, ev.torpedoRemainingHp(), 0.01f);
                            sawLightKilled = true;
                        }
                        case 305 -> {
                            assertEquals(NativeSimBridge.TORPEDO_STATUS_BOARDING_BREACHED, ev.torpedoStatus());
                            assertEquals(6, ev.torpedoBoardingTroops());
                            assertEquals(2, ev.torpedoBurrowBlocks());
                            sawBoardingBreach = true;
                        }
                        case 311 -> {
                            assertEquals(NativeSimBridge.TORPEDO_ELF_ASTRAL_RIFT, ev.torpedoId());
                            assertTrue(ev.torpedoShieldDrainAura() > 200f);
                            sawRiftAura = true;
                        }
                    }
                } else if (ev.opcode() == NativeSimBridge.EVT_SHELL_FUSE_RESULT) {
                    switch (ev.tagOrBloc()) {
                        case 306 -> {
                            assertEquals(NativeSimBridge.SHELL_APHE_BASE_FUSE, ev.shellFuseShellId());
                            assertEquals(NativeSimBridge.FUSE_APHE_CITADEL_BURST, ev.shellFuseOutcome());
                            assertTrue(ev.shellFuseInternalBlast() > 200f);
                            sawApheCitadel = true;
                        }
                        case 307 -> {
                            assertEquals(NativeSimBridge.FUSE_APHE_OVERPENETRATED, ev.shellFuseOutcome());
                            assertEquals(0f, ev.shellFuseInternalBlast(), 0.01f);
                            sawApheOverpen = true;
                        }
                        case 308 -> {
                            assertEquals(NativeSimBridge.FUSE_PROXIMITY_AIRBURST, ev.shellFuseOutcome());
                            assertTrue(ev.shellFuseTotalDamage() > 40f);
                            sawCloseFuseAirburst = true;
                        }
                        case 312 -> {
                            assertEquals(NativeSimBridge.SHELL_FLAK_TIMED, ev.shellFuseShellId());
                            assertEquals(NativeSimBridge.FUSE_PROXIMITY_AIRBURST, ev.shellFuseOutcome());
                            sawTimedFlak = true;
                        }
                    }
                } else if (ev.opcode() == NativeSimBridge.EVT_AUDIO_EMIT && ev.primaryU64() == shipSub) {
                    if (ev.audioSoundId() == NativeSimBridge.SOUND_FLAK_INTERCEPT) {
                        sawFlakAudioOnShip = true;
                    } else if (ev.audioSoundId() == NativeSimBridge.SOUND_TORPEDO_LAUNCH) {
                        sawTorpAudio = true;
                    } else if (ev.audioSoundId() == NativeSimBridge.SOUND_RADAR_PING) {
                        sawRadarAudio = true;
                    }
                }
            }

            assertTrue(lowFlightT > 1.0f && highFlightT > lowFlightT);
            assertTrue(sawZeroGrav && sawUnsolvable);
            assertTrue(sawGigFlying && sawLightKilled && sawBoardingBreach && sawRiftAura);
            assertTrue(sawFlakAudioOnShip && sawTorpAudio && sawRadarAudio);
            assertTrue(sawApheCitadel && sawApheOverpen && sawCloseFuseAirburst && sawTimedFlak);
        }
    }

    @Test
    void carrierStrikeWingsAndAaFlakEngagementOverJniAbiV8() {
        try (NativeSimBridge bridge = new NativeSimBridge(16384, 16384)) {
            final long carrierSub = 0x00AA_BBCC_8000_0042L;
            assertTrue(bridge.queueRegisterCanonicalShip(400, carrierSub, 0));

            // Invalid AA / Carrier inputs must be rejected cleanly before JNI.
            assertFalse(bridge.queueEvalAaEngagement(401, 0, NativeSimBridge.AA_FLAK_HEVT, 6, 200f, 5f, 0f, 450f, 0));
            assertFalse(bridge.queueEvalAaEngagement(402, NativeSimBridge.CRAFT_TORPEDO_BOMBER, 9, 6, 200f, 5f, 0f, 450f, 0));
            assertFalse(bridge.queueEvalAaEngagement(403, NativeSimBridge.CRAFT_TORPEDO_BOMBER, NativeSimBridge.AA_FLAK_HEVT, 6, Float.NaN, 5f, 0f, 450f, 0));
            assertFalse(bridge.queueEvalAaEngagement(404, NativeSimBridge.CRAFT_TORPEDO_BOMBER, NativeSimBridge.AA_FLAK_HEVT, 6, 200f, 5f, 0f, 450f, -2));
            assertFalse(bridge.queueEvalAaEngagement(405, NativeSimBridge.CRAFT_TORPEDO_BOMBER, NativeSimBridge.AA_FLAK_HEVT, 6, 200f, 5f, 0f, 450f, NativeSimBridge.MAX_SHIPS));
            assertFalse(bridge.queueLaunchStrikeWing(406, 0, 0, 6, 0, 200f, 0f, 0f));
            assertFalse(bridge.queueLaunchStrikeWing(407, NativeSimBridge.CRAFT_TORPEDO_BOMBER, 4, 6, 0, 200f, 0f, 0f));
            assertFalse(bridge.queueLaunchStrikeWing(408, NativeSimBridge.CRAFT_TORPEDO_BOMBER, 0, 6, -2, 200f, 0f, 0f));
            assertFalse(bridge.queueLaunchStrikeWing(409, NativeSimBridge.CRAFT_TORPEDO_BOMBER, 0, 6, 0, Float.POSITIVE_INFINITY, 0f, 0f));
            assertFalse(bridge.queueLaunchStrikeWing(409, NativeSimBridge.CRAFT_TORPEDO_BOMBER, 0, 6, 0, 3.0e38f, 0f, 0f));

            // 1. Launch 6 Solaric Torpedo Bombers toward a target 100m away (tag=1 tests non-collision with phase=1!) + evaluate HE-VT Flak AA.
            assertTrue(bridge.queueLaunchStrikeWing(
                1, NativeSimBridge.CRAFT_TORPEDO_BOMBER, 0, 6, 0, 100.0f, 0.0f, 0.0f
            ));
            assertTrue(bridge.queueEvalAaEngagement(
                411, NativeSimBridge.CRAFT_TORPEDO_BOMBER, NativeSimBridge.AA_FLAK_HEVT, 6,
                210.0f, 5.0f, 0.05f, 450.0f, 0
            ));

            NativeSimBridge.StepSummary step = bridge.stepTick(1L, 0.05f, 0);
            assertEquals(NativeSimBridge.ABI_VERSION, step.abiVersion());
            assertEquals(NativeSimBridge.STATUS_OK, step.statusCode());

            boolean sawLaunchStatus = false;
            boolean sawCatapultVfx = false;
            boolean sawCatapultAudio = false;
            boolean sawAaResult = false;
            boolean sawFlakVfx = false;
            boolean sawFlakAirburstAudio = false;

            for (int i = 0; i < bridge.lastEventCount(); i++) {
                NativeSimBridge.SimEvent ev = bridge.readEvent(i);
                if (ev.opcode() == NativeSimBridge.EVT_STRIKE_WING_STATUS && ev.tagOrBloc() == 1) {
                    assertEquals(NativeSimBridge.STRIKE_PHASE_OUTBOUND, ev.strikeWingPhase());
                    assertEquals(NativeSimBridge.CRAFT_TORPEDO_BOMBER, ev.strikeWingKind());
                    assertEquals(6, ev.strikeWingCraftAlive());
                    sawLaunchStatus = true;
                } else if (ev.opcode() == NativeSimBridge.EVT_AA_ENGAGEMENT_RESULT && ev.tagOrBloc() == 411) {
                    assertTrue(ev.aaFlakBurstTriggered());
                    assertTrue(ev.aaCraftDestroyed() >= 4, "HE-VT Flak should destroy >=4/6 clustered bombers");
                    assertEquals(6 - ev.aaCraftDestroyed(), ev.aaCraftSurviving());
                    assertTrue(ev.aaPayloadDeliveredFrac() < 0.45f);
                    assertTrue(ev.aaRadarLockQuality() > 0.35f);
                    sawAaResult = true;
                } else if (ev.opcode() == NativeSimBridge.EVT_VFX_EMIT && ev.primaryU64() == carrierSub) {
                    if (ev.vfxKind() == NativeSimBridge.VFX_CARRIER_LAUNCH) {
                        sawCatapultVfx = true;
                    } else if (ev.vfxKind() == NativeSimBridge.VFX_FLAK_AIRBURST) {
                        sawFlakVfx = true;
                    }
                } else if (ev.opcode() == NativeSimBridge.EVT_AUDIO_EMIT && ev.primaryU64() == carrierSub) {
                    if (ev.audioSoundId() == NativeSimBridge.SOUND_CARRIER_CATAPULT) {
                        sawCatapultAudio = true;
                    } else if (ev.audioSoundId() == NativeSimBridge.SOUND_AA_FLAK_AIRBURST) {
                        sawFlakAirburstAudio = true;
                    }
                }
            }

            assertTrue(sawLaunchStatus && sawCatapultVfx && sawCatapultAudio);
            assertTrue(sawAaResult && sawFlakVfx && sawFlakAirburstAudio);

            // 2. Step simulation ticks until the zero-GC bomber wing completes its attack run and returns.
            float deliveredPayload = 0.0f;
            boolean sawAttackPhase = false;
            boolean sawReturnPhase = false;
            for (long t = 2; t <= 80; t++) {
                NativeSimBridge.StepSummary s = bridge.stepTick(t, 0.1f, 0);
                assertEquals(NativeSimBridge.STATUS_OK, s.statusCode());
                for (int i = 0; i < bridge.lastEventCount(); i++) {
                    NativeSimBridge.SimEvent ev = bridge.readEvent(i);
                    if (ev.opcode() == NativeSimBridge.EVT_STRIKE_WING_STATUS) {
                        assertEquals(0, ev.tagOrBloc(), "step updates must not collide with command tags");
                        if (ev.strikeWingPhase() == NativeSimBridge.STRIKE_PHASE_ATTACK_RUN) {
                            sawAttackPhase = true;
                            deliveredPayload += ev.strikeWingPayloadDelivered();
                        } else if (ev.strikeWingPhase() == NativeSimBridge.STRIKE_PHASE_RETURNING) {
                            sawReturnPhase = true;
                        }
                    }
                }
            }
            assertTrue(sawAttackPhase && sawReturnPhase, "wing must transition through AttackRun and Returning");
            assertTrue(deliveredPayload > 800.0f, "6 torpedo bombers must deliver >800 payload on attack run");
        }
    }

    @Test
    void boundedServerLagCompensationOverJniAbiV9() {
        try (NativeSimBridge bridge = new NativeSimBridge(16384, 16384)) {
            assertTrue(bridge.queueRegisterCanonicalShip(500, 0x0000_0000_0000_002AL, 1));
            assertEquals(NativeSimBridge.STATUS_OK, bridge.stepTick(1L, 0.05f, 0).statusCode());

            // Negative input checks
            assertFalse(bridge.queueRecordShipPose(501, -1, 0f, 120f, 0f, 6f));
            assertFalse(bridge.queueRecordShipPose(502, 0, Float.NaN, 120f, 0f, 6f));
            assertFalse(bridge.queueLagCompRaycast(503, 0, -1, 0f, 120f, -50f, 0f, 0f, 200f));

            // Record fast moving ship along +X at 1 block/tick across ticks 10..=20
            for (long t = 10L; t <= 20L; t++) {
                assertTrue(bridge.queueRecordShipPose(510 + (int) t, 0, (float) t, 120.0f, 0.0f, 6.0f));
                assertEquals(NativeSimBridge.STATUS_OK, bridge.stepTick(t, 0.05f, 0).statusCode());
            }

            // At tick 20:
            // (1) 150ms (3-tick) gunner aiming along +Z (using unwrapped yaw = 2*PI to test modulo wrap!) hits tick 17 pose.
            // (2) 500ms (10-tick) lag-switcher aiming from x=8 is CLAMPED to 4 ticks (x=16, dist 8 > 6) -> MISS!
            assertTrue(bridge.queueLagCompRaycast(601, 0, 3, 12.0f, 120.0f, -50.0f, (float) (2.0 * Math.PI), 0.0f, 200.0f));
            assertTrue(bridge.queueLagCompRaycast(602, 0, 10, 8.0f, 120.0f, -50.0f, 0.0f, 0.0f, 200.0f));
            NativeSimBridge.StepSummary res = bridge.stepTick(20L, 0.0f, NativeSimBridge.FLAG_COMMANDS_ONLY);
            assertEquals(NativeSimBridge.ABI_VERSION, res.abiVersion());
            assertEquals(NativeSimBridge.STATUS_OK, res.statusCode());

            boolean saw150msHit = false;
            boolean saw500msBlocked = false;
            for (int i = 0; i < bridge.lastEventCount(); i++) {
                NativeSimBridge.SimEvent ev = bridge.readEvent(i);
                if (ev.opcode() == NativeSimBridge.EVT_LAG_COMP_HIT_RESULT) {
                    if (ev.tagOrBloc() == 601) {
                        assertTrue(ev.lagCompHit(), "150ms gunner must hit historical tick 17 pose");
                        assertEquals(3, ev.lagCompClampedRewindTicks());
                        assertTrue(ev.lagCompImpactAngleDeg() > 40.0f && ev.lagCompImpactAngleDeg() < 70.0f);
                        saw150msHit = true;
                    } else if (ev.tagOrBloc() == 602) {
                        assertFalse(ev.lagCompHit(), "500ms lag-switch must be clamped to 200ms and miss");
                        assertEquals(4, ev.lagCompClampedRewindTicks());
                        saw500msBlocked = true;
                    }
                }
            }
            assertTrue(saw150msHit && saw500msBlocked);
        }
    }

    /** One batch holds four commands here, and the nearest of nine shields stands last in the line. */
    @Test
    void aShotPastMoreShieldsThanABatchHoldsStillMeetsTheNearest() {
        try (NativeSimBridge bridge = new NativeSimBridge(NativeSimBridge.INPUT_HEADER_SIZE + 4 * NativeSimBridge.COMMAND_SIZE, 8192)) {
            ShieldCommands out = bridge.shields();
            assertEquals(4, out.room());
            for (int id = 1; id <= 9; id++) {
                out.place(id, 1, false, BlockPos.ZERO, ShieldSource.Maker.PROJECTOR, NativeSimBridge.SHIELD_TYPE_KINETIC_DEFLECTOR);
                out.restore(id, 1.0f, 1.0f, 0.0f, 0.0f, false);
                bridge.stepTick(1L, 0.0f, NativeSimBridge.FLAG_COMMANDS_ONLY);
            }
            out.shot(0, NativeSimBridge.DMG_KINETIC_AP, 10.0f, 1.0f);
            for (int id = 9; id >= 1; id--) {
                if (out.room() == 1) {
                    out.hold();
                    bridge.stepTick(1L, 0.0f, NativeSimBridge.FLAG_COMMANDS_ONLY);
                    assertEquals(0, bridge.lastEventCount(), "nobody pays before all are known");
                }
                out.path(id, new Vec3(-20.0 - id, 0.0, 0.0), new Vec3(4.0 - id, 0.0, 0.0));
            }
            bridge.stepTick(1L, 0.0f, NativeSimBridge.FLAG_COMMANDS_ONLY);
            assertEquals(NativeSimBridge.EVT_SHIELD_HIT, bridge.readEvent(0).opcode());
            assertEquals(1, bridge.readEvent(0).shieldId());
            while (out.room() > 0) {
                out.power(1, 1.0f);
            }
            assertThrows(IllegalStateException.class, () -> out.remove(1), "a command about a shield is never lost in silence");
        }
    }

    /** What is left of a shield is saved to the last digit. A detour over the share made 20.000002 of 20. */
    @Test
    void aSavedShieldComesBackToTheLastDigit() {
        try (NativeSimBridge bridge = new NativeSimBridge(4096, 4096)) {
            ShieldCommands out = bridge.shieldsNow();
            out.place(7, 1, false, BlockPos.ZERO, ShieldSource.Maker.PROJECTOR, NativeSimBridge.SHIELD_TYPE_BALANCED_HEX);
            for (float left : new float[] {20.0f, 0.1f, 33.333f, 599.99994f}) {
                out.restore(7, left, 600.0f, 0.0f, 0.0f, false);
                bridge.sendShieldsNow();
                int at = bridge.mirrorIndex(7);
                assertEquals(left, bridge.mirrorStrength(at));
                assertEquals(600.0f, bridge.mirrorFullStrength(at));
            }
        }
    }

    @Test
    void onlyItsOwnThreadUsesTheSimulationAndOnlyOnceAtATime() throws InterruptedException {
        try (NativeSimBridge bridge = new NativeSimBridge(4096, 4096)) {
            ShieldCommands now = bridge.shieldsNow();
            now.place(7, 1, false, BlockPos.ZERO, ShieldSource.Maker.PROJECTOR, NativeSimBridge.SHIELD_TYPE_BALANCED_HEX);
            now.restore(7, 0.5f, 1.0f, 0.0f, 0.0f, false);
            bridge.sendShieldsNow();
            now.blast(1, 8.0f, 5.0f);

            List<Runnable> uses = List.of(
                bridge::begin, bridge::shields, bridge::shieldsNow, bridge::sendShieldsNow, () -> bridge.mirrorIndex(7),
                () -> bridge.stepTick(1L, 0.0f, NativeSimBridge.FLAG_COMMANDS_ONLY), bridge::close
            );
            int[] refused = {0};
            Thread other = new Thread(() -> {
                for (Runnable use : uses) {
                    try {
                        use.run();
                    } catch (IllegalStateException e) {
                        refused[0]++;
                    }
                }
            });
            other.start();
            other.join();
            assertEquals(uses.size(), refused[0]);

            bridge.begin();
            assertThrows(IllegalStateException.class, bridge::begin, "a second use inside the first");
            bridge.end();
            bridge.begin();
            bridge.end();

            // Neither has touched what was queued or known.
            now.blastAt(7, BlockPos.ZERO, new Vec3(0.5, 0.5, 9.0));
            assertEquals(300.0f, bridge.mirrorStrength(bridge.mirrorIndex(7)));
            assertEquals(1, bridge.sendShieldsNow());
        }
    }
}
