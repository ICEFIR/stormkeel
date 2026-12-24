package dev.projectneutron.neutron.crane;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.crane.CraneShells.Shell;
import dev.projectneutron.neutron.crane.CraneTrip.Hang;
import dev.projectneutron.neutron.crane.CraneTrip.Pose;
import dev.projectneutron.neutron.crane.CraneWork.Order;
import dev.projectneutron.neutron.crane.CraneWork.Seen;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

/** The invented crane of {@link CranePlannerTest}, with three trays. */
class CraneWorkTest {
    static final CraneKind KIND = new CraneKind(CranePlannerTest.SHAPE, 2.5, 1, "iron", 8, 17, 11, List.of(-8.0, 0.0, 8.0));

    private final CraneField field = new CraneField(0, -28, 60, 28);
    private CraneWork crane = new CraneWork(KIND);

    /** Runs until it has nothing to do, and returns the tick. */
    private long run(long now, boolean free) {
        for (int idle = 0; idle < 3; now++) {
            crane.tick(now);
            idle = crane.next(field, free, now) || crane.busy() ? 0 : idle + 1;
        }
        return now;
    }

    @Test
    void fromTheDeckIntoTheTraysAndTheGuns() {
        int a = crane.put("iron", 44, -15, 3), b = crane.put("iron", 20, 1, 3), c = crane.put("iron", 32, 15, 3), powder = crane.put("powder", 20, 10, 3);
        long now = run(0, false);
        assertEquals(Set.of(0, 1, 2), crane.held().keySet());       // they hang ready over the trays until the way down is free
        crane.at(now).grabs().forEach(grab -> assertEquals(17, grab.z()));
        now = run(now, true);
        assertEquals(List.of(a, b, c), crane.trays().values().stream().map(Shell::id).toList());
        assertTrue(crane.held().isEmpty());
        assertEquals(a, crane.feed(0).id());
        assertEquals(null, crane.feed(0));
        int d = crane.put("iron", 40, -5, 3);
        run(now, true);
        assertEquals(d, crane.trays().get(0).id());
        assertEquals(powder, crane.deck().all().iterator().next().id());
    }

    @Test
    void nothingIsLaidIntoTheWayDownToTheTrays() {
        assertEquals(0, crane.put("iron", 13, 0, 3));
        assertEquals(0, crane.put("iron", 8, 11.5, 3));
        assertEquals(1, crane.put("iron", 13.5, 0, 3));
        assertEquals(2, crane.put("iron", 8, 12, 3));
    }

    @Test
    void theNumberOfAShellInATrayIsNotGivenAgain() {
        crane.put("iron", 20, 0, 3);
        run(0, true);
        CompoundTag tag = crane.save(5000);
        tag.putInt("next", 1);
        assertEquals(2, CraneWork.read(KIND, tag).put("iron", 20, 0, 3));
    }

    @Test
    void stopMeansStop() {
        crane.put("iron", 44, 0, 3);
        assertTrue(crane.order(Order.STOP));
        assertFalse(crane.order(Order.STOP));
        assertFalse(crane.next(field, true, 0));
        crane.order(Order.READY);
        assertTrue(crane.next(field, true, 0));
        assertTrue(crane.busy());
        assertThrows(IllegalStateException.class, () -> crane.put("iron", 20, 0, 3));
    }

    @Test
    void aBrokenTripLosesNothing() {
        int id = crane.put("iron", 44, 0, 3);
        crane.next(field, true, 0);
        long now = 0;
        while (crane.at(now).grabs().get(1).shut() == 0) {
            now++;
        }
        Pose jaws = crane.at(now);
        assertFalse(crane.cut(now), "a shell is held or it is not");
        assertEquals(jaws, crane.at(now));
        while (!crane.cut(now)) {
            now++;
        }
        assertEquals(id, crane.held().get(1).id());
        assertEquals(1, crane.at(now).grabs().get(1).shut());
        assertEquals(44, crane.at(now).x());
        run(now, true);
        assertEquals(id, crane.trays().get(1).id());
    }

    /**
     * Whole lives by chance. A second crane knows only what the players are told, a third one is what the world would read. No shell is ever lost,
     * doubled or renamed, nothing is touched, and all three agree at every moment.
     */
    @Test
    void livesByChance() {
        int fed = 0;
        for (int life = 1; life <= 25; life++) {
            fed += live(new Random(life * 101L), 2500);
        }
        assertTrue(fed > 80, "only " + fed + " shells came to the guns");
    }

    static int live(Random chance, int ticks) {
        CraneField field = new CraneField(0, -28, 60, 28);
        double[][] columns = new double[60][56];
        for (int i = chance.nextInt(8); i > 0; i--) {
            int x = 12 + chance.nextInt(38), y = -17 + chance.nextInt(34);
            field.set(x, y, columns[x][y + 28] = 1 + chance.nextInt(8));
        }
        CraneWork crane = new CraneWork(KIND);
        Set<Integer> all = new TreeSet<>();
        long now = chance.nextInt(1000);
        CraneWork told = CraneWork.read(KIND, crane.tell());
        int fed = 0;
        boolean free = true;
        for (int i = 0; i < ticks; i++, now++) {
            boolean change = crane.tick(now);
            if (chance.nextInt(40) == 0) {
                free = chance.nextInt(3) != 0;
            }
            if (chance.nextInt(60) == 0 && crane.cut(now)) {                 // something was built, or somebody laid a shell there
                change = true;
                double x = 8 + chance.nextInt(43), y = -15 + chance.nextInt(31);
                Pose at = crane.at(now);
                if (at.grabs().stream().noneMatch(grab -> Math.abs(x - at.x()) < 6 && Math.abs(y - grab.y()) < 5)) {
                    int id = columns[(int) x][(int) y + 28] > 0 ? 0 : crane.put("iron", x, y, 9);
                    assertTrue(id == 0 || all.add(id), "a number was given twice");
                }
            }
            if (chance.nextInt(200) == 0) {
                change |= crane.order(chance.nextInt(3) == 0 ? Order.STOP : Order.READY);
            }
            if (chance.nextInt(100) == 0) {
                Shell shell = crane.feed(chance.nextInt(3));
                if (shell != null) {
                    change = true;
                    fed++;
                    assertTrue(all.remove(shell.id()), "the guns got a shell that is not there");
                }
            }
            if (chance.nextInt(80) == 0) {                                   // somebody stood in the way
                int waits = 1 + chance.nextInt(20);
                Pose before = crane.at(now);
                crane.shift(waits);
                now += waits;
                assertEquals(before, crane.at(now));
                change = true;
            }
            if (chance.nextInt(150) == 0) {                                  // saved, and read much later
                Pose before = crane.at(now);
                crane = CraneWork.read(KIND, crane.save(now));
                assertEquals(before, crane.at(now + 12345), "it moves although nobody is there");
                now += chance.nextInt(5000);
                crane.wake(now);
                assertEquals(before, crane.at(now));
                change = true;
            }
            change |= crane.next(field, free, now);
            if (change) {
                told = CraneWork.read(KIND, crane.tell());
            }
            for (double tick : new double[] {now, now + chance.nextDouble()}) {
                assertEquals(crane.at(tick), told.at(tick));
                assertEquals(crane.seen(tick), told.seen(tick));
            }
            check(crane, columns, all, now);
        }
        return fed;
    }

    private static void check(CraneWork crane, double[][] columns, Set<Integer> all, long now) {
        List<Seen> seen = crane.seen(now);
        Set<Integer> ids = new HashSet<>();
        seen.forEach(one -> assertTrue(ids.add(one.shell().id()), "shell " + one.shell().id() + " is in two places"));
        assertEquals(all, ids);
        Pose at = crane.at(now);
        assertTrue(KIND.shape().holds(at), at.toString());
        List<Shell> lying = seen.stream().filter(one -> one.grab() < 0 && one.tray() < 0).map(Seen::shell).toList();
        for (int g = 0; g < 3; g++) {
            Hang grab = at.grabs().get(g);
            int mine = g;
            boolean full = seen.stream().anyMatch(one -> one.grab() == mine);
            assertTrue(!full || grab.shut() > 0, "a shell hangs in an open grab");
            List<Shell> others = lying.stream().filter(shell -> shell.x() != at.x() || shell.y() != grab.y()).toList();      // it is right above that one
            double top = CraneSearchTest.highest(columns, others, at.x() - 3, at.x() + 3, grab.y() - 3, grab.y() + 3);
            assertTrue(top <= grab.z() - 2 + 1e-6, "grab " + g + " touches something at " + at);
        }
    }

    @Test
    void aSaveThatDoesNotFitKeepsEveryShell() {
        for (int i = 0; i < 5; i++) {
            crane.put("iron", 20 + 6 * i, 0, 3);
        }
        run(0, true);
        crane.put("iron", 14, 12, 3);
        crane.feed(1);
        assertTrue(crane.next(field, true, 5000));
        Set<Integer> all = new TreeSet<>(crane.seen(5000).stream().map(one -> one.shell().id()).toList());
        assertEquals(5, all.size());
        Random chance = new Random(6);
        for (int i = 0; i < 400; i++) {
            CompoundTag tag = crane.save(5000 + chance.nextInt(200));
            damage(tag, chance);
            tag.putInt("next", 1);
            CraneWork read = CraneWork.read(KIND, tag);
            read.wake(9000);
            Set<Integer> left = new TreeSet<>(read.seen(9100).stream().map(one -> one.shell().id()).toList());
            assertEquals(all, left);
            assertTrue(KIND.shape().holds(read.at(9100)));
            read.tick(9100);
            read.next(field, true, 9100);
            read = CraneWork.read(KIND, tag);
            read.wake(9000);
            if (!read.busy()) {
                assertFalse(all.contains(read.put("iron", 50, 15, 3)), "a number was given twice");
            }
        }
    }

    /** Anything about the trip or the place of the crane, but no shell. */
    private static void damage(CompoundTag tag, Random chance) {
        switch (chance.nextInt(8)) {
            case 0 -> tag.remove("rest");
            case 1 -> tag.getCompound("rest").putDouble("x", chance.nextInt(80) - 10);
            case 2 -> tag.getCompound("rest").getList("grabs", Tag.TAG_COMPOUND).getCompound(chance.nextInt(3)).putDouble("y", chance.nextInt(40) - 20);
            case 3 -> tag.getList("stops", Tag.TAG_COMPOUND).getCompound(0).putDouble("clear", chance.nextBoolean() ? Double.NaN : 99);
            case 4 -> tag.getList("stops", Tag.TAG_COMPOUND).getCompound(0).getList("grabs", Tag.TAG_COMPOUND).getCompound(chance.nextInt(3)).putString("work", chance.nextBoolean() ? "SET" : "DANCE");
            case 5 -> tag.remove("takes");
            case 6 -> tag.putLong("passed", chance.nextBoolean() ? -5 : Long.MAX_VALUE);
            default -> tag.getList("stops", Tag.TAG_COMPOUND).getCompound(0).getList("grabs", Tag.TAG_COMPOUND).remove(0);
        }
    }
}
