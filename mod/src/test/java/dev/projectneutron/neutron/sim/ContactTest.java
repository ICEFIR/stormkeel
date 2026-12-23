package dev.projectneutron.neutron.sim;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

final class ContactTest {
    private static final BlockPos NEAR = new BlockPos(5, 9, 9), EVEN_WITH_IT = new BlockPos(6, 0, 0), FAR = new BlockPos(7, 0, 0);
    private static final List<Contact> ALL = List.of(new Contact(EVEN_WITH_IT, null, 0.25f), new Contact(NEAR, null, 0.25f), new Contact(FAR, null, 0.5f));

    @Test
    void aHitIsAtTheFirstBlockThatStillStood() {
        assertEquals(NEAR, Contact.at(ALL, 0.25f, block -> false).block(), "the lower x first, as Rust sorts them");
        assertEquals(EVEN_WITH_IT, Contact.at(ALL, 0.25f, Set.of(NEAR)::contains).block());
        assertEquals(FAR, Contact.at(ALL, 0.5f, block -> false).block());
        assertEquals(FAR, Contact.with(ALL, FAR).block());
    }

    @Test
    void aRoundThatIsSpentHitsNothing() {
        assertNull(Contact.at(ALL, 1.0f, block -> false), "in the open");
        assertNull(Contact.at(ALL, 0.5f, Set.of(FAR)::contains), "right behind the last block it broke");
    }
}
