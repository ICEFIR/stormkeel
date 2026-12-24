package dev.projectneutron.neutron.sim;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

final class ContactTest {
    private static final Contact.At NEAR = at(1, 5, 9, 9), EVEN_WITH_IT = at(1, 6, 0, 0), ABOARD = at(2, 5, 9, 9), FAR = at(1, 7, 0, 0);
    private static final List<Contact> ALL = Stream.of(ABOARD, EVEN_WITH_IT, NEAR, FAR).map(at -> new Contact(at, null, null, at == FAR ? 0.5f : 0.25f)).toList();

    private static Contact.At at(int space, int x, int y, int z) {
        return new Contact.At(space, new BlockPos(x, y, z));
    }

    @Test
    void aHitIsAtTheFirstBlockThatStillStood() {
        assertEquals(NEAR, Contact.at(ALL, 0.25f, block -> false).at(), "the lower x first, as Rust sorts them");
        assertEquals(EVEN_WITH_IT, Contact.at(ALL, 0.25f, Set.of(NEAR)::contains).at());
        assertEquals(ABOARD, Contact.at(ALL, 0.25f, Set.of(NEAR, EVEN_WITH_IT)::contains).at(), "the same place aboard a ship is another block");
        assertEquals(FAR, Contact.at(ALL, 0.5f, block -> false).at());
        assertEquals(FAR, Contact.with(ALL, FAR).at());
    }

    @Test
    void aRoundThatIsSpentHitsNothing() {
        assertNull(Contact.at(ALL, 1.0f, block -> false), "in the open");
        assertNull(Contact.at(ALL, 0.5f, Set.of(FAR)::contains), "right behind the last block it broke");
    }
}
