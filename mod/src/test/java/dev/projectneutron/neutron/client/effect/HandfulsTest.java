package dev.projectneutron.neutron.client.effect;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.projectneutron.neutron.life.Alone;
import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.Scope;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class HandfulsTest {
    private static final Vec3 WAY = new Vec3(1.0, 0.0, 0.0);
    private static final Handfuls.View EYE = new Handfuls.View(Vec3.ZERO, 1.4, 16.0 / 9.0, 1080);

    private static Recipe blast() {
        return recipe("muzzle_blast");
    }

    private static Recipe recipe(String name) {
        return Recipe.read(JsonParser.parseReader(new InputStreamReader(HandfulsTest.class.getResourceAsStream("/assets/neutron/effects/" + name + ".json"), StandardCharsets.UTF_8)).getAsJsonObject());
    }

    private static Recipe.Piece piece(String name) {
        return blast().pieces().stream().filter(piece -> piece.name().equals(name)).findFirst().orElseThrow();
    }

    private static List<Handfuls.Shown> shown(Handfuls all, double layers) {
        return shown(all, layers, 0);
    }

    private static List<Handfuls.Shown> shown(Handfuls all, double layers, int now) {
        return all.shown(EYE, (middle, reach) -> true, layers, 1.0, now);
    }

    private static float[] numbers(Handfuls all, int at) {
        FloatBuffer out = FloatBuffer.allocate(Handfuls.FLOATS);
        all.write(at, out);
        return out.array();
    }

    @Test
    void theGreatShotIsAsLargeAsItShouldBe() {
        double tongue = piece("tongue").reach(), ball = piece("ball").breadth(), smoke = piece("smoke ahead").reach();
        assertTrue(tongue >= 25.0 && tongue <= 30.0, "tongue " + tongue);
        assertEquals(21.0, ball, 2.0, "three times a barrel that is seven wide");
        assertTrue(smoke >= 33.0 && smoke <= 42.0, "smoke " + smoke);
    }

    @Test
    void aWrongFileSaysWhatIsWrong() {
        String good = "{'pieces': [{'name': 'x', 'colour': 'smoke', 'count': 3, 'born': 1, 'grown': 2, 'life': [5, 9]}]}";
        assertEquals(3, Recipe.read(JsonParser.parseString(good).getAsJsonObject()).pieces().getFirst().count());
        for (String[] wrong : new String[][] {{"smoke", "smoky"}, {"'count': 3", "'count': 0"}, {"[5, 9]", "[9, 5]"}, {"'born'", "'size'"}, {"'life': [5, 9]", "'life': 0"}, {"'life': [5, 9]", "'life': [0.1, 9]"}, {"'born': 1", "'born': 1, 'brake': 1"}, {"'born': 1", "'born': 1, 'brake': 0.99999994"}, {"'born': 1", "'born': 1, 'along': 1e9"}, {"'born': 1", "'born': 1, 'rise': 'NaN'"}}) {
            assertThrows(JsonParseException.class, () -> Recipe.read(JsonParser.parseString(good.replace(wrong[0], wrong[1])).getAsJsonObject()), wrong[1]);
        }
    }

    @Test
    void theSameSeedMakesTheSameCloud() {
        Handfuls mine = new Handfuls(Alone.life()), yours = new Handfuls(Alone.life()), other = new Handfuls(Alone.life());
        mine.add(blast(), 0, Vec3.ZERO, WAY, 1.0f, 77, 5, 5, 15, 0);
        yours.add(blast(), 0, Vec3.ZERO, WAY, 1.0f, 77, 5, 5, 15, 0);
        other.add(blast(), 0, Vec3.ZERO, WAY, 1.0f, 78, 5, 5, 15, 0);
        for (int i = 0; i < mine.alive(); i++) {
            org.junit.jupiter.api.Assertions.assertArrayEquals(numbers(mine, i), numbers(yours, i));
            assertTrue(numbers(mine, i)[8] != numbers(other, i)[8]);
        }
    }

    @Test
    void aCloudSwirlsAsOneAndAlikeForAllWhereverTheyAre() {
        Handfuls mine = new Handfuls(Alone.life()), yours = new Handfuls(Alone.life());
        Vec3 place = new Vec3(3000.0, 70.0, 40.0);
        mine.near(place, 0);
        yours.near(place.add(900.0, 0.0, 0.0), 400);
        mine.add(blast(), 0, place, WAY, 1.0f, 77, 500, 500, 9, 4);
        yours.add(blast(), 0, place, WAY, 1.0f, 77, 500, 500, 9, 4);
        assertTrue(numbers(mine, 0)[0] != numbers(yours, 0)[0], "they count from different places");
        for (int i = 0; i < mine.alive(); i++) {
            assertEquals(numbers(mine, 0)[11], numbers(yours, i)[11]);
            assertEquals(9 + 16 * 4, numbers(mine, i)[10], "light of sky and lamps");
        }
        mine.add(blast(), 0, place, WAY, 1.0f, 78, 500, 500, 9, 4);
        assertTrue(numbers(mine, 0)[11] != numbers(mine, mine.alive() - 1)[11]);
    }

    @Test
    void aSmokeThatIsGoneLeavesNothing() {
        Handfuls all = new Handfuls(Alone.life());
        all.add(blast(), 0, Vec3.ZERO, WAY, 1.0f, 1, 100, 100, 15, 0);
        int born = all.alive();
        all.tick(120);
        assertTrue(all.alive() < born && all.alive() > 0, "the fire is out, the smoke is there");
        all.tick(100 + 291);
        assertEquals(0, all.alive());
        assertTrue(shown(all, 100.0).isEmpty());
    }

    @Test
    void trailsOfAThousandMissilesTakeNothingFromAGreatShot() {
        Recipe trail = recipe("solaric_trail");
        Handfuls all = new Handfuls(Alone.life());
        all.add(blast(), 0, Vec3.ZERO, WAY, 1.0f, 1, 0, 0, 15, 0);
        int great = all.alive();
        for (int tick = 0; tick < 60; tick++) {
            for (int missile = 0; missile < 1024; missile++) {
                all.add(trail, 20, new Vec3(3.0 * tick, 0.0, missile), WAY, 1.0f, missile, Handfuls.seed(missile, -2, tick), new Vec3(3.0, 0.0, 0.0), 3.0f * tick, tick, tick, 15, 0);
            }
            all.tick(tick);
            assertTrue(all.alive() <= Handfuls.MOST);
        }
        assertEquals(great - gone(60), IntStream.range(0, Handfuls.MOST).filter(i -> numbers(all, i)[9] < 20.0f && numbers(all, i)[7] > 0.0f).count());
    }

    @Test
    void aMissileThatStartsNearbyTakesNothingFromTheSmallestGun() {
        Handfuls all = new Handfuls(Alone.life());
        int great = Handfuls.MOST / each() - 1, weak = (Handfuls.MOST - great * each()) / small();
        for (int shot = 0; shot < great + weak; shot++) {
            all.add(blast(), 0, Vec3.ZERO, WAY, shot < great ? 1.0f : 0.125f, shot, 0, 0, 15, 0);
        }
        int guns = all.alive();
        assertTrue(weak > 0, "there are deck guns");
        assertEquals((long) weak * small(), deckGuns(all), "and all have found room");
        // The rest is filled with shots of their kind, so that a missile could only come in place of one.
        Recipe one = Recipe.read(JsonParser.parseString("{'pieces': [{'name': 'x', 'colour': 'smoke', 'count': 1, 'born': 1, 'grown': 1, 'life': 100}]}").getAsJsonObject());
        for (; guns < Handfuls.MOST; guns++) {
            all.add(one, 0, Vec3.ZERO, WAY, 0.5f, 9000 + guns, 0, 0, 15, 0);
        }
        assertEquals(Handfuls.MOST, all.alive());
        for (int missile = 0; missile < 50; missile++) {
            all.add(recipe("solaric_launch"), 0, Vec3.ZERO, WAY, 1.0f, 5000 + missile, 1, 1, 15, 0);
            all.add(recipe("solaric_ignition"), 0, Vec3.ZERO, WAY, 1.0f, 6000 + missile, 1, 1, 15, 0);
        }
        assertEquals(guns, all.alive(), "no missile finds room");
        assertEquals((long) weak * small(), deckGuns(all));
    }

    private static long deckGuns(Handfuls all) {
        return IntStream.range(0, Handfuls.MOST).filter(i -> numbers(all, i)[7] == 0.125f).count();
    }

    /** So many handfuls the shot of a deck gun is. */
    private static int small() {
        Handfuls one = new Handfuls(Alone.life());
        one.add(blast(), 0, Vec3.ZERO, WAY, 0.125f, 1, 0, 0, 15, 0);
        return one.alive();
    }

    @Test
    void whatFallsIsThereForATickHoweverShortItsLife() {
        Recipe short_ = Recipe.read(JsonParser.parseString("{'pieces': [{'name': 'x', 'colour': 'fire', 'count': 3, 'born': 1, 'grown': 1, 'life': 1, 'rise': -0.1}]}").getAsJsonObject());
        Handfuls all = new Handfuls(Alone.life());
        all.add(short_, 0, Vec3.ZERO, WAY, 1.0f, 1, 2, new Vec3(3.0, 0.0, 0.0), 3.0f, 0, 0, 15, 0);
        all.tick(4);
        assertEquals(1, all.alive(), "it begins three ticks later, and up to one more on the way of a trail");
        all.tick(6);
        assertEquals(0, all.alive());
    }

    /** So many handfuls of a great shot have gone out after so many ticks. */
    private static int gone(int ticks) {
        Handfuls one = new Handfuls(Alone.life());
        one.add(blast(), 0, Vec3.ZERO, WAY, 1.0f, 1, 0, 0, 15, 0);
        int born = one.alive();
        one.tick(ticks);
        return born - one.alive();
    }

    @Test
    void aTrailGoesOnWhereTheLastTickEnded() {
        Handfuls all = new Handfuls(Alone.life());
        Vec3 step = new Vec3(2.0, 1.0, 0.0);
        all.add(recipe("solaric_trail"), 0, new Vec3(5.0, 5.0, 5.0), WAY, 1.0f, 7, 70, step, 11.0f, 0, 0, 15, 0);
        all.add(recipe("solaric_trail"), 0, new Vec3(7.0, 6.0, 5.0), WAY, 1.0f, 7, 71, step, 11.0f + (float) step.length(), 0, 0, 15, 0);
        float[] first = numbers(all, 0), next = numbers(all, all.alive() / 2);
        assertEquals(first[0], next[0] - next[12], 1e-4f);
        assertEquals(first[1], next[1] - next[13], 1e-4f);
        assertEquals(first[15], next[15] - step.length(), 1e-4f, "it curls on evenly");
        assertEquals(first[11], next[11], "as one trail");
    }

    @Test
    void theGameItselfHasRoomForAllItKeepsInTheAir() {
        for (int world = 0; world < 3; world++) {
            Effects.Air air = Effects.AIR.get();
            air.handfuls().add(blast(), 0, Vec3.ZERO, WAY, 1.0f, 1, 0, 0, 15, 0);
            assertTrue(air.handfuls().alive() > 0);
            Scope.CLIENT_WORLD.end();
            assertNull(Effects.AIR.ifMade());
        }
    }

    @Test
    void anOldShotAsksOnlyForWhatIsLeftOfIt() {
        Handfuls all = new Handfuls(Alone.life());
        all.add(blast(), 0, Vec3.ZERO, WAY, 1.0f, 1, -100, 0, 15, 0);
        int left = all.alive();
        assertTrue(left > 0 && left < each(), "its fire is out");
        all.tick(0);
        assertEquals(left, all.alive(), "nothing of it is gone already");
        all.add(blast(), 0, Vec3.ZERO, WAY, 1.0f, 2, -299, 0, 15, 0);
        assertEquals(left, all.alive(), "nothing is left of this one");
    }

    @Test
    void manyWorldsLeaveNothingInTheAir() {
        for (int world = 0; world < 1000; world++) {
            Lifetime life = Alone.life();
            Handfuls all = new Handfuls(life);
            for (int shot = 0; shot < 3; shot++) {
                all.add(blast(), 0, Vec3.ZERO, WAY, 1.0f, shot, 100, 100, 15, 0);
            }
            assertTrue(all.alive() > 0);
            life.close();
            assertEquals(0, all.alive());
            assertEquals(List.of(), life.left());
        }
    }

    @Test
    void aCrowdOfSmallGunsTakesNothingFromAGreatOne() {
        Handfuls all = new Handfuls(Alone.life());
        all.add(blast(), 0, Vec3.ZERO, WAY, 1.0f, 1, 0, 0, 15, 0);
        int great = all.alive();
        for (int i = 0; i < 2000; i++) {
            all.add(blast(), 0, Vec3.ZERO, WAY, 0.125f, i, 0, 0, 15, 0);
        }
        assertTrue(all.alive() <= Handfuls.MOST && all.alive() > Handfuls.MOST - great, "it is full");
        for (int i = 0; i < great; i++) {
            assertEquals(1.0f, numbers(all, i)[7], "its strength");
        }
        all.add(blast(), 0, Vec3.ZERO, WAY, 1.0f, 2, 0, 0, 15, 0);
        int strong = 0;
        for (int i = 0; i < Handfuls.MOST; i++) {
            strong += numbers(all, i)[7] == 1.0f ? 1 : 0;
        }
        assertEquals(2 * great, strong, "a great one still finds room");
    }

    /** So many handfuls one great shot is. */
    private static int each() {
        Handfuls one = new Handfuls(Alone.life());
        one.add(blast(), 0, Vec3.ZERO, WAY, 1.0f, 1, 0, 0, 15, 0);
        return one.alive();
    }

    /** The seeds of the shots that are there, each with so many handfuls. */
    private static Map<Float, Integer> swirls(Handfuls all) {
        Map<Float, Integer> some = new TreeMap<>();
        for (Handfuls.Shown one : shown(all, 1e9)) {
            some.merge(numbers(all, one.at())[11], 1, Integer::sum);
        }
        return some;
    }

    @Test
    void whereNotAllFindRoomEveryPlayerLosesTheSameWholeShots() {
        List<Integer> shots = new ArrayList<>(IntStream.range(0, 300).boxed().toList());
        Map<Float, Integer> first = null;
        for (int order = 0; order < 4; order++) {
            Handfuls all = new Handfuls(Alone.life());
            for (int seed : shots) {
                all.add(blast(), 0, new Vec3(seed, 0.0, 0.0), WAY, 1.0f, seed, 0, 0, 15, 0);
            }
            Map<Float, Integer> now = swirls(all);
            assertEquals(Handfuls.MOST / each(), now.size());
            assertEquals(Set.of(each()), Set.copyOf(now.values()), "none has lost its fire");
            first = first == null ? now : first;
            assertEquals(first, now, "in whatever order they come");
            Collections.shuffle(shots, new Random(order));
        }
    }

    @Test
    void oldSmokeMakesRoomForANewShot() {
        Handfuls all = new Handfuls(Alone.life());
        for (int tick = 0; tick < 400; tick++) {
            all.add(blast(), 0, Vec3.ZERO, WAY, 1.0f, 1000 - tick, tick / 4, tick / 4, 15, 0);
        }
        assertEquals(Handfuls.MOST / each(), swirls(all).size());
        assertTrue(shown(all, 1e9).stream().allMatch(one -> numbers(all, one.at())[3] > 30.0f));
    }

    @Test
    void noPieceIsEverOutsideOfWhatIsLookedFor() {
        Recipe rises = Recipe.read(JsonParser.parseString("{'pieces': [{'name': 'x', 'colour': 'smoke', 'count': 32, 'born': 1, 'grown': 1, 'life': 1000, 'brake': 0.1, 'rise': 1}]}").getAsJsonObject());
        double slowest = 0.6 * (900.0 - 20.0), fastest = 1.4 * (1000.0 - 20.0), bound = rises.pieces().getFirst().bound();
        assertTrue(bound > slowest && bound > fastest, "bound " + bound);
        Recipe fast = Recipe.read(JsonParser.parseString("{'pieces': [{'name': 'x', 'colour': 'fire', 'count': 1, 'born': 1, 'grown': 1, 'life': 1.75, 'brake': 0.999, 'along': 100}]}").getAsJsonObject());
        assertTrue(fast.pieces().getFirst().bound() > 1.75 * 100.0 * 0.999 + 2.0, "as far as it could fly unbraked, and its own size");
        for (Recipe.Piece piece : blast().pieces()) {
            double ticks = piece.life().most(), swirl = 1.5 * piece.drift() * (ticks - 20.0);
            assertTrue(piece.bound() > piece.reach() + Math.max(0.0, 1.4 * piece.rise() * (ticks - 20.0)) + Math.max(0.0, swirl) - 1.0, piece.name());
            assertTrue(piece.bound() < 100.0, "not much larger than it has to be, or it is drawn for nothing: " + piece.name() + " " + piece.bound());
        }
    }

    @Test
    void theNearestComesFirstAndAllTogetherStayWithinTheirMeans() {
        Handfuls all = new Handfuls(Alone.life());
        for (int i = 0; i < 40; i++) {
            all.add(blast(), 0, new Vec3(30.0 + 200.0 * (i * 7 % 40) / 40.0, 0.0, 0.0), WAY, 1.0f, i, 0, 0, 15, 0);
        }
        List<Handfuls.Shown> rich = shown(all, 1e9), poor = shown(all, 5.0);
        for (int i = 1; i < rich.size(); i++) {
            assertTrue(rich.get(i - 1).away() <= rich.get(i).away());
        }
        double whole = rich.stream().mapToDouble(Handfuls.Shown::pieces).sum(), less = poor.stream().mapToDouble(Handfuls.Shown::pieces).sum();
        assertEquals(rich.size(), poor.size(), "no handful vanishes");
        assertTrue(less < whole / 3.0, less + " of " + whole);
        for (int i = 0; i < rich.size(); i++) {
            assertEquals(rich.get(i).grown(), poor.get(i).grown(), "or they would cover more again than they may");
        }
    }

    @Test
    void oldSteamIsDrawnBehindAllElseTheFarthestFirst() {
        Handfuls all = new Handfuls(Alone.life());
        for (int i = 0; i < 20; i++) {
            all.add(recipe("solaric_trail"), 0, new Vec3(20.0 + 10.0 * (i * 7 % 20), 0.0, 0.0), WAY, 1.0f, i, i, new Vec3(3.0, 0.0, 0.0), 3.0f, 0, 0, 15, 0);
        }
        all.add(blast(), 0, new Vec3(500.0, 0.0, 0.0), WAY, 1.0f, 99, 0, 0, 15, 0);
        assertTrue(shown(all, 1e9, 0).stream().noneMatch(one -> one.group().isClear()), "nothing fresh is clear");
        List<Handfuls.Shown> late = shown(all, 1e9, 40);
        int dense = (int) late.stream().filter(one -> !one.group().isClear()).count();
        assertEquals(20, late.size() - dense, "the steam of each trail, but neither its core nor the smoke of a gun");
        for (int i = 1; i < late.size(); i++) {
            assertEquals(i >= dense, late.get(i).group().isClear(), "all that is clear comes last");
            if (i != dense) {
                assertTrue(i < dense ? late.get(i - 1).away() <= late.get(i).away() : late.get(i - 1).away() >= late.get(i).away());
            }
        }
        float since = late.getLast().clear();
        all.near(new Vec3(5000.0, 0.0, 0.0), 30);
        assertEquals(since - 30.0f, shown(all, 1e9, 40).getLast().clear(), "counted as births are");
    }

    @Test
    void aBandHasNoGapsHoweverFarAndHoweverLittleOneWantsToSee() {
        Handfuls all = new Handfuls(Alone.life());
        for (int i = 0; i < 40; i++) {
            all.add(recipe("starling_trail"), 0, new Vec3(3.0 * i, 0.0, 400.0), WAY, 1.0f, 7, i, new Vec3(3.0, 0.0, 0.0), 3.0f * i, 0, 0, 15, 0);
        }
        List<Handfuls.Shown> some = shown(all, 0.0001, 20), bands = some.stream().filter(one -> one.group() == Handfuls.Group.BANDS).toList();
        assertEquals(40, bands.size());
        assertTrue(bands.stream().allMatch(one -> one.pieces() == 4.0f && one.group().isClear()));
        assertEquals(bands, some.subList(some.size() - 40, some.size()), "they are drawn last of all");
        assertTrue(some.stream().filter(one -> one.group() == Handfuls.Group.DENSE_FEW).allMatch(one -> one.pieces() < 1.0f), "splinters become fewer");
        all.add(recipe("starling_trail"), 0, Vec3.ZERO, WAY, 1.0f, 7, 99, Vec3.ZERO, 0.0f, 0, 0, 15, 0);
        assertEquals(40, shown(all, 1e9, 20).stream().filter(one -> one.group() == Handfuls.Group.BANDS).count(), "what stands still leaves no band");
    }

    @Test
    void aBandLivesAsLongWithLittleThrust() {
        Handfuls all = new Handfuls(Alone.life());
        all.add(recipe("starling_trail"), 0, Vec3.ZERO, WAY, 0.7f, 7, 1, new Vec3(3.0, 0.0, 0.0), 3.0f, 0, 0, 15, 0);
        all.tick(34);
        assertEquals(1, shown(all, 1e9, 34).stream().filter(one -> one.group() == Handfuls.Group.BANDS).count());
    }

    @Test
    void dustIsLeftOutByWholeHandfulsFarAwayAndWhereLittleIsWanted() {
        Recipe dust = Recipe.read(JsonParser.parseString("{'pieces': [{'name': 'x', 'colour': 'dust', 'count': 16, 'born': 0.1, 'grown': 0.06, 'life': 50}]}").getAsJsonObject());
        Handfuls near = new Handfuls(Alone.life()), far = new Handfuls(Alone.life());
        for (int i = 0; i < 2000; i++) {
            near.add(dust, 0, EYE.eye().add(0.0, 0.0, 5.0), WAY, 1.0f, i, 0, 0, 15, 0);
            far.add(dust, 0, EYE.eye().add(0.0, 0.0, 300.0), WAY, 1.0f, i, 0, 0, 15, 0);
        }
        assertEquals(2000, shown(near, 1e9).size());
        assertEquals(400, shown(far, 1e9).size(), 80);
        List<Handfuls.Shown> little = near.shown(EYE, (middle, reach) -> true, 1e9, 0.3, 0);
        assertEquals(600, little.size(), 100);
        assertTrue(little.stream().allMatch(one -> one.pieces() == 16.0f), "what is drawn is drawn whole");
        assertEquals(little, near.shown(EYE, (middle, reach) -> true, 1e9, 0.3, 0), "and always the same");
    }

    @Test
    void aSplinterIsThereUntilTheLastOneOfItsBandHasFlown() {
        Handfuls all = new Handfuls(Alone.life());
        all.add(recipe("starling_trail"), 0, Vec3.ZERO, WAY, 1.0f, 7, 1, new Vec3(3.0, 0.0, 0.0), 3.0f, 0, 0, 15, 0);
        all.tick(58);
        assertEquals(1, all.alive(), "the band and its dust are gone");
        all.tick(63);
        assertEquals(1, all.alive(), "one that waited 30 ticks and flies 33");
        all.tick(66);
        assertEquals(0, all.alive());
    }

    @Test
    void aCountBelowOneMeansNowAndThenAndTheSameForAll() {
        Recipe rare = Recipe.read(JsonParser.parseString("{'pieces': [{'name': 'x', 'colour': 'splinter', 'count': 0.25, 'born': 1, 'grown': 1, 'life': 900}]}").getAsJsonObject());
        Handfuls mine = new Handfuls(Alone.life()), yours = new Handfuls(Alone.life());
        for (int i = 0; i < 1000; i++) {
            mine.add(rare, 0, Vec3.ZERO, WAY, 1.0f, i, 0, 0, 15, 0);
            yours.add(rare, 0, Vec3.ZERO, WAY, 1.0f, i, 0, 0, 15, 0);
        }
        assertEquals(250.0, mine.alive(), 60.0);
        assertEquals(swirls(mine), swirls(yours));
    }

    @Test
    void whatNoBandCanBeIsRefused() {
        for (String wrong : List.of("'colour': 'band', 'count': 3", "'colour': 'splinter', 'count': 1.5", "'colour': 'splinter', 'count': 0", "'colour': 'splinter', 'count': 1, 'heart': 1200", "'colour': 'splinter', 'count': 1, 'heart': -20")) {
            assertThrows(com.google.gson.JsonParseException.class, () -> Recipe.read(JsonParser.parseString("{'pieces': [{'name': 'x', " + wrong + ", 'born': 1, 'grown': 1, 'life': 9}]}").getAsJsonObject()), wrong);
        }
        String longest = "{'pieces': [{'name': 'x', 'colour': 'splinter', 'count': 1, 'born': 1, 'grown': 1, 'life': [1, %d], 'heart': 200}]}";
        assertEquals(1180, Recipe.read(JsonParser.parseString(longest.formatted(1000)).getAsJsonObject()).pieces().getFirst().lasts(1.0f));
        assertThrows(com.google.gson.JsonParseException.class, () -> Recipe.read(JsonParser.parseString(longest.formatted(1001)).getAsJsonObject()));
    }

    @Test
    void farFromTheMiddleOfTheWorldNothingGetsCoarse() {
        Handfuls all = new Handfuls(Alone.life());
        Vec3 far = new Vec3(20_000_000.25, 80.0, -9_000_000.5);
        int late = 5_000_000;
        all.near(far, late);
        all.add(blast(), 0, far.add(3.0, 0.0, 0.0), WAY, 1.0f, 1, late + 2, late + 2, 15, 0);
        assertEquals(3.25f, numbers(all, 0)[0]);
        assertEquals(2.0f, numbers(all, 0)[3]);
        all.changed();
        assertTrue(all.changed().isEmpty());
        all.near(far.add(500.0, 0.0, 0.0), late);
        assertTrue(all.changed().isEmpty(), "not for every step");
        all.near(far.add(2000.0, 0.0, 0.0), late);
        assertEquals(all.alive(), all.changed().cardinality(), "all are written anew");
        assertEquals(3.25f - 2000.0f, numbers(all, 0)[0]);
        assertFalse(all.alive() == 0);
    }
}
