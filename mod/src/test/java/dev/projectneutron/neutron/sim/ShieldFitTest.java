package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShieldFitTest {
    /** A hull that narrows to the bow, with a tower and a mast; `width` is half of it. */
    private static List<int[]> ship(int length, int width, int height, boolean alongZ) {
        List<int[]> columns = new ArrayList<>();
        for (int x = 0; x < length; x++) {
            int wide = Math.max(1, width * Math.min(length, 2 * x + 4) / length);
            for (int z = -wide; z < wide; z++) {
                boolean tower = x > length * 0.6 && x < length * 0.7 && Math.abs(z) < Math.max(1, width / 4);
                int top = tower ? 2 * height : height;
                columns.add(alongZ ? new int[] {z, x, 0, top} : new int[] {x, z, 0, top});
            }
        }
        int mast = (int) (length * 0.65);
        columns.add(alongZ ? new int[] {0, mast, 0, 3 * height} : new int[] {mast, 0, 0, 3 * height});
        return columns;
    }

    private static ShieldBody around(List<int[]> columns) {
        ShieldFit.Outline outline = new ShieldFit.Outline();
        columns.forEach(c -> outline.add(c[0], c[1], c[2], c[3]));
        return ShieldFit.around(outline).oval();
    }

    /** Whether so many blocks are free round every corner of a block, in each of many directions. */
    private static boolean hasRoom(List<int[]> columns, ShieldBody body, double room) {
        for (int[] c : columns) {
            for (int corner = 0; corner < 8; corner++) {
                Vec3 at = new Vec3(c[0] + (corner & 1), corner < 4 ? c[2] : c[3], c[1] + (corner >> 1 & 1));
                if (!body.holds(at)) {
                    return false;
                }
                for (int i = 0; i < 400 && body.gap(at) > -3.0 * ShieldFit.ROOM; i++) { // the nearest place is never farther than that
                    double y = (2 * i + 1) / 400.0 - 1.0;
                    double turn = i * Math.PI * (3.0 - Math.sqrt(5.0));
                    double flat = Math.sqrt(1.0 - y * y);
                    if (!body.holds(at.add(room * flat * Math.cos(turn), room * y, room * flat * Math.sin(turn)))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    @Test
    void everyBlockIsInsideWithRoomAndTheOvalStaysCalm() {
        int[][] sizes = {{300, 58, 18}, {240, 28, 35}, {166, 36, 16}, {40, 6, 5}, {14, 3, 3}, {120, 4, 4}, {30, 30, 4}, {8, 2, 20}, {1, 1, 1}, {1, 1, 60}, {48, 6, 4}};
        for (int[] size : sizes) {
            for (boolean alongZ : new boolean[] {false, true}) {
                List<int[]> ship = ship(size[0], size[1], size[2], alongZ);
                String name = String.join(" ", java.util.Arrays.stream(size).mapToObj(String::valueOf).toList()) + (alongZ ? " along z" : "");
                ShieldBody oval = around(ship);
                assertTrue(hasRoom(ship, oval, 3.99), name + ": too little room in " + oval);
                double longest = oval.reach();
                double least = Math.min(oval.half().y, Math.min(oval.half().x, oval.half().z));
                assertTrue(longest <= ShieldFit.LONGEST * least + 1.0e-6, name + ": " + oval);
                assertEquals(alongZ ? size[0] / 2.0 : 0.0, oval.middle().z, 1.0e-9, "bow and stern have the same room");
                assertEquals(alongZ ? 0.0 : size[0] / 2.0, oval.middle().x, 1.0e-9);
            }
        }
    }

    /** Round a cube it is as long to every side, but it still belongs to the ship and turns with her. */
    @Test
    void theOvalOfACubeIsNoBall() {
        List<int[]> cube = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            cube.add(new int[] {i / 5, i % 5, 0, 5});
        }
        ShieldBody oval = around(cube);
        assertEquals(oval.half().x, oval.half().y, 1.0e-9);
        assertEquals(oval.half().x, oval.half().z, 1.0e-9);
        assertFalse(oval.isBall() || new ShieldBody(Vec3.ZERO, oval.half()).isBall());
    }

    /** Chunks come in no order. The same ship always gets the very same oval, also where two sides are equally long. */
    @Test
    void theOrderOfTheBlocksDoesNotCount() {
        List<int[]> corner = new ArrayList<>();
        for (int i = 0; i < 16 * 32; i++) {
            corner.add(new int[] {i / 32, i % 32, 0, 1});
        }
        for (int x = 16; x < 32; x++) {
            corner.add(new int[] {x, 0, 0, 2});
        }
        for (List<int[]> ship : List.of(corner, ship(120, 20, 9, false), ship(40, 6, 5, true), ship(30, 30, 4, false))) {
            ShieldBody oval = around(ship);
            Random random = new Random(5);
            for (int run = 0; run < 30; run++) {
                Collections.shuffle(ship, random);
                assertEquals(oval, around(ship));
            }
        }
    }

    /** Not merely large enough: no oval with the same rules is much smaller. Any that is squeezed by a tenth on one side and grown to hold her again. */
    @Test
    void theOvalIsAboutTheSmallest() {
        for (int[] size : new int[][] {{300, 58, 18}, {240, 28, 35}, {40, 6, 5}}) {
            List<int[]> ship = ship(size[0], size[1], size[2], false);
            ShieldBody oval = around(ship);
            Vec3 tight = oval.half().subtract(ShieldFit.ROOM, ShieldFit.ROOM, ShieldFit.ROOM);
            Random random = new Random(3);
            for (int run = 0; run < 300; run++) {
                Vec3 half = tight.multiply(random.nextDouble(0.85, 1.15), random.nextDouble(0.85, 1.15), random.nextDouble(0.85, 1.15));
                Vec3 middle = oval.middle().add(0.0, random.nextDouble(-3.0, 3.0), 0.0);
                double most = 0.0;
                for (int[] c : ship) {
                    for (int k = 0; k < 8; k++) {
                        Vec3 p = new Vec3(c[0] + (k & 1), k < 4 ? c[2] : c[3], c[1] + (k >> 1 & 1)).subtract(middle);
                        most = Math.max(most, p.multiply(1.0 / half.x, 1.0 / half.y, 1.0 / half.z).length());
                    }
                }
                if (Math.max(half.x, half.z) <= ShieldFit.LONGEST * Math.min(half.y, Math.min(half.x, half.z))) {
                    Vec3 holds = half.scale(most);
                    assertTrue(holds.x * holds.y * holds.z > 0.97 * tight.x * tight.y * tight.z, holds + " would do instead of " + tight);
                }
            }
        }
    }

    /** Whatever the ship: all of her is behind the faces with some room, their middle is hers, and none is much larger than it has to be. */
    @Test
    void sheetsStandRoundAllOfTheShip() {
        for (int[] size : new int[][] {{169, 36, 14}, {182, 29, 20}, {42, 9, 4}, {12, 2, 2}, {300, 40, 40}, {30, 30, 60}, {80, 4, 1}, {60, 30, 1}, {6, 3, 60}, {8, 2, 2}, {1, 1, 1}, {373, 60, 30}}) {
            for (boolean alongZ : new boolean[] {false, true}) {
                List<int[]> ship = ship(size[0], size[1], size[2], alongZ);
                ShieldFit.Outline outline = new ShieldFit.Outline();
                ship.forEach(c -> outline.add(c[0], c[1], c[2], c[3]));
                ShieldBody body = ShieldFit.around(outline).sheets();
                String name = size[0] + " long, " + (alongZ ? "along z" : "along x") + ": " + body;
                Vec3 half = body.half();
                assertTrue(size[0] <= 2 * size[1] || alongZ == half.z > half.x, name);
                double nearest = Double.POSITIVE_INFINITY;
                for (int[] c : ship) {
                    for (int corner = 0; corner < 8; corner++) {
                        Vec3 at = new Vec3(c[0] + (corner & 1), corner < 4 ? c[2] : c[3], c[1] + (corner >> 1 & 1)).subtract(body.middle());
                        for (ShieldSheets.Sheet sheet : body.sheets().all()) {
                            nearest = Math.min(nearest, sheet.middle().subtract(at).dot(sheet.out()));
                        }
                    }
                }
                int longest = ship.stream().mapToInt(c -> c[3]).max().orElseThrow();
                double room = ShieldFit.ROOM * Math.clamp(Math.max(longest, Math.max(size[0], 2.0 * size[1])) / 120.0, 0.6, 1.0);
                assertTrue(nearest >= room - 0.3 && (nearest < room + 0.6 || half.x == half.y || Math.max(half.x, Math.max(half.y, half.z)) > 3.9 * Math.min(half.x, Math.min(half.y, half.z)) || half.y < 6.0), name + " leaves " + nearest + ", not " + room);
            }
        }
    }

    @Test
    void theOrderOfTheBlocksDoesNotCountForSheetsEither() {
        List<int[]> ship = ship(90, 12, 8, false);
        ShieldFit.Outline outline = new ShieldFit.Outline();
        ship.forEach(c -> outline.add(c[0], c[1], c[2], c[3]));
        ShieldBody first = ShieldFit.around(outline).sheets();
        Collections.shuffle(ship, new Random(4));
        ShieldFit.Outline again = new ShieldFit.Outline();
        ship.forEach(c -> again.add(c[0], c[1], c[2], c[3]));
        assertEquals(first, ShieldFit.around(again).sheets());
    }
}
