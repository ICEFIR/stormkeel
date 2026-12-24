package dev.projectneutron.neutron.module;

import static dev.projectneutron.neutron.module.WingShape.DRUM;
import static dev.projectneutron.neutron.module.WingShape.LOWER;
import static dev.projectneutron.neutron.module.WingShape.UPPER;

import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.module.WingBody.Space;
import dev.projectneutron.neutron.module.WingShape.Pose;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

/**
 * Holds what has grown on a foot and moves it. The foot is the innermost space of a drum that stands out from the side of a hull. A
 * blade may hinge on the drum's upper edge, another on its lower one, and both move together. Rows are kept by their place: counted
 * up for the upper blade, down for the lower.
 *
 * <p>To move, the wing first claims every space it will need at the end, all or none. Then it takes its breath and lets go of the old
 * ones, but keeps them free in case it has to come back. It travels without a body, and turns the claimed spaces solid where it stops.
 * So nothing is ever carried along, and whoever is in the way makes it wait. If it is turned back on the way, it stands still until it
 * has claimed the other end. A client only plays what it has been told: the breath, and the way once the server has set out.
 */
public final class Wing {
    /** Who carries the wing: its block entity. */
    interface Keeper {
        /** It must be saved again. */
        void changed();

        /** Clients must hear of it. */
        void tell();

        void drop(BlockState part);
    }

    public static final int MOST_ROWS = 8, FEWEST_ROWS = 3;
    /** What the Fiorwing does: a shield over its flank, cooling, or bursts of heat. Only one at a time. */
    public enum Mode { WARD, VENT, FLAK }

    /** In WAIT it stands still on its way until the spaces are as they must be. Only then clients hear that it travels. */
    private enum Phase { REST, CLAIM, BREATH, WAIT, TRAVEL }

    private static final double PLAY = 0.03;   // so far parts may press into one another where they meet
    private static final double AHEAD = 0.04;  // how much of its way a blade looks ahead before it gives up its body
    private static final int AGAIN = 4;        // ticks between two tries at something that is in the way
    private static final int PATIENCE = 3;     // clear looks in a row before a wing that had to wait goes on
    private static final int HOLD = 20;        // ticks a wing holds its breath for somebody who got on

    /** Why something cannot be done, and what is in the way, from the foot, if that is the reason. */
    public record Refusal(Component why, @Nullable BlockPos where) {}

    private final BlockPos foot;
    private final Keeper keeper;
    private Site site;
    private Direction out;
    private Lie lie;

    private final Grown grown = new Grown();
    private Pose pose = Pose.NEW;
    private Mode mode = Mode.WARD;
    private Phase phase = Phase.REST;
    private @Nullable Pose next;  // what the wrench asks for, while its spaces are claimed
    private double from;          // how far open at rest, or where the movement began: 0 shut, 1 open
    private double goal;
    private int went;             // ticks since the movement began
    private boolean waiting;
    private @Nullable BlockPos stuck;   // what is in the way, from the foot

    private final WingBody body;
    private boolean known;        // what should stand has been worked out since it was made or loaded
    private boolean looked;       // and compared with the world
    private @Nullable Boolean powered;
    private int clear;
    private int held;
    private boolean landing;      // it has just come to rest and is not solid yet
    private boolean calm;         // on a client: what the server said last
    private int heard;            // how often it was loaded, on a client from what the server sends
    private int told = -1;        // what clients know of whether it can be changed

    Wing(BlockPos foot, Direction out, Lie lie, Keeper keeper) {
        this.foot = foot;
        this.keeper = keeper;
        this.out = out;
        this.lie = lie;
        body = new WingBody(foot);
    }

    void enter(Site site) {
        this.site = site;
    }

    /** The foot was turned where it stands. */
    void face(Direction out, Lie lie) {
        this.out = out;
        this.lie = lie;
        known = looked = false;
    }

    // --- State ----------------------------------------------------------------------------------------

    public int rows(boolean lower) {
        return (int) grown.blocks().entrySet().stream().filter(e -> e.getKey().getY() < 0 == lower && e.getValue().is(NeutronBlocks.FIORWING_ROW.get())).count();
    }

    public boolean tip(boolean lower) {
        return grown.blocks().entrySet().stream().anyMatch(e -> e.getKey().getY() < 0 == lower && e.getValue().is(NeutronBlocks.FIORWING_TIP.get()));
    }

    /** Whether it can move: there is a blade, and none without a tip. */
    public boolean finished() {
        return (tip(false) || tip(true)) && (tip(false) || rows(false) == 0) && (tip(true) || rows(true) == 0);
    }

    public Pose pose() {
        return pose;
    }

    public Direction out() {
        return out;
    }

    public boolean moving() {
        return phase != Phase.REST;
    }

    /** Whether it keeps a shield up: it is finished, does nothing else, and is shut or about to open. */
    public boolean wards() {
        return mode == Mode.WARD && from == 0 && (phase == Phase.REST || phase == Phase.CLAIM) && finished();
    }

    /** Whether it is at rest and all its body has been found where it should be. */
    public boolean settled() {
        return phase == Phase.REST && looked && body.done();
    }

    /** Whether it is at rest and only waits for something in the way of its body, if at all. A client knows it from the server. */
    boolean calm() {
        return phase == Phase.REST && (site.looksOnly() ? calm : looked && !body.changing());
    }

    public @Nullable BlockPos stuck() {
        return stuck;
    }

    /** How far open now: 0 shut, 1 open, for a moment a little more. */
    public double opened(float partial) {
        Swing swing = new Swing(from, goal);
        return switch (phase) {
            case REST, CLAIM -> from;
            case WAIT -> swing.at(went);
            case BREATH -> swing.at(Math.min(went + partial, Swing.BREATH));
            case TRAVEL -> swing.at(Math.min(went + partial, swing.ticks()));
        };
    }

    // --- What should stand ----------------------------------------------------------------------------

    Map<Space, Fill> fills(Pose pose, double opened) {
        return WingShape.fills(foot, out, pose, grown.blocks().keySet(), opened);
    }

    /** All it fills when it rests as it is. */
    Map<Space, Fill> shape() {
        return fills(pose, from);
    }

    /** What stands now, and what is needed for another pose kept free. */
    private Map<Space, Fill> claiming(Map<Space, Fill> then) {
        Map<Space, Fill> all = new HashMap<>(fills(pose, from));
        then.forEach((space, fill) -> all.merge(space, fill.claim(), Fill::claiming));
        return all;
    }

    /** On the way only the drum is solid. In the breath the old places are kept free as well. */
    private Map<Space, Fill> travelling(boolean mayComeBack) {
        Map<Space, Fill> all = fills(pose, goal);
        if (mayComeBack) {
            fills(pose, from).forEach((space, fill) -> all.merge(space, fill, (a, b) -> Fill.of(a.solid() | b.solid())));
        }
        all.replaceAll((space, fill) -> space.part() == DRUM ? fill : fill.claim());
        return all;
    }

    private Map<Space, Fill> wants() {
        return switch (phase) {
            case REST -> shape();
            case CLAIM -> claiming(next == null ? fills(pose, goal) : fills(next, from));
            case BREATH -> travelling(true);
            case WAIT, TRAVEL -> travelling(false);
        };
    }

    /** Works out anew what should stand. */
    private void aim() {
        aim(false);
    }

    private void aim(boolean broken) {
        known = looked = true;
        body.want(wants(), broken);
        body.look(site);
    }

    /** After loading, what it wants follows from how it stands. */
    private WingBody body() {
        if (!known) {
            known = true;
            body.want(wants(), false);
        }
        return body;
    }

    boolean owns(BlockPos space, int part) {
        return body().owns(space, part);
    }

    // --- What is in the way ---------------------------------------------------------------------------

    private static @Nullable BlockPos obstacle(Site site, BlockPos foot, List<Turned> boxes, List<AABB> creatures, Map<BlockPos, List<Turned>> known) {
        for (Turned box : boxes) {
            for (AABB creature : creatures) {
                if (box.cuts(Turned.upright(creature), PLAY)) {
                    return BlockPos.containing(creature.getCenter()).subtract(foot);
                }
            }
            AABB around = box.around().deflate(PLAY);
            for (BlockPos at : BlockPos.betweenClosed(BlockPos.containing(around.getMinPosition()), BlockPos.containing(around.getMaxPosition()))) {
                List<Turned> solids = known.get(at);
                if (solids == null) {
                    BlockPos kept = at.immutable();
                    solids = (kept.equals(foot) ? Shapes.empty() : site.inTheWay(foot, kept)).toAabbs().stream().map(b -> Turned.upright(b.move(kept))).toList();
                    known.put(kept, solids);
                }
                if (solids.stream().anyMatch(solid -> box.cuts(solid, PLAY))) {
                    return at.subtract(foot);
                }
            }
        }
        return null;
    }

    private List<AABB> creatures() {
        return site.creatures(foot, new AABB(foot).inflate(WingShape.REACH + MOST_ROWS + 2));
    }

    /** Boxes round its blades as they lie when it is shut. */
    void shut(Consumer<AABB> visit) {
        blades(pose, 0.0).forEach(blade -> visit.accept(blade.around()));
    }

    private List<Turned> blades(Pose pose, double opened) {
        return grown.blocks().keySet().stream().map(at -> WingShape.part(foot, out, pose, at, opened)).toList();
    }

    /** The first thing in the way as the blades go from one opening to another. */
    private @Nullable BlockPos find(double a, double b) {
        double reach = grown.blocks().keySet().stream().mapToInt(at -> Math.abs(at.getY())).max().orElse(0) + 1;
        int parts = Math.max(1, (int) Math.ceil(Math.abs(Math.toRadians((pose.open() - pose.shut()) * (b - a))) * reach / 0.25));
        List<AABB> creatures = creatures();
        Map<BlockPos, List<Turned>> known = new HashMap<>();
        for (int k = 1; k <= parts; k++) {
            BlockPos hit = obstacle(site, foot, blades(pose, a + (b - a) * k / parts), creatures, known);
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    /** Whether a new foot cannot stand here. A client asks the same before the click. */
    static @Nullable Refusal refusesFoot(Site site, BlockPos foot, Direction out, int roll) {
        return noRoom(site, foot, new WingBody(foot), WingShape.drum(foot, out, roll), site.creatures(foot, new AABB(foot).inflate(WingShape.REACH)),
            WingShape.fills(foot, out, new Pose(Pose.NEW.shut(), Pose.NEW.open(), roll), List.of(), 0));
    }

    // --- Movement -------------------------------------------------------------------------------------

    void signalChanged() {
        powered = null;
    }

    /** Redstone at any side of the drum counts. */
    private double wanted() {
        if (powered == null) {
            powered = site.signal(foot, foot) || WingShape.fills(foot, out, pose, List.of(), 0).keySet().stream().anyMatch(space -> site.signal(foot, space.at()));
        }
        return powered ? 1 : 0;
    }

    void serverTick() {
        if (!looked) {
            aim();
        }
        int spaces = site.work().turn(site.time(), foot, body.open(), moving() || landing);
        boolean again = site.time() % AGAIN == 0;
        if (again) {
            body.retry();
        }
        landing &= !body.done();
        if (!body.done()) {
            body.work(site, spaces, creatures(), site.down(foot));
            keeper.changed();
        }
        switch (phase) {
            case REST -> rest(again);
            case CLAIM -> claim();
            case WAIT -> await();
            case BREATH -> breathe();
            case TRAVEL -> travel();
        }
        int state = !moving() ? calm() ? 2 : 1 : 0;
        if (state != told) {   // so that a ghost promises nothing the server would refuse
            told = state;
            keeper.tell();
        }
    }

    /** A client plays on what the server has told it last. */
    public void clientTick() {
        if (phase == Phase.BREATH && went < Swing.BREATH || phase == Phase.TRAVEL && went < new Swing(from, goal).ticks()) {
            went++;
        }
    }

    private void rest(boolean again) {
        if (body.open() > 0) {
            return;
        }
        double want = wanted();
        if (want == from || !finished()) {
            show(body.blocked() == null ? null : body.blocked().subtract(foot));
        } else if (!waiting || again) {
            BlockPos hit = find(from, from + Math.clamp(want - from, -AHEAD, AHEAD));
            clear = hit == null ? clear + 1 : 0;
            if (hit != null) {
                show(hit);
            } else if (!waiting || clear >= PATIENCE) {
                goal = want;
                phase = Phase.CLAIM;
                aim();
            }
        }
    }

    /** Shows what is in the way, or that nothing is. */
    private void show(@Nullable BlockPos hit) {
        waiting = hit != null;
        if (hit == null ? stuck != null : !hit.equals(stuck)) {
            stuck = hit;
            keeper.tell();
        }
    }

    /** Back to rest where the wing is now, because of something in the way. */
    private void stop(double at, @Nullable BlockPos hit) {
        phase = Phase.REST;
        landing = true;
        next = null;
        from = at;
        clear = 0;
        aim();
        waiting = hit != null;
        stuck = hit;
        keeper.tell();
    }

    private void claim() {
        if (body.blocked() != null) {
            stop(from, body.blocked().subtract(foot));
        } else if (body.done()) {
            BlockPos rider = body.rider(site, next == null ? travelling(true) : fills(next, from), creatures(), site.down(foot));
            if (rider != null) {
                stop(from, rider.subtract(foot));
            } else if (next != null) {
                pose = next;
                powered = null;
                stop(from, null);
            } else {
                phase = Phase.BREATH;
                went = 0;
                held = 0;
                waiting = false;
                stuck = null;
                aim();
                keeper.tell();
            }
        }
    }

    private void await() {
        if (body.blocked() != null) {
            stop(opened(0), body.blocked().subtract(foot));
        } else if (body.done()) {
            phase = Phase.TRAVEL;
            keeper.tell();
        }
        keeper.changed();
    }

    private void breathe() {
        if (went < Swing.BREATH) {
            went++;
        } else if (body.done()) {
            BlockPos hit = find(from, new Swing(from, goal).at(Swing.BREATH + 1));
            if (hit != null) {
                stop(from, hit);
            } else {
                phase = Phase.WAIT;
                aim();
                keeper.tell();
            }
        } else if (body.blocked() != null && ++held > HOLD) {
            stop(from, body.blocked().subtract(foot));
        }
        keeper.changed();
    }

    private void travel() {
        Swing swing = new Swing(from, goal);
        double now = swing.at(went);
        if (body.blocked() != null) {
            stop(now, body.blocked().subtract(foot));
        } else if (wanted() != goal) {
            goal = wanted();
            from = Swing.setOut(now, goal);
            if (from == goal) {   // it had not left yet
                stop(goal, null);
                keeper.changed();
                return;
            }
            went = Swing.BREATH;   // there is no second breath
            phase = Phase.WAIT;
            aim();
            keeper.tell();
        } else if (!body.done()) {   // it lost a claim, or was just loaded and somebody may have taken one
            phase = Phase.WAIT;
            keeper.tell();
        } else {
            BlockPos hit = find(now, swing.at(went + 1));
            if (hit != null) {
                stop(now, hit);
            } else if (++went >= swing.ticks()) {
                stop(goal, null);
            }
        }
        keeper.changed();
    }

    // --- By hand --------------------------------------------------------------------------------------

    static Component say(String key, Object... with) {
        return Component.translatable("neutron.module." + key, with);
    }

    /** The server has so much to do for modules that the next piece has to wait. A ghost neither knows nor promises that. */
    static final Refusal BUSY = new Refusal(say("busy"), null);

    /** A new foot turns its drum and keeps its spaces free at once. */
    void placed(int roll) {
        pose = new Pose(pose.shut(), pose.open(), roll);
        aim();
        body.claimNow(site, wants().keySet());
        keeper.tell();
    }

    /** Where the next part of a blade goes. */
    public BlockPos next(boolean lower) {
        return new BlockPos(0, lower ? -rows(true) - 1 : rows(false) + 1, 0);
    }

    /** What the wing will have with one more part, in those spaces only where the part lies. */
    private Map<Space, Fill> added(BlockPos place) {
        Set<Space> there = WingShape.fill(foot, WingShape.part(foot, out, pose, place, from), place.getY() < 0 ? LOWER : UPPER, new HashMap<>()).keySet();
        Set<BlockPos> all = new HashSet<>(grown.blocks().keySet());
        all.add(place);
        Map<Space, Fill> whole = WingShape.fills(foot, out, pose, all, from);
        whole.keySet().retainAll(there);
        return whole;
    }

    /**
     * Whether a blade cannot take this part now. Only reads, so a client may ask before the click; the server's answer counts. It is about
     * what a player can see and change: place, room, owner and the state of the wing, not how much the server has to do.
     */
    public @Nullable Refusal refuses(BlockState part, boolean lower) {
        boolean tip = part.is(NeutronBlocks.FIORWING_TIP.get());
        int rows = rows(lower);
        if (moving()) {
            return new Refusal(say("moving"), null);
        }
        if (tip(lower)) {
            return new Refusal(say("has_tip"), null);
        }
        if (tip ? rows < FEWEST_ROWS : rows >= MOST_ROWS) {
            int more = FEWEST_ROWS - rows;
            return new Refusal(!tip ? say("too_long", MOST_ROWS) : more == 1 ? say("one_more_row") : say("more_rows", more), null);
        }
        return noRoom(List.of(WingShape.part(foot, out, pose, next(lower), from)), added(next(lower)));
    }

    /** Adds a row or the tip at the end of a blade, unless that is refused. */
    public @Nullable Refusal grow(BlockState part, boolean lower) {
        Refusal refusal = refuses(part, lower);
        if (refusal == null && site.work().busy()) {
            return BUSY;
        }
        if (refusal == null) {
            BlockPos place = next(lower);
            grown.blocks().put(place, part);
            aim();
            body.claimNow(site, added(place).keySet());
            keeper.tell();
        }
        return refusal;
    }

    private @Nullable Refusal noRoom(List<Turned> boxes, Map<Space, Fill> fills) {
        return noRoom(site, foot, body, boxes, creatures(), fills);
    }

    private static @Nullable Refusal noRoom(Site site, BlockPos foot, WingBody body, List<Turned> boxes, List<AABB> creatures, Map<Space, Fill> fills) {
        BlockPos hit = obstacle(site, foot, boxes, creatures, new HashMap<>());
        if (hit == null) {
            BlockPos taken = body.taken(site, fills);
            if (taken == null) {
                return null;
            }
            hit = taken.subtract(foot);
        }
        BlockState state = site.state(foot, foot.offset(hit));
        return new Refusal(state.is(Blocks.VOID_AIR) ? say("beyond_the_ship") : state.isAir() ? say("someone_in_the_way") : say("in_the_way", state.getBlock().getName()), hit);
    }

    /**
     * The pose after one click of the wrench, clockwise as seen from the clicked side. On the drum's face the whole wing turns. On any
     * other side it sets how far the blades stand up in the pose they are in now, shut or open.
     */
    public Pose turned(Direction clicked, boolean back) {
        int by = back ? -Pose.STEP : Pose.STEP;
        if (clicked.getAxis() == out.getAxis()) {
            return new Pose(pose.shut(), pose.open(), Math.floorMod(pose.roll() + (clicked == out ? -by : by) + 180, 360) - 180);
        }
        by = Turned.step(clicked).dot(WingShape.turn(out, pose, false, 0).transform(new Vector3d(1, 0, 0))) > 1e-6 ? -by : by;
        return from < 0.5 ? new Pose(Math.clamp(pose.shut() + by, 0, pose.open() - Pose.STEP), pose.open(), pose.roll())
            : new Pose(pose.shut(), Math.clamp(pose.open() + by, pose.shut() + Pose.STEP, Pose.MOST_OPEN), pose.roll());
    }

    /** Whether the wing cannot take a pose now. */
    public @Nullable Refusal refuses(Pose then) {
        if (!calm()) {
            return new Refusal(say("moving"), null);
        }
        List<Turned> boxes = new ArrayList<>(blades(then, from));
        boxes.addAll(WingShape.drum(foot, out, then.roll()));
        return noRoom(boxes, fills(then, from));
    }

    /** Starts to take the pose after a click: like a movement, it claims its spaces first. */
    public @Nullable Refusal turnBy(Direction clicked, boolean back) {
        Pose then = turned(clicked, back);
        Refusal refusal = refuses(then);
        if (refusal == null && !then.equals(pose)) {
            next = then;
            phase = Phase.CLAIM;
            aim();
            keeper.changed();
        }
        return refusal;
    }

    /** Takes off a row and all beyond it, or with 0 both blades. */
    private void cut(int row, boolean drops) {
        grown.blocks().entrySet().removeIf(e -> {
            int at = e.getKey().getY();
            if (row > 0 ? at < row : row < 0 ? at > row : false) {
                return false;
            }
            if (drops) {
                keeper.drop(e.getValue());
            }
            return true;
        });
    }

    /** The foot itself is gone. */
    void takeDown(boolean drops) {
        leave();
        cut(0, drops);
        aim(true);   // should the foot stay after all
    }

    /** The foot will not be here any more, so nobody owns what stays behind. */
    void leave() {
        body().everywhere().forEach(site.work()::lookSoon);
    }

    // --- What happens to the body ---------------------------------------------------------------------

    void bodyLost() {
        body.lost();
        keeper.changed();
    }

    /** The row that is solid in a space, counted down for the lower blade, or 0 for the drum; null if nothing here is part of it now. */
    private @Nullable Integer rowAt(BlockPos space) {
        Fills there = site.at(foot, space);
        for (int blade : new int[] {UPPER, LOWER, DRUM}) {
            Fill fill = there == null ? null : there.of(new Part(foot, blade));
            boolean lower = blade == LOWER;
            int parts = blade == DRUM ? 0 : rows(lower) + (tip(lower) ? 1 : 0);
            if (fill == null || fill.solid() == 0 || !site.looksOnly() && !body().wants(space, blade) || blade != DRUM && parts == 0) {
                continue;
            }
            if (blade == DRUM) {
                return 0;
            }
            Vector3d middle = WingShape.middle(space).sub(WingShape.middle(foot)).sub(WingShape.hinge(out, pose, lower));
            int row = Math.clamp((int) Math.round(WingShape.turn(out, pose, lower, from).conjugate().transform(middle).y), 1, parts);
            return lower ? -row : row;
        }
        return null;
    }

    /** Something solid of it was broken. Says whether that was the drum: then all of it goes. */
    boolean broken(BlockPos space, boolean drops) {
        Integer row = rowAt(space);
        if (row == null || row == 0) {
            return row != null;
        }
        cut(row, drops);
        if (phase == Phase.CLAIM) {
            phase = Phase.REST;
            next = null;
        }
        aim(true);
        keeper.tell();
        return false;
    }

    /** What lies in a space, or null for the drum. */
    @Nullable BlockState partAt(BlockPos space) {
        Integer row = rowAt(space);
        return row == null ? null : grown.blocks().get(new BlockPos(0, row, 0));
    }

    /** Whether a point belongs to the lower half of the wing. */
    public boolean lower(Vec3 at) {
        return WingShape.frame(out, pose.roll()).conjugate().transform(new Vector3d(at.x, at.y, at.z).sub(WingShape.middle(foot))).y < 0;
    }

    // --- Saving ---------------------------------------------------------------------------------------

    void save(CompoundTag tag) {
        grown.save(tag);
        body.save(tag);
        lie.save(tag);
        tag.putIntArray("pose", numbers(pose));
        if (next != null) {
            tag.putIntArray("next", numbers(next));
        }
        tag.putString("mode", mode.name().toLowerCase(Locale.ROOT));
        tag.putString("phase", phase.name().toLowerCase(Locale.ROOT));
        tag.putDouble("from", from);
        tag.putDouble("goal", goal);
        tag.putInt("went", went);
        tag.putBoolean("waiting", waiting);
        if (stuck != null) {
            tag.putLong("stuck", stuck.asLong());
        }
    }

    /** For a client: also whether it can be changed now. */
    void saveForClients(CompoundTag tag) {
        save(tag);
        tag.putBoolean("calm", calm());
    }

    private static int[] numbers(Pose pose) {
        return new int[] {pose.shut(), pose.open(), pose.roll()};
    }

    /** Counts up whenever a client hears something new of it. */
    public int heard() {
        return heard;
    }

    /** Takes only what a wing can be. What makes no sense is left out, and the wing is at rest as far open as it can be told. */
    void load(CompoundTag tag) {
        Lie before = lie.saved(tag);
        grown.load(tag);
        keepBlades();
        body.load(tag, before, lie);
        Pose saved = pose(tag, "pose", before);
        pose = saved == null ? Pose.NEW : saved;
        next = pose(tag, "next", before);
        mode = named(Mode.values(), tag.getString("mode"), Mode.WARD);
        phase = named(Phase.values(), tag.getString("phase"), Phase.REST);
        from = opening(tag.getDouble("from"));
        goal = Math.rint(opening(tag.getDouble("goal")));
        went = Math.clamp(tag.getInt("went"), phase == Phase.TRAVEL || phase == Phase.WAIT ? Swing.BREATH : 0, new Swing(from, goal).ticks());
        if (phase != Phase.REST && (saved == null || !(phase == Phase.CLAIM && next != null) && from == goal)) {
            phase = Phase.REST;
        }
        if (phase != Phase.CLAIM) {
            next = null;
        }
        waiting = tag.getBoolean("waiting");
        calm = tag.getBoolean("calm");
        stuck = tag.contains("stuck") ? lie.from(before, BlockPos.of(tag.getLong("stuck"))) : null;
        known = looked = false;
        powered = null;
        heard++;
    }

    private static double opening(double saved) {
        return Double.isFinite(saved) ? Math.clamp(saved, 0, 1 + Swing.STIR) : 0;
    }

    private @Nullable Pose pose(CompoundTag tag, String key, Lie before) {
        int[] saved = tag.getIntArray(key);
        Pose pose = saved.length == 3 ? new Pose(saved[0], saved[1], saved[2]) : null;
        return pose != null && pose.legal() ? WingShape.turned(pose, out, before, lie) : null;
    }

    private static <T extends Enum<T>> T named(T[] values, String name, T otherwise) {
        for (T value : values) {
            if (value.name().equalsIgnoreCase(name)) {
                return value;
            }
        }
        return otherwise;
    }

    /** Blades are rows without a gap from the hinge on, then perhaps a tip; nothing else has a meaning yet. */
    private void keepBlades() {
        Map<BlockPos, BlockState> all = grown.blocks();
        HashSet<BlockPos> kept = new HashSet<>();
        for (int way : new int[] {1, -1}) {
            int rows = 0;
            BlockPos at = new BlockPos(0, way, 0);
            while (rows < MOST_ROWS && all.containsKey(at) && all.get(at).is(NeutronBlocks.FIORWING_ROW.get())) {
                kept.add(at);
                rows++;
                at = at.offset(0, way, 0);
            }
            if (rows >= FEWEST_ROWS && all.containsKey(at) && all.get(at).is(NeutronBlocks.FIORWING_TIP.get())) {
                kept.add(at);
            }
        }
        all.keySet().retainAll(kept);
    }
}
