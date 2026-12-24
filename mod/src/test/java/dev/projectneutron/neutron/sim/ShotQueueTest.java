package dev.projectneutron.neutron.sim;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The shots of a tick through the queue the game uses, into Rust and back: every hit belongs to the shot that made it. */
class ShotQueueTest {
    private static final int RESERVE = 5;
    private static final Vec3[] HITS = {new Vec3(-20.0, 0.0, 0.0), new Vec3(0.0, 0.0, 0.0)};
    private static final Vec3[] MISSES = {new Vec3(-20.0, 9.0, 0.0), new Vec3(0.0, 9.0, 0.0)};

    private final List<String> hits = new ArrayList<>();
    private int batches;

    /** The strength left of a shield of 600 points after shots A, B and C, with so many free commands before B. */
    private float fire(int freeBeforeB, List<ShotQueue.Way> waysOfB) {
        hits.clear();
        batches = 0;
        try (NativeSimBridge bridge = new NativeSimBridge(NativeSimBridge.INPUT_HEADER_SIZE + 64 * NativeSimBridge.COMMAND_SIZE, 1 << 16)) {
            ShieldCommands out = bridge.shields();
            for (int id = 1; id <= 40; id++) {
                bridge.shieldsNow().place(id, 1, false, BlockPos.ZERO, ShieldSource.Maker.PROJECTOR, NativeSimBridge.SHIELD_TYPE_BALANCED_HEX);
                bridge.shieldsNow().restore(id, 1.0f, 1.0f, 0.0f, 0.0f, false);
            }
            bridge.sendShieldsNow();
            ShotQueue<String> shots = new ShotQueue<>(RESERVE);
            Runnable send = () -> {
                bridge.stepTick(1L, 0.0f, NativeSimBridge.FLAG_COMMANDS_ONLY);
                for (int i = 0; i < bridge.lastEventCount(); i++) {
                    if (bridge.readEvent(i).opcode() == NativeSimBridge.EVT_SHIELD_HIT) {
                        hits.add(shots.get(bridge.readEvent(i).tagOrBloc()) + " at " + bridge.readEvent(i).shieldId());
                    }
                }
                shots.clear();
                batches++;
            };
            while (out.room() > freeBeforeB + 2) {
                out.power(1, 1.0f); // whatever else is in the batch
            }
            shots.add(out, () -> { }, "A", NativeSimBridge.DMG_KINETIC_AP, 1.0f, 1.0f, List.of(new ShotQueue.Way(1, MISSES)));
            assertEquals(freeBeforeB, out.room());
            shots.add(out, send, "B", NativeSimBridge.DMG_KINETIC_AP, 5.0f, 1.0f, waysOfB);
            shots.add(out, send, "C", NativeSimBridge.DMG_KINETIC_AP, 5.0f, 1.0f, List.of(new ShotQueue.Way(1, MISSES)));
            send.run();
            float left = 0.0f;
            for (int id = 1; id <= 40; id++) {
                left += bridge.mirrorStrength(bridge.mirrorIndex(id)) - 600.0f;
            }
            return 600.0f + left;
        }
    }

    /** With exactly eight free commands B was split and lost its number: its hit counted as one of C. */
    @Test
    void aHitBelongsToItsShotHoweverFullTheBatchIs() {
        for (int free = RESERVE + 4; free <= 20; free++) {
            assertEquals(580.0f, fire(free, List.of(new ShotQueue.Way(1, HITS))), "one shot of 5 half hearts pays 20 points, once; free: " + free);
            assertEquals(List.of("B at 1"), hits, "free: " + free);
        }
        assertEquals(580.0f, fire(8, List.of(new ShotQueue.Way(1, HITS))));
        assertEquals(List.of("B at 1"), hits);
        assertEquals(2, batches, "B had to begin a batch");
    }

    /** B passes 40 shields in three pieces each, far more than a batch holds. Only the one it meets first pays. */
    @Test
    void aShotThatIsSplitKeepsItsNumber() {
        List<ShotQueue.Way> ways = new ArrayList<>();
        for (int id = 1; id <= 40; id++) {
            double later = 3.0 - 0.05 * id; // the last in the line is the nearest
            ways.add(new ShotQueue.Way(id, new Vec3[] {new Vec3(-24.0 - later, 0.0, 0.0), new Vec3(-16.0 - later, 0.0, 0.0), new Vec3(-8.0 - later, 0.0, 0.0), new Vec3(-later, 0.0, 0.0)}));
        }
        for (int free : new int[] {8, 9, 12, 30}) {
            assertEquals(580.0f, fire(free, ways), 0.001f, "free: " + free);
            assertEquals(List.of("B at 40"), hits, "free: " + free);
            assertTrue(batches > 4, "it must be split, there were " + batches + " batches");
        }
    }
}
