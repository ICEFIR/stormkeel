package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

    private static ShieldBody around(List<int[]> columns, boolean stone) {
        ShieldFit.Outline outline = new ShieldFit.Outline();
        columns.forEach(c -> outline.add(c[0], c[1], c[2], c[3]));
        return ShieldFit.around(outline, stone);
    }

    /** From the nearest corner of a block to the body; below 0 if one sticks out. */
    private static double room(List<int[]> columns, ShieldBody body) {
        double least = Double.POSITIVE_INFINITY;
        for (int[] c : columns) {
            for (int corner = 0; corner < 8; corner++) {
                least = Math.min(least, -body.gap(new Vec3(c[0] + (corner & 1), corner < 4 ? c[2] : c[3], c[1] + (corner >> 1 & 1))));
            }
        }
        return least;
    }

    @Test
    void everyBlockIsInsideWithRoomAndTheOvalStaysCalm() {
        int[][] sizes = {{300, 58, 18}, {240, 28, 35}, {166, 36, 16}, {40, 6, 5}, {14, 3, 3}, {120, 4, 4}, {30, 30, 4}, {8, 2, 20}, {1, 1, 1}};
        for (int[] size : sizes) {
            for (boolean alongZ : new boolean[] {false, true}) {
                List<int[]> ship = ship(size[0], size[1], size[2], alongZ);
                String name = String.join(" ", java.util.Arrays.stream(size).mapToObj(String::valueOf).toList()) + (alongZ ? " along z" : "");
                ShieldBody oval = around(ship, false);
                assertTrue(room(ship, oval) > 3.9, name + ": room for " + room(ship, oval));
                double longest = Math.max(oval.half().x, oval.half().z);
                double least = Math.min(oval.half().y, Math.min(oval.half().x, oval.half().z));
                assertTrue(longest <= ShieldFit.LONGEST * least + 1.0e-6, name + ": " + oval);
                assertEquals(alongZ ? size[0] / 2.0 : 0.0, oval.middle().z, 1.0e-9, "bow and stern have the same room");
                assertEquals(alongZ ? 0.0 : size[0] / 2.0, oval.middle().x, 1.0e-9);

                ShieldBody stone = around(ship, true);
                assertTrue(room(ship, stone) > ShieldFit.ROOM_STONE - 1.0e-6, name + ": room for " + room(ship, stone));
                assertTrue(stone.cuts().size() <= ShieldFit.CUTS);
                double box = 8.0 * stone.half().x * stone.half().y * stone.half().z;
                assertTrue(stone.volume() <= box);
                for (ShieldBody.Face face : stone.faces()) { // each touches her but for the room
                    double most = ship.stream().mapToDouble(c -> {
                        double far = Double.NEGATIVE_INFINITY;
                        for (int k = 0; k < 8; k++) {
                            far = Math.max(far, new Vec3(c[0] + (k & 1), k < 4 ? c[2] : c[3], c[1] + (k >> 1 & 1)).subtract(stone.middle()).dot(face.outward()));
                        }
                        return far;
                    }).max().orElseThrow();
                    assertEquals(face.distance() - ShieldFit.ROOM_STONE, most, 1.0e-6, name);
                }
            }
        }
    }

    /** Not merely large enough: no oval with the same rules is much smaller. Any that is squeezed by a tenth on one side and grown to hold her again. */
    @Test
    void theOvalIsAboutTheSmallest() {
        for (int[] size : new int[][] {{300, 58, 18}, {240, 28, 35}, {40, 6, 5}}) {
            List<int[]> ship = ship(size[0], size[1], size[2], false);
            ShieldBody oval = around(ship, false);
            Vec3 tight = oval.half().subtract(ShieldFit.ROOM_OVAL, ShieldFit.ROOM_OVAL, ShieldFit.ROOM_OVAL);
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

    @Test
    void theCornersOfAStoneLieOnItsFacesAndTurnTheRightWay() {
        ShieldBody stone = around(ship(166, 36, 16, false), true);
        List<List<Vec3>> corners = stone.corners();
        assertEquals(stone.faces().size(), corners.size());
        for (int i = 0; i < corners.size(); i++) {
            ShieldBody.Face face = stone.faces().get(i);
            List<Vec3> around = corners.get(i);
            for (int k = 0; k < around.size(); k++) {
                Vec3 a = around.get(k);
                assertEquals(0.0, stone.gap(a.add(stone.middle())), 1.0e-6);
                assertEquals(0.0, face.above(a), 1.0e-6);
                Vec3 turn = around.get((k + 1) % around.size()).subtract(a).cross(around.get((k + 2) % around.size()).subtract(a));
                assertTrue(turn.dot(face.outward()) > -1.0e-6, "counter-clockwise from outside");
            }
        }
        // Its volume, once by its faces and once by throwing points at its box.
        Random random = new Random(1);
        int inside = 0;
        for (int i = 0; i < 200_000; i++) {
            Vec3 p = stone.half().multiply(random.nextDouble(-1, 1), random.nextDouble(-1, 1), random.nextDouble(-1, 1));
            inside += stone.holds(p.add(stone.middle())) ? 1 : 0;
        }
        double box = 8.0 * stone.half().x * stone.half().y * stone.half().z;
        assertEquals(inside / 200_000.0, stone.volume() / box, 0.01);
    }
}
