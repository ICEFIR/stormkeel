package dev.projectneutron.neutron.module;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

/**
 * The plates that one space keeps. A standing plate has no foot: one of the spaces it fills is its owner. Each has a number below zero,
 * and its corners count from that space. Whoever removes a plate here is the one who gives its items back, so nobody can do it twice.
 */
public final class PlateKeeper {
    private final Map<Integer, Plate> plates = new HashMap<>();
    private final Runnable changed;

    PlateKeeper(Runnable changed) {
        this.changed = changed;
    }

    public List<Plate> all() {
        return List.copyOf(plates.values());
    }

    public @Nullable Plate get(int number) {
        return plates.get(number);
    }

    boolean isEmpty() {
        return plates.isEmpty();
    }

    /** Whether a plate kept here fills a space, counted from here. */
    boolean fills(int number, BlockPos off) {
        return plates.get(number) instanceof Plate plate && plate.fills().containsKey(off);
    }

    /** All spaces that plates kept at this place fill. */
    List<BlockPos> spaces(BlockPos here) {
        return plates.values().stream().flatMap(plate -> plate.fills().keySet().stream()).distinct().map(here::offset).toList();
    }

    void put(Plate plate) {
        plates.put(plate.id, plate);
        changed.run();
    }

    @Nullable Plate remove(int number) {
        Plate was = plates.remove(number);
        if (was != null) {
            changed.run();
        }
        return was;
    }

    void save(CompoundTag tag) {
        if (!plates.isEmpty()) {
            ListTag kept = new ListTag();
            plates.values().stream().sorted((a, b) -> Integer.compare(a.id, b.id)).forEach(plate -> kept.add(plate.save()));
            tag.put("plates", kept);
        }
    }

    /** What is no plate that a player could have built is left out; its spaces find no owner and go. */
    void load(CompoundTag tag, Lie lie) {
        Lie before = lie.saved(tag);
        plates.clear();
        tag.getList("plates", Tag.TAG_COMPOUND).forEach(each -> {
            if (Plate.load((CompoundTag) each) instanceof Plate plate && plate.id < 0 && plate.fills().containsKey(BlockPos.ZERO)) {
                plates.put(plate.id, plate.turned(before, lie));
            }
        });
    }
}
