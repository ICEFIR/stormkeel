package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.module.MachineRiders.Heard;
import dev.projectneutron.neutron.module.MachineRiders.One;
import dev.projectneutron.neutron.module.MachineRiders.Place;
import dev.projectneutron.neutron.module.MachineRiders.Told;
import dev.projectneutron.neutron.module.Moved.Pose;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/**
 * Somebody far away stands on a part that begins to move, and somebody near looks on: how far beside their spot are they seen, as we tell it and
 * as the game does by itself? Reckoned tick by tick with an even network. What the game takes inside a computer is not known to the tick, so all
 * that may be is tried.
 */
class RidersFromAfarTest {
    private interface Part {
        Pose at(double tick);
    }

    /**
     * Ticks, but for `far`, the way there or back. `order`: from the start on the server until a computer knows of it; `up`: a player's word waits
     * so long on its way; `view`: the onlooker's own machine is so far behind; `phase`: whether a place is told in even or odd ticks.
     */
    private record Timing(int order, int up, int view, int phase) {}

    private record Off(double ours, double games) {}

    private static final Vec3 SPOT = new Vec3(5.1, 0, 0.5);
    private static final Pose SHIP = new Pose(new Vector3d(), new Quaterniond());
    private static final int TICK = 50, LONG = 512;
    private static final double QUICK = 4;
    private static final Part ROOF = turning(QUICK), SLOW = turning(0.75), KICK = tick -> new Pose(new Vector3d(0, 0, Math.clamp(0.7 * tick, 0, 2)), new Quaterniond());

    private static Part turning(double degrees) {
        return tick -> new Pose(new Vector3d(), new Quaterniond().rotateY(Math.toRadians(degrees * Math.max(0, tick))));
    }

    private static List<Timing> all() {
        List<Timing> all = new ArrayList<>();
        for (int i = 0; i < 5 * 3 * 5 * 2; i++) {
            all.add(new Timing(1 + i % 5, i / 5 % 3, i / 15 % 5, i / 75));
        }
        return all;
    }

    /** The most that they are off while the part begins to move; `believed` is what the server takes for the way there and back. */
    private static Off run(Part part, int far, int believed, Timing time) {
        Past past = new Past();
        Heard heard = new Heard();
        Map<Integer, Told> sees = Map.of(1, new Told());
        Vec3 at = SPOT, goal = SPOT, seen = part.at(0).out(SPOT), target = seen;
        int steps = 0, lerp = 0;
        double ours = 0, games = 0;
        for (int tick = -40; tick < 60; tick++) {
            int said = tick - far - time.up;
            Vec3 says = part.at(said < far + time.order ? 0 : said - far).out(SPOT);   // on their own computer the part starts late and is then as far behind as the way is long
            past.add(tick, SHIP, List.of(part.at(tick)));
            Vec3 spot = heard.next(late -> past.ago(late).places().getFirst().in(says), believed);
            List<One> news = MachineRiders.news(sees, one -> new Place(BlockPos.ZERO, 1, 0, spot), one -> one, tick + 100 + time.phase, LONG);
            if (!news.isEmpty()) {
                goal = news.getFirst().place().at();
                steps = 3;
            }
            at = steps > 0 ? at.lerp(goal, 1.0 / steps--) : at;
            ours = Math.max(ours, at.distanceTo(SPOT));
            if ((tick + time.phase & 1) == 0) {   // the game tells a place in the world every other tick, and goes there in three
                target = says;
                lerp = 3;
            }
            seen = lerp > 0 ? seen.lerp(target, 1.0 / lerp--) : seen;
            games = Math.max(games, part.at(tick - time.view).in(seen).distanceTo(SPOT));
        }
        return new Off(ours, games);
    }

    /** Measured with two real players at 100 ms, right after one had come, on the quick roof: ours 1.42 blocks, the game's 1.07. */
    private static List<Timing> asMeasured() {
        return all().stream().filter(time -> {
            Off off = run(ROOF, 1, 0, time);
            return Math.abs(off.ours - 1.42) < 0.1 && Math.abs(off.games - 1.07) < 0.1;
        }).toList();
    }

    @Test
    void atAHundredMillisecondsOursIsTheBetterOneOnceTheDelayIsKnown() {
        List<Timing> times = asMeasured();
        assertEquals(4, times.size(), "what was measured must be possible");
        for (Part part : List.of(ROOF, SLOW, KICK)) {
            for (Timing time : times) {
                Off off = run(part, 1, 100 / TICK, time);
                assertTrue(off.ours < off.games, time + ": " + off);
            }
        }
    }

    @Test
    void fromTwoHundredMillisecondsOnOursIsNeverTheWorseOne() {
        for (int far = 2; far <= 8; far++) {
            for (Part part : List.of(ROOF, SLOW, KICK)) {
                for (Timing time : all()) {
                    Off off = run(part, far, 2 * far, time);
                    assertTrue(off.ours <= off.games + 0.01, far * 2 * TICK + " ms, " + time + ": " + off);
                }
            }
        }
    }

    /** The game's own way gets worse with the distance. Ours does not: only the start of a move comes as a surprise. */
    @Test
    void howFarAwaySomebodyIsMakesNoDifference() {
        double tick = SPOT.length() * Math.toRadians(QUICK);
        for (Timing time : all()) {
            double near = run(ROOF, 1, 2, time).ours;
            assertTrue(near <= (time.order + time.up) * tick, time + ": " + near);
            for (int far = 2; far <= 5; far++) {
                assertEquals(near, run(ROOF, far, 2 * far, time).ours, 1e-6, far * 2 * TICK + " ms, " + time);
            }
        }
    }
}
