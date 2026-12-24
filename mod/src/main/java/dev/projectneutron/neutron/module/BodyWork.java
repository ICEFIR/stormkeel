package dev.projectneutron.neutron.module;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import dev.projectneutron.neutron.life.Full;
import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.LimitedMap;
import dev.projectneutron.neutron.life.PerLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.jetbrains.annotations.Nullable;

/**
 * How many spaces the modules of a level may change in one tick, all together, so that no size and no number of modules makes the game
 * stutter. Counted, not timed: what happens in which tick must not depend on the machine. Who asks in one tick is served in the next,
 * those first who have waited longest.
 *
 * <p>What a click must do at once, because the next click has to see it, is taken off the ticks after it, but never off the shares of
 * the wings that move and of the bodies that nobody owns any more. If clicks owe too much, the next one has to wait.
 */
public final class BodyWork {
    static final int A_TICK = 64;
    /** Of these, always there for modules that move, and as many for bodies that nobody owns any more. */
    static final int SHARE = A_TICK / 4;
    /** What clicks may owe before the next has to wait: about four large wings. */
    static final int MOST_OWED = 2048;
    private static final int LOOKS = 512;   // a tick, at spaces that may well be right
    static final int LATER = 40;            // ticks until a body is looked at that was just placed, copied or loaded

    /** Far more than are ever built. A module that finds no place asks again in the next tick. */
    private static final int MOST_ASK = 1 << 16;
    /** A body that finds no place in the line is looked at when its chunk is loaded again. */
    private static final int MOST_LOOKS = 1 << 18;

    private static final PerLevel<BodyWork> LEVELS = new PerLevel<>(BodyWork::new);

    /** @param since when it first asked or was last served; @param last the tick in which it asked last */
    private record Ask(BlockPos foot, int spaces, boolean moving, long since, long last) {}

    private long tick = Long.MIN_VALUE;
    private final LimitedMap<BlockPos, Ask> asked;
    private Map<BlockPos, Integer> granted = Map.of();
    private final LimitedMap<BlockPos, BlockPos> soon;    // each space once, in the order in which they came
    private final LimitedMap<BlockPos, Long> later;       // when it is due, those due first in front
    private int left;
    private int debt;

    BodyWork(Lifetime life) {
        asked = new LimitedMap<>(life, MOST_ASK, Full.refuseNew());
        soon = new LimitedMap<>(life, MOST_LOOKS, Full.refuseNew());
        later = new LimitedMap<>(life, MOST_LOOKS, Full.refuseNew());
    }

    static BodyWork of(ServerLevel level) {
        return LEVELS.get(level);
    }

    public static void onLevelTick(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel level) {
            of(level).look(new LevelSite(level));
        }
    }

    /** Asks for so many spaces, and says how many may be done now of those asked for in the last tick. `moving`: not only being built. */
    int turn(long now, BlockPos foot, int spaces, boolean moving) {
        begin(now);
        if (spaces > 0) {
            Ask before = asked.get(foot);
            asked.put(foot, new Ask(foot, spaces, moving, before == null ? now : before.since, now));
        }
        return granted.getOrDefault(foot, 0);
    }

    /** Something had to be done at once. */
    void charge(int spaces) {
        debt += spaces;
    }

    /** Whether the next click has to wait. */
    boolean busy() {
        return debt >= MOST_OWED;
    }

    /** Its owner is gone. */
    void lookSoon(BlockPos space) {
        soon.put(space, space);
    }

    /** Once, however often it is asked for: a body that comes and goes with its chunk must not be looked at more and more. */
    void lookLater(BlockPos space, long now) {
        soon.remove(space); // it has just come, and its owner may need as long
        later.remove(space); // to the end of the line, as it is due last
        later.put(space, now + LATER);
    }

    private void begin(long now) {
        if (now == tick) {
            return;
        }
        asked.removeIf(ask -> ask.last != tick);
        List<Ask> order = asked.view().values().stream().sorted(Comparator.comparingLong(Ask::since)).toList();
        Map<BlockPos, Integer> next = new HashMap<>();
        int paid = Math.min(debt, A_TICK - 2 * SHARE);
        debt -= paid;
        left = A_TICK - paid;
        int free = now == tick + 1 ? left - (due(now) != null ? SHARE : Math.min(SHARE, soon.size())) : 0;   // what was asked longer ago no longer counts
        int first = Math.min(free, SHARE);
        for (boolean onlyMoving : new boolean[] {true, false}) {
            int pool = onlyMoving ? first : free;
            for (Ask ask : order) {
                int part = onlyMoving && !ask.moving() ? 0 : Math.min(pool, ask.spaces() - next.getOrDefault(ask.foot, 0));
                if (part > 0) {
                    next.merge(ask.foot, part, Integer::sum);
                    asked.put(ask.foot, new Ask(ask.foot, ask.spaces, ask.moving, now, ask.last));
                    pool -= part;
                    free -= part;
                    left -= part;
                }
            }
        }
        granted = next;
        tick = now;
    }

    /** Looks after bodies, once a tick, when the modules have had their turn. */
    void look(Site site) {
        long now = site.time();
        begin(now);
        // Both lines take turns, so neither waits for ever behind the other, however long that is and however many keep coming.
        for (int i = 0; i < LOOKS && left > 0; i++) {
            BlockPos due = due(now), space = due != null && (i % 2 == 0 || soon.size() == 0) ? due : first(soon);
            if (space == null) {
                break;
            }
            (space == due ? later : soon).remove(space);
            switch (site.check(space)) {
                case CHANGED -> {
                    left--;
                    lookLater(space, now);
                }
                case UNSURE -> lookLater(space, now);
                case RIGHT -> {}
            }
        }
    }

    private @Nullable BlockPos due(long now) {
        BlockPos next = first(later);
        return next != null && later.get(next) <= now ? next : null;
    }

    private static @Nullable BlockPos first(LimitedMap<BlockPos, ?> of) {
        return of.size() == 0 ? null : of.view().keySet().iterator().next();
    }
}
