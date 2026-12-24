package dev.projectneutron.neutron.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.block.HeatGlassBlock.Place;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class HeatGlassPanesTest {
    /** The widths of the panes of a row, from its start. */
    private static List<Integer> panes(int length) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < length; i++) {
            Place place = new Place(i, length);
            assertEquals(place.first(), i == 0 || new Place(i - 1, length).last());
            if (place.first()) {
                out.add(0);
            }
            assertEquals(out.size() - 1, place.pane());
            assertEquals(out.getLast(), place.inside());
            out.set(out.size() - 1, out.getLast() + 1);
        }
        return out;
    }

    @Test
    void aRowIsCutIntoFewEvenPanes() {
        assertEquals(List.of(1), panes(1));
        assertEquals(List.of(3, 3), panes(6));
        assertEquals(List.of(4, 3), panes(7));
        assertEquals(List.of(4, 4, 4, 4, 4, 4, 4), panes(28));
        for (int length = 1; length <= 2 * HeatGlassBlock.REACH + 1; length++) {
            List<Integer> panes = panes(length);
            assertEquals((length + 3) / 4, panes.size());
            assertEquals(length, panes.stream().mapToInt(i -> i).sum());
            assertTrue(panes.getFirst() - panes.getLast() <= 1 && panes.getFirst() <= HeatGlassBlock.PANE, length + ": " + panes);
        }
    }
}
