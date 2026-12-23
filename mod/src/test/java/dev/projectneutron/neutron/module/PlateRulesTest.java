package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** The game answers every case of the table that it shares with the ship builder's own check in Python. */
class PlateRulesTest {
    private static JsonObject table() throws IOException {
        return JsonParser.parseString(Files.readString(Path.of(System.getProperty("neutron.plate.rules")))).getAsJsonObject();
    }

    private static Plate plate(int id, JsonArray corners, double thick) {
        Vector3d[] at = new Vector3d[corners.size()];
        for (int i = 0; i < at.length; i++) {
            JsonArray c = corners.get(i).getAsJsonArray();
            at[i] = new Vector3d(c.get(0).getAsDouble(), c.get(1).getAsDouble(), c.get(2).getAsDouble());
        }
        return new Plate(id, at, thick, null);
    }

    @Test
    void shapes() throws IOException {
        List<Executable> all = new ArrayList<>();
        for (JsonElement each : table().getAsJsonArray("shapes")) {
            JsonObject row = each.getAsJsonObject();
            Plates.Refusal said = plate(1, row.getAsJsonArray("corners"), row.has("thick") ? row.get("thick").getAsDouble() : 0.5).wrong();
            String wanted = row.get("refused").getAsString(), key = said == null ? "" : ((TranslatableContents) said.why().getContents()).getKey();
            all.add(() -> assertEquals(wanted.isEmpty() ? "" : "neutron.plate." + wanted, key, row.get("name").getAsString()));
        }
        assertTrue(all.size() >= 15, "only " + all.size() + " shapes");
        assertAll(all);
    }

    @Test
    void pairs() throws IOException {
        List<Executable> all = new ArrayList<>();
        JsonObject table = table();
        for (JsonElement each : table.getAsJsonArray("pairs")) {
            JsonObject row = each.getAsJsonObject();
            for (JsonElement thick : row.getAsJsonArray("thick")) {
                Plate one = plate(1, (row.has("first") ? row : table).getAsJsonArray("first"), thick.getAsDouble()), two = plate(2, row.getAsJsonArray("second"), thick.getAsDouble());
                boolean wanted = row.get("same_place").getAsBoolean();
                all.add(() -> assertEquals(wanted, one.cuts(two, 0.06), row.get("name").getAsString() + ", " + thick));
                all.add(() -> assertEquals(wanted, two.cuts(one, 0.06), row.get("name").getAsString() + ", " + thick + ", the other way round"));
            }
        }
        assertTrue(all.size() >= 58, "only " + all.size() + " pairs");
        assertAll(all);
    }
}
