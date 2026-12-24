package dev.projectneutron.neutron.sim;

import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.electronwill.nightconfig.toml.TomlParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * How a gun turns and loads, from {@code config/balance/munitions.toml}. What its rounds do, Rust reads from the same file.
 *
 * @param id       its number for Rust
 * @param traverse how far it turns to each side, in degrees
 */
public record GunTuning(int id, float turnPerTick, float traverse, float lowest, float highest, int reloadTicks) {
    private static final String FILE = "/neutron/balance/munitions.toml";

    public static final GunTuning DECK_GUN = read("deck_gun_100");
    /** One of the Leviathan's three. */
    public static final GunTuning GREAT_GUN = read("great_gun_800_old");

    private static final Map<Integer, Float> CALIBERS =
        guns().stream().collect(Collectors.toMap(gun -> (int) number(gun, "id"), gun -> number(gun, "caliber_mm") / 1000.0f));

    /** How wide the bore of a make of gun is, in blocks; 0 if there is no such make. */
    public static float caliber(int id) {
        return CALIBERS.getOrDefault(id, 0.0f);
    }

    private static GunTuning read(String key) {
        UnmodifiableConfig gun = guns().stream().filter(g -> key.equals(g.get("key"))).findFirst().orElseThrow();
        return new GunTuning(
            (int) number(gun, "id"), number(gun, "turn_deg_per_s") / 20.0f, number(gun, "traverse_deg"),
            number(gun, "lowest_deg"), number(gun, "highest_deg"), Math.round(number(gun, "reload_seconds") * 20.0f)
        );
    }

    private static List<UnmodifiableConfig> guns() {
        try (InputStream in = Objects.requireNonNull(GunTuning.class.getResourceAsStream(FILE), FILE)) {
            return new TomlParser().parse(new InputStreamReader(in, StandardCharsets.UTF_8)).get("gun");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static float number(UnmodifiableConfig gun, String key) {
        return ((Number) Objects.requireNonNull(gun.get(key), key)).floatValue();
    }
}
