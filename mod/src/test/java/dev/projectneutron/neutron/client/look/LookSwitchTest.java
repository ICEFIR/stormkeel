package dev.projectneutron.neutron.client.look;

import dev.projectneutron.neutron.compat.ShaderPacks;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class LookSwitchTest {
    private final List<String> seen = new ArrayList<>();
    private LookOption option = LookOption.FULL;
    private boolean pack;
    private boolean fails;
    private final LookSwitch<String> look = new LookSwitch<>(() -> option, () -> pack, this::make, card -> seen.add("rests"), card -> seen.add("ends"));

    private String make() {
        seen.add("made");
        if (fails) {
            throw new IllegalStateException("a test: this card cannot do it");
        }
        return "card";
    }

    private void frame() {
        if (look.isOn()) {
            look.draw(card -> seen.add("draws"));
        }
    }

    /** Not even asked for, whatever the player switches: else each frame would change OpenGL and put it back for nothing. */
    private void staysOff() {
        assertFalse(look.isOn());
        pack = true;
        assertFalse(look.isOn());
        pack = false;
        assertFalse(look.isOn(), "after a pack");
        for (LookOption one : LookOption.values()) {
            option = one;
            assertFalse(look.isOn(), one.name());
        }
        frame();
    }

    @Test
    void withoutIrisThereIsNoPack() {
        assertFalse(ShaderPacks.inUse());
    }

    @Test
    void beforeTheSettingsAreReadItIsOff() {
        assertTrue(LookOption.SPEC.getSpec().contains("ownShader") && LookOption.SPEC.getSpec().contains("shieldShake") && LookOption.SPEC.getSpec().contains("faeShieldHits"), "one file for all that a player can set");
        assertFalse(LookOption.SPEC.isLoaded());
        assertEquals(LookOption.OFF, LookOption.chosen());
    }

    @Test
    void lightAndFullDrawAndOffDoesNot() {
        for (LookOption one : LookOption.values()) {
            option = one;
            assertEquals(one != LookOption.OFF, look.isOn(), one.name());
        }
    }

    @Test
    void itIsMadeOnceAndOnlyWhenItIsNeeded() {
        option = LookOption.OFF;
        frame();
        assertTrue(seen.isEmpty());
        option = LookOption.LIGHT;
        frame();
        frame();
        assertEquals(List.of("made", "draws", "draws"), seen);
    }

    @Test
    void withAPackNothingIsEvenMade() {
        pack = true;
        frame();
        frame();
        assertTrue(seen.isEmpty());
    }

    @Test
    void itStepsAsideForAPackAndComesBack() {
        frame();
        pack = true;
        frame();
        frame();
        pack = false;
        frame();
        assertEquals(List.of("made", "draws", "rests", "draws"), seen, "it gives its memory back once, and is not made anew");
    }

    private void last() {
        if (look.isOn()) {
            look.finish(card -> seen.add("ends the picture"));
        }
    }

    /** The game's fog goes only then: else the land would end in a hard edge until the last step works. */
    @Test
    void theGameLeavesItsFogToUsOnlyAfterAFinishedPicture() {
        assertFalse(look.isProven());
        frame();
        assertFalse(look.isProven(), "the sky alone does not count");
        last();
        assertTrue(look.isProven());
        frame();
        assertTrue(look.isProven());
        option = LookOption.LIGHT;
        assertFalse(look.isProven(), "another setting has a last step of its own");
        last();
        assertTrue(look.isProven());
        pack = true;
        assertFalse(look.isProven());
        pack = false;
        assertFalse(look.isProven(), "after a pack");
        last();
        look.rest();
        assertFalse(look.isProven(), "in another world");
        last();
        look.finish(card -> {
            throw new IllegalStateException("a test: the last step cannot be made");
        });
        assertFalse(look.isProven());
    }

    @Test
    void whatCannotBeMadeStaysOff() {
        fails = true;
        frame();
        fails = false;
        staysOff();
        assertEquals(List.of("made"), seen);
    }

    @Test
    void whatFailsWhileItDrawsEndsForGood() {
        frame();
        look.draw(card -> {
            throw new IllegalStateException("a test: no room for a picture");
        });
        staysOff();
        look.rest();
        assertEquals(List.of("made", "draws", "ends"), seen);
    }
}
