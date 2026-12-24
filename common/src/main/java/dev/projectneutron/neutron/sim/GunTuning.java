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

    /** Of any make of gun: how wide it is and how long the barrel, in blocks. */
    public record Bore(float caliber, float length) {
        private static final Bore NONE = new Bore(0.0f, 0.0f);
        /** Every gun is heard this many blocks away, and one of strength 1 so many. */
        public static final double LEAST_HEARD = 64.0, MOST_HEARD = 512.0;

        /** The one number that fire, smoke, light, shake and thunder follow: 1 for a bore of 800 mm, 0 for an unknown make. */
        public float strength() {
            return caliber / 0.8f;
        }

        /** So many blocks away one hears it. */
        public double heard() {
            return LEAST_HEARD + (MOST_HEARD - LEAST_HEARD) * Math.min(1.0f, strength());
        }
    }

    private static final Map<Integer, Bore> BORES =
        guns().stream().collect(Collectors.toMap(gun -> (int) number(gun, "id"), gun -> new Bore(number(gun, "caliber_mm") / 1000.0f, number(gun, "barrel_length"))));

    /** Both are 0 if there is no such make. */
    public static Bore bore(int id) {
        return BORES.getOrDefault(id, Bore.NONE);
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
