package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class DrawnPartTest {
    private static final DrawnThing.Mesh PLATE = FakeThing.plate(2, 3, 6, 7, 5);
    private final DrawnPart.Room room = new DrawnPart.Room(64);

    private static LongSet all(DrawnPart part) {
        LongSet changed = new LongOpenHashSet();
        if (!part.works()) {
            part.look(0);
        }
        for (int i = 0; part.works(); i++) {
            assertTrue(i < 100_000, "never ends");
            changed.addAll(part.step(50));
        }
        return changed;
    }

    private static int count(DrawnPart part) {
        int count = 0;
        for (long section : part.sections()) {
            for (byte halves : part.in(section).halves) {
                count += Integer.bitCount(halves & 255);
            }
        }
        return count;
    }

    @Test
    void aLevelFaceMarksTheHalfBlocksRightBelowItHoweverFarOut() {
        for (BlockPos home : new BlockPos[] {new BlockPos(0, 64, 0), new BlockPos(20_480_016, 64, -20_480_000), new BlockPos(-29_999_984, -64, 29_999_984)}) {
            DrawnPart part = new DrawnPart(new FakeThing(home).with(PLATE, new Matrix4f()), room);
            assertEquals(LongSet.of(SectionPos.of(home).asLong()), all(part));
            byte[] halves = part.in(SectionPos.of(home).asLong()).halves;
            for (int i = 0; i < 4096; i++) {
                int x = i & 15, z = i >> 4 & 15, y = i >> 8;
                boolean whole = y == 4 && x >= 2 && x < 6 && z >= 3 && z < 7;
                assertEquals(whole ? 0b11001100 : 0, halves[i] & 255, home + ": " + x + " " + y + " " + z);
            }
        }
    }

    /** The raised plate on a roof once had a rim of half blocks on top, and that threw a shadow all round it. */
    @Test
    void aBoxFillsItsOwnHalfBlocksAndNoneAroundThem() {
        float[][] sides = {{2, 5, 3, 2, 5, 7, 6, 5, 7, 6, 5, 3}, {2, 4, 3, 2, 5, 3, 6, 5, 3, 6, 4, 3}, {6, 4, 7, 6, 5, 7, 2, 5, 7, 2, 4, 7}, {2, 4, 7, 2, 5, 7, 2, 5, 3, 2, 4, 3}, {6, 4, 3, 6, 5, 3, 6, 5, 7, 6, 4, 7}};
        Vector3f[] looks = {new Vector3f(0, 1, 0), new Vector3f(0, 0, -1), new Vector3f(0, 0, 1), new Vector3f(-1, 0, 0), new Vector3f(1, 0, 0)};
        FakeThing box = new FakeThing(BlockPos.ZERO);
        for (int i = 0; i < sides.length; i++) {
            box.now.add(new DrawnThing.Piece(new FakeThing.Flat(new Object(), List.of(sides[i]), looks[i]), new Matrix4f()));
        }
        DrawnPart part = new DrawnPart(box, room);
        all(part);
        byte[] halves = part.in(0).halves;
        for (int i = 0; i < 4096; i++) {
            int x = i & 15, z = i >> 4 & 15, y = i >> 8;
            boolean inside = y == 4 && x >= 2 && x < 6 && z >= 3 && z < 7;
            assertTrue(inside || halves[i] == 0, x + " " + y + " " + z);
            if (inside) {
                assertEquals(0b11001100, halves[i] & 0b11001100, x + " " + y + " " + z);
            }
        }
    }

    @Test
    void aFaceAndItsMirrorImageFillMirroredHalfBlocks() {
        DrawnThing.Mesh one = FakeThing.plate(1.3f, 2.1f, 5.7f, 6.9f, 5), other = FakeThing.plate(1.3f, 16 - 6.9f, 5.7f, 16 - 2.1f, 5);
        DrawnPart left = new DrawnPart(new FakeThing(BlockPos.ZERO).with(one, new Matrix4f()), room), right = new DrawnPart(new FakeThing(BlockPos.ZERO).with(other, new Matrix4f()), room);
        all(left);
        all(right);
        for (int y = 0; y < 32; y++) {
            for (int z = 0; z < 32; z++) {
                for (int x = 0; x < 32; x++) {
                    assertEquals(half(left, x, y, z), half(right, x, y, 31 - z), x + " " + y + " " + z);
                }
            }
        }
    }

    private static int half(DrawnPart part, int x, int y, int z) {
        return part.in(0).halves[(x >> 1) + 16 * ((z >> 1) + 16 * (y >> 1))] >> (x & 1) + 2 * (y & 1) + 4 * (z & 1) & 1;
    }

    @Test
    void aFaceAcrossSectionsLosesNothing() {
        BlockPos home = new BlockPos(-3, 0, 14);
        DrawnPart across = new DrawnPart(new FakeThing(home).with(PLATE, new Matrix4f().translation(0, -6, -4)), room);
        assertEquals(4, all(across).size());
        DrawnPart within = new DrawnPart(new FakeThing(new BlockPos(0, 0, 0)).with(PLATE, new Matrix4f()), room);
        all(within);
        assertEquals(count(within), count(across));
    }

    @Test
    void aSlantedFaceHasNoHoles() {
        float[] slope = {0.1f, 0.1f, 0.1f, 0.1f, 0.1f, 15.9f, 15.9f, 15.9f, 15.9f, 15.9f, 15.9f, 0.1f};
        DrawnPart part = new DrawnPart(new FakeThing(BlockPos.ZERO).with(new FakeThing.Flat(new Object(), List.of(slope), new Vector3f(0.7071f, -0.7071f, 0)), new Matrix4f()), room);
        all(part);
        byte[] halves = part.in(0).halves;
        for (int x = 0; x < 32; x++) {
            for (int z = 0; z < 32; z++) {
                int marked = 0;
                for (int y = 0; y < 32; y++) {
                    marked += halves[(x >> 1) + 16 * ((z >> 1) + 16 * (y >> 1))] >> (x & 1) + 2 * (y & 1) + 4 * (z & 1) & 1;
                }
                assertTrue(marked > 0, x + " " + z);
            }
        }
    }

    @Test
    void onlyWhatOneCanSeeCountsAsMoved() {
        List<DrawnThing.Piece> at = List.of(new DrawnThing.Piece(PLATE, new Matrix4f().translation(3, 0, 0)));
        assertTrue(DrawnPart.changed(List.of(), at), "new");
        assertTrue(DrawnPart.changed(at, List.of()), "gone");
        assertFalse(DrawnPart.changed(at, List.of(new DrawnThing.Piece(PLATE, new Matrix4f().translation(3.1f, 0, 0).rotateY(0.01f)))), "a breath");
        assertTrue(DrawnPart.changed(at, List.of(new DrawnThing.Piece(PLATE, new Matrix4f().translation(3.3f, 0, 0)))), "slid");
        assertTrue(DrawnPart.changed(at, List.of(new DrawnThing.Piece(PLATE, new Matrix4f().translation(3, 0, 0).rotateY(0.05f)))), "a long barrel shows a small turn");
        assertTrue(DrawnPart.changed(at, List.of(new DrawnThing.Piece(FakeThing.plate(2, 3, 6, 9, 5), new Matrix4f().translation(3, 0, 0)))), "other faces at the same place");
    }

    @Test
    void slowMovementAddsUp() {
        FakeThing thing = new FakeThing(BlockPos.ZERO).with(PLATE, new Matrix4f());
        DrawnPart part = new DrawnPart(thing, room);
        all(part);
        int times = 0;
        for (int tick = 1; tick <= 100; tick++) {
            thing.with(PLATE, new Matrix4f().translation(0.05f * tick, 0, 0));
            part.look(0);
            times += part.works() ? 1 : 0;
            while (part.works()) {
                part.step(5000);
            }
        }
        assertTrue(times >= 15 && times <= 20, times + " times on a way of 5 blocks");
    }

    @Test
    void whatWasKnownStaysUntilTheNewIsDone() {
        FakeThing thing = new FakeThing(BlockPos.ZERO).with(PLATE, new Matrix4f());
        DrawnPart part = new DrawnPart(thing, room);
        all(part);
        byte[] before = part.in(0).halves.clone();
        thing.with(PLATE, new Matrix4f().translation(5, 0, 0));
        part.look(0);
        assertTrue(part.step(20).isEmpty() && part.works());
        assertArrayEquals(before, part.in(0).halves);
        assertEquals(LongSet.of(0L), all(part));
        thing.with(PLATE, new Matrix4f().translation(5, 32, 0));
        assertEquals(LongSet.of(0L, SectionPos.asLong(0, 2, 0)), all(part), "where it was and where it is");
    }

    @Test
    void withoutRoomItCastsNoneAndGivesAllBack() {
        DrawnPart.Room small = new DrawnPart.Room(3);
        FakeThing thing = new FakeThing(BlockPos.ZERO).with(PLATE, new Matrix4f());
        DrawnPart part = new DrawnPart(thing, small);
        all(part);
        assertEquals(2, small.left());
        thing.with(FakeThing.plate(0, 0, 100, 100, 5), new Matrix4f());
        assertEquals(LongSet.of(0L), all(part), "what it showed goes");
        assertTrue(part.sections().isEmpty());
        assertEquals(3, small.left());
        part.look(0);
        assertFalse(part.works(), "it does not try again and again");
        thing.with(PLATE, new Matrix4f());
        all(part);
        part.delete();
        assertEquals(3, small.left());
    }

    @Test
    void facesThatAreNoFacesAreLeftOut() {
        float[] nowhere = {0, 0, 0, 0, 0, Float.NaN, 1, 1, 1, 1, 0, 0}, endless = {0, 0, 0, 0, 0, 1, 1e30f, 0, 1, 1e30f, 0, 0};
        DrawnPart part = new DrawnPart(new FakeThing(BlockPos.ZERO).with(new FakeThing.Flat(new Object(), List.of(nowhere, endless), new Vector3f(0, 1, 0)), new Matrix4f()), room);
        assertTrue(all(part).isEmpty());
        assertEquals(64, room.left());
    }

    @Test
    void whatLiesFarAwayIsRefusedAndNeverWrapsRound() {
        // 1,048,576 sections up the packed number of a section begins anew; along x and z after 4,194,304
        for (Matrix4f place : new Matrix4f[] {new Matrix4f().translation(0, 16_777_216, 0), new Matrix4f().translation(67_108_864, 0, 0), new Matrix4f().translation(0, 0, -67_108_864), new Matrix4f().translation(0, 300, 0)}) {
            DrawnPart part = new DrawnPart(new FakeThing(BlockPos.ZERO).with(PLATE, place), room);
            assertTrue(all(part).isEmpty());
            assertEquals(64, room.left());
        }
    }

    @Test
    void aFaceNeedsAnAreaButNotFourCorners() {
        float[] point = {5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5}, line = {1, 5, 1, 3, 5, 1, 6, 5, 1, 2, 5, 1}, triangle = {2, 5, 3, 2, 5, 7, 6, 5, 7, 6, 5, 7};
        assertTrue(all(new DrawnPart(new FakeThing(BlockPos.ZERO).with(new FakeThing.Flat(new Object(), List.of(point, line), new Vector3f(0, 1, 0)), new Matrix4f()), room)).isEmpty());
        assertEquals(1, all(new DrawnPart(new FakeThing(BlockPos.ZERO).with(new FakeThing.Flat(new Object(), List.of(triangle), new Vector3f(0, 1, 0)), new Matrix4f()), room)).size());
    }

    @Test
    void noStepTakesMoreThanItMay() {
        DrawnPart.Room large = new DrawnPart.Room(4096);
        DrawnPart part = new DrawnPart(new FakeThing(BlockPos.ZERO).with(FakeThing.plate(-120, -120, 120, 120, 5), new Matrix4f()), large);
        part.look(0);
        int steps = 0;
        for (int before = large.left(); part.works(); before = large.left(), steps++) {
            part.step(2048);
            assertTrue(!part.works() || before - large.left() <= 2048 / 64 + 46, "new sections in one step: " + (before - large.left()));
        }
        assertTrue(steps > 200);
        DrawnPart over = new DrawnPart(new FakeThing(BlockPos.ZERO).with(new FakeThing.Flat(new Object(), java.util.stream.IntStream.range(0, 4).mapToObj(i -> new float[] {-120, 40 * i, -120, -120, 40 * i, 120, 120, 40 * i, 120, 120, 40 * i, -120}).toList(), new Vector3f(0, 1, 0)), new Matrix4f()), large);
        all(over);
        assertTrue(over.sections().isEmpty(), "one thing alone may not take everything");
    }

    @Test
    void aRebuildNeverHoldsMoreThanOnePartMay() {
        DrawnPart.Room large = new DrawnPart.Room(4096);
        DrawnThing.Mesh sheets = new FakeThing.Flat(new Object(), java.util.stream.IntStream.range(0, 2).mapToObj(i -> new float[] {-120, 40 * i, -120, -120, 40 * i, 120, 120, 40 * i, 120, 120, 40 * i, -120}).toList(), new Vector3f(0, 1, 0));
        FakeThing thing = new FakeThing(BlockPos.ZERO).with(sheets, new Matrix4f());
        DrawnPart part = new DrawnPart(thing, large);
        all(part);
        int many = part.sections().size();
        assertTrue(many > DrawnPart.MOST / 2, many + " sections, so old and new together are too many");
        DrawnPart.Layer read = part.in(part.sections().iterator().nextLong()).hold();
        thing.with(sheets, new Matrix4f().translation(0, 80, 0));
        part.look(0);
        for (int i = 0; part.works(); i++) {
            assertTrue(i < 100_000, "never ends");
            if (part.due(0)) {
                part.step(500);
            } else {
                read.letGo();
                read = null;
            }
            assertTrue(4096 - large.left() <= DrawnPart.MOST, 4096 - large.left() + " sections held");
        }
        assertEquals(many, part.sections().size());
        if (read != null) {
            assertEquals(4096 - many - 1, large.left(), "what is still read still counts");
            read.letGo();
        }
        assertEquals(4096 - many, large.left());
    }

    @Test
    void waitsForItsOwnLayersAndGoesOnOnceTheyAreRead() {
        DrawnPart.Room small = new DrawnPart.Room(1);
        FakeThing thing = new FakeThing(BlockPos.ZERO).with(PLATE, new Matrix4f());
        DrawnPart part = new DrawnPart(thing, small);
        all(part);
        DrawnPart.Layer read = part.in(0).hold();
        thing.with(PLATE, new Matrix4f().translation(0, 32, 0));
        part.look(0);
        assertEquals(LongSet.of(0L), part.step(500), "what it showed goes first");
        part.step(500);
        assertTrue(part.works() && !part.due(0), "nothing to do until the old one has been read");
        assertEquals(0, small.left());
        read.letGo();
        assertTrue(part.due(0));
        assertEquals(LongSet.of(SectionPos.asLong(0, 2, 0)), all(part));
        part.delete();
        assertEquals(1, small.left());
    }
}
