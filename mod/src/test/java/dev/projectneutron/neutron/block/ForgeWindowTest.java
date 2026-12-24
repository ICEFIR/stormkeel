package dev.projectneutron.neutron.block;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.projectneutron.neutron.block.ForgeWindow.Beam;
import dev.projectneutron.neutron.block.ForgeWindow.Cell;
import dev.projectneutron.neutron.block.ForgeWindow.Pane;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ForgeWindowTest {
    /** A wall as drawn in the file, whose blocks one can break. */
    private static final class Drawn implements ForgeWindow.Wall {
        final Map<Cell, Character> cells = new HashMap<>();
        final Map<String, String> states = new TreeMap<>();
        /** The block about which the rule is asked. */
        Cell here = ForgeWindow.HERE;

        Drawn(JsonArray rows) {
            for (int y = 0; y < rows.size(); y++) {
                String row = rows.get(y).getAsString();
                for (int x = 0; x < row.length(); x++) {
                    if (row.charAt(x) != ' ') {
                        cells.put(new Cell(x, y), row.charAt(x));
                    }
                }
            }
        }

        private Cell at(Cell cell) {
            return cell.to(here.x(), here.y());
        }

        @Override
        public Object glass(Cell cell) {
            Character kind = cells.get(at(cell));
            return kind == null || kind == 'F' ? null : kind;
        }

        @Override
        public boolean frame(Cell cell) {
            return cells.getOrDefault(at(cell), ' ') == 'F';
        }

        @Override
        public void set(Cell cell, Pane p) {
            states.put(key(at(cell)), (p.left() ? "l" : "-") + (p.right() ? "r" : "-") + (p.up() ? "u" : "-") + (p.down() ? "d" : "-") + p.gleam());
        }

        @Override
        public void set(Cell cell, Beam beam) {
            states.put(key(at(cell)), beam.opening().getSerializedName() + " " + beam.plate().getSerializedName());
        }

        /** Puts a block there by hand. */
        void put(Cell cell, char kind) {
            cells.put(cell, kind);
            here = cell;
            if (kind == 'F') {
                set(ForgeWindow.HERE, ForgeWindow.beam(this, ForgeWindow.HERE));
            } else {
                ForgeWindow.lay(this, ForgeWindow.HERE);
            }
        }

        void take(Cell cell) {
            cells.remove(cell);
            states.remove(key(cell));
            here = cell;
            ForgeWindow.layBeside(this);
        }
    }

    private static Map<String, String> texts(JsonObject json) {
        Map<String, String> out = new TreeMap<>();
        json.entrySet().forEach(e -> out.put(e.getKey(), e.getValue().getAsString()));
        return out;
    }

    private static String key(Cell at) {
        return at.x() + "," + at.y();
    }

    /**
     * `scripts/ship_parts/forge_windows.py` writes the file from its own rule, which looks at a whole wall at once; a Python test holds that
     * against it. Here the same walls are laid by hand, block after block in several orders, and blocks are broken out of them.
     */
    @Test
    void theShipToolsHaveTheSameRule() throws IOException {
        JsonArray examples;
        try (InputStreamReader in = new InputStreamReader(ForgeWindowTest.class.getResourceAsStream("/forge_windows.json"), StandardCharsets.UTF_8)) {
            examples = JsonParser.parseReader(in).getAsJsonArray();
        }
        int broken = 0;
        for (JsonElement example : examples) {
            JsonObject json = example.getAsJsonObject();
            if (json.has("floor")) {
                Set<Cell> glass = new Drawn(json.getAsJsonArray("floor")).cells.keySet();
                Map<String, String> lying = new TreeMap<>();
                ForgeWindow.floor(glass).forEach((at, on) -> lying.put(key(at), (on.back() ? "b" : "-") + (on.forth() ? "f" : "-") + (on.up() ? "u" : "-") + (on.down() ? "d" : "-")));
                assertEquals(texts(json.getAsJsonObject("states")), lying, json.get("floor").toString());
                continue;
            }
            JsonArray rows = json.getAsJsonArray("wall");
            Map<String, String> whole = texts(json.getAsJsonObject("states"));
            Map<Cell, Character> cells = new Drawn(rows).cells;
            List<Cell> order = new ArrayList<>(cells.keySet());
            boolean small = json.has("without");
            for (int seed = 0; seed < (small ? 6 : 1); seed++) {
                Collections.shuffle(order, new Random(seed));
                Drawn wall = new Drawn(new JsonArray());
                order.forEach(cell -> wall.put(cell, cells.get(cell)));
                assertEquals(whole, wall.states, rows + " laid in order " + seed);
            }
            if (!small) {
                continue;
            }
            Drawn wall = new Drawn(new JsonArray());
            order.forEach(cell -> wall.put(cell, cells.get(cell)));
            for (Map.Entry<String, JsonElement> gone : json.getAsJsonObject("without").entrySet()) {
                String[] at = gone.getKey().split(",");
                Cell cell = new Cell(Integer.parseInt(at[0]), Integer.parseInt(at[1]));
                Map<String, String> wanted = new TreeMap<>(whole);
                wanted.remove(gone.getKey());
                wanted.putAll(texts(gone.getValue().getAsJsonObject()));
                wall.take(cell);
                assertEquals(wanted, wall.states, rows + " without " + cell);
                wall.put(cell, cells.get(cell));
                assertEquals(whole, wall.states, rows + " with " + cell + " put back");
                broken++;
            }
        }
        assertTrue(examples.size() > 12 && broken > 80, examples.size() + " walls, " + broken + " blocks broken");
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
