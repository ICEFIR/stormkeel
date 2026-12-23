package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.Map;
import java.util.Random;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.Test;

class JointsTest {
    private static Joints copy(Joints of) {
        Joints out = new Joints();
        out.load(of.tell());
        return out;
    }

    @Test
    void aJointStopsRightOnItsGoal() {
        Joints joints = new Joints();
        assertTrue(joints.to("yaw", 10, 0.7, 100));
        assertEquals(0, joints.at("yaw", 100));
        assertEquals(3.5, joints.at("yaw", 105), 1e-12);
        assertEquals(3.85, joints.at("yaw", 105.5), 1e-12, "between two ticks");
        assertTrue(joints.goes("yaw", 114));
        assertEquals(10, joints.at("yaw", 115), "not a bit beyond");
        assertFalse(joints.goes("yaw", 115));
        assertTrue(joints.to("yaw", -4, 2, 120), "and back, with a pace that has no sign");
        assertEquals(6, joints.at("yaw", 122), 1e-12);
        assertEquals(-4, joints.at("yaw", 1_000_000));
        assertEquals(0, joints.at("nobody", 5), "whom nobody moved is at rest");
    }

    /** As the wheel's: it runs on, is stopped where it is and goes on with its old pace. */
    @Test
    void whatHasNoGoalRunsOn() {
        Joints joints = new Joints();
        assertNull(joints.first());
        assertTrue(joints.on("wheel", -4, 0));
        assertEquals("wheel", joints.first());
        assertEquals(-4e6, joints.at("wheel", 1_000_000), 1e-6);
        assertTrue(joints.goes("wheel", 1_000_000));
        assertTrue(joints.stop("wheel", 10));
        assertEquals(-40, joints.at("wheel", 500));
        assertFalse(joints.goes("wheel", 500));
        assertFalse(joints.stop("wheel", 501), "it stands, so there is nothing to tell");
        assertTrue(joints.again("wheel", 500));
        assertEquals(-44, joints.at("wheel", 501));
    }

    /** Stopped on its way, it still ends at its goal, also when it was stored in between. */
    @Test
    void aStoppedJointKeepsItsGoal() {
        Joints joints = new Joints();
        joints.to("yaw", 10, 1, 0);
        assertTrue(joints.stop("yaw", 4));
        Joints back = new Joints();
        back.load(joints.save(50));
        back.wake(50);
        for (Joints one : new Joints[] {joints, back}) {
            assertEquals(4, one.at("yaw", 50));
            assertFalse(one.goes("yaw", 50));
            assertTrue(one.again("yaw", 50));
            assertEquals(5, one.at("yaw", 51));
            assertEquals(10, one.at("yaw", 1000));
        }
        joints.on("fan", 0, 0);
        joints.stop("fan", 1);
        assertFalse(joints.again("fan", 2), "without a pace there is nothing to go on with");
    }

    /** All wait at one moment and go on from there as if nothing had been. What is ordered meanwhile begins afterwards. */
    @Test
    void theyWaitTogetherAndGoOn() {
        Joints joints = new Joints(), never = new Joints();
        for (Joints one : new Joints[] {joints, never}) {
            one.to("yaw", 10, 1, 100);
            one.on("wheel", -4, 100);
        }
        joints.waitAt(103);
        assertTrue(joints.waiting() && joints.goes("yaw", 110), "it still has a way to go");
        assertEquals(3, joints.at("yaw", 500));
        assertTrue(joints.on("fan", 2, 105));
        assertTrue(joints.stop("wheel", 106));
        assertEquals(-12, joints.at("wheel", 500));
        Joints stored = new Joints();
        stored.load(joints.save(120));
        stored.wake(120);
        assertEquals(4, stored.at("yaw", 121), "the world does not keep a wait");
        joints.goOn(120);
        for (int k = 0; k < 20; k++) {
            assertEquals(never.at("yaw", 103 + k), joints.at("yaw", 120 + k), 1e-12);
        }
        assertEquals(4, joints.at("fan", 122), 1e-12);
        assertEquals(-12, joints.at("wheel", 130));
    }

    /** Only what changes something is told to the clients. */
    @Test
    void theSameOrderAgainChangesNothing() {
        Joints joints = new Joints();
        assertTrue(joints.to("yaw", 10, 1, 0));
        assertFalse(joints.to("yaw", 10, 1, 3));
        assertEquals(5, joints.at("yaw", 5), 1e-12);
        assertTrue(joints.to("yaw", 12, 1, 3), "another goal does");
        assertEquals(5, joints.at("yaw", 5), 1e-12, "without a jump");
    }

    /** One who comes late, at any tick, sees what everybody sees. */
    @Test
    void aLateComerAgreesToTheLastBit() {
        Random random = new Random(1);
        Joints joints = new Joints();
        long now = 0;
        for (int i = 0; i < 2000; i++) {
            now += random.nextInt(30);
            String name = "joint" + random.nextInt(5);
            switch (random.nextInt(4)) {
                case 0, 1 -> joints.to(name, random.nextDouble() * 100 - 50, random.nextDouble() * 3, now);
                case 2 -> joints.on(name, random.nextDouble() * 6 - 3, now);
                default -> {
                    if (!joints.stop(name, now)) {
                        joints.again(name, now);
                    }
                }
            }
            Joints late = copy(joints);
            for (int k = 0; k < 5; k++) {
                double then = now + random.nextDouble() * 60;
                assertEquals(joints.at("joint" + k, then), late.at("joint" + k, then), "step " + i);
            }
            assertEquals(joints.tell(), late.tell());
        }
    }

    /** Unloaded for a long time, all of them go on from where they stood, with the way they still had. */
    @Test
    void whileNobodyIsThereNothingMoves() {
        Joints joints = new Joints(), back = new Joints();
        joints.to("yaw", 10, 1, 100);
        joints.on("wheel", -4, 100);
        joints.on("fan", 2, 100);
        joints.stop("fan", 102);
        back.load(joints.save(104));
        assertEquals(4, back.at("yaw", 9000), "before it is woken it stands");
        back.wake(9000);
        for (int k = 0; k < 20; k++) {
            for (String name : new String[] {"yaw", "wheel", "fan"}) {
                assertEquals(joints.at(name, 104 + k), back.at(name, 9000 + k), 1e-12, name);
                assertEquals(joints.goes(name, 104 + k), back.goes(name, 9000 + k), name);
            }
        }
        assertTrue(back.again("fan", 9000));
        assertEquals(6, back.at("fan", 9001), 1e-12, "it still knows its pace");
        back.wake(9010);
        assertEquals(10, back.at("yaw", 9006), "only the sleeping are woken");
    }

    @Test
    void damagedEntriesAreLeftOut() {
        Joints good = new Joints();
        good.to("yaw", 10, 1, 0);
        ListTag tags = good.tell();
        CompoundTag twice = tags.getCompound(0).copy(), odd = twice.copy(), far = twice.copy(), unnamed = twice.copy();
        twice.putDouble("goal", 99);
        odd.putString("name", "odd");
        odd.putDouble("pace", Double.NaN);
        far.putString("name", "far");
        far.putDouble("goal", Double.POSITIVE_INFINITY);
        unnamed.remove("name");
        tags.add(twice);
        tags.add(odd);
        tags.add(far);
        tags.add(unnamed);
        for (int i = 0; i < 2 * Joints.MOST; i++) {
            CompoundTag more = tags.getCompound(0).copy();
            more.putString("name", "more" + i);
            tags.add(more);
        }
        Joints joints = new Joints();
        joints.load(tags);
        assertEquals(10, joints.at("yaw", 1000), "the first entry of a joint counts");
        assertEquals(0, joints.at("odd", 1000) + joints.at("far", 1000));
        assertEquals(Joints.MOST, joints.tell().size());
        assertFalse(joints.to("one too many", 1, 1, 0) || joints.to("yaw", Double.NaN, 1, 0) || joints.on("yaw", Double.POSITIVE_INFINITY, 0));
    }

    /** A joint that follows another one, a part that stands still and a name nobody has are given no say. */
    @Test
    void onlyJointsThatLeadHaveASay() throws IOException {
        Machine machine = Machine.read("engine", JsonParser.parseString(MachineTest.text("engine.json")).getAsJsonObject());
        Joints joints = new Joints();
        for (String name : new String[] {"wheel", "tap", "head", "base", "nobody"}) {
            joints.to(name, 30, 1, 0);
        }
        assertEquals(Map.of(machine.part("wheel"), 30.0, machine.part("tap"), 30.0), joints.at(machine, 1000));
    }
}
