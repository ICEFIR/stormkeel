package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.block.NeutronBlocks;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * Where modules stand, and the only way to change who has which cells of a space. `from` is always a place of the asker's own ship or
 * terrain; what lies outside of it is nobody's to have.
 */
public abstract class Site {
    abstract boolean loaded(BlockPos at);

    /** What parts have in a space, nothing if it is empty; null if it is not loaded, outside of the ship or holds anything else. */
    abstract @Nullable Fills at(BlockPos from, BlockPos space);

    /** Sets what is in a space that holds nothing but parts. */
    abstract void write(BlockPos space, Fills fills);

    /** Whether the owner of a part is loaded, aboard the same ship and has a use for the space. A client takes that for granted. */
    abstract boolean owned(BlockPos space, Part part);

    abstract BodyWork work();

    abstract long time();

    /** Whether this is a client, which only looks. */
    abstract boolean looksOnly();

    abstract BlockState state(BlockPos from, BlockPos at);

    /** What of a block that is no body a module must not touch. */
    abstract VoxelShape shape(BlockPos from, BlockPos at);

    /** What of a block that is no body carries a module: its walls. Nothing where nothing is loaded. */
    abstract VoxelShape wall(BlockPos from, BlockPos at);

    /** The plates that a space keeps; null if it is not loaded, is no body or belongs to another ship. */
    abstract @Nullable PlateKeeper keeper(BlockPos from, BlockPos at);

    /** Has the plates that a space keeps looked at in so many ticks. */
    abstract void lookAtPlates(BlockPos keeper, int ticks);

    abstract void dropPlates(BlockPos at, int count);

    abstract boolean signal(BlockPos from, BlockPos at);

    /** People and animals. */
    abstract List<AABB> creatures(BlockPos from, AABB area);

    /** Which way people fall, as seen from the ship. */
    abstract Vec3 down(BlockPos from);

    /**
     * Whether a part could have these cells: nobody else has them. Those who are `joined` may have the same ones, as two pieces do that
     * meet. What an owner only keeps free counts as long as the owner is there. Only reads, and says the same on a client.
     */
    public final boolean free(BlockPos space, Part part, Fill fill, Set<Part> joined) {
        return with(space, part, fill, joined) != null;
    }

    /** Gives a part these cells in place of those it had, if they are free. */
    public final boolean put(BlockPos space, Part part, Fill fill, Set<Part> joined) {
        Fills next = with(space, part, fill, joined);
        if (next == null) {
            return false;
        }
        if (!next.equals(at(part.owner(), space))) {
            write(space, next);
        }
        return true;
    }

    public final void take(BlockPos space, Part part) {
        Fills now = at(part.owner(), space);
        if (now != null && now.of(part) != null) {
            write(space, now.with(part, null));
        }
    }

    private @Nullable Fills with(BlockPos space, Part part, Fill fill, Set<Part> joined) {
        Fills now = at(part.owner(), space), next = now;
        if (now == null) {
            return null;
        }
        for (Map.Entry<Part, Fill> e : now.parts().entrySet()) {
            Part other = e.getKey();
            if (other.equals(part)) {
                continue;
            }
            Fill theirs = e.getValue();
            if (theirs.claimed() != 0 && !owned(space, other)) {
                theirs = theirs.lapsed();   // for good: whoever comes back must ask again
                next = next.with(other, theirs);
            }
            if (theirs != null && (theirs.all() & fill.all()) != 0 && !joined.contains(other)) {
                return null;
            }
        }
        return next.with(part, fill);
    }

    /** What came of looking after a space. */
    enum Found { RIGHT, CHANGED, UNSURE }

    /**
     * Takes away what no owner has a use for: a copy, what was left by an owner that is gone, or a claim whose owner is not loaded. Solid
     * cells of an owner that is not loaded stay; nobody can tell yet.
     */
    final Found check(BlockPos space) {
        Fills now = at(space, space), next = now;
        if (now == null) {
            return Found.RIGHT;
        }
        if (now.parts().isEmpty() && state(space, space).is(NeutronBlocks.MODULE_BODY.get())) {
            write(space, Fills.NONE);   // placed by hand, or its data was damaged
            return Found.CHANGED;
        }
        now.parts().keySet().stream().filter(part -> part.number() < 0 && owned(space, part) && !new ChunkPos(part.owner()).equals(new ChunkPos(space)))
            .forEach(part -> lookAtPlates(part.owner(), 2));   // while this space was not loaded, a block beside it may have gone that held the plate
        boolean unsure = false;
        for (Map.Entry<Part, Fill> e : now.parts().entrySet()) {
            if (!owned(space, e.getKey())) {
                boolean away = !loaded(e.getKey().owner()) && e.getValue().solid() != 0;
                unsure |= away;
                next = next.with(e.getKey(), away ? e.getValue().lapsed() : null);
            }
        }
        if (!next.equals(now)) {
            write(space, next);
            return Found.CHANGED;
        }
        return unsure ? Found.UNSURE : Found.RIGHT;
    }

    /** The cells in a space that a module must not touch: those that others fill, and those they keep free. */
    final VoxelShape inTheWay(BlockPos foot, BlockPos at) {
        Fills body = at(foot, at);
        if (body == null) {
            return shape(foot, at);
        }
        long cells = body.solid(foot);
        for (Map.Entry<Part, Fill> e : body.parts().entrySet()) {
            cells |= e.getKey().owner().equals(foot) || e.getValue().claimed() == 0 || !owned(at, e.getKey()) ? 0 : e.getValue().claimed();
        }
        return Fill.shape(cells);
    }
}
