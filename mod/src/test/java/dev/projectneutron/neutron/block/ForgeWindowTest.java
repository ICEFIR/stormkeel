package dev.projectneutron.neutron.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.projectneutron.neutron.block.ForgeFrameBlock.Opening;
import dev.projectneutron.neutron.block.ForgeWindow.Cell;
import dev.projectneutron.neutron.block.ForgeWindow.Pane;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ForgeWindowTest {
    private static Map<String, String> texts(JsonObject json) {
        Map<String, String> out = new TreeMap<>();
        json.entrySet().forEach(e -> out.put(e.getKey(), e.getValue().getAsString()));
        return out;
    }

    private static String key(Cell at) {
        return at.x() + "," + at.y();
    }

    private static String text(Pane p) {
        return (p.left() ? "l" : "-") + (p.right() ? "r" : "-") + (p.up() ? "u" : "-") + (p.down() ? "d" : "-") + p.gleam();
    }

    /** `scripts/ship_parts/forge_windows.py` writes the file from its own rule, and a Python test holds that against it. */
    @Test
    void theShipToolsHaveTheSameRule() throws IOException {
        JsonArray examples;
        try (InputStreamReader in = new InputStreamReader(ForgeWindowTest.class.getResourceAsStream("/forge_windows.json"), StandardCharsets.UTF_8)) {
            examples = JsonParser.parseReader(in).getAsJsonArray();
        }
        assertTrue(examples.size() > 8);
        for (JsonElement example : examples) {
            JsonObject wanted = example.getAsJsonObject();
            Set<Cell> drawn = new HashSet<>();
            JsonArray rows = wanted.getAsJsonArray("window");
            for (int y = 0; y < rows.size(); y++) {
                for (int x = 0; x < rows.get(y).getAsString().length(); x++) {
                    if (rows.get(y).getAsString().charAt(x) == '#') {
                        drawn.add(new Cell(x, y));
                    }
                }
            }
            Set<Cell> cells = ForgeWindow.opening(drawn.iterator().next(), drawn::contains);
            assertEquals(drawn, cells);
            Map<String, String> panes = new TreeMap<>(), frame = new TreeMap<>();
            ForgeWindow.panes(cells).forEach((at, pane) -> panes.put(key(at), text(pane)));
            for (Cell at : ForgeWindow.around(cells)) {
                Opening way = ForgeWindow.way(at, cells::contains);
                assertNotNull(way);
                frame.put(key(at), way.getSerializedName() + " " + ForgeWindow.plate(at, way, cells).getSerializedName());
            }
            assertEquals(texts(wanted.getAsJsonObject("panes")), panes, rows.toString());
            assertEquals(texts(wanted.getAsJsonObject("frame")), frame, rows.toString());
        }
    }

    /** Both sides of every border between two blocks say the same, in rows of every length one may build. */
    @Test
    void neighboursAgreeInEveryRow() {
        for (int length = 1; length <= ForgeWindow.LONGEST; length++) {
            int wide = length;
            Map<Cell, Pane> row = ForgeWindow.panes(ForgeWindow.opening(new Cell(length / 2, 0), at -> at.y() == 0 && at.x() >= 0 && at.x() < wide));
            assertEquals(length, row.size());
            for (int x = 0, run = 0; x < length; x++) {
                run++;
                assertTrue(run <= ForgeWindow.PANE);
                assertEquals(row.get(new Cell(x, 0)).right(), x + 1 < length && row.get(new Cell(x + 1, 0)).left(), length + " at " + x);
                run = row.get(new Cell(x, 0)).right() ? run : 0;
            }
        }
    }

    /** A larger one is refused, from whichever block one asks. A window as large as the great one is read once, and little beside it. */
    @Test
    void anOpeningHasALimitAndIsReadOnce() {
        for (int from : new int[] {0, 30, ForgeWindow.LONGEST}) {
            assertNull(ForgeWindow.opening(new Cell(from, 0), at -> at.y() == 0 && at.x() >= 0 && at.x() <= ForgeWindow.LONGEST));
        }
        AtomicInteger reads = new AtomicInteger();
        assertEquals(28 * 20, ForgeWindow.opening(new Cell(5, 5), at -> reads.incrementAndGet() > 0 && at.x() >= 0 && at.x() < 28 && at.y() >= 0 && at.y() < 20).size());
        assertEquals(28 * 20 - 1 + 2 * (28 + 20), reads.get());
    }
}
