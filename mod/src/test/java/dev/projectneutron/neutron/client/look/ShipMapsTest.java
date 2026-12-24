package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.client.look.ShipMaps.Seen;
import dev.projectneutron.neutron.client.look.ShipMaps.Ship;
import dev.projectneutron.neutron.client.module.DrawnSolids;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class ShipMapsTest {
    /** Ships are stored that far out, at negative places too. */
    private static final int FAR_OUT = 20_480_000;

    /** A chunk of which one section is full of whole blocks. */
    private record Column(Object chunk, long mark, int section) implements ShipMap.Column {
        @Override
        public boolean isEmpty(int sectionY) {
            return sectionY != section;
        }

        @Override
        public void halves(int sectionY, byte[] into) {
            Arrays.fill(into, (byte) 255);
        }
    }

    private final FakeMapCard card = new FakeMapCard();
    private long now;
    /** What one question for the time takes. */
    private long pace;
    private final ShipMaps maps = new ShipMaps(card, 2048, () -> now += pace);

    private static Ship ship(UUID id, Object self, int x, int chunks, Map<Long, ShipMap.Column> columns) {
        return new Ship(id, self, new BlockPos(x, 64, 0), new BlockPos(x + 16 * chunks - 1, 79, 15), columns, List::of, place -> place.add(x, 64, 0));
    }

    private static Map<Long, ShipMap.Column> columns(int x, int chunks) {
        Map<Long, ShipMap.Column> columns = new HashMap<>();
        for (int i = 0; i < chunks; i++) {
            columns.put(ChunkPos.asLong((x >> 4) + i, 0), new Column(new Object(), 0, 4));
        }
        return columns;
    }

    private List<Seen> look(Ship... ships) {
        now += ShipMaps.AGAIN;
        assertTrue(maps.asks());
        return maps.look(() -> List.of(ships), Vec3.ZERO, new Matrix4f());
    }

    private int solid(Seen seen) {
        return FakeMapCard.count(card.held.get(seen.cells()));
    }

    @Test
    void whatIsGoneCastsNoLonger() {
        for (int x : new int[] {0, FAR_OUT, -FAR_OUT}) {
            maps.at("level " + x);
            UUID id = UUID.randomUUID();
            Object self = new Object();
            Map<Long, ShipMap.Column> three = columns(x, 3), two = new HashMap<>(three);
            two.remove(ChunkPos.asLong((x >> 4) + 1, 0));
            assertEquals(3 * 32768, solid(look(ship(id, self, x, 3, three)).getFirst()));
            Seen less = look(ship(id, self, x, 3, two)).getFirst();
            assertEquals(2 * 32768, solid(less), "the middle chunk was unloaded");
            assertFalse(FakeMapCard.solid(card.held.get(less.cells()), 40, 3, 3));
            assertEquals(3 * 32768, solid(look(ship(id, self, x, 3, three)).getFirst()), "and came back");
        }
    }

    @Test
    void aChunkFilledAnewIsReadAgain() {
        UUID id = UUID.randomUUID();
        Object self = new Object(), chunk = new Object();
        long at = ChunkPos.asLong(0, 0);
        look(ship(id, self, 0, 1, Map.of(at, new Column(chunk, 7, 4))));
        int writes = card.writes;
        look(ship(id, self, 0, 1, Map.of(at, new Column(chunk, 7, 4))));
        assertEquals(writes, card.writes, "nothing has changed");
        Seen seen = look(ship(id, self, 0, 1, Map.of(at, new Column(chunk, 8, 9)))).getFirst();
        assertEquals(0, solid(seen), "the same chunk, but its section is elsewhere now");
        seen = look(ship(id, self, 0, 1, Map.of(at, new Column(new Object(), 8, 4)))).getFirst();
        assertEquals(32768, solid(seen), "another chunk with the same mark");
    }

    @Test
    void anotherShipWithTheSameNameBeginsAnew() {
        UUID id = UUID.randomUUID();
        look(ship(id, new Object(), 0, 2, columns(0, 2)));
        Seen seen = look(ship(id, new Object(), 0, 2, columns(0, 1))).getFirst();
        assertEquals(32768, solid(seen));
        assertEquals(2, card.held.size(), "and the old map is given back");
    }

    @Test
    void nothingIsHeldWithoutNeed() {
        maps.at("overworld");
        look(ship(UUID.randomUUID(), new Object(), 0, 2, columns(0, 2)), ship(UUID.randomUUID(), new Object(), 160, 1, columns(160, 1)));
        assertEquals(4, card.held.size());
        maps.at("overworld");
        assertEquals(4, card.held.size());
        maps.at("nether");
        assertEquals(0, card.held.size(), "another level, even if no shadow is drawn there");
        look(ship(UUID.randomUUID(), new Object(), 0, 1, columns(0, 1)));
        maps.at(null);
        assertEquals(0, card.held.size(), "no shadows wanted any more");
        look(ship(UUID.randomUUID(), new Object(), 0, 1, columns(0, 1)));
        look();
        assertEquals(0, card.held.size(), "the ship has gone");
    }

    @Test
    void allMapsTogetherStayInTheirRoom() {
        List<Ship> fleet = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            Map<Long, ShipMap.Column> ends = new HashMap<>(columns(0, 1));
            ends.put(ChunkPos.asLong(95, 95), new Column(new Object(), 0, 4));
            fleet.add(new Ship(UUID.randomUUID(), new Object(), new BlockPos(0, 64, 0), new BlockPos(1535, 319, 1535), ends, List::of, place -> place));
        }
        List<Seen> seen = look(fleet.toArray(Ship[]::new));
        assertTrue(!seen.isEmpty() && seen.size() <= ShipMaps.SHIPS);
        long bytes = card.held.values().stream().mapToLong(one -> one.numbers().length).sum() * 4;
        assertTrue(bytes <= 4 * MapRoom.ALL, "even with a whole number for each byte of the coarse level");
        for (Seen one : seen) {
            assertTrue(solid(one) > 0, "thin and wide ships cast too, in coarser cells");
        }
    }

    @Test
    void sayWhenTheyWillTouchTheCard() {
        pace = ShipMaps.READS;
        Ship one = ship(UUID.randomUUID(), new Object(), 0, 2, columns(0, 2));
        look(one);
        for (int piece = 0; piece < 3; piece++) {   // two sections, each found and then sent
            assertTrue(maps.asks(), "something still waits");
            maps.look(() -> List.of(one), Vec3.ZERO, new Matrix4f());
        }
        pace = 0;
        int writes = card.writes;
        assertFalse(maps.asks());
        maps.look(() -> {
            throw new AssertionError("no refresh is due");
        }, Vec3.ZERO, new Matrix4f());
        assertEquals(writes, card.writes);
    }

    @Test
    void whereFramesTakeLongTheShadowsComeAsSoon() {
        long slow = 40_000_000L, fast = 10_000_000L;
        assertTrue(timeUntilRead(slow) < 1.5 * timeUntilRead(fast), "by the clock on the wall, not by the number of frames");
    }

    /** With pieces of 50 microseconds; the frames are so many nanoseconds long. */
    private long timeUntilRead(long frame) {
        maps.release();
        pace = 50_000L;
        Ship one = ship(UUID.randomUUID(), new Object(), 0, 120, columns(0, 120));
        long begin = now;
        do {
            now += frame;
            maps.asks();
            maps.look(() -> List.of(one), Vec3.ZERO, new Matrix4f());
        } while (maps.asks() && now - begin < 10_000_000_000L);
        pace = 0;
        return now - begin;
    }

    @Test
    void noRoomForTheSecondTextureLeavesNothingBehind() {
        card.failsAt = 2;
        assertThrows(IllegalStateException.class, () -> look(ship(UUID.randomUUID(), new Object(), 0, 1, columns(0, 1))));
        assertEquals(0, card.held.size());
    }

    @Test
    void aFaultInALaterFrameIsToldAndAllCanBeGivenBack() {
        UUID id = UUID.randomUUID();
        Object self = new Object();
        look(ship(id, self, 0, 2, columns(0, 2)));
        card.faulty = true;
        assertThrows(IllegalStateException.class, () -> look(ship(id, self, 0, 2, columns(0, 2))));
        maps.release();
        assertEquals(0, card.held.size());
    }

    @Test
    void theLastShipGetsOnWhileTheFirstNeverEnds() {
        pace = ShipMaps.READS;   // time is up after a single section
        UUID busy = UUID.randomUUID(), small = UUID.randomUUID();
        Object one = new Object(), two = new Object();
        Map<Long, ShipMap.Column> still = columns(3200, 1);
        Seen last = null;
        for (int frame = 0; frame < 8; frame++) {
            // the large one has all its chunks new every time
            for (Seen seen : look(ship(busy, one, 0, 100, columns(0, 100)), ship(small, two, 320, 1, still(still)))) {
                if (seen.size().x < 100) {
                    last = seen;
                }
            }
        }
        assertEquals(32768, solid(last));
    }

    private static Map<Long, ShipMap.Column> still(Map<Long, ShipMap.Column> from) {
        return Map.of(ChunkPos.asLong(20, 0), from.values().iterator().next());
    }

    private static Ship ship(UUID id, Object self, int x, Map<Long, ShipMap.Column> columns, List<DrawnThing> things) {
        return new Ship(id, self, new BlockPos(x, 64, 0), new BlockPos(x + 15, 79, 15), columns, () -> things, place -> place.add(x, 64, 0));
    }

    /** Looks for so long that everything is worked out and sent. */
    private Seen settled(Ship ship) {
        Seen seen = null;
        for (int i = 0; i < 4; i++) {
            seen = look(ship).getFirst();
        }
        return seen;
    }

    @Test
    void drawnThingsCastWhereTheyStandAndNoLongerWhereTheyStood() {
        for (int x : new int[] {0, FAR_OUT, -FAR_OUT}) {
            maps.at("sea " + x);
            UUID id = UUID.randomUUID();
            Object self = new Object();
            FakeThing barrel = new FakeThing(new BlockPos(x + 8, 70, 8)).with(FakeThing.plate(0, 0, 4, 4, 0), new Matrix4f());
            barrel.box = new AABB(barrel.home()).inflate(20);
            Seen seen = settled(ship(id, self, x, Map.of(), List.of(barrel)));
            FakeMapCard.Texture cells = card.held.get(seen.cells());
            int count = FakeMapCard.count(cells);
            assertTrue(count >= 64);
            // the map begins at x - 16, 48, -16: the middle of the plate is at x + 10, 69.75, 10
            assertTrue(FakeMapCard.solid(cells, 2 * 26, 2 * 21 + 1, 2 * 26));
            barrel.with(barrel.now.getFirst().mesh(), new Matrix4f().translation(12, 0, 0));
            assertEquals(seen.cells(), settled(ship(id, self, x, Map.of(), List.of(barrel))).cells());
            assertFalse(FakeMapCard.solid(cells, 2 * 26, 2 * 21 + 1, 2 * 26));
            assertTrue(FakeMapCard.solid(cells, 2 * 38, 2 * 21 + 1, 2 * 26), "beyond her blocks");
            settled(ship(id, self, x, Map.of(), List.of()));
            assertEquals(0, FakeMapCard.count(cells), "the thing was taken away");
        }
    }

    @Test
    void blocksAndThingsInOneSectionDoNotEraseEachOther() {
        UUID id = UUID.randomUUID();
        Object self = new Object();
        FakeThing plate = new FakeThing(new BlockPos(0, 64, 0)).with(FakeThing.plate(0, 0, 4, 4, 5), new Matrix4f());
        Seen seen = settled(ship(id, self, 0, columns(0, 1), List.of(plate)));
        assertEquals(32768, solid(seen));
        assertTrue(solid(settled(ship(id, self, 0, Map.of(), List.of(plate)))) > 0, "the blocks are gone, the plate is not");
    }

    @Test
    void nothingIsSentInAFrameThatDoesNotAskForFaults() {
        FakeThing plate = new FakeThing(new BlockPos(0, 64, 0)).with(FakeThing.plate(0, 0, 4, 4, 5), new Matrix4f());
        Ship one = ship(UUID.randomUUID(), new Object(), 0, Map.of(), List.of(plate));
        settled(one);
        plate.with(plate.now.getFirst().mesh(), new Matrix4f().translation(6, 0, 0));
        now += DrawnPart.LOOKS;
        boolean moved = false;
        for (int frame = 0; frame < 4; frame++) {
            boolean asks = maps.asks();
            int writes = card.writes;
            maps.look(() -> List.of(one), Vec3.ZERO, new Matrix4f());
            assertTrue(asks || writes == card.writes);
            moved |= writes != card.writes;
        }
        assertTrue(moved);
    }

    /** One small piece of work a frame, and a frame takes a hundredth of a second. */
    private List<Seen> frame(Ship... all) {
        pace = ShipMaps.READS;
        now += 10_000_000L;
        maps.asks();
        return maps.look(() -> List.of(all), Vec3.ZERO, new Matrix4f());
    }

    private boolean solidAt(Seen seen, int x, int y, int z) {
        return FakeMapCard.solid(card.held.get(seen.cells()), 2 * x, 2 * y + 1, 2 * z);
    }

    @Test
    void aLargeMeshHoldsUpNoOtherPartOfItsShip() {
        FakeThing large = new FakeThing(new BlockPos(0, 64, 0)), small = new FakeThing(new BlockPos(0, 64, 0)).with(FakeThing.plate(2, 2, 6, 6, 12), new Matrix4f());
        // hundreds of faces, each of 40 blocks, that lie in one another: much work, few sections
        large.with(new FakeThing.Flat(new Object(), java.util.Collections.nCopies(400, new float[] {0, 3, 0, 0, 3, 40, 40, 3, 40, 40, 3, 0}), new org.joml.Vector3f(0, 1, 0)), new Matrix4f());
        Ship one = ship(UUID.randomUUID(), new Object(), 0, Map.of(), List.of(large, small));
        int came = 0, went = 0;
        Seen seen = null;
        for (int frame = 1; frame <= 200; frame++) {
            seen = frame(one).getFirst();
            if (came == 0 && solidAt(seen, 4, 11, 4)) {
                came = frame;
                small.with(small.now.getFirst().mesh(), new Matrix4f().translation(8, 0, 0));
            } else if (came > 0 && went == 0 && solidAt(seen, 12, 11, 4) && !solidAt(seen, 4, 11, 4)) {
                went = frame;
            }
        }
        assertTrue(came > 0 && came < 20, "seen in frame " + came);
        assertTrue(went > 0 && went < came + 40, "moved in frame " + went);
        assertFalse(solidAt(seen, 10, 2, 10), "the large one is still at work");
    }

    @Test
    void aCrowdedSectionIsLaidTogetherInSteps() {
        List<DrawnThing> crowd = new ArrayList<>();
        for (int i = 0; i < 800; i++) {
            crowd.add(new FakeThing(new BlockPos(0, 64, 0)).with(FakeThing.plate(i % 15, i / 15 % 15, i % 15 + 1, i / 15 % 15 + 1, 5), new Matrix4f()));
        }
        ShipMap map = new ShipMap(card, new DrawnPart.Room(4096), new BlockPos(0, 64, 0), new BlockPos(15, 79, 15), 1);
        map.refresh(Map.of(), crowd, new BlockPos(0, 64, 0), new BlockPos(15, 79, 15));
        while (map.work(false, 0)) {
            // works out all parts, sends nothing
        }
        assertEquals(0, card.writes);
        int steps = 0;
        while (map.hasWork()) {
            assertEquals(0, card.writes, "only once all is laid together");
            map.work(true, 0);
            steps++;
        }
        assertTrue(steps >= 800 / ShipMap.LAYERS, steps + " steps");
        assertEquals(2, card.writes);
        map.delete();
    }

    @Test
    void whatIsStillBeingReadCountsAsUsed() {
        int crowd = 64;
        DrawnPart.Room room = new DrawnPart.Room(crowd);
        BlockPos low = new BlockPos(0, 64, 0), high = new BlockPos(15, 79, 15);
        List<DrawnThing> many = new ArrayList<>(), others = new ArrayList<>();
        for (int i = 0; i < crowd; i++) {
            many.add(new FakeThing(low).with(FakeThing.plate(2, 2, 6, 6, 5), new Matrix4f()));
            others.add(new FakeThing(low).with(FakeThing.plate(2, 2, 6, 6, 9), new Matrix4f()));
        }
        ShipMap one = new ShipMap(card, room, low, high, 1), two = new ShipMap(card, room, low, high, 1);
        one.refresh(Map.of(), many, low, high);
        while (one.work(false, 0)) {
            // works out all parts
        }
        assertEquals(0, room.left());
        one.work(true, 0);   // takes up the section, with all its layers
        one.refresh(Map.of(), List.of(), low, high);
        assertEquals(0, room.left(), "the parts have gone, but what they showed is still read");
        two.refresh(Map.of(), others, low, high);
        while (two.work(false, 0)) {
            assertEquals(0, room.left());
        }
        one.work(true, 0);
        assertEquals(ShipMap.LAYERS, room.left(), "what has been read is free");
        one.delete();
        assertEquals(crowd, room.left(), "and all of it once the map has gone");
        two.delete();
        assertEquals(crowd, room.left());
    }

    @Test
    void aCrowdOnOneShipDoesNotHoldUpAnother() {
        List<DrawnThing> crowd = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            crowd.add(new FakeThing(new BlockPos(0, 64, 0)).with(FakeThing.plate(2, 2, 6, 6, 5), new Matrix4f()));
        }
        FakeThing plate = new FakeThing(new BlockPos(320, 64, 0)).with(FakeThing.plate(2, 2, 6, 6, 12), new Matrix4f());
        Ship full = ship(UUID.randomUUID(), new Object(), 0, Map.of(), crowd), quiet = ship(UUID.randomUUID(), new Object(), 320, Map.of(), List.of(plate));
        int other = 0;
        for (int frame = 1; frame <= 60 && other == 0; frame++) {
            for (Seen seen : frame(full, quiet)) {
                other = other == 0 && solidAt(seen, 4, 11, 4) ? frame : other;
            }
        }
        assertTrue(other > 0 && other < 30, "seen in frame " + other);
    }

    @Test
    void aShipThatShrinksTakesTheReachOfHerThingsAlong() {
        UUID id = UUID.randomUUID();
        Object self = new Object();
        // the keeper stands at the bow, what it shows lies 60 blocks before it
        FakeThing keeper = new FakeThing(new BlockPos(8, 64, 8)).with(FakeThing.plate(60, 0, 64, 4, 5), new Matrix4f());
        keeper.box = new AABB(8, 64, 8, 73, 70, 13);
        for (boolean large : new boolean[] {true, false, true}) {
            Ship ship = new Ship(id, self, new BlockPos(0, 64, 0), new BlockPos(large ? 47 : 15, 79, 15), Map.of(), () -> List.of(keeper), place -> place);
            Seen seen = settled(ship);
            assertEquals(large, solidAt(seen, 70, 4, 10), "blocks up to " + ship.high().getX());
        }
    }

    @Test
    void aThingThatGoesHalfDoneLeavesNothing() {
        DrawnPart.Room room = new DrawnPart.Room(4096);
        BlockPos low = new BlockPos(0, 64, 0), high = new BlockPos(63, 79, 63);
        ShipMap map = new ShipMap(card, room, low, high, 1);
        FakeThing large = new FakeThing(low).with(FakeThing.plate(0, 0, 60, 60, 5), new Matrix4f());
        map.refresh(Map.of(), List.of(large), low, high);
        while (map.work(true, 0)) {
            // until all is there
        }
        int full = FakeMapCard.count(card.held.get(map.cells)), left = room.left();
        large.with(large.now.getFirst().mesh(), new Matrix4f().translation(0, 6, 0));
        map.work(true, DrawnPart.LOOKS);
        map.work(true, DrawnPart.LOOKS);
        assertTrue(room.left() < left, "at work on the new one");
        assertEquals(full, FakeMapCard.count(card.held.get(map.cells)), "and the old one still stands");
        FakeThing other = new FakeThing(low).with(FakeThing.plate(2, 2, 6, 6, 12), new Matrix4f());
        map.refresh(Map.of(), List.of(other), low, high);
        while (map.work(true, DrawnPart.LOOKS)) {
            // until all is there
        }
        assertEquals(4095, room.left());
        assertTrue(FakeMapCard.count(card.held.get(map.cells)) <= 4 * 25);
        map.delete();
        assertEquals(4096, room.left());
        assertEquals(0, card.held.size());
    }

    @Test
    void aPartOfAMachineThatHidesCastsNoShadowUntilItIsBack() {
        DrawnThing.Mesh still = FakeThing.plate(0, 0, 4, 4, 1), raw = FakeThing.plate(8, 8, 12, 12, 9);
        Matrix4f[] places = {new Matrix4f(), new Matrix4f()};
        FakeThing machine = new FakeThing(new BlockPos(0, 64, 0));
        machine.box = new AABB(0, 64, 0, 15, 79, 15);
        Ship one = ship(UUID.randomUUID(), new Object(), 0, Map.of(), List.of(machine));
        for (boolean shown : new boolean[] {true, false, true}) {
            machine.now = DrawnSolids.standing(places, i -> i == 0 || shown, i -> i == 0 ? still : raw);   // nothing has moved
            Seen seen = settled(one);
            assertEquals(shown, solidAt(seen, 10, 8, 10), "the part that hides");
            assertTrue(solid(seen) >= (shown ? 128 : 64) && solid(seen) <= (shown ? 1000 : 500), solid(seen) + " cells");
        }
    }

    @Test
    void filesReadAnewHalfwayLeaveNothingOfTheOldMesh() {
        FakeThing thing = new FakeThing(new BlockPos(0, 64, 0)).with(FakeThing.plate(0, 0, 60, 60, 5), new Matrix4f());
        thing.box = new AABB(0, 64, 0, 63, 79, 63);
        Ship one = new Ship(UUID.randomUUID(), new Object(), new BlockPos(0, 64, 0), new BlockPos(63, 79, 63), Map.of(), () -> List.of(thing), place -> place);
        int all = maps.layersLeft();
        frame(one);
        frame(one);
        frame(one);
        assertTrue(maps.layersLeft() < all, "it is at work on the old one");
        thing.with(FakeThing.plate(0, 0, 4, 4, 12), new Matrix4f());
        maps.release();
        assertEquals(all, maps.layersLeft());
        pace = 0;
        for (int i = 0; i < 4; i++) {
            Seen seen = look(one).getFirst();
            assertFalse(FakeMapCard.solid(card.held.get(seen.cells()), 60, 10, 60), "the old mesh");
        }
        assertTrue(solid(look(one).getFirst()) > 0, "the new one");
    }

    @Test
    void whatWaitsUnusedForLongGoes() {
        maps.at("sea");
        look(ship(UUID.randomUUID(), new Object(), 0, 1, columns(0, 1)));
        now += ShipMaps.WAITS - 1;
        maps.pause();
        assertEquals(2, card.held.size(), "whoever only dips under finds the shadows again");
        now++;
        maps.pause();
        assertTrue(maps.isEmpty() && card.held.isEmpty());
        maps.at("sea");
        assertEquals(1, look(ship(UUID.randomUUID(), new Object(), 0, 1, columns(0, 1))).size(), "and they come back");
    }

    @Test
    void farOutAHalfBlockIsStillAHalfBlock() {
        for (int x : new int[] {0, FAR_OUT, -FAR_OUT}) {
            maps.at("place " + x);
            Seen seen = look(ship(UUID.randomUUID(), new Object(), x, 1, columns(x, 1))).getFirst();
            Vector3f cell = seen.toCells().transformPosition(new Vector3f(3.25f, 1.5f, 2.75f));
            assertEquals(new Vector3f(6.5f, 3.0f, 5.5f), cell, "at " + x);
        }
    }
}
