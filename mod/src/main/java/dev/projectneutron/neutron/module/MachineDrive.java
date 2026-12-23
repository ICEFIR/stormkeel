package dev.projectneutron.neutron.module;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * Which loop of a machine runs with the drive of its ship, from `data/<namespace>/machine_drives/<name>.json`: `{"loop": "turn"}`.
 * It must begin at rest, because nothing else brings a new machine to where it begins.
 *
 * @param loop null: nothing of it does
 */
public record MachineDrive(@Nullable String loop) {
    static final MachineDrive NONE = new MachineDrive(null);
    static final ServerFiles<MachineDrive> FILES = new ServerFiles<>("machine_drives", MachineDrive::read, NONE);

    static MachineDrive read(Machine machine, @Nullable MachineMoves moves, JsonObject json) {
        if (!json.keySet().equals(Set.of("loop"))) {
            throw new JsonParseException("it says \"loop\" and nothing else, not " + json.keySet());
        }
        String loop = json.get("loop").getAsString();
        if (moves == null || !moves.sequences().containsKey(loop) || !moves.sequences().get(loop).loop()) {
            throw new JsonParseException("there is no loop " + loop);
        }
        MachineMoves.Sequence s = moves.sequences().get(loop);
        for (String joint : s.moves().keySet()) {
            if (Math.abs(s.start().get(joint) - moves.rest().get(joint)) > 1e-6) {
                throw new JsonParseException(loop + " must begin at rest, but " + joint + " rests at " + moves.rest().get(joint) + " and the loop begins at " + s.start().get(joint));
            }
        }
        return new MachineDrive(loop);
    }

    /** For tests, see {@link ServerFiles#learn}. */
    public static void learn(ResourceLocation id, String json) {
        FILES.learn(id, json);
    }
}
