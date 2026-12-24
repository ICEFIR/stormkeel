package dev.projectneutron.neutron.sim;

import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.electronwill.nightconfig.toml.TomlParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** What the game needs to know of {@code config/balance/shields.toml}. Rust reads and checks the same file. */
public record ShieldTuning(
    float projectorRadius,
    float fiorwingRadius,
    float fullSpeedRpm,
    float stressPerRpm,
    float bounceSpeed,
    float blastPerBlock,
    float smallFireball,
    float largeFireball,
    float witherSkull,
    float windCharge,
    float otherFireball
) {
    private static final String FILE = "/neutron/balance/shields.toml";

    public static final ShieldTuning SHIPPED = read();

    public float radius(ShieldSource.Maker maker) {
        return switch (maker) {
            case PROJECTOR -> projectorRadius;
            case FIORWING -> fiorwingRadius;
        };
    }

    float largestRadius() {
        return Math.max(projectorRadius, fiorwingRadius);
    }

    private static ShieldTuning read() {
        try (InputStream in = Objects.requireNonNull(ShieldTuning.class.getResourceAsStream(FILE), FILE)) {
            UnmodifiableConfig file = new TomlParser().parse(new InputStreamReader(in, StandardCharsets.UTF_8));
            return new ShieldTuning(
                number(file, "projector.radius"),
                number(file, "fiorwing.radius"),
                number(file, "minecraft.full_speed_rpm"),
                number(file, "minecraft.stress_per_rpm"),
                number(file, "minecraft.bounce_speed"),
                number(file, "minecraft.blast_per_block"),
                number(file, "minecraft.small_fireball"),
                number(file, "minecraft.large_fireball"),
                number(file, "minecraft.wither_skull"),
                number(file, "minecraft.wind_charge"),
                number(file, "minecraft.other_fireball")
            );
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static float number(UnmodifiableConfig file, String key) {
        return ((Number) Objects.requireNonNull(file.get(key), key)).floatValue();
    }
}
