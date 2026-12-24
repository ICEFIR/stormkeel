package dev.projectneutron.neutron.sim;

import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.electronwill.nightconfig.toml.TomlParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

/**
 * How a missile launches and ripples, from {@code config/balance/munitions.toml}. What its flight and warhead do, Rust
 * reads from the same file.
 *
 * @param id its number for Rust
 */
public record MissileTuning(int id, float launchSpeed, float ejectSeconds, float burnSeconds, float fuseRadius, int rippleTicks) {
    private static final String FILE = "/neutron/balance/munitions.toml";

    public static final MissileTuning RACK = read("rack_missile");
    public static final MissileTuning STARLING = read("starling");

    private static MissileTuning read(String key) {
        try (InputStream in = Objects.requireNonNull(MissileTuning.class.getResourceAsStream(FILE), FILE)) {
            List<UnmodifiableConfig> missiles = new TomlParser().parse(new InputStreamReader(in, StandardCharsets.UTF_8)).get("missile");
            UnmodifiableConfig missile = missiles.stream().filter(m -> key.equals(m.get("key"))).findFirst().orElseThrow();
            return new MissileTuning(
                (int) number(missile, "id"),
                number(missile, "launch_speed"),
                number(missile, "eject_seconds"),
                number(missile, "burn_seconds"),
                number(missile, "fuse_radius"),
                Math.max(1, Math.round(number(missile, "ripple_seconds") * 20.0f))
            );
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static float number(UnmodifiableConfig missile, String key) {
        return ((Number) Objects.requireNonNull(missile.get(key), key)).floatValue();
    }
}
