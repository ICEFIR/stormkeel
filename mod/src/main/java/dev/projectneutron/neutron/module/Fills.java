package dev.projectneutron.neutron.module;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.jetbrains.annotations.Nullable;

/**
 * Everything that parts of modules have in one space. This is the only record of who has which cells: an owner knows what it wants, and
 * looks here for what it has. Only {@link Site} changes it.
 */
public record Fills(Map<Part, Fill> parts) {
    static final Fills NONE = new Fills(Map.of());

    public @Nullable Fill of(Part part) {
        return parts.get(part);
    }

    /** With other cells for a part, or null for none; the rest keeps its order. */
    Fills with(Part part, @Nullable Fill fill) {
        Map<Part, Fill> next = new LinkedHashMap<>(parts);
        if (fill == null) {
            next.remove(part);
        } else {
            next.put(part, fill);
        }
        return new Fills(next);
    }

    /** All solid cells, without those of one owner. */
    long solid(@Nullable BlockPos without) {
        long out = 0;
        for (Map.Entry<Part, Fill> e : parts.entrySet()) {
            out |= e.getKey().owner().equals(without) ? 0 : e.getValue().solid();
        }
        return out;
    }

    int weight() {
        return Math.min(4, parts.values().stream().mapToInt(f -> f.solid() == 0 ? 0 : f.weight()).sum());
    }

    // Owners are saved as seen from here, so that a body may move with its ship.
    void save(CompoundTag tag, BlockPos here, Lie lie) {
        lie.save(tag);
        tag.putLongArray("owners", parts.keySet().stream().mapToLong(p -> p.owner().subtract(here).asLong()).toArray());
        tag.putIntArray("numbers", parts.keySet().stream().mapToInt(Part::number).toArray());
        tag.putLongArray("solid", parts.values().stream().mapToLong(Fill::solid).toArray());
        tag.putIntArray("weights", parts.values().stream().mapToInt(Fill::weight).toArray());
        tag.putLongArray("claimed", parts.values().stream().mapToLong(Fill::claimed).toArray());
    }

    /** Damaged data is no body at all: its owners find it missing and fill it again. */
    static Fills load(CompoundTag tag, BlockPos here, Lie lie) {
        Lie before = lie.saved(tag);
        long[] owners = tag.getLongArray("owners"), solid = tag.getLongArray("solid"), claimed = tag.getLongArray("claimed");
        int[] numbers = tag.getIntArray("numbers"), weights = tag.getIntArray("weights");
        if (numbers.length != owners.length || solid.length != owners.length || claimed.length != owners.length || weights.length != owners.length) {
            return NONE;
        }
        Map<Part, Fill> parts = new LinkedHashMap<>();
        for (int i = 0; i < owners.length; i++) {
            parts.put(new Part(here.offset(lie.from(before, BlockPos.of(owners[i]))), numbers[i]), new Fill(solid[i], claimed[i], Math.clamp(weights[i], 0, 4)).turned(before, lie));
        }
        return new Fills(parts);
    }
}
