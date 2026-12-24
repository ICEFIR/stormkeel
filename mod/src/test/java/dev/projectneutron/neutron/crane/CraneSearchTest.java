package dev.projectneutron.neutron.crane;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.crane.CraneFetch.Goal;
import dev.projectneutron.neutron.crane.CraneShells.Shell;
import dev.projectneutron.neutron.crane.CraneTrip.Hang;
import dev.projectneutron.neutron.crane.CraneTrip.Pose;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * Whole trips by chance: cranes of one to four grabs, any start, loaded or not, decks with shells, things, hatches and masts, things on the goals
 * and on the rails, and wrong orders. A slow checker that shares nothing with the planner walks each trip in small steps against the shape of
 * everything that lies or stands there, and tries every possibility to see whether more could have been fetched.
 */
class CraneSearchTest {
    private static final int LONG = 60, WIDE = 28;
    private static final double SHELL_LONG = 2.5, SHELL_ROUND = 1, STEP = .5, EPS = 1e-6;

    /** What the search met, so that nobody believes in one that never came to the hard cases. */
    static final class Count {
        final Map<String, Integer> all = new TreeMap<>();

        void add(String what, boolean met) {
            all.merge(what, met ? 1 : 0, Integer::sum);
        }
    }

    private record Case(CraneShape shape, double[][] columns, CraneShells shells, Pose from, Set<Integer> holding, Goal goal, boolean wrong) {}

    @Test
    void aFewHundredTrips() {
        Count count = search(1, 400);
        for (String what : List.of("fetched", "wrong orders", "started loaded", "more than one stop", "a goal was covered", "way closed", "not all grabs filled",
            "came home over shells", "takes carried out", "takes refused", "ways carried out", "ways refused")) {
            assertTrue(count.all.getOrDefault(what, 0) >= 15, what + " came too seldom: " + count.all);
        }
    }

    /** Throws at the first trip that is wrong, and names the number with which it comes again. */
    static Count search(long first, int trips) {
        Count count = new Count();
        for (long seed = first; seed < first + trips; seed++) {
            try {
                Random chance = new Random(seed * 7919);
                Case c = make(chance);
                one(c, count);
                if (!c.wrong) {
                    for (int i = 0; i < 4; i++) {
                        order(c, chance, count);
                    }
                }
            } catch (RuntimeException | AssertionError wrong) {
                throw new AssertionError("trip " + seed + ": " + wrong, wrong);
            }
        }
        return count;
    }

    // ---------- the cases

    private static Case make(Random chance) {
        int grabs = 1 + chance.nextInt(4);
        double apart = grabs == 4 ? 7 : 7 + chance.nextInt(3), side = 15 + chance.nextInt(2);
        double rail = chance.nextInt(3) == 0 ? 1 : 0;
        CraneShape shape = new CraneShape(grabs, 8, 50, side, apart, 26, -9, 27, 19, 23, 3, 2, 3, 3, .3, .25, .4, 12, 13, rail);
        double[][] columns = new double[LONG][2 * WIDE];
        for (int leg : new int[] {-23, 19}) {
            block(columns, 0, leg, LONG, rail);
        }
        for (int i = chance.nextInt(7); i > 0; i--) {
            block(columns, 5 + chance.nextInt(48), -17 + chance.nextInt(34), 1 + chance.nextInt(4), .5 * (1 + chance.nextInt(chance.nextInt(3) == 0 ? 46 : 12)));
        }
        if (chance.nextInt(2) == 0) {
            int x = 14 + chance.nextInt(28);
            for (int i = x; i < x + 8; i++) {
                Arrays.fill(columns[i], WIDE - 14, WIDE + 14, -9);
            }
        }
        if (chance.nextInt(4) == 0) {
            block(columns, 5 + chance.nextInt(48), -17 + chance.nextInt(34), 1, 23.5 + chance.nextInt(5));                       // a mast
        }
        if (chance.nextInt(12) == 0) {
            block(columns, 5 + chance.nextInt(48), chance.nextInt(2) == 0 ? 20 : -22, 1, rail + 1);                                  // on a rail
        }
        Map<Integer, Double> goals = new TreeMap<>();
        double goalX = chance.nextInt(3) == 0 ? 8 + chance.nextInt(43) : 8, goalZ = chance.nextInt(3) == 0 ? 3 + chance.nextInt(15) : 17;
        double[] ys = places(chance, grabs, apart, side);
        for (int g = 0; g < grabs; g++) {
            if (chance.nextInt(5) != 0) {
                goals.put(g, ys[g]);
                if (chance.nextInt(6) == 0) {
                    block(columns, (int) goalX - 2 + chance.nextInt(4), (int) ys[g] - 2 + chance.nextInt(4), 1, goalZ - 3 + .5 * chance.nextInt(6));
                }
            }
        }
        CraneShells shells = new CraneShells(SHELL_LONG, SHELL_ROUND);
        double row = 8 + chance.nextInt(43);
        for (int i = chance.nextInt(9); i > 0; i--) {
            double x = chance.nextInt(2) == 0 ? row : 8 + chance.nextInt(43), y = -16 + chance.nextInt(33) + (chance.nextInt(4) == 0 ? .1 * chance.nextInt(10) : 0);
            double under = highest(columns, List.of(), x - SHELL_LONG, x + SHELL_LONG, y - SHELL_ROUND, y + SHELL_ROUND);
            if (under < 20) {
                shells.put(chance.nextInt(6) == 0 ? "powder" : "iron", x, y, under + (chance.nextInt(4) == 0 ? 1.5 : 2));
            }
        }
        // a start that touches nothing, somewhere on the way or parked; the grabs that hold something are shut
        Set<Integer> holding = new HashSet<>();
        double x = chance.nextInt(6) == 0 ? row : 8 + chance.nextInt(43);
        double[] now = places(chance, grabs, apart, side);
        List<Hang> hangs = new ArrayList<>();
        for (int g = 0; g < grabs; g++) {
            double least = highest(columns, shells.all(), x - 3, x + 3, now[g] - 3, now[g] + 3) + 2;
            boolean loaded = goals.containsKey(g) && chance.nextInt(4) == 0;
            if (loaded) {
                holding.add(g);
            }
            hangs.add(new Hang(now[g], least >= 26 || chance.nextInt(3) == 0 ? 26 : least + chance.nextDouble() * (26 - least), loaded || !goals.containsKey(g)
                && chance.nextInt(3) == 0 ? 1 : 0));
        }
        boolean wrong = chance.nextInt(10) == 0;
        if (wrong) {
            switch (chance.nextInt(7)) {
                case 0 -> goals.put(-1, 0.0);
                case 1 -> goals.put(grabs, 0.0);
                case 2 -> goalX = Double.NaN;
                case 3 -> goals.put(0, side + 1);
                case 4 -> x = 51 + chance.nextInt(5);
                case 5 -> hangs.set(0, new Hang(now[0], Double.POSITIVE_INFINITY, 0));
                default -> {
                    goals.put(0, places(chance, grabs, apart, side)[0]);                          // half shut, and shall take something
                    holding.remove(0);
                    goals.entrySet().removeIf(goal -> goal.getKey() > 0);
                    holding.clear();
                    hangs.set(0, new Hang(now[0], hangs.get(0).z(), .5));
                }
            }
        }
        return new Case(shape, columns, shells, new Pose(x, hangs), holding, new Goal(goalX, goalZ, goals, false), wrong);
    }

    private static double[] places(Random chance, int grabs, double apart, double side) {
        double[] ys = new double[grabs];
        double left = 2 * side - (grabs - 1) * apart, y = -side;
        for (int g = 0; g < grabs; g++) {
            double more = Math.floor(chance.nextDouble() * (left + 1));
            left -= more;
            y += more;
            ys[g] = y;
            y += apart;
        }
        return ys;
    }

    private static void block(double[][] columns, int x, int y, int size, double top) {
        for (int i = Math.max(0, x); i < Math.min(LONG, x + size); i++) {
            for (int j = Math.max(-WIDE, y); j < Math.min(WIDE, y + size); j++) {
                columns[i][j + WIDE] = top;
            }
        }
    }

    private static CraneField field(Case c) {
        CraneField field = new CraneField(0, -WIDE, LONG, WIDE);
        for (int x = 0; x < LONG; x++) {
            for (int y = -WIDE; y < WIDE; y++) {
                field.set(x, y, c.columns[x][y + WIDE]);
            }
        }
        return field;
    }

    // ---------- one of them

    private static void one(Case c, Count count) {
        CraneField field = field(c);
        CraneFetch fetch;
        try {
            fetch = plan(c, field);
        } catch (IllegalArgumentException refused) {
            check(c.wrong, "refused a right order: " + refused);
            count.add("wrong orders", true);
            return;
        }
        check(!c.wrong, "took a wrong order");
        int most = most(c, count);
        check((most < 0) == (fetch == null), "every possibility gives " + most + ", the planner " + fetch);
        if (fetch == null) {
            return;
        }
        check(fetch.took().size() == most, "fetches " + fetch.took() + ", but there is a way to fetch " + most);
        fetch.took().values().forEach(id -> check(c.shells.get(id).kind().equals("iron"), "fetches another kind"));
        boolean[] full = new boolean[c.shape.grabs()];
        c.holding.forEach(grab -> full[grab] = true);
        Pose end = walk(c, fetch.trip(), fetch.took(), Set.of(), full, count);
        for (int g = 0; g < c.shape.grabs(); g++) {
            boolean loaded = c.holding.contains(g) || fetch.took().containsKey(g);
            Hang at = end.grabs().get(g);
            check(full[g] == loaded && (!loaded || end.x() == c.goal.x() && at.y() == c.goal.y().get(g) && at.z() == c.goal.z() && at.shut() == 1), "grab " + g + " ends at " + at);
        }
        count.add("fetched", most > 0);
        count.add("started loaded", !c.holding.isEmpty());
        count.add("more than one stop", fetch.trip().stops().size() > 2);
        count.add("not all grabs filled", most + c.holding.size() < c.goal.y().size());
    }

    private static CraneFetch plan(Case c, CraneField field) {
        return CraneFetch.plan(new CraneDeck(c.shape, field, c.shells), c.from, c.holding, c.goal, shell -> shell.kind().equals("iron"));
    }

    /** One order as somebody at the levers gives it, right or wrong. The checker says beforehand whether it can be carried out. */
    private static void order(Case c, Random chance, Count count) {
        CraneDeck deck = new CraneDeck(c.shape, field(c), c.shells);
        List<Integer> ids = c.shells.all().stream().map(Shell::id).toList();
        Set<Integer> gone = new HashSet<>();
        ids.stream().filter(id -> chance.nextInt(6) == 0).forEach(gone::add);
        if (chance.nextInt(2) == 0) {
            Map<Integer, Integer> take = new TreeMap<>();
            Shell first = ids.isEmpty() ? null : c.shells.get(ids.get(chance.nextInt(ids.size())));
            for (int g = 0; g < c.shape.grabs(); g++) {
                int grab = g;
                List<Shell> line = first == null ? List.of() : c.shells.all().stream().filter(s -> s.x() == first.x() && reaches(c, grab, s.y())).toList();
                if (chance.nextInt(8) == 0) {
                    take.put(g, chance.nextInt(12));                                    // any number, perhaps of no shell at all
                } else if (!line.isEmpty() && chance.nextInt(2) == 0) {
                    take.put(g, line.get(chance.nextInt(line.size())).id());
                }
            }
            if (chance.nextInt(12) == 0) {
                take.put(chance.nextInt(2) == 0 ? -1 : c.shape.grabs(), 1);
            }
            Map<Integer, Double> ys = new TreeMap<>();
            boolean right = !take.isEmpty(), shut = false;
            double x = Double.NaN;
            for (Map.Entry<Integer, Integer> one : take.entrySet()) {
                Shell s = gone.contains(one.getValue()) ? null : c.shells.get(one.getValue());
                right &= s != null && (Double.isNaN(x) || x == s.x()) && reaches(c, one.getKey(), s.y()) && s.x() >= 8 && s.x() <= 50 && s.z() <= 26
                    && highest(c.columns, left(c, gone, s.id()), s.x() - 3, s.x() + 3, s.y() - 3, s.y() + 3) <= s.z() - 2 + EPS;
                if (right) {
                    x = s.x();
                    ys.put(one.getKey(), s.y());
                    shut |= c.from.grabs().get(one.getKey()).shut() != 0;
                }
            }
            right = right && together(c, ys) && rolls(c, c.from.x(), x);
            CranePlanner.Found found;
            try {
                found = CranePlanner.take(deck, gone, c.from, take);
            } catch (IllegalArgumentException refused) {
                check(shut, "refused " + take + ": " + refused);
                count.add("takes refused", true);
                return;
            }
            check(!shut || !right, "a shut grab shall take something: " + take);
            count.add("takes " + end(c, found, right, take, gone, "take " + take, count), true);
        } else {
            Map<Integer, CranePlanner.Place> go = new TreeMap<>();
            Map<Integer, Double> ys = new TreeMap<>();
            double x = chance.nextInt(15) == 0 ? 51 : 8 + chance.nextInt(43);
            boolean right = true;
            for (int g = 0; g < c.shape.grabs(); g++) {
                if (chance.nextInt(2) == 0) {
                    double y = Math.max(-15, Math.min(15, Math.round(c.from.grabs().get(g).y()) - 4 + chance.nextInt(9))), z = 2 + .5 * chance.nextInt(34);
                    go.put(g, new CranePlanner.Place(y, z, chance.nextInt(2) == 0));
                    ys.put(g, y);
                    right &= reaches(c, g, y) && highest(c.columns, left(c, gone, 0), x - 3, x + 3, y - 3, y + 3) <= z - 2 + EPS;
                }
            }
            right = right && x <= 50 && together(c, ys) && rolls(c, c.from.x(), x);
            count.add("ways " + end(c, CranePlanner.go(deck, gone, c.from, x, go), right, Map.of(), gone, "go to " + x + " " + go, count), true);
        }
    }

    private static String end(Case c, CranePlanner.Found found, boolean right, Map<Integer, Integer> take, Set<Integer> gone, String order, Count count) {
        check(right == (found.stop() != null), order + " can" + (right ? "" : "not") + " be carried out, the planner says " + found);
        if (!right) {
            return "refused";
        }
        boolean[] full = new boolean[c.shape.grabs()];
        for (int g = 0; g < full.length; g++) {
            full[g] = c.from.grabs().get(g).shut() != 0;
        }
        Pose end = walk(c, new CraneTrip(c.shape, c.from, List.of(found.stop())), take, gone, full, count);
        for (Map.Entry<Integer, Integer> one : take.entrySet()) {
            Shell s = c.shells.get(one.getValue());
            Hang at = end.grabs().get(one.getKey());
            check(end.x() == s.x() && at.y() == s.y() && at.z() == s.z() && at.shut() == 1, order + " ends at " + end);
        }
        return "carried out";
    }

    private static List<Shell> left(Case c, Set<Integer> gone, int but) {
        return c.shells.all().stream().filter(s -> !gone.contains(s.id()) && s.id() != but).toList();
    }

    private static boolean reaches(Case c, int grab, double y) {
        return grab >= 0 && grab < c.shape.grabs() && y + c.shape.side() >= grab * c.shape.apart() - EPS && c.shape.side() - y >= (c.shape.grabs() - 1 - grab) * c.shape.apart() - EPS;
    }

    /** Whether there is room for these grabs, and for the others between them. */
    private static boolean together(Case c, Map<Integer, Double> ys) {

            return ys.entrySet().stream().allMatch(a -> ys.entrySet().stream().allMatch(b -> b.getKey() <= a.getKey() || b.getValue() - a.getValue() >= (b.getKey() - a.getKey()) * c.shape.apart() - EPS));
    }

    // ---------- the slow checker

    private static void check(boolean right, String wrong) {
        if (!right) {
            throw new AssertionError(wrong);
        }
    }

    private static boolean meet(double a0, double a1, double b0, double b1) {
        return a1 > b0 + EPS && b1 > a0 + EPS;
    }

    private static double highest(double[][] columns, Collection<Shell> shells, double x0, double x1, double y0, double y1) {
        return highest(columns, shells, SHELL_LONG, SHELL_ROUND, x0, x1, y0, y1);
    }

    static double highest(double[][] columns, Collection<Shell> shells, double longHalf, double roundHalf, double x0, double x1, double y0, double y1) {
        double top = -1000;
        for (int x = 0; x < LONG; x++) {
            for (int y = -WIDE; y < WIDE; y++) {
                if (meet(x, x + 1, x0, x1) && meet(y, y + 1, y0, y1)) {
                    top = Math.max(top, columns[x][y + WIDE]);
                }
            }
        }
        for (Shell s : shells) {
            if (meet(s.x() - longHalf, s.x() + longHalf, x0, x1) && meet(s.y() - roundHalf, s.y() + roundHalf, y0, y1)) {
                top = Math.max(top, s.z() + roundHalf);
            }
        }
        return top;
    }

    /** From the first pose to the last, in small steps, against everything. */
    private static Pose walk(Case c, CraneTrip trip, Map<Integer, Integer> took, Set<Integer> gone, boolean[] full, Count count) {
        List<Shell> lying = new ArrayList<>(c.shells.all().stream().filter(s -> !gone.contains(s.id())).toList());
        Pose before = trip.at(0);
        check(before.equals(c.from), "begins elsewhere: " + before);
        boolean over = false;
        for (double tick = 0; tick <= trip.length() + 1; tick += STEP) {
            Pose now = trip.at(tick);
            check(Math.abs(now.x() - before.x()) <= STEP * c.shape.roll() + EPS, "the portal jumps at " + tick);
            for (int g = 0; g < c.shape.grabs(); g++) {
                Hang a = before.grabs().get(g), b = now.grabs().get(g);
                String who = "grab " + g + " at tick " + tick + ", x " + now.x() + ", " + b;
                check(Math.abs(a.y() - b.y()) <= STEP * c.shape.glide() + EPS && Math.abs(a.z() - b.z()) <= STEP * c.shape.lift() + EPS, who + " jumps");
                check(a.shut() == b.shut() || now.x() == before.x() && a.y() == b.y() && a.z() == b.z(), who + " moves its jaws on the way");
                check(Math.abs(b.y()) <= c.shape.side() + EPS && b.z() <= c.shape.high() + EPS && (g == 0
                    || b.y() - now.grabs().get(g - 1).y() >= c.shape.apart() - EPS), who + " leaves its place");
                Integer mine = full[g] ? null : took.get(g);
                List<Shell> inTheWay = lying.stream().filter(s -> mine == null || s.id() != mine || s.x() != now.x() || s.y() != b.y()).toList();     // its own only from right above
                double top = highest(c.columns, inTheWay, now.x() - 3, now.x() + 3, b.y() - 3, b.y() + 3);
                check(top <= b.z() - 2 + EPS, who + " touches something " + top + " high");
                over |= full[g] && highest(new double[LONG][2 * WIDE], lying, now.x() - 3, now.x() + 3, b.y() - 3, b.y() + 3) > 0;
                if (!full[g] && a.shut() == 0 && b.shut() > 0) {
                    Shell shell = lying.stream().filter(s -> mine != null && s.id() == mine).findFirst().orElseThrow(() -> new AssertionError(who + " takes what is not there"));
                    check(shell.x() == now.x() && shell.y() == b.y() && shell.z() == b.z(), who + " takes " + shell);
                    lying.remove(shell);
                    full[g] = true;
                }
            }
            if (now.x() != before.x()) {
                for (int side = -1; side <= 1; side += 2) {
                    check(highest(c.columns, lying, now.x() - 3, now.x() + 3, side > 0 ? 19 : -23, side > 0 ? 23 : -19) <= c.shape.rail() + EPS, "a leg touches something at x " + now.x());
                }
                check(highest(c.columns, lying, now.x() - 3, now.x() + 3, -23, 23) <= 27 + EPS, "the beam touches something at x " + now.x());
            }
            before = now;
        }
        count.add("came home over shells", over);
        return before;
    }

    /** How many shells can be fetched, by trying all ways to share them out; -1 if there is nothing to bring or what is held cannot be brought. */
    private static int most(Case c, Count count) {
        boolean closed = !rolls(c, c.from.x(), c.goal.x());
        count.add("way closed", closed);
        List<List<Integer>> can = new ArrayList<>();
        for (Map.Entry<Integer, Double> goal : c.goal.y().entrySet()) {
            boolean covered = highest(c.columns, c.shells.all(), c.goal.x() - 3, c.goal.x() + 3, goal.getValue() - 3, goal.getValue() + 3) > c.goal.z() - 2 + EPS;
            count.add("a goal was covered", covered);
            if (c.holding.contains(goal.getKey())) {
                if (covered || closed) {
                    return -1;
                }
                continue;
            }
            List<Integer> mine = new ArrayList<>();
            for (Shell s : covered || closed ? List.<Shell>of() : c.shells.all()) {
                boolean reach = s.x() >= 8 && s.x() <= 50 && reaches(c, goal.getKey(), s.y()) && s.z() <= 26;
                List<Shell> others = c.shells.all().stream().filter(o -> o != s).toList();
                if (reach && s.kind().equals("iron") && highest(c.columns, others, s.x() - 3, s.x() + 3, s.y() - 3, s.y() + 3) <= s.z() - 2 + EPS && rolls(c, c.from.x(), s.x())) {
                    mine.add(s.id());
                }
            }
            can.add(mine);
        }
        int most = share(can, 0, new HashSet<>());
        return most == 0 && c.holding.isEmpty() ? -1 : most;
    }

    private static int share(List<List<Integer>> can, int grab, Set<Integer> given) {
        if (grab == can.size()) {
            return 0;
        }
        int most = share(can, grab + 1, given);
        for (int shell : can.get(grab)) {
            if (given.add(shell)) {
                most = Math.max(most, 1 + share(can, grab + 1, given));
                given.remove(shell);
            }
        }
        return most;
    }

    /** Step by step: nothing on the rails, and nothing between them that no grab can pass over. */
    private static boolean rolls(Case c, double from, double to) {
        double way = Math.abs(to - from);
        for (double gone = 0; ; gone = Math.min(way, gone + STEP)) {
            double x = from + Math.signum(to - from) * gone;
            if (highest(c.columns, c.shells.all(), x - 3, x + 3, -c.shape.side() - 3, c.shape.side() + 3) > 26 - 2 - 1 || way > 0
                && (highest(c.columns, c.shells.all(), x - 3, x + 3, -23, -19) > c.shape.rail()
                || highest(c.columns, c.shells.all(), x - 3, x + 3, 19, 23) > c.shape.rail() || highest(c.columns, c.shells.all(), x - 3, x + 3, -23, 23) > 27)) {
                return false;
            }
            if (gone == way) {
                return true;
            }
        }
    }
}
