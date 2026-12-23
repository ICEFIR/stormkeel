package dev.projectneutron.neutron.module;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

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

    private static final Map<ServerLevel, BodyWork> LEVELS = new WeakHashMap<>();

    private record Ask(int spaces, boolean moving) {}

    private record Look(BlockPos at, long when) {}

    private long tick = Long.MIN_VALUE;
    private Map<BlockPos, Ask> asked = new LinkedHashMap<>();
    private Map<BlockPos, Integer> granted = Map.of();
    private final Map<BlockPos, Long> waiting = new HashMap<>();   // since when: they first asked, or were served last
    private final Queue<BlockPos> soon = new ArrayDeque<>();
    private final Queue<Look> later = new ArrayDeque<>();
    private int left;
    private int debt;

    static BodyWork of(ServerLevel level) {
        return LEVELS.computeIfAbsent(level, k -> new BodyWork());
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
            asked.put(foot, new Ask(spaces, moving));
            waiting.putIfAbsent(foot, now);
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
        soon.add(space);
    }

    void lookLater(BlockPos space, long now) {
        later.add(new Look(space, now + LATER));
    }

    private void begin(long now) {
        if (now == tick) {
            return;
        }
        List<BlockPos> order = asked.keySet().stream().sorted(Comparator.comparing(waiting::get)).toList();
        Map<BlockPos, Integer> next = new HashMap<>();
        int paid = Math.min(debt, A_TICK - 2 * SHARE);
        debt -= paid;
        left = A_TICK - paid;
        int free = now == tick + 1 ? left - Math.min(SHARE, soon.size()) : 0;   // what was asked longer ago no longer counts
        int first = Math.min(free, SHARE);
        for (boolean onlyMoving : new boolean[] {true, false}) {
            int pool = onlyMoving ? first : free;
            for (BlockPos foot : order) {
                Ask ask = asked.get(foot);
                int part = onlyMoving && !ask.moving() ? 0 : Math.min(pool, ask.spaces() - next.getOrDefault(foot, 0));
                if (part > 0) {
                    next.merge(foot, part, Integer::sum);
                    waiting.put(foot, now);
                    pool -= part;
                    free -= part;
                    left -= part;
                }
            }
        }
        waiting.keySet().retainAll(asked.keySet());
        granted = next;
        asked = new LinkedHashMap<>();
        tick = now;
    }

    /** Looks after bodies, once a tick, when the modules have had their turn. */
    void look(Site site) {
        long now = site.time();
        begin(now);
        while (!later.isEmpty() && later.peek().when() <= now) {
            soon.add(later.poll().at());
        }
        for (int i = 0; i < LOOKS && left > 0 && !soon.isEmpty(); i++) {
            BlockPos space = soon.poll();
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
}
