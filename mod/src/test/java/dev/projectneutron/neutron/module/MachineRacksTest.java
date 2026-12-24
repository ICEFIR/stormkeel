package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** An arm with a hook takes a shell from a rack beside it or from a store below, or brings one from below to the rack. */
class MachineRacksTest {
    private static final String MACHINE = """
        {"foot": [0, 0, 0], "parts": [
          {"name": "base", "parent": null, "mesh": "base", "hinge": [0, 0, 0]},
          {"name": "arm", "parent": "base", "mesh": "base", "hinge": [0, 0, 0], "axis": [1, 0, 0], "slide": [0, 4]},
          {"name": "hook", "parent": "arm", "mesh": "base", "hinge": [0, 0, 0], "axis": [0, 1, 0], "slide": [-3, 0]}],
         "things": [{"name": "rack shell", "mesh": "base", "faces": 1, "at": [4, 0, 0]}, {"name": "store shell", "mesh": "base", "faces": 1, "at": [0, -3, 0]}]}""";
    private static final String MOVES = """
        {"format": 1, "machine": "crane", "rest": {"arm": 0, "hook": 0}, "sequences": {
          "from rack": {"length": 14, "steps": [{"name": "all", "start": 0, "length": 14, "moves": [
              {"joint": "arm", "from": 0, "to": 4, "start": 0, "length": 5, "curve": "ease"}, {"joint": "arm", "from": 4, "to": 0, "start": 6, "length": 5, "curve": "ease"}],
              "marks": [{"name": "taken", "at": 6, "node": "hook", "server": true}, {"name": "in", "at": 12, "node": "hook", "server": true}]}],
            "carried": {"rack shell": [{"by": "base", "at": 0}, {"by": "hook", "at": 5}, {"by": null, "at": 12}]}},
          "from store": {"length": 14, "steps": [{"name": "all", "start": 0, "length": 14, "moves": [
              {"joint": "hook", "from": 0, "to": -3, "start": 0, "length": 5, "curve": "ease"}, {"joint": "hook", "from": -3, "to": 0, "start": 6, "length": 5, "curve": "ease"}],
              "marks": [{"name": "in", "at": 12, "node": "hook", "server": true}]}],
            "carried": {"store shell": [{"by": "base", "at": 0}, {"by": "hook", "at": 5}, {"by": null, "at": 12}]}},
          "refill": {"length": 20, "steps": [{"name": "all", "start": 0, "length": 20, "moves": [
              {"joint": "hook", "from": 0, "to": -3, "start": 0, "length": 4, "curve": "ease"}, {"joint": "hook", "from": -3, "to": 0, "start": 4, "length": 4, "curve": "ease"},
              {"joint": "arm", "from": 0, "to": 4, "start": 8, "length": 4, "curve": "ease"}, {"joint": "arm", "from": 4, "to": 0, "start": 14, "length": 4, "curve": "ease"}],
              "marks": [{"name": "set down", "at": 13, "node": "hook", "server": true}]}],
            "carried": {"store shell": [{"by": "base", "at": 0}, {"by": "hook", "at": 4}, {"by": "base", "at": 12}]}}},
         "needs": [{"to move": "arm", "joint": "hook", "at": 0}, {"to move": "hook", "joint": "arm", "at": 0}]}""";
    private static final String RACKS = "{\"deck\": {\"filled\": \"set down\", \"emptied\": \"taken\"}}";

    private final Machine machine = Machine.read("crane", json(MACHINE));
    private final MachineMoves moves = MachineMoves.read(machine, json(MOVES));

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    @Test
    void aRackIsFilledAndEmptiedInTurn() {
        MachineRacks racks = MachineRacks.read(machine, moves, json(RACKS));
        Set<String> full = new TreeSet<>();
        assertEquals("deck is empty", racks.hinders(moves.sequences().get("from rack"), full));
        assertNull(racks.hinders(moves.sequences().get("refill"), full));
        assertFalse(racks.passed("taken", full) || racks.passed("in", full));
        assertTrue(racks.passed("set down", full) && !racks.passed("set down", full));
        assertEquals("deck is full already", racks.hinders(moves.sequences().get("refill"), full));
        assertNull(racks.hinders(moves.sequences().get("from rack"), full));
        assertNull(racks.hinders(moves.sequences().get("from store"), full));
        assertEquals(List.of("from rack"), racks.emptiers(full));
        assertTrue(racks.passed("taken", full) && full.isEmpty() && racks.emptiers(full).isEmpty());
    }

    @Test
    void whatLiesThereIsWhereTheRefillLeftIt() {
        var there = MachineRacks.lying(moves, "from rack");
        assertEquals(List.of(machine.thing("rack shell")), there.stream().map(MachineMoves.Load::thing).toList());
        assertTrue(MachineRacks.same(there.getFirst().holds().getFirst(), moves.loads().get("refill").getFirst().holds().getLast()));
        assertFalse(MachineRacks.same(there.getFirst().holds().getFirst(), moves.loads().get("refill").getFirst().holds().getFirst()));
        assertTrue(MachineRacks.lying(moves, "no such thing").isEmpty());
    }

    private void refused(String part, String machineText, String movesText, String racks) {
        Machine other = Machine.read("crane", json(machineText));
        MachineMoves changed = MachineMoves.read(other, json(movesText));
        String said = assertThrows(JsonParseException.class, () -> MachineRacks.read(other, changed, json(racks))).getMessage();
        assertTrue(said.contains(part), said);
    }

    private static String with(String text, String old, String now) {
        assertTrue(text.contains(old), old);
        return text.replace(old, now);
    }

    @Test
    void whatWouldLoseDoubleOrMoveAShellIsRefused() {
        refused("and nothing else", MACHINE, MOVES, "{\"deck\": {\"filled\": \"set down\"}}");
        refused("there are 0", MACHINE, MOVES, with(RACKS, "taken", "nobody"));
        refused("there are 2", MACHINE, MOVES, with(RACKS, "taken", "in"));
        refused("more than once", MACHINE, MOVES, with(RACKS, "taken", "set down"));
        refused("still lies in deck", MACHINE, with(MOVES, "\"taken\", \"at\": 6", "\"taken\", \"at\": 4"), RACKS);
        refused("set down nothing that looks like", MACHINE, with(MOVES, "\"set down\", \"at\": 13", "\"set down\", \"at\": 11"), RACKS);
        refused("set down nothing that looks like", with(MACHINE, "[4, 0, 0]", "[4, 0, 0.5]"), MOVES, RACKS);
        refused("set down nothing that looks like", with(MACHINE, "\"rack shell\", \"mesh\": \"base\"", "\"rack shell\", \"mesh\": \"other\""), MOVES, RACKS);
        refused("carries nothing from its first tick", MACHINE, with(MOVES, "\"rack shell\": [{\"by\": \"base\", \"at\": 0}, {\"by\": \"hook\", \"at\": 5}", "\"rack shell\": [{\"by\": \"hook\", \"at\": 5}"), RACKS);
        refused("only from rack may carry it", MACHINE, with(MOVES, "\"carried\": {\"store shell\": [{\"by\": \"base\", \"at\": 0}, {\"by\": \"hook\", \"at\": 5}", "\"carried\": {\"rack shell\": [{\"by\": \"base\", \"at\": 0}, {\"by\": \"base\", \"at\": 5}"), RACKS);
        refused("still lies in deck", MACHINE, with(MOVES, "\"rack shell\": [{\"by\": \"base\", \"at\": 0}, {\"by\": \"hook\", \"at\": 5}", "\"rack shell\": [{\"by\": \"base\", \"at\": 0}, {\"by\": null, \"at\": 5}").replace("{\"by\": null, \"at\": 5}, {\"by\": null, \"at\": 12}", "{\"by\": null, \"at\": 5}"), RACKS);
        refused("gone before deck is empty", MACHINE, with(MOVES, "\"taken\", \"at\": 6", "\"taken\", \"at\": 13"), RACKS);
        assertThrows(JsonParseException.class, () -> MachineRacks.read(machine, null, json(RACKS)));
    }

    /** Two shells side by side, as {@link #MACHINE} and {@link #MOVES} have one: the second ones lie so far to the south. */
    private static String[] two(double onRack, double inStore) {
        String more = with(MACHINE, "\"at\": [0, -3, 0]}]", "\"at\": [0, -3, 0]}, {\"name\": \"rack shell 2\", \"mesh\": \"base\", \"faces\": 1, \"at\": [4, 0, " + onRack + "]}, {\"name\": \"store shell 2\", \"mesh\": \"base\", \"faces\": 1, \"at\": [0, -3, " + inStore + "]}]");
        JsonObject moves = json(MOVES);
        moves.getAsJsonObject("sequences").entrySet().forEach(e -> {
            JsonObject carried = e.getValue().getAsJsonObject().getAsJsonObject("carried");
            List.copyOf(carried.keySet()).forEach(thing -> carried.add(thing + " 2", carried.get(thing).deepCopy()));
        });
        return new String[] {more, moves.toString()};
    }

    @Test
    void everyPlaceGetsAShellOfItsOwn() {
        String[] fine = two(1, 1);
        Machine pair = Machine.read("crane", json(fine[0]));
        MachineMoves both = MachineMoves.read(pair, json(fine[1]));
        assertEquals(1, MachineRacks.read(pair, both, json(RACKS)).racks().size());
        assertEquals(2, MachineRacks.lying(both, "from rack").size());
        refused("two things lie in one place", two(0, 1)[0], two(0, 1)[1], RACKS);
        refused("set down nothing that looks like", two(1, 0)[0], two(1, 0)[1], RACKS);
        refused("set down nothing that looks like", two(1, 2)[0], two(1, 2)[1], RACKS);
        JsonObject three = json(fine[1]);      // a third one is brought and left somewhere
        three.getAsJsonObject("sequences").getAsJsonObject("refill").getAsJsonObject("carried").add("odd", JsonParser.parseString("[{\"by\": \"base\", \"at\": 0}]"));
        refused("leaves more behind", with(fine[0], "\"things\": [", "\"things\": [{\"name\": \"odd\", \"mesh\": \"base\", \"faces\": 1, \"at\": [0, 0, 9]}, "), three.toString(), RACKS);
    }

    /** One delivery must not fill two racks that are then emptied one after the other. */
    @Test
    void aShellLiesInOneRackOnly() {
        String more = with(MACHINE, "\"things\": [", "\"things\": [{\"name\": \"other shell\", \"mesh\": \"base\", \"faces\": 1, \"at\": [4, 0, 0]}, ");
        JsonObject moves = json(MOVES), all = moves.getAsJsonObject("sequences");
        all.add("from other", json(all.get("from rack").toString().replace("rack shell", "other shell").replace("taken", "other taken")));
        refused("shares a sequence", more, moves.toString(), "{\"deck\": {\"filled\": \"set down\", \"emptied\": \"taken\"}, \"other\": {\"filled\": \"set down\", \"emptied\": \"other taken\"}}");
        all.add("refill other", json(all.get("refill").toString().replace("set down", "other set down")));
        refused("shares a place", more, moves.toString(), "{\"deck\": {\"filled\": \"set down\", \"emptied\": \"taken\"}, \"other\": {\"filled\": \"other set down\", \"emptied\": \"other taken\"}}");
    }

    @Test
    void anOrderKnowsItsWays() {
        MachineOrders orders = MachineOrders.read(machine, moves, json("{\"load\": [\"from rack\", \"from store\"]}"));
        assertEquals(List.of("from rack", "from store"), orders.ways("load"));
        assertEquals(List.of("refill"), orders.ways("refill"));
        for (String wrong : List.of("{\"load\": []}", "{\"load\": [\"by hand\"]}", "{\"refill\": [\"from rack\"]}")) {
            assertThrows(JsonParseException.class, () -> MachineOrders.read(machine, moves, json(wrong)), wrong);
        }
        assertThrows(JsonParseException.class, () -> MachineOrders.read(machine, null, json("{\"load\": [\"from rack\"]}")));
    }
}
