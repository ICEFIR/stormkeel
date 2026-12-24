package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.module.MachineRiders.Glide;
import dev.projectneutron.neutron.module.MachineRiders.Heard;
import dev.projectneutron.neutron.module.MachineRiders.One;
import dev.projectneutron.neutron.module.MachineRiders.Payload;
import dev.projectneutron.neutron.module.MachineRiders.Place;
import dev.projectneutron.neutron.module.MachineRiders.Told;
import dev.projectneutron.neutron.module.Moved.Pose;
import io.netty.buffer.Unpooled;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class MachineRidersTest {
    private static final Vec3 SPOT = new Vec3(5, 1, 3);
    private static final double SPEED = 0.4;

    /** A ship that flies a bend, and a part that turns on it. */
    private static Pose ship(int tick) {
        return new Pose(new Vector3d(SPEED * tick, 100 + 0.05 * tick, 0.001 * tick * tick), new Quaterniond().rotateY(0.01 * tick));
    }

    private static Pose part(int tick) {
        return new Pose(new Vector3d(1, 2, 1), new Quaterniond().rotateY(0.07 * tick));
    }

    /** What the server hears at a tick from somebody who is at `spot` on their own computer. */
    private static Vec3 says(int tick, int late, Vec3 spot) {
        Pose part = part(tick - late);
        return ship(tick - late - 1).with(part.at(), part.turn()).out(spot);
    }

    /** The server, which remembers and listens. */
    private static final class Server {
        private final Past past = new Past();
        private final Heard heard = new Heard();

        Vec3 hears(int tick, Vec3 world, int late) {
            past.add(tick, ship(tick), List.of(part(tick)));
            return heard.next(ticks -> {
                Past.At at = past.ago(ticks);
                return at.ship().with(at.places().getFirst().at(), at.places().getFirst().turn()).in(world);
            }, late);
        }

        void run(int from, int to, int late) {
            for (int tick = from; tick < to; tick++) {
                hears(tick, says(tick, late, SPOT), late);
            }
        }
    }

    @Test
    void whoStandsStillOnATurningPartOfAFlyingShipStaysInOnePlace() {
        for (int late : new int[] {0, 1, 2, 5, 10}) {
            Server server = new Server();
            server.run(0, 20, late);
            for (int tick = 20; tick < 80; tick++) {
                Vec3 at = server.hears(tick, says(tick, late, SPOT), late);
                assertTrue(at.closerThan(SPOT, 1e-6), late + " ticks late they are at " + at);
            }
        }
    }

    @Test
    void oneWordThatComesLateOrEarlyMovesNobody() {
        for (int late : new int[] {0, 2}) {
            for (int off : late == 0 ? new int[] {1} : new int[] {1, -1}) {
                Server server = new Server();
                server.run(0, 30, late);
                Vec3 at = server.hears(30, says(30, late + off, SPOT), late);
                assertTrue(at.closerThan(SPOT, 1e-6), "they are at " + at);
            }
        }
    }

    /** Along the ship a step looks like a word that came at another time, and must be told all the same. */
    @Test
    void whoWalksIsFollowed() {
        for (double pace : new double[] {0.05, 0.2, -0.2, SPEED, -SPEED}) {
            Server server = new Server();
            server.run(0, 30, 0);
            for (int tick = 30; tick < 60; tick++) {
                Vec3 there = SPOT.add(pace * (tick - 29), 0, 0), at = server.hears(tick, says(tick, 0, there), 0);
                assertTrue(at.closerThan(there, tick < 33 ? 2 * SPEED : 0.021), "at a pace of " + pace + " they are at " + at + " and not at " + there);
            }
        }
    }

    /** Along the ship a step back looks just like a word that came late, for ever if nobody asks how long it goes on. */
    @Test
    void whoMakesOneStepAndStopsIsNotHeldBack() {
        for (double step : new double[] {SPEED, -SPEED}) {
            Past past = new Past();
            Heard heard = new Heard();
            Pose still = new Pose(new Vector3d(), new Quaterniond());
            for (int tick = 0; tick < 40; tick++) {
                Vec3 spot = tick < 20 ? SPOT : SPOT.add(step, 0, 0), world = spot.add(SPEED * (tick - 1), 0, 0);
                past.add(tick, new Pose(new Vector3d(SPEED * tick, 0, 0), new Quaterniond()), List.of(still));
                Vec3 at = heard.next(ticks -> past.ago(ticks).ship().in(world), 0);
                assertTrue(tick < 2 || tick >= 20 && tick < 23 || at.closerThan(spot, 0.021), "in tick " + tick + " they are at " + at + " and not at " + spot);
            }
        }
    }

    /** The game may turn, push or put somebody elsewhere at any time: once the ride is over they are to be seen just where it has them. */
    @Test
    void nothingIsLeftOfARide() {
        Glide glide = new Glide();
        Vec3 game = new Vec3(10, 0, 0);
        for (int tick = 0; tick < 20; tick++) {
            glide.next(new Vec3(11.5, 0, 0), game);
        }
        assertEquals(1.5, glide.off(1).x, 1e-9);
        game = game.add(0.25, 0, 0);
        glide.next(new Vec3(11.5, 0, 0), game);
        assertEquals(11.5, game.add(glide.off(1)).x, 1e-9, "on the part, wherever the game has them");
        Vec3 seen = game.add(glide.off(1));
        int ticks = 0;
        for (; !glide.over(); ticks++) {
            glide.next(null, game);
            Vec3 now = game.add(glide.off(1));
            assertTrue(now.closerThan(seen, 0.31), "no jump from " + seen + " to " + now);
            seen = now;
            assertTrue(ticks < 12, "it takes too long");
        }
        assertEquals(new Vec3(10.25, 0, 0), seen);
        assertEquals(Vec3.ZERO, glide.off(0.5f).scale(1));
    }

    @Test
    void whoIsPutFarAwayIsNotDrawnBackToThePart() {
        Glide glide = new Glide();
        for (int tick = 0; tick < 20; tick++) {
            glide.next(new Vec3(1, 0, 0), Vec3.ZERO);
        }
        for (int tick = 0; tick < 5; tick++) {
            glide.next(new Vec3(1, 0, 0), new Vec3(500, 0, 0));
        }
        assertTrue(glide.over(), "they are " + glide.off(1) + " off");
    }

    private static Map<Integer, Told> sees(int many) {
        Map<Integer, Told> sees = new LinkedHashMap<>();
        IntStream.range(0, many).forEach(i -> sees.put(i, new Told()));
        return sees;
    }

    /** Two who look on, with different room for it, and riders who come, go and move meanwhile. */
    @Test
    void nobodyHearsTooMuchAtOnceAndEverybodyAllInTheEnd() {
        Map<Integer, Place> now = new HashMap<>();
        IntStream.range(0, 40).forEach(i -> now.put(i, new Place(BlockPos.ZERO, 1, 0, new Vec3(i, 0, 0))));
        List<Map<Integer, Told>> viewers = List.of(sees(40), sees(40));
        List<Map<Integer, Place>> known = List.of(new HashMap<>(), new HashMap<>());
        int[] room = {MachineRiders.SHARE, 100};
        for (int tick = 0; tick < 60; tick++) {
            if (tick == 2) {
                IntStream.range(0, 10).forEach(now::remove);
                IntStream.range(30, 40).forEach(i -> now.put(i, new Place(BlockPos.ZERO, 1, 1, new Vec3(0, i, 0))));
            }
            for (int v = 0; v < 2; v++) {
                List<One> news = MachineRiders.news(viewers.get(v), now::get, i -> i, tick, room[v]);
                assertTrue(news.stream().mapToInt(One::bytes).sum() <= room[v], "in tick " + tick);
                for (One one : news) {
                    if (one.place() == null) {
                        assertTrue(known.get(v).remove(one.who()) != null, "nobody hears the end of what they never heard of");
                    } else {
                        known.get(v).put(one.who(), one.place());
                    }
                }
            }
        }
        assertEquals(now, known.get(0));
        assertEquals(now, known.get(1));
    }

    @Test
    void aSmallWordFitsWhereALargeOneDoesNot() {
        Map<Integer, Told> sees = sees(2);
        Map<Integer, Place> now = new HashMap<>(Map.of(1, new Place(BlockPos.ZERO, 1, 0, SPOT)));
        MachineRiders.news(sees, now::get, i -> i, 5, 100);
        now.remove(1);
        now.put(0, new Place(BlockPos.ZERO, 1, 0, SPOT));
        assertEquals(List.of(new One(1, null)), MachineRiders.news(sees, now::get, i -> i, 9, 10));
    }

    /** A roof turns and its ship flies: whoever stands on it does not move a leg, and whoever walks there makes just their own steps. */
    @Test
    void legsGoOnlyAsFarAsTheirOwnWay() {
        List<AABB> roof = List.of(new AABB(-8, 0, -8, 8, 1, 8));
        for (Vec3 step : List.of(Vec3.ZERO, new Vec3(0.2, 0, 0), new Vec3(-0.1, 0, 0.15))) {
            Vec3 feet = new Vec3(5, 1, 0.5);
            double carried = 0;
            for (int tick = 0; tick < 40; tick++) {
                List<Moved.Moving> parts = List.of(new Moved.Moving(roof, turning(tick), turning(tick + 1)));
                Vec3 along = Moved.carry((person, way) -> way, parts, new AABB(feet.x - 0.3, feet.y, feet.z - 0.3, feet.x + 0.3, feet.y + 1.8, feet.z + 0.3), parts.getFirst());
                Vec3 now = feet.add(along).add(step);
                carried += along.horizontalDistance();
                assertEquals(step.horizontalDistance(), MachineRiders.stride(now.subtract(feet), along), 1e-6);
                feet = turning(tick + 1).out(new Vec3(5, 1, 0.5));
            }
            assertTrue(carried > 5, "in the world they do get on, by " + carried);
        }
    }

    private static Pose turning(int tick) {
        return new Pose(new Vector3d(0.3 * tick, 0, 0.1 * tick), new Quaterniond().rotateY(0.05 * tick));
    }

    @Test
    void afterAGapNothingOldCounts() {
        Past past = new Past();
        past.add(1, ship(1), List.of(part(1)));
        past.add(2, ship(2), List.of(part(2)));
        past.add(2, ship(50), List.of(part(50)));
        assertEquals(new Past.At(ship(1), List.of(part(2))), past.ago(0));
        assertEquals(new Past.At(ship(1), List.of(part(1))), past.ago(12));
        past.add(9, ship(9), List.of(part(9)));
        assertEquals(new Past.At(ship(9), List.of(part(9))), past.ago(3));
    }

    @Test
    void whatIsSentArrives() {
        List<One> all = List.of(new One(7, null), new One(123456, new Place(new BlockPos(-20_000_000, 100, 20_000_000), -5, 3, new Vec3(1.5, -2.25, 1000))));
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        Payload.CODEC.encode(buf, new Payload(all));
        assertTrue(buf.readableBytes() <= 5 + all.stream().mapToInt(One::bytes).sum());
        assertEquals(all, Payload.CODEC.decode(buf).all());
        assertEquals(0, buf.readableBytes());
    }

    @Test
    void aListWithoutEndIsRefused() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeVarInt(1_000_000);
        assertThrows(RuntimeException.class, () -> Payload.CODEC.decode(buf));
    }
}
