package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.compat.SubLevelAdapter.Near;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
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
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The {@link DeepLava} around somebody's ear, by fields: whatever hangs together, over a corner too, is one and sounds as one. A pool, a stair and
 * the pipes that feed them are a single field. It only looks and changes nothing, and at a very large field it looks for several ticks.
 */
public final class LavaFields {
    /** So far one hears it, in blocks. */
    public static final int HEARD = 16;
    /** So far around the ear it is looked at. That is farther than it is heard, for what looks parted at the edge may hang together beyond. */
    private static final int SEEN = 22;
    /** How loud it is behind glass, beside 1 in the open. */
    public static final float BEHIND_GLASS = 0.6f;
    /** So many blocks are gone through in one tick. A hall has fewer, so it is looked at in one go. */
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

        /** The nearest of it says how loud it is. It comes from where most of what one hears lies: from beside a pool that is the pool, from between two streams the middle. */
        public Tone at(Level level, Vec3 ear) {
            Vec3 corner = Vec3.atLowerCornerOf(first), here = SubLevelAdapter.asSeenFrom(level, first, ear).subtract(corner);
            double most = 0, sum = 0, x = 0, y = 0, z = 0;
            for (int i = 0; i < audible.size(); i += 4) {
                double cx = audible.getFloat(i), cy = audible.getFloat(i + 1), cz = audible.getFloat(i + 2);
                double loud = audible.getFloat(i + 3) * Math.max(0, 1 - Math.sqrt(here.distanceToSqr(cx, cy, cz)) / HEARD), weight = loud * loud * loud;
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

    /** One look, which may take several ticks: first cube by cube what hangs together, then what of the look before has run dry. */
    private final class Look {
        private static final int WIDE = 2 * SEEN + 3;   // with an empty rim
        private final Vec3 ear;
        private final List<Near> cubes;
        private final Lava lava = new Lava();
        private final IntArrayFIFOQueue open = new IntArrayFIFOQueue();
        private final IntSet dried = new IntOpenHashSet();
        private int cube = -1, next, compared, gone;

        private Look(Level level, Vec3 ear) {
            this.ear = ear;
            this.cubes = SubLevelAdapter.near(level, ear, SEEN, state -> state.getFluidState().getType() instanceof DeepLava);
        }

        private static int spot(Near near, int i) {
            int place = near.places().getInt(i), wide = near.wide();
            return 1 + place % wide + WIDE * (1 + place / wide % wide + WIDE * (1 + place / wide / wide));
        }

        private static BlockPos at(Near near, int spot) {
            return near.low().offset(spot % WIDE - 1, spot / WIDE % WIDE - 1, spot / WIDE / WIDE - 1);
        }

        /** @return whether it is done */
        private boolean goOn(Level level, int blocks) {
            int left = blocks;
            while (left > 0) {
                if (!open.isEmpty()) {
                    visit(level, cubes.get(cube), open.dequeueInt());
                    left--;
                } else if (cube >= 0 && next < cubes.get(cube).places().size()) {
                    Near near = cubes.get(cube);
                    int spot = spot(near, next++);
                    if (grid[spot] > 0) {
                        lava.fields.add(new Field(at(near, spot)));
                        grid[spot] = -grid[spot];
                        open.enqueue(spot);
                    }
                } else if (cube + 1 < cubes.size()) {
                    fill(cube, false);
                    fill(++cube, true);
                    next = 0;
                } else if (compared < last.running.size()) {
                    long key = last.running.getLong(compared++);
                    left--;
                    if (!lava.field.containsKey(key) && ranDry(level, BlockPos.of(key))) {
                        gone++;
                        dried.add(last.field.get(key));
                    }
                } else {
                    fill(cube, false);
                    return true;
                }
            }
            return false;
        }

        private void fill(int cube, boolean in) {
            if (cube >= 0 && cube < cubes.size()) {
                Near near = cubes.get(cube);
                for (int i = 0; i < near.places().size(); i++) {
                    grid[spot(near, i)] = in ? i + 1 : 0;
                }
            }
        }

        /** One block of the field that is being gone through; its number in the grid is negative by now. */
        private void visit(Level level, Near near, int spot) {
            Field field = lava.fields.getLast();
            BlockPos pos = at(near, spot);
            long key = pos.asLong();
            BlockState state = near.states().get(-grid[spot] - 1);
            field.size++;
            lava.field.put(key, lava.fields.size() - 1);
            if (!state.getFluidState().isSource()) {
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
            Vec3 middle = pos.getCenter();
            double far = HEARD + 3;   // the ear moves on before the next look
            float loud = middle.distanceToSqr(near.ear()) < far * far ? loud(level, pos, state, spot) : 0;
            if (loud > 0) {
                field.audible.addAll(FloatArrayList.of((float) (middle.x - field.first.getX()), (float) (middle.y - field.first.getY()), (float) (middle.z - field.first.getZ()), loud));
            }
        }

        /** One hears it where air lies on it, less where only glass does, and not at all from within a wall or from under more lava. */
        private float loud(Level level, BlockPos pos, BlockState state, int spot) {
            float most = 0;
            for (Direction side : ROUND) {
                if (grid[spot + side.getStepX() + WIDE * (side.getStepY() + WIDE * side.getStepZ())] == 0) {
                    BlockPos beside = pos.relative(side);
                    BlockState there = SubLevelAdapter.getNeighborState(level, pos, beside);
                    if (there.isAir() && state.getBlock() instanceof LiquidBlock) {
                        return 1;
                    }
                    if (!there.isSolidRender(level, beside) && !(there.getFluidState().getType() instanceof DeepLava)) {
                        most = BEHIND_GLASS;
                    }
                }
            }
            return most;
        }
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
