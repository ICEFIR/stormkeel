package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.crane.CraneField;
import dev.projectneutron.neutron.crane.CraneShape;
import dev.projectneutron.neutron.crane.CraneWork;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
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

    private CompoundTag written = new CompoundTag();
    private @Nullable MachineCrane file;
    private @Nullable CraneWork work;
    private boolean awake;
    /** Server only: the deck as the last trip was planned over it, and which column is looked at next. */
    private @Nullable CraneField deck;
    private int look;
    private long nothing = Long.MIN_VALUE;

    /** The crane as this file has it; null if there is none. `now` is the time of the machine. */
    @Nullable CraneWork of(@Nullable MachineCrane is, long now) {
        if (is != file) {
            if (work != null) {
                written = awake ? work.save(now) : written;
            }
            file = is;
            work = is == null ? null : CraneWork.read(is.kind(), written);
            deck = null;
            nothing = Long.MIN_VALUE;
            if (awake && work != null) {
                work.wake(now);
            }
        }
        return work;
    }

    void read(CompoundTag tag) {
        written = tag.copy();
        file = null;
        work = null;
        awake = false;
    }

    /** What the world stores. */
    CompoundTag save(long now) {
        return work == null ? written : work.save(now);
    }

    void wake(long now) {
        awake = true;
        if (work != null) {
            work.wake(now);
        }
    }

    void shift(long ticks) {
        if (work != null) {
            work.shift(ticks);
        }
    }

    /** Server only: a tick of the crane. @param traysFree whether nothing of the guns is in the way over the trays. Returns whether anything changed. */
    boolean tick(MachineFootEntity foot, Machine machine, MachineCrane is, long now, boolean traysFree) {
        CraneWork crane = of(is, now);
        boolean told = crane.tick(now);
        if (crane.busy()) {
            if (deck != null && !looks(foot, machine, is) && crane.cut(now)) {
                deck = null;
                told = true;
            }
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

    /** How high it stands on the deck round a foot, block by block, aboard a ship as on the ground. */
    static final class Sight {
        private final LevelSite site;
        private final MachineCrane file;
        private final BlockPos foot;
        private final Matrix4f frame;
        private final CraneField closed;

        Sight(MachineFootEntity foot, Machine machine, MachineCrane file) {
            this.site = new LevelSite(foot.getLevel());
            this.file = file;
            this.foot = foot.getBlockPos();
            this.frame = foot.frame(machine);
            this.closed = file.field(-1000);
        }

        CraneField field() {
            CraneField out = file.field(0);
            for (int i = 0; i < out.columns(); i++) {
                out.set(out.x(i), out.y(i), top(out.x(i), out.y(i)));
            }
            return out;
        }

        /** The highest block of a column, or what of the machine stands there. Closed where nothing is loaded. */
        double top(int x, int y) {
            CraneShape shape = file.kind().shape();
            int high = (int) Math.ceil(shape.beam()) + 1, low = (int) Math.floor(shape.low() - shape.feet()) - 1;
            Vector3f at = frame.transformPosition(file.inMachine(x + 0.5, y + 0.5, high + 0.5));
            BlockPos.MutableBlockPos block = new BlockPos.MutableBlockPos(foot.getX() + (int) Math.floor(at.x), foot.getY() + (int) Math.floor(at.y), foot.getZ() + (int) Math.floor(at.z));
            double off = at.y - Math.floor(at.y) - 0.5;         // by how much the crane's zero lies off a block's edge
            if (!site.loaded(block)) {
                return Double.POSITIVE_INFINITY;
            }
            for (int z = high; z >= low; z--, block.move(Direction.DOWN)) {
                if (!site.state(foot, block).isAir()) {
                    VoxelShape solid = site.shape(foot, block);
                    if (!solid.isEmpty()) {
                        return Math.max(closed.top(x, y), z - off + solid.max(Direction.Axis.Y));
                    }
                }
            }
            return Math.max(closed.top(x, y), low - off);
        }
    }
}
