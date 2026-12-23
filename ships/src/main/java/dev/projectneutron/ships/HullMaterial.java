package dev.projectneutron.ships;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.projectneutron.neutron.ship.EngineWorld;
import java.util.Optional;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.registries.datamaps.DataMapType;

/**
 * What a full block of a hull weighs, and how hard it is to crush. Both follow from the block itself; the data map
 * {@code neutron_ships:hull} sets them for single blocks or tags, so any data pack can.
 *
 * @param kilograms weight of one block
 * @param strength  how many times as hard to crush as plain stone
 */
record HullMaterial(int kilograms, double strength) {
    /** What the data map says. What it leaves out follows from the block. */
    record Entry(Optional<Integer> kilograms, Optional<Double> strength) {
        static final Codec<Entry> CODEC = RecordCodecBuilder.create(entry -> entry.group(
            Codec.intRange(1, 100_000).optionalFieldOf("kilograms").forGetter(Entry::kilograms),
            Codec.doubleRange(0.001, MOST).optionalFieldOf("strength").forGetter(Entry::strength)
        ).apply(entry, Entry::new));
    }

    static final DataMapType<Block, Entry> DATA = DataMapType.builder(ShipHostLevel.id("hull"), Registries.BLOCK, Entry.CODEC).build();

    /**
     * Force in newtons that crushes a block of plain stone. Half of that in joules is what a ship loses by crushing it: a
     * ship of 1,000 t that is stopped from 20 m/s has the energy for two hundred. Chosen so that two small ships that meet
     * flat on lose about a layer at that speed, and two flagships something like a tenth of themselves.
     */
    private static final double STONE = 2.0E6;
    private static final double STONE_HARDNESS = 1.5;
    private static final double STONE_RESISTANCE = 6;
    /** Obsidian and the like. Nothing is so hard that nothing can crush it. */
    static final double MOST = 20;
    private static final double LEAST = 0.02;

    static HullMaterial of(BlockState state) {
        Entry entry = state.getBlockHolder().getData(DATA);
        return new HullMaterial(
            entry == null ? weightOf(state) : entry.kilograms.orElseGet(() -> weightOf(state)),
            entry == null ? strengthOf(state.getBlock()) : entry.strength.orElseGet(() -> strengthOf(state.getBlock()))
        );
    }

    /**
     * From how long it takes to mine and how well it stands explosions. The second counts twice: wood is as slow to cut as
     * stone, but nobody would armour a ship with it. Rounded, because the engine takes few kinds and most blocks are alike.
     */
    private static double strengthOf(Block block) {
        double hardness = block.defaultDestroyTime();
        double strength = hardness < 0 ? MOST
            : Math.cbrt(hardness / STONE_HARDNESS * Math.pow(block.getExplosionResistance() / STONE_RESISTANCE, 2));
        double step = Math.pow(10, Math.floor(Math.log10(Math.max(strength, LEAST))) - 1); // Two digits.
        return Math.clamp(Math.round(strength / step) * step, LEAST, MOST);
    }

    /** By the sound it makes, which tells what it is made of. */
    private static int weightOf(BlockState state) {
        SoundType sound = state.getSoundType();
        if (sound == SoundType.WOOD || sound == SoundType.CHERRY_WOOD || sound == SoundType.BAMBOO_WOOD || sound == SoundType.NETHER_WOOD) {
            return 600;
        }
        if (sound == SoundType.METAL || sound == SoundType.COPPER || sound == SoundType.NETHERITE_BLOCK) {
            return 4000; // Hull plates are not cast solid.
        }
        return sound == SoundType.WOOL ? 100 : 2000;
    }

    /** Blocks that weigh the same and break alike are one to the engine. */
    EngineWorld.Material toEngine() {
        return new EngineWorld.Material(31 * (long) kilograms + Double.doubleToLongBits(strength), kilograms, strength * STONE);
    }
}
