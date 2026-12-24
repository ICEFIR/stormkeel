package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.compat.SubLevelAdapter.Near;
import dev.projectneutron.neutron.compat.SubLevelAdapter.Section;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The {@link DeepLava} and other lava around somebody's ear, by fields: whatever hangs together, over a corner too, is one and sounds as one. A pool, a stair and
 * the pipes that feed them are a single field. It only looks and changes nothing, and at a very large field it looks for several ticks.
 */
public final class LavaFields {
    /** The blocks that sound like flowing lava. */
    private static final TagKey<Block> SOUNDS = TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "sounds_like_lava"));
    /** So far one hears it, in blocks, and so far a lake: a field of which so many blocks lie open around the ear. */
    public static final int HEARD = 16, LAKE_HEARD = 32, LAKE = 200;
    /** So far around the ear it is looked at. */
    private static final int SEEN = LAKE_HEARD + 2;
    /** How loud it is behind glass, beside 1 in the open. */
    public static final float BEHIND_GLASS = 0.6f;
    /** So many blocks are gone through in one tick, or a little more. The streams of a hall have fewer, so they are looked at in one go. */
    private static final int A_TICK = 2000;
    /** So many blocks have to run dry before one hears it, and so many ticks without any end it. */
    private static final int A_DRAIN = 4, OVER = 60;

    /** How it sounds at the ear: how loud, 0 to 1, and from where. That is a place in the level, and `block` tells of which ship. */
    public record Tone(double loud, BlockPos block, Vec3 from) {}

    public static final class Field {
        private int id, size;
        private final BlockPos first;
        /** What one hears of it, four numbers each: the middle of a block, counted from `first`, and how loud it is from close by. */
        private final FloatArrayList audible = new FloatArrayList();
        /** The fields of the look before that had some of the same blocks. */
        private final IntSet before = new IntLinkedOpenHashSet();

        private Field(BlockPos first) {
            this.first = first;
        }

        /** Stays the same from look to look, also when the field grows; of one that falls in two the larger part keeps it. */
        public int id() {
            return id;
        }

        public int size() {
            return size;
        }

        /** So much of it lies open around the ear that it is heard from farther away; to look at it costs more, too. */
        public boolean isLake() {
            return audible.size() / 4 >= LAKE;
        }

        /** The nearest of it says how loud it is. It comes from where most of what one hears lies: from beside a pool that is the pool, from between two streams the middle. */
        public Tone at(Level level, Vec3 ear) {
            Vec3 corner = Vec3.atLowerCornerOf(first), here = SubLevelAdapter.asSeenFrom(level, first, ear).subtract(corner);
            double most = 0, sum = 0, x = 0, y = 0, z = 0, reach = isLake() ? LAKE_HEARD : HEARD;
            for (int i = 0; i < audible.size(); i += 4) {
                double cx = audible.getFloat(i), cy = audible.getFloat(i + 1), cz = audible.getFloat(i + 2);
                double loud = audible.getFloat(i + 3) * Math.max(0, 1 - Math.sqrt(here.distanceToSqr(cx, cy, cz)) / reach), weight = loud * loud * loud;
                most = Math.max(most, loud);
                sum += weight;
                x += weight * cx;
                y += weight * cy;
                z += weight * cz;
            }
            return new Tone(most, first, most == 0 ? corner : corner.add(x / sum, y / sum, z / sum));
        }
    }

    /** The lava of one look: whose each block is, and which of them only run there, so that they go when their spring does. */
    private static final class Lava {
        private final Long2IntOpenHashMap field = new Long2IntOpenHashMap();
        private final LongArrayList running = new LongArrayList();
        private final List<Field> fields = new ArrayList<>();
    }

    /** One look, which may take many ticks: for the ground and then each ship what lava there is and what of it hangs together, at last what of the look before has run dry. */
    private final class Look {
        private static final int WIDE = 2 * SEEN + 3;   // with an empty rim
        /** To go through a section costs as much as so many blocks of lava. */
        private static final int A_SECTION = 300;
        private final List<Near> cubes;
        private final Lava lava = new Lava();
        /** The lava of this cube: where in the grid, which block, how loud from close by. */
        private final IntArrayList spots = new IntArrayList();
        private final List<BlockState> states = new ArrayList<>();
        private final FloatArrayList louds = new FloatArrayList();
        private final IntArrayFIFOQueue open = new IntArrayFIFOQueue();
        private final IntSet dried = new IntOpenHashSet();
        private int cube, section, next, compared, gone;

        private Look(Level level, Vec3 ear) {
            this.cubes = SubLevelAdapter.near(level, ear, SEEN, LavaFields::sounds);
        }

        private static BlockPos at(Near near, int spot) {
            return near.low().offset(spot % WIDE - 1, spot / WIDE % WIDE - 1, spot / WIDE / WIDE - 1);
        }

        /** @return whether it is done */
        private boolean goOn(Level level, int blocks) {
            int left = blocks;
            while (left > 0) {
                if (cube == cubes.size()) {
                    if (compared == last.running.size()) {
                        return true;
                    }
                    long key = last.running.getLong(compared++);
                    left--;
                    if (!lava.field.containsKey(key) && ranDry(level, BlockPos.of(key))) {
                        gone++;
                        dried.add(last.field.get(key));
                    }
                    continue;
                }
                Near near = cubes.get(cube);
                if (section < near.sections().size()) {
                    int before = spots.size();
                    gather(level, near, near.sections().get(section++));
                    left -= A_SECTION + spots.size() - before;
                } else if (!open.isEmpty()) {
                    visit(near, open.dequeueInt());
                    left--;
                } else if (next < spots.size()) {
                    int spot = spots.getInt(next++);
                    if (grid[spot] > 0) {
                        lava.fields.add(new Field(at(near, spot)));
                        grid[spot] = -grid[spot];
                        open.enqueue(spot);
                    }
                } else {
                    spots.forEach(spot -> grid[spot] = 0);
                    spots.clear();
                    states.clear();
                    louds.clear();
                    section = next = 0;
                    cube++;
                }
            }
            return false;
        }

        private void gather(Level level, Near near, Section section) {
            section.each(LavaFields::sounds, (pos, state) -> {
                int x = pos.getX() - near.low().getX(), y = pos.getY() - near.low().getY(), z = pos.getZ() - near.low().getZ();
                if (Math.min(x, Math.min(y, z)) < 0 || Math.max(x, Math.max(y, z)) > 2 * SEEN) {
                    return;
                }
                float loud = loud(level, section, pos, state);
                if (loud > 0 || state.getFluidState().getType() instanceof DeepLava) {   // of a lake that is built of blocks only the surface counts
                    int spot = 1 + x + WIDE * (1 + y + WIDE * (1 + z));
                    spots.add(spot);
                    states.add(state);
                    louds.add(loud);
                    grid[spot] = spots.size();
                }
            });
        }

        /** One block of the field that is being gone through; its number in the grid is negative by now. */
        private void visit(Near near, int spot) {
            Field field = lava.fields.getLast();
            BlockPos pos = at(near, spot);
            long key = pos.asLong();
            int number = -grid[spot] - 1;
            FluidState liquid = states.get(number).getFluidState();
            field.size++;
            lava.field.put(key, lava.fields.size() - 1);
            if (!liquid.isEmpty() && !liquid.isSource()) {
                lava.running.add(key);
            }
            if (last.field.containsKey(key)) {
                field.before.add(last.fields.get(last.field.get(key)).id);
            }
            for (int z = -1; z <= 1; z++) {
                for (int y = -1; y <= 1; y++) {
                    for (int x = -1; x <= 1; x++) {
                        int beside = spot + x + WIDE * (y + WIDE * z);
                        if (grid[beside] > 0) {
                            grid[beside] = -grid[beside];
                            open.enqueue(beside);
                        }
                    }
                }
            }
            if (louds.getFloat(number) > 0) {
                Vec3 middle = pos.getCenter().subtract(Vec3.atLowerCornerOf(field.first));
                field.audible.add((float) middle.x);
                field.audible.add((float) middle.y);
                field.audible.add((float) middle.z);
                field.audible.add(louds.getFloat(number));
            }
        }
    }

    /** Whether one hears this block: of the kinds that sound like lava only what is hot and flows, so no empty pipe and no crust that has set. */
    private static boolean sounds(BlockState state) {
        return state.is(SOUNDS) && (state.getFluidState().getType() instanceof DeepLava
            || !(state.getBlock() instanceof HeatGlassPipeBlock) && (!state.hasProperty(ForgeLavaBlock.CRUST) || state.getValue(ForgeLavaBlock.CRUST).isOpen()));
    }

    /** One hears it where air lies on it, less where only glass does, and not at all from within a wall or from under more lava. */
    private static float loud(Level level, Section section, BlockPos pos, BlockState state) {
        float most = 0;
        for (Direction side : ROUND) {
            BlockState there = section.beside(level, pos, side);
            if (there.isAir() && !(state.getBlock() instanceof HeatGlassPipeBlock)) {
                return 1;
            }
            if (most == 0 && !sounds(there) && !there.isSolidRender(level, pos.relative(side))) {
                most = BEHIND_GLASS;
            }
        }
        return most;
    }

    private static final Direction[] ROUND = {Direction.UP, Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST, Direction.DOWN};
    /** The lava at each spot of the cube that is being gone through, by its number there from 1 on, or 0. Negative when it has its field. */
    private final int[] grid = new int[Look.WIDE * Look.WIDE * Look.WIDE];
    private Lava last = new Lava();
    private @Nullable Look look;
    private int ids, dry;
    private long driedAt;
    private boolean told;

    public List<Field> fields() {
        return last.fields;
    }

    public boolean isLooking() {
        return look != null;
    }

    public void forget() {
        last = new Lava();
        if (look != null) {
            look = null;
            Arrays.fill(grid, 0);
        }
        dry = 0;
        told = false;
    }

    /**
     * Goes on with a look, or begins one.
     *
     * @return where lava runs dry, which is told once: whatever else dries before three seconds without any have passed belongs to it. Else null
     */
    public @Nullable Tone look(Level level, Vec3 ear) {
        return look(level, ear, A_TICK);
    }

    /** The same with so many blocks at the most. */
    public @Nullable Tone look(Level level, Vec3 ear, int blocks) {
        if (look == null) {
            look = new Look(level, ear);
        }
        if (!look.goOn(level, blocks)) {
            return null;
        }
        Look done = look;
        look = null;
        long now = level.getGameTime();
        if (now - driedAt > OVER) {
            dry = 0;
            told = false;
        }
        if (done.gone > 0) {
            dry += done.gone;
            driedAt = now;
        }
        Tone tone = null;
        if (!told && done.gone > 0 && dry >= A_DRAIN) {
            for (int field : done.dried) {
                Tone one = last.fields.get(field).at(level, ear);
                tone = one.loud > (tone == null ? 0 : tone.loud) ? one : tone;
            }
            told = tone != null;
        }
        IntSet taken = new IntOpenHashSet();
        List<Field> bySize = new ArrayList<>(done.lava.fields);
        bySize.sort((a, b) -> b.size - a.size);
        for (Field field : bySize) {
            field.id = field.before.intStream().filter(id -> !taken.contains(id)).findFirst().orElse(0);
            field.id = field.id == 0 ? ++ids : field.id;
            taken.add(field.id);
        }
        last = done.lava;
        return tone;
    }

    /** Whether the lava that was there ran off. What held it still stands; a ship that was made of it, or ground that is no longer loaded, took both away. */
    private static boolean ranDry(Level level, BlockPos pos) {
        BlockState there = SubLevelAdapter.getLoadedNeighborState(level, pos, pos);
        return there != null && !(there.getFluidState().getType() instanceof DeepLava) && (!there.isAir() || !SubLevelAdapter.getNeighborState(level, pos, pos.below()).isAir());
    }
}
