package dev.projectneutron.neutron.sim;

import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.electronwill.nightconfig.toml.TomlParser;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * How wide the holes are that the rounds of a gun leave, from {@code config/balance/munitions.toml}. Rust says which blocks a
 * round goes through and where it gets stuck; this says which ones around that go as well.
 *
 * @param bore  width of the hole along its way, in blocks of light hull
 * @param blast width of the ball that it tears where it gets stuck, 0 for none
 */
record GunHoles(double bore, double blast) {
    private static final String FOLDER = "/neutron/balance/";
    private static final GunHoles NARROW = new GunHoles(1.0, 0.0);
    private static final Map<Integer, GunHoles> OF_GUN = new HashMap<>();
    /** By material: which share of its reach a blast loses there. */
    private static final Map<Integer, Double> RESISTS = new HashMap<>();
    /** The edge of a hole is rough: a block goes at so much less or more than its reach. */
    private static final double ROUGH = 0.15;

    static {
        for (UnmodifiableConfig gun : table("munitions.toml", "gun")) {
            OF_GUN.put((int) number(gun, "id"), new GunHoles(number(gun, "bore_blocks"), number(gun, "blast_blocks")));
        }
        for (UnmodifiableConfig material : table("materials.toml", "material")) {
            RESISTS.put((int) number(material, "id"), number(material, "explosive_resist"));
        }
    }

    static GunHoles of(int gun) {
        return OF_GUN.getOrDefault(gun, NARROW);
    }

    /** The blocks beside this one that the round takes along, the nearest first. */
    static List<Around> beside(BlockPos block, Vec3 on, Vec3 way, double width) {
        Vec3 along = way.normalize();
        return around(on, width / 2.0, at -> {
            Vec3 off = Vec3.atCenterOf(at).subtract(on);
            // Only the layer that this block is in: the others have a turn of their own.
            double ahead = Vec3.atCenterOf(at).subtract(Vec3.atCenterOf(block)).dot(along);
            return Math.abs(ahead) > 0.5 || at.equals(block) ? Double.POSITIVE_INFINITY : off.subtract(along.scale(off.dot(along))).length();
        });
    }

    /** The blocks of a ball, from its middle outwards. */
    static List<Around> ball(Vec3 middle, double width) {
        return around(middle, width / 2.0, at -> Vec3.atCenterOf(at).distanceTo(middle));
    }

    /** So many places are looked at for a hole of this width. */
    static int looksAt(double width) {
        int side = 2 * cube(width / 2.0) + 1;
        return side * side * side;
    }

    /** Blocks to each side of the middle one: the middle of a hole may be at the edge of its block. */
    private static int cube(double reach) {
        return Mth.floor(reach * (1.0 + ROUGH) + 0.5);
    }

    private interface Off {
        double of(BlockPos at);
    }

    /** All that could go if nothing resisted. */
    private static List<Around> around(Vec3 middle, double reach, Off off) {
        int cube = cube(reach);
        BlockPos centre = BlockPos.containing(middle);
        return BlockPos.betweenClosedStream(centre.offset(-cube, -cube, -cube), centre.offset(cube, cube, cube))
            .map(at -> new Around(at.immutable(), off.of(at) / reach)).filter(a -> a.share <= 1.0 + ROUGH)
            .sorted(Comparator.comparingDouble(Around::share).thenComparing(Around::block)).toList();
    }

    /**
     * A block near the middle of a hole.
     *
     * @param share how far it is from there, next to how far the hole reaches in what does not resist at all
     */
    record Around(BlockPos block, double share) {
        /** Whether it goes, if it is of such a material. The same place always gives the same answer. */
        boolean goes(int material) {
            Double resists = RESISTS.get(material);
            if (resists == null) {
                return false;
            }
            double chance = (Mth.murmurHash3Mixer(block.hashCode()) & 0xffff) / (double) 0xffff;
            return share <= (1.0 - resists) * (1.0 + ROUGH * (2.0 * chance - 1.0));
        }
    }

    private static List<UnmodifiableConfig> table(String file, String name) {
        try (InputStream in = Objects.requireNonNull(GunHoles.class.getResourceAsStream(FOLDER + file), file)) {
            return new TomlParser().parse(new InputStreamReader(in, StandardCharsets.UTF_8)).get(name);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static double number(UnmodifiableConfig row, String key) {
        return ((Number) Objects.requireNonNull(row.get(key), key)).doubleValue();
    }
}
