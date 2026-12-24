package dev.projectneutron.neutron.client;

import net.neoforged.neoforge.common.ModConfigSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShieldBlowsTest {
    @BeforeEach
    @AfterEach
    void afresh() {
        ShieldBlows.forget();
        ShieldBlows.shakes = () -> true;
    }

    @Test
    void whoSwitchesItOffFeelsNothingFromThenOn() {
        ShieldBlows.add(5.0f, 1.0);
        ShieldBlows.add(7.0f, 1.0);
        assertTrue(ShieldBlows.degrees(5.1f) > 0.0);
        ShieldBlows.shakes = () -> false;
        assertEquals(0.0, ShieldBlows.degrees(5.2f), "one that is felt just now");
        ShieldBlows.shakes = () -> true;
        assertEquals(0.0, ShieldBlows.degrees(7.1f), "one that was still on its way");
    }

    @Test
    void aBlowIsFeltWhenItsWaveArrivesAndThenDies() {
        ShieldBlows.add(5.0f, 1.0);
        assertEquals(0.0, ShieldBlows.degrees(4.9f));
        assertTrue(ShieldBlows.degrees(5.05f) > 0.7 && ShieldBlows.degrees(5.05f) > 2.0 * ShieldBlows.degrees(5.3f));
        assertEquals(0.0, ShieldBlows.degrees(6.5f), "also if the game stood still in between, as the ring is gone too");
    }

    /** After a long way in one world the server tells all shields anew; blows from before belong to the place one has left. */
    @Test
    void nothingIsLeftOfShieldsThatAreToldAnew() {
        ShieldBlows.add(5.0f, 1.0);
        ShieldBlows.add(7.0f, 1.0);
        assertTrue(ShieldBlows.degrees(5.1f) > 0.0);
        ShieldBlows.forget();
        assertEquals(0.0, ShieldBlows.degrees(5.2f) + ShieldBlows.degrees(7.1f));
    }

    /** The client notices a new world by itself, before the server has told its shields. */
    @Test
    void nothingIsLeftOfAWorldThatIsGone() {
        ShieldBlows.add(5.0f, 1.0);
        ShieldBlows.add(7.0f, 1.0);
        ShellRenderer.forget();
        assertEquals(0.0, ShieldBlows.degrees(5.1f) + ShieldBlows.degrees(7.1f));
    }

    @Test
    void gunsAndShieldsTogetherShakeNoMoreThanTheGreatestShot() {
        double most = CameraShake.degrees(1.0f, 0.0);
        assertEquals(most, CameraShake.together(most, 1.5));
        assertEquals(0.5, CameraShake.together(0.3, 0.4), 1e-9);
        assertEquals(0.4, CameraShake.together(0.0, 0.4), 1e-9);
    }

    @Test
    void thePlayerIsAskedOnce() {
        ModConfigSpec.Builder options = new ModConfigSpec.Builder();
        CombatClient.defineOptions(options);
        assertTrue(options.build().getSpec().contains("shieldShake"));
    }
}
