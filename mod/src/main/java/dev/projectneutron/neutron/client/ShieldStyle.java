package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.block.ShieldPeople;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;

/**
 * How shields look and feel: one table, a row for each look. Both ways of drawing read it, `ShieldLook` directly and the
 * shaders of `ShieldCard` as `style.tile` and so on, so that a new look is a new row and nothing else.
 * Lengths are in radii or radians, times in seconds, light from 0 to 1.
 *
 * @param tile        light of a surface at rest, `rim` more of it where it is seen from the side
 * @param edge        light of a pattern's lines at rest, `rune` of its signs
 * @param plate       how much of a hit the whole plate takes on, 0 if only the struck place lights up; `plateWidth` how near it must be
 * @param turns       how often its rings turn in a second
 * @param rises       how long it takes to come up, `fades` to go out and `fails` to break, `pieceFails` for each piece of it
 * @param hit         how long the light of a hit runs, `glow` how long the pattern stays to be seen round it and `glowWidth` how far
 * @param waveSpeed   how fast a hit runs at first, `waveWidth` how wide its band is and `waveLight` how bright; `struckWidth` the struck place
 * @param flicker     how much a weak one flickers, `flickerSpeed` how fast
 * @param paint       the colours of tile, edge and rune; null: the colour of the crystal
 */
record ShieldStyle(float tile, float rim, float edge, float rune, float plate, float plateWidth, float turns,
                   float rises, float fades, float fails, float pieceFails,
                   float hit, float glow, float glowWidth, float waveSpeed, float waveWidth, float waveLight, float struckWidth,
                   float flicker, float flickerSpeed, float @Nullable [][] paint) {
    private static final ShieldStyle PLAIN = of(0.012f, 0.13f, 0, 0, 0, 0, null);
    private static final ShieldStyle FAE = of(0.004f, 0.1f, 0.07f, 0, 0.35f, 0,
        new float[][] {{1.0f, 0.76f, 0.86f}, {1.0f, 0.95f, 0.94f}, {1.0f, 1.0f, 1.0f}});
    private static final ShieldStyle HUMAN = of(0, 0.035f, 0.075f, 0.16f, 0, 0.02f,
        new float[][] {{1.0f, 0.86f, 0.6f}, {0.92f, 0.62f, 0.24f}, {1.0f, 0.9f, 0.55f}});
    private static final ShieldStyle DWARF = of(0.006f, 0.06f, 0.07f, 0.07f, 0.6f, 0,
        new float[][] {{0.85f, 0.42f, 0.14f}, {1.0f, 0.62f, 0.24f}, {1.0f, 0.86f, 0.36f}});

    private static final List<RecordComponent> NUMBERS = Arrays.stream(ShieldStyle.class.getRecordComponents()).filter(c -> c.getType() == float.class).toList();

    /** They all move alike so far. */
    private static ShieldStyle of(float tile, float rim, float edge, float rune, float plate, float turns, float @Nullable [][] paint) {
        return new ShieldStyle(tile, rim, edge, rune, plate, 0.5f, turns, 1.6f, 0.8f, 1.3f, 0.35f, 0.8f, 2.5f, 1.1f, 3.4f, 0.2f, 0.6f, 0.3f, 0.6f, 5.0f, paint);
    }

    static ShieldStyle of(ShieldPeople people) {
        return switch (people) {
            case PLAIN -> PLAIN;
            case FAE -> FAE;
            case HUMAN -> HUMAN;
            case DWARF -> DWARF;
        };
    }

    /** The colours of tile, edge and rune. */
    float[][] paint(float[] crystal) {
        return paint == null ? new float[][] {crystal, crystal, crystal} : paint;
    }

    static List<String> names() {
        return NUMBERS.stream().map(RecordComponent::getName).toList();
    }

    /** In the order of `names()`. */
    float[] numbers() {
        float[] numbers = new float[NUMBERS.size()];
        for (int i = 0; i < numbers.length; i++) {
            try {
                numbers[i] = (float) NUMBERS.get(i).getAccessor().invoke(this);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        return numbers;
    }

    /** The same table for the shaders. */
    static String glsl() {
        StringBuilder text = new StringBuilder("struct Style {\n");
        names().forEach(name -> text.append("    float ").append(name).append(";\n"));
        return text.append("};\nuniform Style style;\n").toString();
    }
}
