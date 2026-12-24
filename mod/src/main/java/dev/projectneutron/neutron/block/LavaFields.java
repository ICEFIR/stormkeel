package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import it.unimi.dsi.fastutil.longs.Long2BooleanMap;
import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;

/**
 * The {@link DeepLava} around somebody's ear, by fields: whatever hangs together, over a corner too, is one and sounds as one. A pool, a stair and
 * the pipes that feed them are a single field. It only looks and changes nothing.
 */
public final class LavaFields {
    /** So far one hears it, in blocks. */
    public static final int HEARD = 16;
    /** So far around the ear it is looked at. That is farther than it is heard, for what looks parted at the edge may hang together beyond. */
    private static final int SEEN = 24;
    /** How loud it is behind glass, beside 1 in the open. */
    public static final float BEHIND_GLASS = 0.6f;
    /** Of fewer blocks that run dry nobody takes notice. */
    private static final int A_DRAIN = 4;

    /** One block of lava, counted from the first of its field: its middle, and how loud one hears it from close by. */
    private record Cell(Vec3 middle, float loud) {}

    /** How a field sounds at the ear: how loud, 0 to 1, and from where, as a place in the level. */
    public record Tone(double loud, Vec3 from) {
        public static final Tone NONE = new Tone(0, Vec3.ZERO);
    }

    public static final class Field {
        /** All its blocks, and whether each one only runs there, so that it goes when its spring does. */
        private Long2BooleanMap blocks;
        private final List<Cell> audible = new ArrayList<>();
        private BlockPos first;
        private int dried;
        private boolean told;

        private Field(Long2BooleanMap blocks) {
            this.blocks = blocks;
            this.first = BlockPos.of(blocks.keySet().iterator().nextLong());
        }

        /** Any block of it, which tells the ship it is aboard. */
        public BlockPos first() {
            return first;
        }

        public int size() {
            return blocks.size();
        }

        /** The nearest of it says how loud it is. It comes from where most of what one hears lies: from beside a pool that is the pool, from between two streams the middle. */
        public Tone at(Level level, Vec3 ear) {
            Vec3 corner = Vec3.atLowerCornerOf(first), here = SubLevelAdapter.asSeenFrom(level, first, ear).subtract(corner);
            double most = 0, sum = 0, x = 0, y = 0, z = 0;
            for (Cell cell : audible) {
                double loud = cell.loud * Math.max(0, 1 - Math.sqrt(cell.middle.distanceToSqr(here)) / HEARD), weight = loud * loud * loud;
                most = Math.max(most, loud);
                sum += weight;
                x += weight * cell.middle.x;
                y += weight * cell.middle.y;
                z += weight * cell.middle.z;
            }
            return most == 0 ? Tone.NONE : new Tone(most, corner.add(x / sum, y / sum, z / sum));
        }
    }

    private List<Field> fields = List.of();
    private Vec3 lookedFrom = Vec3.ZERO;

    public List<Field> fields() {
        return fields;
    }

    public void forget() {
        fields = List.of();
    }

    /**
     * Looks around the ear again. A field that is still there stays the same object, also if it has grown, run together with another or fallen in two.
     *
     * @return those of whose running lava a third has just gone, each once until it has filled again; they may be gone from {@link #fields}
     */
    public List<Field> look(Level level, Vec3 ear) {
        Long2BooleanMap lava = new Long2BooleanOpenHashMap();
        SubLevelAdapter.eachNear(level, ear, SEEN, state -> state.getFluidState().getType() instanceof DeepLava, (at, state) -> lava.put(at.asLong(), !state.getFluidState().isSource()));
        List<Long2BooleanMap> found = parts(new Long2BooleanOpenHashMap(lava));
        Map<Field, Integer> dried = new HashMap<>();
        for (Field field : fields) {
            int gone = 0;
            for (Long2BooleanMap.Entry block : field.blocks.long2BooleanEntrySet()) {
                gone += block.getBooleanValue() && !lava.containsKey(block.getLongKey()) && ranDry(level, BlockPos.of(block.getLongKey())) ? 1 : 0;
            }
            dried.put(field, gone);
        }
        List<Field> now = new ArrayList<>(), empty = new ArrayList<>();
        Set<Field> taken = new HashSet<>();
        found.sort((a, b) -> b.size() - a.size());   // the largest part of a field goes on as that field
        for (Long2BooleanMap part : found) {
            Field field = fields.stream().filter(old -> !taken.contains(old) && old.blocks.keySet().longStream().anyMatch(part::containsKey)).findFirst().orElse(null);
            if (field == null) {
                field = new Field(part);
            } else if (!grows(level, field, part)) {
                field.dried += dried.get(field);
            } else {
                field.dried = 0;
                field.told = false;
            }
            field.blocks = part;
            if (!part.containsKey(field.first.asLong())) {
                field.first = BlockPos.of(part.keySet().iterator().nextLong());
            }
            listen(level, field, ear);
            taken.add(field);
            now.add(field);
        }
        for (Field field : fields) {
            boolean gone = !taken.contains(field);
            field.dried += gone ? dried.get(field) : 0;
            if (!field.told && field.dried >= A_DRAIN && (gone || 2 * field.dried >= field.blocks.values().stream().filter(runs -> runs).count())) {
                field.told = true;
                empty.add(field);
            }
        }
        fields = now;
        lookedFrom = ear;
        return empty;
    }

    /** Parts of it that hang together, over an edge or a corner too; it is used up. */
    private static List<Long2BooleanMap> parts(Long2BooleanMap lava) {
        List<Long2BooleanMap> out = new ArrayList<>();
        LongArrayFIFOQueue open = new LongArrayFIFOQueue();
        while (!lava.isEmpty()) {
            Long2BooleanMap part = new Long2BooleanOpenHashMap();
            long start = lava.keySet().iterator().nextLong();
            part.put(start, lava.remove(start));
            open.enqueue(start);
            while (!open.isEmpty()) {
                BlockPos at = BlockPos.of(open.dequeueLong());
                for (BlockPos beside : BlockPos.betweenClosed(at.offset(-1, -1, -1), at.offset(1, 1, 1))) {
                    long key = beside.asLong();
                    if (lava.containsKey(key)) {
                        part.put(key, lava.remove(key));
                        open.enqueue(key);
                    }
                }
            }
            out.add(part);
        }
        return out;
    }

    /** Whether lava has come to it where there was none. What only came into sight as the ear moved is no news. */
    private boolean grows(Level level, Field field, Long2BooleanMap part) {
        Vec3 before = SubLevelAdapter.asSeenFrom(level, field.first, lookedFrom);
        return part.keySet().longStream().filter(key -> !field.blocks.containsKey(key)).anyMatch(key -> {
            Vec3 off = BlockPos.of(key).getCenter().subtract(before);
            return Math.max(Math.abs(off.x), Math.max(Math.abs(off.y), Math.abs(off.z))) < SEEN - 1;
        });
    }

    /** Whether the lava there ran off. What held it still stands; a ship that was made of it, or ground that is no longer loaded, took both away. */
    private static boolean ranDry(Level level, BlockPos pos) {
        BlockState there = SubLevelAdapter.getLoadedNeighborState(level, pos, pos);
        return there != null && !(there.getFluidState().getType() instanceof DeepLava) && (!there.isAir() || !SubLevelAdapter.getNeighborState(level, pos, pos.below()).isAir());
    }

    private static void listen(Level level, Field field, Vec3 ear) {
        Vec3 corner = Vec3.atLowerCornerOf(field.first), here = SubLevelAdapter.asSeenFrom(level, field.first, ear);
        field.audible.clear();
        double far = HEARD + 2;   // the ear moves on before the next look
        for (long key : field.blocks.keySet()) {
            BlockPos at = BlockPos.of(key);
            if (at.getCenter().distanceToSqr(here) < far * far) {
                float loud = loud(level, at);
                if (loud > 0) {
                    field.audible.add(new Cell(at.getCenter().subtract(corner), loud));
                }
            }
        }
    }

    /** One hears it where air lies on it, less where only glass does, and not at all from within a wall or from under more lava. */
    private static float loud(Level level, BlockPos pos) {
        boolean pipe = !(SubLevelAdapter.getNeighborState(level, pos, pos).getBlock() instanceof LiquidBlock);
        float most = 0;
        for (Direction side : Direction.values()) {
            BlockPos beside = pos.relative(side);
            BlockState there = SubLevelAdapter.getNeighborState(level, pos, beside);
            FluidState liquid = there.getFluidState();
            if (!(liquid.getType() instanceof DeepLava) && !there.isSolidRender(level, beside)) {
                if (there.isAir() && !pipe) {
                    return 1;
                }
                most = BEHIND_GLASS;
            }
        }
        return most;
    }
}
