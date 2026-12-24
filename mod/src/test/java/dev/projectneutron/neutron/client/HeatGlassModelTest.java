package dev.projectneutron.neutron.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.projectneutron.neutron.client.HeatGlassModel.Face;
import dev.projectneutron.neutron.client.HeatGlassModel.Skin;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.DoubleStream;
import org.junit.jupiter.api.Test;

class HeatGlassModelTest {
    private static boolean[] on(int bits) {
        return new boolean[] {(bits & 1) != 0, (bits & 2) != 0, (bits & 4) != 0, (bits & 8) != 0};
    }

    /** Which skin one sees at a point of the front or the back, in sixteenths. */
    private static Skin seen(List<Face> faces, double x, double y, boolean front) {
        return faces.stream().filter(f -> f.axis() == 2 && f.far() == front && f.x0() < x && x < f.x1() && f.y0() < y && y < f.y1())
            .max((a, b) -> Double.compare(front ? a.z0() : -a.z0(), front ? b.z0() : -b.z0())).orElseThrow().skin();
    }

    /** A height at which no plate covers the upright bar: away from the end, or between two small plates. */
    private static double free(boolean up, boolean down) {
        return up == down ? 7.9 : up ? 12 : 4;
    }

    @Test
    void barsLieWhereThePaneEndsAndPlatesWhereTheyCross() {
        for (int bits = 0; bits < 16; bits++) {
            boolean[] on = on(bits);
            List<Face> faces = HeatGlassModel.faces(on, 0, 0, 0, false, false);
            for (boolean front : new boolean[] {true, false}) {
                assertEquals(Skin.GLASS, seen(faces, on[0] ? 7.9 : 8.1, on[3] ? 7.9 : 8.1, front), "the middle is clear, " + bits);
                assertEquals(on[0] ? Skin.GLASS : Skin.UPRIGHT, seen(faces, 1, free(on[2], on[3]), front), "left, " + bits);
                assertEquals(on[1] ? Skin.GLASS : Skin.UPRIGHT, seen(faces, 15, free(on[2], on[3]), front), "right, " + bits);
                assertEquals(on[2] ? Skin.GLASS : Skin.LEVEL, seen(faces, 16 - free(on[0], on[1]), 15, front), "up, " + bits);
                assertEquals(on[3] ? Skin.GLASS : Skin.LEVEL, seen(faces, 16 - free(on[0], on[1]), 1, front), "down, " + bits);
                assertEquals(!on[0] && !on[2], seen(faces, 1, 15, front) == Skin.PLATE, "corner, " + bits);
                assertEquals(!on[1] && !on[3], seen(faces, 15, 1, front) == Skin.PLATE, "corner, " + bits);
            }
        }
    }

    /** Every face lies in the block, and two that look the same way in one plane never overlap: they would flicker. */
    @Test
    void noTwoPartsShowInOnePlane() {
        for (int bits = 0; bits < 16; bits++) {
            List<Face> faces = HeatGlassModel.faces(on(bits), 3, 1, 1, false, true);
            for (Face a : faces) {
                for (double v : new double[] {a.x0(), a.y0(), a.z0(), a.x1(), a.y1(), a.z1()}) {
                    assertTrue(0 <= v && v <= 16, bits + ": " + a);
                }
                for (Face b : faces) {
                    boolean plane = a != b && a.axis() == b.axis() && a.far() == b.far() && low(a, a.axis()) == low(b, a.axis());
                    int s = a.axis() == 0 ? 2 : 0, t = a.axis() == 1 ? 2 : 1;
                    // where two bars meet under a plate one does not see them
                    boolean hidden = bar(a) && bar(b);
                    assertTrue(!plane || hidden || !(over(a, b, s) && over(a, b, t)), bits + ": " + a + " and " + b);
                }
            }
        }
    }

    private static boolean bar(Face f) {
        return f.skin() == Skin.UPRIGHT || f.skin() == Skin.LEVEL;
    }

    private static double low(Face f, int axis) {
        return axis == 0 ? f.x0() : axis == 1 ? f.y0() : f.z0();
    }

    private static double high(Face f, int axis) {
        return axis == 0 ? f.x1() : axis == 1 ? f.y1() : f.z1();
    }

    private static boolean over(Face a, Face b, int axis) {
        return Math.min(high(a, axis), high(b, axis)) > Math.max(low(a, axis), low(b, axis));
    }

    /** Each quarter shows the part of the sheet for the sides it touches, and stays on the sheet. */
    @Test
    void quartersTakeTheirPartOfTheSheet() {
        for (int bits = 0; bits < 16; bits++) {
            for (int gleam = 0; gleam < 8; gleam++) {
                boolean turned = gleam > 3;
                for (Face f : HeatGlassModel.faces(on(bits), gleam % 4, 1, 1, turned, false)) {
                    if (f.skin() == Skin.GLASS) {
                        boolean[] on = on(bits);
                        boolean beside = !on[f.x0() == 0 ? 0 : 1], level = !on[f.y0() == 8 ? 2 : 3];
                        assertEquals((beside ? 1 : 0) + (level ? 2 : 0), f.v() / 4);
                        assertEquals(gleam % 4, f.u() / 4);
                        assertEquals((turned ? 1 : 2) + (f.x0() == 0 ? 0 : turned ? -1 : 1), f.u() % 4, "the picture lies the other way round on a window that was turned");
                    }
                }
            }
        }
    }

    /** `scripts/heat_glass.py` writes the file from the faces it draws for pictures, and a Python test holds that against it. */
    @Test
    void theShipToolsDrawTheSameFaces() throws IOException {
        JsonObject wanted;
        try (InputStreamReader in = new InputStreamReader(HeatGlassModelTest.class.getResourceAsStream("/heat_glass_faces.json"), StandardCharsets.UTF_8)) {
            wanted = JsonParser.parseReader(in).getAsJsonObject();
        }
        assertEquals(16, wanted.size());
        for (int bits = 0; bits < 16; bits++) {
            List<String> theirs = new ArrayList<>();
            wanted.getAsJsonArray(String.valueOf(bits)).forEach(e -> theirs.add(e.getAsString()));
            assertEquals(theirs, HeatGlassModel.faces(on(bits), 2, 0, 0, true, true).stream().map(HeatGlassModelTest::text).sorted().toList(), "sides " + bits);
        }
    }

    private static String text(Face f) {
        String ways = "xyz", skin = f.skin() == Skin.GLASS ? "glass" : f.skin() == Skin.DEPTH ? "particle" : f.skin() == Skin.AMBER ? "amber" : "frame";
        String box = DoubleStream.of(f.x0(), f.y0(), f.z0(), f.x1(), f.y1(), f.z1()).mapToObj(v -> v == (int) v ? String.valueOf((int) v) : String.valueOf(v)).collect(Collectors.joining(" "));
        String hidden = f.hidden() < 0 ? "-" : (f.hidden() % 2 == 1 ? "+" : "-") + ways.charAt(f.hidden() / 2);
        return skin + " " + (f.far() ? "+" : "-") + ways.charAt(f.axis()) + " " + box + " " + hidden + (f.skin() == Skin.GLASS ? " " + f.u() + " " + f.v() : "");
    }
}
