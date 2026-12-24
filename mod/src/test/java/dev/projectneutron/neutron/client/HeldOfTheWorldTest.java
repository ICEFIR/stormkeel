package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.block.DeckGunBlockEntity;
import dev.projectneutron.neutron.life.Alone;
import org.junit.jupiter.api.Test;

class HeldOfTheWorldTest {
    /** Also while the sound is off: then nobody asks in which world the player is. */
    @Test
    void theWorldWhereLavaWasHeardIsForgotten() throws ReflectiveOperationException {
        Alone.endsWithTheWorld(LavaSound.class, "HEARD_IN");
    }

    /** Also if the world goes without a word to the gun. */
    @Test
    void aMannedGunIsForgotten() throws ReflectiveOperationException {
        Alone.endsWithTheWorld(DeckGunBlockEntity.class, "MINE");
    }
}
