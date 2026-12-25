package dev.projectneutron.neutron.compat;

import dev.projectneutron.neutron.compat.ShipWatch.Asked;
import dev.projectneutron.neutron.compat.ShipWatch.Away;
import dev.projectneutron.neutron.compat.ShipWatch.Land;
import dev.projectneutron.neutron.compat.ShipWatch.Lies;
import dev.projectneutron.neutron.compat.ShipWatch.Step;
import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.Scope;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShipWatchTest {
    private static final HolderLookup.Provider NONE = HolderLookup.Provider.create(Stream.empty());
    private final Lifetime life = Scope.SERVER.get().within("test", 16);

    @AfterEach
    void end() {
        life.close();
    }

    @Test
    void theLandUnderAShipReachesOneBlockBeyondHer() {
        assertEquals(new Land(-1, 0, 1, 0), Land.under(new AABB(0.5, 60, 3, 16, 70, 12)));
        assertEquals(new Land(0, 0, 0, 0), Land.under(new AABB(1, 60, 1, 14.9, 70, 14.9)));
    }

    @Test
    void howFarSomebodyIsCountsAlongTheAxesAndNotUpwards() {
        Land land = new Land(0, 0, 9, 1);          // from 0 to 160 and from 0 to 32
        assertEquals(0, land.away(new Vec3(80, 300, 16)));
        assertEquals(40, land.away(new Vec3(200, 0, 16)));
        assertEquals(50, land.away(new Vec3(-30, 0, -50)));
        assertTrue(land.near(List.of(new Vec3(9000, 0, 0), new Vec3(200, 0, 16)), 40));
        assertFalse(land.near(List.of(new Vec3(200, 0, 16)), 39) || land.near(List.of(), 1000));
    }

    @Test
    void whatLiesAwayIsStillKnownAfterTheNextStart() {
        ShipWatch first = new ShipWatch(life);
        UUID ship = new UUID(3, 4), tied = new UUID(5, 6);
        first.remember(ship, new Lies(new Land(-20, 7, -4, 9), Set.of(tied)));
        ShipWatch again = ShipWatch.load(life, first.save(new CompoundTag(), NONE));
        assertEquals(Map.of(ship, new Lies(new Land(-20, 7, -4, 9), Set.of(tied))), again.away());
    }

    /** Sable may still put ships away while a level is unloaded, after the last save. */
    @Test
    void whatTheEndOfTheLevelEmptiesIsNotSaved() {
        ShipWatch watch = new ShipWatch(life);
        watch.remember(new UUID(3, 4), new Lies(new Land(0, 0, 1, 1), Set.of()));
        watch.setDirty();
        assertTrue(watch.isDirty());
        life.close();
        watch.remember(new UUID(5, 6), new Lies(new Land(0, 0, 1, 1), Set.of()));
        watch.setDirty();
        assertTrue(watch.away().isEmpty());
        assertFalse(watch.isDirty());
    }

    /** A ship of 60 by 60 chunks that comes four chunks on with every look, as in the review: each strip is small, all together are not. */
    @Test
    void lookingAheadNeverHoldsMoreThanItMay() {
        Asked asked = new Asked(life);
        int refused = 0;
        for (int look = 0; look < 60; look++) {
            for (int i = 0; i < 4 * 60; i++) {
                refused += asked.ask("world", 1000L * look + i, 10L * look, false) ? 0 : 1;
            }
            assertTrue(asked.size(10L * look) <= Asked.MOST);
        }
        assertTrue(refused > 0, "all strips of one lifetime are more than may be held, or this test proves nothing");
        assertEquals(0, asked.size(10_000), "nothing is held for ever");
        assertTrue(asked.ask("world", 1, 10_000, false), "and then there is room again");
    }

    @Test
    void whatLiesUnderAShipIsAlwaysHadAndEachChunkCountsOnce() {
        Asked asked = new Asked(life);
        for (int i = 0; i < Asked.MOST + 500; i++) {
            assertTrue(asked.ask("world", i, 0, true));
        }
        assertEquals(Asked.MOST + 500, asked.size(0));
        assertFalse(asked.ask("world", -1, 50, false), "no room to look ahead");
        assertTrue(asked.ask("world", 7, 50, false), "it is held already, for another ship");
        assertTrue(asked.ask("another world", 7, 50, true));
        assertEquals(Asked.MOST + 501, asked.size(50));
        assertEquals(2, asked.size(201), "those asked for again are held longer");
    }

    /** Land under a ship that waits, or hangs still, is asked for again and again. */
    @Test
    void renewalsDoNotPileUp() {
        Asked asked = new Asked(life);
        for (int now = 0; now < 100_000; now += 10) {
            for (int chunk = 0; chunk < 50; chunk++) {
                asked.ask("world", chunk, now, true);
            }
            assertEquals(50, asked.records());
        }
        assertEquals(50, asked.size(100_100));
        assertEquals(0, asked.size(100_300));
    }

    /** Two ships are wanted at once. The land of one is there, that of the other only comes, and at last not even that. */
    @Test
    void aShipWhoseLandIsThereDoesNotWaitForAnother() {
        Away ready = new Away(new Lies(new Land(0, 0, 9, 1), Set.of())), other = new Away(new Lies(new Land(0, 5, 47, 52), Set.of()));
        ShipWatch.want(ready, 1000);
        ShipWatch.want(other, 1000);
        assertEquals(Set.of(Step.THERE), other.next(1000, 0));
        assertEquals(Set.of(Step.THERE), ready.next(1000, 19), "one chunk of hers is missing still");
        assertEquals(Set.of(), other.next(1010, 700));
        assertEquals(Set.of(Step.ALIVE), ready.next(1010, 20), "all of it is there, so she is brought back at once");
        assertEquals(Set.of(), ready.next(1020, 20), "what was asked for is held for a while");
        assertEquals(Set.of(Step.THERE), other.next(1100, 2303));
        assertEquals(Set.of(Step.ALIVE), other.next(1110, 2304));
    }

    @Test
    void whoDoesNotComeIsLeftAloneForAWhileAndThenTriedAgain() {
        Away ship = new Away(new Lies(new Land(0, 0, 9, 1), Set.of()));
        assertFalse(ship.isTried(0), "nobody wants her");
        List<Long> tried = new ArrayList<>();
        for (long now = 0; now < 4L * ShipWatch.PATIENCE; now += 10) {
            ShipWatch.want(ship, now);
            if (ship.isTried(now)) {
                ship.next(now, 7);
                tried.add(now);
            }
        }
        assertTrue(tried.contains(0L) && tried.contains(ShipWatch.PATIENCE - 10L) && !tried.contains(ShipWatch.PATIENCE + 10L) && tried.contains(2L * ShipWatch.PATIENCE + 10));
    }

    private static CompoundTag record(int... land) {
        CompoundTag one = new CompoundTag();
        one.putUUID("ship", new UUID(land.length, land.length == 0 ? 0 : land[0]));
        one.putIntArray("land", land);
        return one;
    }

    @Test
    void aDamagedRecordIsLeftOutAndTheOthersAreKept() {
        ListTag ships = new ListTag();
        int far = Integer.MAX_VALUE;
        for (int[] land : new int[][] {{0, 0, far, 0}, {1, 0, 65535, 65535}, {-far - 1, 0, far, 0}, {5, 0, 4, 0}, {6, far - 1, 7, far}, {7, 0, 7}, {}, {8, 0, 8 + 192, 5}}) {
            ships.add(record(land));
        }
        CompoundTag nameless = record(1, 1, 2, 2), shortName = record(1, 1, 2, 2), badTie = record(9, 0, 9 + 191, 191);
        nameless.remove("ship");
        shortName.putIntArray("ship", new int[] {1, 2, 3});
        ListTag ties = new ListTag();
        ties.add(new IntArrayTag(new int[] {1}));
        badTie.put("tied", ties);
        ships.addAll(List.<Tag>of(nameless, shortName, badTie));
        CompoundTag file = new CompoundTag();
        file.put("ships", ships);
        assertEquals(Map.of(new UUID(4, 9), new Lies(new Land(9, 0, 200, 191), Set.of())), ShipWatch.load(life, file).away());
        assertTrue(ShipWatch.load(life, new CompoundTag()).away().isEmpty());
    }
}
