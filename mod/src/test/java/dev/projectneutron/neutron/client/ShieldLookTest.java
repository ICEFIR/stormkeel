package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.block.ShieldPeople;
import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShieldLookTest {
    private static final int FULL = NeutronShieldsPayload.STRENGTH_STEPS;
    private static final int BROKEN = NeutronShieldsPayload.STEP_BROKEN;
    private static final ShieldStyle PLAIN = ShieldStyle.of(ShieldPeople.PLAIN);
    private static final Vector3f OUTSIDE = new Vector3f(0, 0, 4);
    private static final Vector3f LEFT = new Vector3f(-1, 0, 0.2f);

    private static final class Seen {
        int pieces;
        /** Cracks are nearly white. */
        int white;
        double light;
        double brightest;
        double lightLeft;
        double lightBelow;
    }

    private static float daylight = 1;
    private static boolean far;

    private static Seen see(ShieldLook look, Vector3f eye, float now) {
        return see(look, eye, now, ShieldPeople.PLAIN);
    }

    private static Seen see(ShieldLook look, Vector3f eye, float now, ShieldPeople people) {
        return see(look, eye, now, people, ShieldStyle.of(people));
    }

    private static Seen see(ShieldLook look, Vector3f eye, float now, ShieldPeople people, ShieldStyle style) {
        Seen seen = new Seen();
        look.draw((a, b, c, d, red, green, blue, alpha) -> {
            for (Vector3f corner : new Vector3f[] {a, b, c, d}) {
                assertTrue(corner.isFinite());
            }
            Vector3f out = new Vector3f(b).sub(a).cross(new Vector3f(d).sub(a));
            assertTrue(out.dot(new Vector3f(eye).sub(a)) > -1.0e-3, "a piece that turns its back is not drawn by the game");
            assertTrue(alpha > 0 && alpha <= 1 && red >= 0 && red <= 1 && green >= 0 && green <= 1 && blue >= 0 && blue <= 1);
            seen.pieces++;
            seen.white += red > 0.7 ? 1 : 0;
            seen.light += alpha;
            seen.brightest = Math.max(seen.brightest, alpha);
            seen.lightLeft += a.x < 0 ? alpha : 0;
            seen.lightBelow += a.y < 0 ? alpha : 0;
        }, eye, ShieldShape.of(people, 10, far), style, daylight, new float[] {0.2f, 0.9f, 1f}, now);
        return seen;
    }

    @Test
    void atRestItIsHardlyThere() {
        ShieldLook look = new ShieldLook(3, FULL, false, 0);
        assertTrue(see(look, OUTSIDE, 1).brightest < 0.25);
        assertTrue(see(look, new Vector3f(), 1).brightest < 0.03, "from the middle there is no rim");
        double day = see(look, OUTSIDE, 1).brightest;
        look.hit(LEFT, 1);
        double hit = see(look, OUTSIDE, 1.05f).brightest;
        daylight = 0.5f;
        try {
            assertEquals(hit, see(look, OUTSIDE, 1.05f).brightest, 0.1, "a hit is as bright at night");
            assertEquals(0.5 * day, see(new ShieldLook(3, FULL, false, 0), OUTSIDE, 1).brightest, 1.0e-3);
        } finally {
            daylight = 1;
        }
    }

    @Test
    void aHitLightsItsSideAndIsGoneAfterAMoment() {
        ShieldLook look = new ShieldLook(3, FULL, false, 0);
        look.hit(LEFT, 1);
        look.hit(new Vector3f(), 1); // no direction: nothing to show
        Seen soon = see(look, OUTSIDE, 1.05f);
        assertTrue(soon.brightest > 0.5 && soon.lightLeft > 0.5 * soon.light, soon.brightest + " " + soon.lightLeft / soon.light);
        assertTrue(see(look, new Vector3f(0, 0, 0.1f), 1.05f).brightest < 0.4, "the crew is not blinded");
        assertEquals(see(new ShieldLook(3, FULL, false, 0), OUTSIDE, 3.6f).light, see(look, OUTSIDE, 3.6f).light, 1.0e-3);
    }

    @Test
    void onlyAWeakOneHasCracksAndMoreTheWeakerItIs() {
        assertEquals(0, see(new ShieldLook(3, FULL / 2, false, 0), OUTSIDE, 1).white);
        int cracked = see(new ShieldLook(3, FULL / 4, false, 0), OUTSIDE, 1).white;
        int nearlyBroken = see(new ShieldLook(3, 1, false, 0), OUTSIDE, 1).white;
        assertTrue(cracked > 20 && nearlyBroken > 1.5 * cracked, cracked + " " + nearlyBroken);
    }

    @Test
    void cracksGatherWhereItWasHit() {
        ShieldLook hit = new ShieldLook(3, 1, false, 0);
        ShieldLook other = new ShieldLook(3, 1, false, 0);
        for (int i = 0; i < 4; i++) {
            hit.hit(new Vector3f(-1, 0.1f * i, 0), 1);
            other.hit(new Vector3f(1, 0.1f * i, 0), 1);
        }
        Seen left = see(hit, OUTSIDE, 4); // the light of the hits is long gone
        Seen right = see(other, OUTSIDE, 4);
        assertTrue(left.lightLeft > 0.6 * left.light && right.lightLeft < 0.4 * right.light, left.lightLeft / left.light + " " + right.lightLeft / right.light);
    }

    @Test
    void itFailsFromTheHitOnStaysAwayAndComesBackFromBelow() {
        ShieldLook look = new ShieldLook(3, FULL, false, 0);
        look.hit(LEFT, 1);
        look.strength(BROKEN, 1);
        assertTrue(see(look, OUTSIDE, 1.1f).brightest > 0.3);
        Seen half = see(look, OUTSIDE, 1.7f);
        assertTrue(half.pieces > 100 && half.pieces < 500 && half.lightLeft < 0.35 * half.light, half.pieces + " " + half.lightLeft / half.light);
        look.strength(BROKEN, 1.8f); // told twice: it does not fail twice
        assertEquals(0, see(look, OUTSIDE, 1.01f + PLAIN.fails()).pieces);
        look.hit(LEFT, 3);
        assertEquals(0, see(look, OUTSIDE, 3.1f).pieces, "nothing is there to be hit");
        look.strength(FULL / 2, 4);
        Seen early = see(look, OUTSIDE, 4.3f);
        assertTrue(early.pieces > 0 && early.lightBelow > 0.95 * early.light);
        look.strength(FULL / 2 + 1, 4.4f); // it goes on rising
        assertTrue(see(look, OUTSIDE, 4.4f).pieces < 400);
        assertTrue(see(look, OUTSIDE, 4.01f + PLAIN.rises()).pieces > 500);
    }

    @Test
    void anEmptyOneFadesWithoutABang() {
        ShieldLook look = new ShieldLook(3, 2, false, 0);
        look.strength(0, 1);
        assertTrue(see(look, OUTSIDE, 1.1f).brightest < 0.8);
        assertEquals(0, see(look, OUTSIDE, 1.01f + PLAIN.fades()).pieces);
        look.strength(BROKEN, 3); // it is down already
        assertEquals(0, see(look, OUTSIDE, 3.1f).pieces);
        assertFalse(see(new ShieldLook(3, 0, true, 0), OUTSIDE, 1).pieces > 0);
    }

    /** A hundred far shields may be hit at once, and each piece asks each hit. */
    @Test
    void aFarOneHasFewerPiecesAndLooksTheSame() {
        for (ShieldPeople people : new ShieldPeople[] {ShieldPeople.FAE, ShieldPeople.HUMAN, ShieldPeople.DWARF}) {
            int near = pieces(ShieldShape.of(people, 10, false));
            int less = pieces(ShieldShape.of(people, 10, true));
            assertTrue(less < 0.62 * near && less > 100, people + ": " + less + " of " + near);
            assertEquals(area(ShieldShape.of(people, 10, false)), area(ShieldShape.of(people, 10, true)), 0.02 * area(ShieldShape.of(people, 10, false)), people + " must have no holes and no piece twice");
        }
        far = true;
        try {
            everyPeopleIsQuietAtRestAndShowsItsPatternAtAHit();
        } finally {
            far = false;
        }
    }

    @Test
    void anglesAreRightWithoutTheSlowWay() {
        for (int i = 0; i <= 1800; i++) {
            double angle = Math.toRadians(i / 10.0);
            assertEquals(angle, ShieldLook.away(new Vector3f(1, 0, 0), new Vector3f((float) Math.cos(angle), (float) Math.sin(angle), 0)), 5.0e-4);
        }
        assertEquals(0, ShieldLook.away(new Vector3f(1.0000001f, 0, 0), new Vector3f(1.0000001f, 0, 0)), 1.0e-3, "rounding may make a direction too long");
    }

    /** One table for both ways of drawing: whatever number of a style is changed, both show it. */
    @Test
    void bothWaysOfDrawingUseEveryNumberOfAStyle() throws ReflectiveOperationException {
        String shaders = (ShieldCard.text("shield.glsl") + ShieldCard.text("pieces.vsh") + ShieldCard.text("cracks.vsh")).replaceAll("//.*", "");
        List<String> names = ShieldStyle.names();
        Set<String> used = Pattern.compile("style\\.(\\w+)").matcher(shaders).results().map(m -> m.group(1)).collect(Collectors.toSet());
        assertEquals(new TreeSet<>(names), new TreeSet<>(used), "the shaders use all numbers of the table and no others");
        assertTrue(Pattern.compile("struct Style \\{(\\s+float \\w+;){" + names.size() + "}\\s+};").matcher(ShieldStyle.glsl()).find());

        ShieldStyle fae = ShieldStyle.of(ShieldPeople.FAE);
        for (String name : names) { // the card gets each number under its own name
            float[] before = fae.numbers();
            float[] after = changed(fae, name).numbers();
            assertEquals(List.of(name), IntStream.range(0, before.length).filter(i -> before[i] != after[i]).mapToObj(ShieldStyle.names()::get).toList());
        }

        for (ShieldPeople people : new ShieldPeople[] {ShieldPeople.HUMAN, ShieldPeople.DWARF}) {
            names = new ArrayList<>(names);
            for (String name : List.copyOf(names)) {
                if (!life(people, ShieldStyle.of(people)).equals(life(people, changed(ShieldStyle.of(people), name)))) {
                    names.remove(name);
                }
            }
        }
        assertEquals(List.of(), names, "what neither the rings nor the wall show if it changes, ShieldLook does not read");
    }

    private static ShieldStyle changed(ShieldStyle style, String name) throws ReflectiveOperationException {
        RecordComponent[] parts = ShieldStyle.class.getRecordComponents();
        Object[] values = new Object[parts.length];
        for (int i = 0; i < parts.length; i++) {
            values[i] = parts[i].getAccessor().invoke(style);
            values[i] = parts[i].getName().equals(name) ? (Object) (1.3f * (float) values[i] + 0.01f) : values[i];
        }
        return (ShieldStyle) ShieldStyle.class.getDeclaredConstructors()[0].newInstance(values);
    }

    /** How bright it is while it comes up, is hit, gets weak, fades, comes back and breaks. */
    private static List<Double> life(ShieldPeople people, ShieldStyle style) {
        ShieldLook look = new ShieldLook(3, FULL, true, 0);
        List<Double> light = new ArrayList<>();
        for (int tick = 0; tick < 200; tick++) {
            float now = 0.05f * tick;
            if (tick == 50) {
                look.hit(LEFT, now);
            } else if (tick == 60 || tick == 120) {
                look.strength(tick == 60 ? 2 : FULL, now);
            } else if (tick == 90) {
                look.strength(0, now);
            } else if (tick == 170) {
                look.strength(BROKEN, now);
            }
            light.add(see(look, OUTSIDE, now, people, style).light);
        }
        return light;
    }

    private static double area(ShieldShape shape) {
        return shape.plates().stream().flatMap(plate -> plate.patches().stream()).map(ShieldShape.Patch::corners)
            .mapToDouble(c -> 0.5 * new Vector3f(c[2]).sub(c[0]).cross(new Vector3f(c[3]).sub(c[1])).length()).sum();
    }

    private static int pieces(ShieldShape shape) {
        return shape.plates().stream().mapToInt(plate -> plate.patches().size()).sum();
    }

    /** Loud only where it is hit, whatever it is made of. */
    @Test
    void everyPeopleIsQuietAtRestAndShowsItsPatternAtAHit() {
        for (ShieldPeople people : ShieldPeople.values()) {
            ShieldLook look = new ShieldLook(3, FULL, false, 0);
            Seen rest = see(look, OUTSIDE, 1, people);
            assertTrue(rest.pieces > 100 && rest.brightest < 0.25, people + " " + rest.pieces + " " + rest.brightest);
            look.hit(LEFT, 1);
            Seen struck = see(look, OUTSIDE, 1.1f, people);
            assertTrue(struck.brightest > 0.4 && struck.light > 1.3 * rest.light, people + " " + struck.brightest + " " + struck.light / rest.light);
            see(look, new Vector3f(0.1f, 0.2f, 0), 1.2f, people);
            look.strength(1, 2);
            see(look, OUTSIDE, 2.1f, people);
            look.strength(BROKEN, 3);
            assertTrue(see(look, OUTSIDE, 3.2f, people).pieces > 100);
            assertEquals(0, see(look, OUTSIDE, 3.01f + ShieldStyle.of(people).fails(), people).pieces);
        }
    }
}
