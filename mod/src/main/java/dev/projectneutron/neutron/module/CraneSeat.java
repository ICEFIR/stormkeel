package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.crane.CraneField;
import dev.projectneutron.neutron.crane.CraneShape;
import dev.projectneutron.neutron.crane.CraneWork;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * The crane of one machine in the world. Its file may come late, change with a reload or be refused; what the crane has and knows is kept
 * meanwhile as it was last written, so no shell is lost with a file.
 */
final class CraneSeat {
    /** Ticks after which a crane that found nothing to do looks at its deck again. */
    private static final int AGAIN = 40;
    /** Ticks in which all columns of the deck are looked at once while the crane is on its way. */
    private static final int ROUND = 100;
    /** By so much a place may be off and still lie on the edge of a block. */
    private static final double NEAR = 1e-3;

    private CompoundTag written = new CompoundTag();
    private @Nullable MachineCrane file;
    private @Nullable CraneWork work;
    /** Server only: the deck as the last trip was planned over it, and which column is looked at next. */
    private @Nullable CraneField deck;
    private int look;
    private long nothing = Long.MIN_VALUE;

    /** The crane as this file has it; null if there is none. `now` is the time of the machine, `told`: this is a player's game, which only knows what the server says. */
    @Nullable CraneWork of(@Nullable MachineCrane is, long now, boolean told) {
        if (is != file) {
            if (work != null) {
                written = told ? work.tell() : work.save(now);
            }
            file = is;
            work = is == null ? null : told ? CraneWork.hear(is.kind(), written) : CraneWork.read(is.kind(), written);
            deck = null;
            nothing = Long.MIN_VALUE;
        }
        return work;
    }

    void read(CompoundTag tag) {
        written = tag.copy();
        file = null;
        work = null;
    }

    /** What the world stores. */
    CompoundTag save(long now) {
        return work == null ? written : work.save(now);
    }

    void shift(long ticks) {
        if (work != null) {
            work.shift(ticks);
        }
    }

    /** Server only: a tick of the crane. @param traysFree whether nothing of the guns is in the way over the trays. Returns whether anything changed. */
    boolean tick(MachineFootEntity foot, Machine machine, MachineCrane is, long now, boolean traysFree) {
        CraneWork crane = of(is, now, false);
        boolean told = crane.tick(now);
        if (crane.busy() && !looks(foot, machine, is) && crane.cut(now)) {
            deck = null;
            told = true;
        }
        if (told) {
            nothing = Long.MIN_VALUE;
        }
        if (!crane.wants() || nothing <= now && now < nothing + AGAIN) {
            return told;
        }
        deck = new Sight(foot, machine, is).field();
        look = 0;
        boolean goes = crane.next(deck, traysFree, now);
        nothing = goes ? Long.MIN_VALUE : now;
        return told | goes;
    }

    /** Whoever changes something about the shells: the crane looks at once. */
    void stirred() {
        nothing = Long.MIN_VALUE;
    }

    /** Looks at a few columns. False if one of them is no longer as the trip was planned over it. */
    private boolean looks(MachineFootEntity foot, Machine machine, MachineCrane is) {
        Sight sight = new Sight(foot, machine, is);
        boolean same = true;
        for (int i = Math.ceilDiv(deck.columns(), ROUND); i > 0 && same; i--) {
            int x = deck.x(look), y = deck.y(look);
            same = sight.top(x, y) == deck.top(x, y);
            look = same ? (look + 1) % deck.columns() : look;      // asked again if the crane cannot stop yet
        }
        return same;
    }

    /** The blocks round a foot, as they lie there: counted from its own, not turned. */
    interface Blocks {
        /** How high the block there is, from 0 to a little more than 1; NaN if there is nothing, infinite if nobody knows. */
        double top(int x, int y, int z);
    }

    /** The blocks of the level, aboard a ship as on the ground. */
    static Blocks blocks(MachineFootEntity foot) {
        LevelSite site = new LevelSite(foot.getLevel());
        BlockPos from = foot.getBlockPos();
        return (x, y, z) -> {
            BlockPos at = from.offset(x, y, z);
            if (!site.loaded(at)) {
                return Double.POSITIVE_INFINITY;
            }
            VoxelShape solid = site.state(from, at).isAir() ? Shapes.empty() : site.shape(from, at);
            return solid.isEmpty() ? Double.NaN : solid.max(Direction.Axis.Y);
        };
    }

    /** How high it stands in the field of a crane, column by column, whichever way its foot looks. */
    static final class Sight {
        private final Blocks blocks;
        private final MachineCrane file;
        private final Matrix4f frame;
        private final CraneField closed;

        Sight(MachineFootEntity foot, Machine machine, MachineCrane file) {
            this(blocks(foot), file, foot.frame(machine));
        }

        /** @param frame the way from the machine's origin to the corner of the foot's block */
        Sight(Blocks blocks, MachineCrane file, Matrix4f frame) {
            this.blocks = blocks;
            this.file = file;
            this.frame = frame;
            this.closed = file.field(-1000);
        }

        CraneField field() {
            CraneField out = file.field(0);
            for (int i = 0; i < out.columns(); i++) {
                out.set(out.x(i), out.y(i), top(out.x(i), out.y(i)));
            }
            return out;
        }

        /**
         * The highest thing in a column of the crane, block or part of the machine. The columns of the crane need not lie on those of the blocks, so all
         * are looked at that it touches. Closed where nobody knows.
         */
        double top(int x, int y) {
            CraneShape shape = file.kind().shape();
            Vector3f a = frame.transformPosition(file.inMachine(x, y, 0)), b = frame.transformPosition(file.inMachine(x + 1, y + 1, 0));
            double zero = a.y, low = shape.low() - shape.feet() - 1, top = Math.max(closed.top(x, y), low);
            for (int i = first(a.x, b.x); i <= last(a.x, b.x); i++) {
                for (int k = first(a.z, b.z); k <= last(a.z, b.z); k++) {
                    for (int j = (int) Math.ceil(zero + file.from(x, y)) - 1; j + 2 > zero + top; j--) {
                        double high = blocks.top(i, j, k);
                        if (!Double.isNaN(high)) {
                            top = Math.max(top, j + high - zero);
                            break;
                        }
                    }
                }
            }
            return top;
        }

        private static int first(double a, double b) {
            return (int) Math.floor(Math.min(a, b) + NEAR);
        }

        private static int last(double a, double b) {
            return (int) Math.ceil(Math.max(a, b) - NEAR) - 1;
        }
    }
}
