package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.client.ShellRenderer.Shell;
import dev.projectneutron.neutron.client.ShellRenderer.Trail;
import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

final class MissileTrailTest {
    private static final Vec3 EAST = new Vec3(1.0, 0.0, 0.0), WEST = new Vec3(-1.0, 0.0, 0.0);

    private static Shell missile(boolean burns) {
        return new Shell(7, Vec3.ZERO, EAST.scale(40.0), true, burns, EAST, WEST, 1.0f);
    }

    /** As {@code fly} does it: remember, move, and then ask for the trail. */
    private static Trail moved(Shell shell, double x) {
        shell.before = shell.at;
        shell.noseBefore = shell.nose;
        shell.at = new Vec3(x, 0.0, 0.0);
        return shell.trail();
    }

    private static NeutronFlightsPayload.Round told(boolean burns) {
        int why = NeutronFlightsPayload.FLIES_ON | NeutronFlightsPayload.MISSILE | (burns ? NeutronFlightsPayload.BURNS : 0);
        return new NeutronFlightsPayload.Round(7, why, Vec3.ZERO, EAST.scale(40.0), 1, NeutronFlightsPayload.packNormal(EAST), NeutronFlightsPayload.packNormal(WEST), NeutronFlightsPayload.packThrust(1.0f));
    }

    @Test
    void eachTickGoesOnWhereTheLastOneEndedAlsoUpToAWall() {
        Shell shell = missile(true);
        Trail first = moved(shell, 2.0), next = moved(shell, 5.0), toTheWall = moved(shell, 6.0);
        assertEquals(first.to(), next.from());
        assertEquals(next.to(), toTheWall.from());
        assertEquals(6.0f, toTheWall.flown(), 1e-5f);
        assertNotEquals(next.piece(), toTheWall.piece(), "or two ticks would look the same");
        assertNull(moved(shell, 6.0), "while it waits there it leaves nothing");
    }

    @Test
    void whatWasSaidOfTheMotorJustBeforeTheEndStillCounts() {
        for (boolean lights : new boolean[] {true, false}) {
            Shell shell = missile(!lights);
            shell.hear(told(lights));
            shell.hear(new NeutronFlightsPayload.End(7, NeutronFlightsPayload.BURST, new Vec3(3.0, 0.0, 0.0)));
            shell.heedMotor();
            Trail last = moved(shell, 3.0);
            assertEquals(lights, last != null, lights ? "it has just lit" : "it has just gone out");
        }
    }

    @Test
    void whereItIsPutRightAfterAPauseThereIsNoTrail() {
        Shell shell = missile(true);
        assertEquals(2.0f, moved(shell, 2.0).flown(), 1e-5f);
        assertNull(moved(shell, 30.0), "far ahead");
        assertNull(moved(shell, 20.0), "and back");
        Trail next = moved(shell, 22.0);
        assertEquals(20.0, next.from().x + 3.15, 1e-4, "it goes on from where it is now");
        assertEquals(4.0f, next.flown(), 1e-5f, "and has not flown what lies between");
        assertEquals(6.0f + 1.9f, moved(shell, 25.9).flown(), 1e-4f, "a late tick with nearly two steps in it is no jump");
    }

    @Test
    void withoutItsMotorItLeavesNothing() {
        assertNull(moved(missile(false), 2.0));
    }
}
