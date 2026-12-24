package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.module.MachineRiders.Heard;
import dev.projectneutron.neutron.module.MachineRiders.One;
import dev.projectneutron.neutron.module.MachineRiders.Payload;
import dev.projectneutron.neutron.module.MachineRiders.Place;
import dev.projectneutron.neutron.module.Moved.Pose;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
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
