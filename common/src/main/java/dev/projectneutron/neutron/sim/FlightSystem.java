package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.compat.LoadedTerrain;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.life.Keeper;
import dev.projectneutron.neutron.life.Scope;
import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import dev.projectneutron.neutron.net.ShellFlight;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The game's side of rounds in the air. Rust flies them and decides what they do ({@code flights.rs}); here somebody looks
 * along the ways it told, and carries out what it decided.
 *
 * <p>The order of a tick, before anything in the world moves: along each way that was told in the tick before, blocks,
 * bodies and shields are found and sent, each with its share of the way. Then new rounds are launched. When the call is over
 * and nobody reads the answer any more, blocks break and bodies are hurt, because that sets off whatever else the world
 * does.
 *
 * <p>How much one way and all ways together may take is limited. A way with too much on it is looked at only as far as the
 * limit goes, and no find up to there is ever left out. Who gets no turn stands still for that tick and is among the first
 * in the next: Rust tells the ways in this order.
 *
 * <p>Whether a block may be broken is asked before Rust hears of it ({@link BreakPermission}). One that may not stops
 * everything, like bedrock.
 *
 * <p>Rounds are not kept over a restart. Those in a stored simulation are unknown here, and end.
 */
final class FlightSystem {
    static final ResourceKey<DamageType> SHELL = ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "shell"));

    /** More blocks and bodies than this on one way wait for the next tick. Hardly any round gets through so many. */
    private static final int MOST_FINDS = 16;
    /** Commands about shields for one way: 256 of them, if none swings about. The rest wait for the next tick. */
    private static final int MOST_FOR_SHIELDS = 512;
    /** So many bodies near their ways all rounds together look at in one tick. Who gets no turn is first in the next. */
    private static final int MOST_LOOKED_AT = 40_000;
    /** As many wishes to fire as rounds can be in the air. */
    private static final int MOST_WAITING = NeutronFlightsPayload.MOST;
    /** So many launches always find room. */
    private static final int KEPT_FOR_LAUNCHES = 64 * FlightCommands.FOR_LAUNCH;
    /**
     * Blocks that go in one tick, for all rounds together. What is more waits for the next, so a salvo never stops the game.
     */
    static final int MOST_BROKEN = 400;
    /** So many of them from one ship: that caps what guns cost in a tick, as each costs far more there. A volley eats its way in within a few ticks. */
    static final int MOST_OF_A_SHIP = 100;
    /**
     * When so many blocks wait to go, which takes ten ticks, new holes find no room and rounds get stuck. It is looked at before the rounds of a
     * tick fly, and what they then went through is always taken in, so the rounds of one tick may go over it.
     */
    static final int MOST_AWAITED = 10 * MOST_BROKEN;
    /** The same for one ship, so that steady fire at her leaves room for rounds at the others and at the ground. */
    private static final int MOST_AWAITED_OF_A_SHIP = 10 * MOST_OF_A_SHIP;
    /** So many places all holes of one tick together look at: the balls of more than fifty great guns. */
    private static final int MOST_TRIED = 40_000;
    /** A hole gets so many blocks larger in a tick: one of seven blocks width is there after three or four. */
    private static final int HOLE_GROWS = 40;
    private static final int TOLD_ONE_IN = 8;
    /** A round is thick: it still hits a body so far beside its way. */
    private static final double BODY_MARGIN = 0.1;

    /** Players this near are told of what a round does; of its launch see {@link NeutronFlightsPayload.Round#concerns}. */
    private static final double SEEN_FROM = NeutronFlightsPayload.SEEN_FROM;
    /** Periodic refresh interval for flying missiles (0.5 s) so late joiners, re-entries and missed ends stay bounded. */
    private static final int MISSILE_REFRESH_TICKS = NeutronFlightsPayload.MISSILE_REFRESH_TICKS;
    private static final int NOTHING_NEW = -1;
    private static final int NOBODY = -1;
    private static final NeutronFlightsPayload NO_NEWS = new NeutronFlightsPayload(List.of(), List.of(), List.of());

    private static final class Round {
        final ServerLevel level;
        final Predicate<BlockPos> own;
        final @Nullable Entity shooter;
        final Consumer<Launch.Result> after;
        final int space;
        final boolean missile;
        final int gun;
        final int targetId;
        final GunHoles holes;
        /** The middle of its way through the last block, in the level of that block, when it met that one, and the ship it belonged to. */
        @Nullable Vec3 lastBroken;
        @Nullable Met lastMet;
        @Nullable Aboard lastAboard;
        int generation;
        boolean burns;
        int ticksSinceTold;
        Vec3 lastSpeed = Vec3.ZERO;
        int lastNose;
        int lastJet;
        int lastThrust;
        @Nullable Way pendingWay;
        /** Whom it has hit already. */
        final IntSet bodies = new IntOpenHashSet(2);
        /** Why players have to be told of it when its next way is known, or less than 0. */
        int news = NeutronFlightsPayload.LAUNCHED;
        /** Its last way: where it began and led to. */
        Vec3 from = Vec3.ZERO;
        Vec3 to = Vec3.ZERO;
        /** The blocks on it that it may break. */
        final Map<Contact.At, Asked> mayBreak = new HashMap<>(2);
        /** The blocks that Rust was told of on it. */
        List<Contact> contacts = List.of();

        Round(Launch launch, int space) {
            this.level = launch.level();
            this.own = launch.own();
            this.shooter = launch.shooter();
            this.after = launch.after();
            this.space = space;
            this.missile = false;
            this.gun = launch.gun();
            this.targetId = 0;
            this.holes = GunHoles.of(launch.gun());
        }

        Round(MissileLaunch launch, int space, int targetId) {
            this.level = launch.level();
            this.own = launch.own();
            this.shooter = launch.shooter();
            this.after = launch.after();
            this.space = space;
            this.missile = true;
            this.gun = 0;
            this.targetId = targetId;
            this.holes = new GunHoles(1.0, 0.0);
        }
    }

    /**
     * The moment of a hit. Whether a shield is between is asked for that moment, not for what is left of the shields at the end of the tick.
     *
     * @param at    the place in the world where the round really was
     * @param time  of the tick, from 0 to 1
     * @param order see {@link NeutronSimManager#order}
     */
    private record Met(Vec3 at, double time, long order) {}

    /** A way as Rust told it. */
    private record Way(int slot, int generation, Vec3 from, Vec3 to, boolean inGun, boolean missile, boolean burns) {}

    /** @param hull whose block it is; null on the ground */
    private record Find(double share, Contact.At at, @Nullable Hull hull, BlockState state, Armour armour, boolean own, Vec3 normal, int body) {
        int space() {
            return at == null ? 0 : at.space();
        }

        @Nullable BlockPos block() {
            return at == null ? null : at.block();
        }
    }

    /** As Rust sorts them: at the same moment bodies before blocks, then by number or place. */
    private static final Comparator<Find> IN_TIME = Comparator.comparingDouble(Find::share).thenComparing(find -> find.at != null)
        .thenComparingInt(Find::body).thenComparingInt(Find::space).thenComparing(Find::block, Comparator.nullsFirst(Comparator.naturalOrder()));

    private final NeutronSimManager manager;
    private final Deque<Launch> waiting = new ArrayDeque<>();
    private final Deque<MissileLaunch> waitingMissiles = new ArrayDeque<>();
    private final MissileTargets targets = new MissileTargets();
    /** Launched, but Rust has not said yet what became of them. */
    private final Int2ObjectMap<Round> launched = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectMap<Round> flying = new Int2ObjectOpenHashMap<>();
    private final Map<ResourceKey<Level>, Integer> spaces = new HashMap<>();
    /** Whether time went on in this tick. */
    private boolean ran;
    final Keeper<Clouds> clouds = new Keeper<>(Scope.SERVER, "smoke that hangs", 2, Clouds::new);
    /** The numbers of ships begin here, those of dimensions at 1. */
    private static final int FIRST_HULL = 1 << 20;
    /** The ships that a round has come near in this tick. Nobody needs their numbers for longer. */
    private final Map<Aboard, Integer> hulls = new HashMap<>();
    /** Those whose motion Rust has been told in this tick. */
    private final IntSet moved = new IntOpenHashSet();
    private final List<Way> ways = new ArrayList<>();
    /** Launches come first: a gun that is hit in the same tick must not have its round any more. */
    private final List<Runnable> answered = new ArrayList<>();
    private final List<Runnable> decided = new ArrayList<>();
    private record Place(ServerLevel level, BlockPos block) {}

    /** A ship by her number, and the dimension she flies in. */
    private record Aboard(ServerLevel world, long ship) {}

    /**
     * A block that a hit breaks. All is decided at the hit: what stands there, whether somebody may break it, and whether a
     * shield is between. Most go at once. For one that has to wait, the same must still be true when its turn comes.
     *
     * @param was    what stood there. Its state may change, as that of a pane does when the one beside it goes
     * @param told   whether it is heard and seen to break
     * @param inside the shields that stood round it there, by number
     * @param tick   when it was decided
     * @param aboard the ship it belongs to, or null on the ground. She flies on, and with her the block
     */
    private record Break(Place at, Block was, boolean told, @Nullable Entity shooter, IntSet inside, long tick, @Nullable Aboard aboard) {}

    private final BreakQueue<Place, Break> breaking = new BreakQueue<>(MOST_AWAITED, MOST_AWAITED_OF_A_SHIP, job -> job.aboard);
    /** Places looked at for the holes of this tick. */
    private int tried;
    /** A block on the way of a round, from before somebody is asked whether it may be broken until it is decided whether it goes. */
    private static final class Asked {
        final BlockState was;
        /** Another block has come there since, or its chunk has gone. */
        boolean changed;

        Asked(BlockState was) {
            this.was = was;
        }
    }

    /** Those of this tick. Rounds that meet the same block share it. */
    private final Map<Place, Asked> asked = new HashMap<>();
    /** Those that Rust has broken by now. */
    private final Set<Contact.At> broken = new HashSet<>();
    /** What goes from each ship in this tick. All at once, as she is searched for loose parts each time. */
    private final Map<Aboard, List<BlockPos>> shotAway = new LinkedHashMap<>();
    /** Those of them that still have to go. One is out as soon as another block comes there, up to the very moment. */
    private final Map<Place, Break> going = new HashMap<>();
    /** What players in each dimension have to know of this tick. */
    private final Map<ResourceKey<Level>, NeutronFlightsPayload> news = new HashMap<>();

    private final FirstFinds<Find> finds = new FirstFinds<>(MOST_FINDS, IN_TIME, Find::share);
    /** The first bodies on a way, the last of them on top. */
    private final PriorityQueue<Find> first = new PriorityQueue<>(MOST_FINDS + 1, IN_TIME.reversed());
    private final NearShields shields = new NearShields(MOST_FOR_SHIELDS);
    /** Where bodies are in this tick. */
    private final Map<ServerLevel, NearBodies> bodies = new HashMap<>();
    private NativeSimBridge.SimEvent place;
    private boolean ends;
    private FlightWork work = new FlightWork(0, 0, 0, 0);
    private int waysSearched;
    private int blocksWalked;
    private long ticks;
    private long workNanos;
    private long lastWorkNanos;

    FlightSystem(NeutronSimManager manager) {
        this.manager = manager;
    }

    void clear() {
        waiting.clear();
        waitingMissiles.clear();
        targets.clear();
        launched.clear();
        flying.clear();
        spaces.clear();
        hulls.clear();
        moved.clear();
        ways.clear();
        finds.clear();
        answered.clear();
        decided.clear();
        breaking.clear();
        shotAway.clear();
        going.clear();
        asked.clear();
        broken.clear();
        news.clear();
        clouds.end();
    }

    /** False, and nothing comes of it, if too many wait already. */
    boolean launch(Launch launch) {
        return waiting.size() + waitingMissiles.size() < MOST_WAITING && waiting.add(launch);
    }

    /** The gun is gone or does not want to any more. Nobody is told. */
    void cancel(Launch launch) {
        waiting.removeIf(other -> other == launch);
    }

    /** False, and nothing comes of it, if too many wait already. */
    boolean launchMissile(MissileLaunch launch) {
        return waiting.size() + waitingMissiles.size() < MOST_WAITING && waitingMissiles.add(launch);
    }

    /** The nest is gone or does not want to fire any more. Nobody is told. */
    void cancelMissile(MissileLaunch launch) {
        waitingMissiles.removeIf(other -> other == launch);
    }

    int inTheAir() {
        return flying.size();
    }

    boolean isBreaking() {
        return !breaking.isEmpty();
    }

    int stillToBreak() {
        return breaking.awaited();
    }

    FlightWork lastWork() {
        return work;
    }

    /** Everything rounds in the air cost the game in the last tick, without what Rust did. */
    long lastWorkMicros() {
        return lastWorkNanos / 1000L;
    }

    // --- Java to Rust ---

    /** @param runs false while the game is frozen; then every round stands still, and nothing is launched */
    void queue(NativeSimBridge bridge, boolean runs) {
        long start = System.nanoTime();
        broken.clear();
        moved.clear();
        hulls.clear();
        waysSearched = 0;
        blocksWalked = 0;
        if (runs) {
            int neededTargets = targets.count() * FlightCommands.FOR_TARGET;
            if ((!ways.isEmpty() || !waitingMissiles.isEmpty() || !targets.isEmpty())
                && bridge.shields().room() < Math.max(NativeSimBridge.MAX_COMMANDS_PER_TICK / 2, neededTargets + KEPT_FOR_LAUNCHES)) {
                manager.sendFullBatch();
            }
            FlightCommands out = new FlightCommands(bridge.shields());
            targets.queue(out);
            for (Way way : ways) {
                boolean looked = out.room() > KEPT_FOR_LAUNCHES && lookedAt() < MOST_LOOKED_AT && look(way, out);
                Round round = roundOf(way.slot, way.generation);
                if (round != null && round.news < 0 && (!looked || finds.seenTo() < 1.0)) {
                    round.news = NeutronFlightsPayload.FLIES_ON; // later than players think
                }
            }
            while (!waiting.isEmpty() && out.room() >= FlightCommands.FOR_LAUNCH) {
                Launch launch = waiting.poll();
                if (!launch.ready().getAsBoolean()) {
                    answered.add(() -> launch.after().accept(Launch.REFUSED));
                    continue;
                }
                Round round = new Round(launch, spaceOf(launch.level()));
                int tag = manager.nextTag();
                launched.put(tag, round);
                out.launch(tag, round.space, launch.muzzle(), launch.bore(), launch.gun(), launch.shell());
            }
            while (!waitingMissiles.isEmpty() && out.room() >= FlightCommands.FOR_MISSILE_LAUNCH) {
                MissileLaunch launch = waitingMissiles.poll();
                if (!launch.ready().getAsBoolean() || !MissileTargets.isLoadedAndPresent(launch.level(), launch.target())) {
                    answered.add(() -> launch.after().accept(Launch.REFUSED));
                    continue;
                }
                int targetId = targets.register(launch.level(), launch.target());
                Round round = new Round(launch, spaceOf(launch.level()), targetId);
                int tag = manager.nextTag();
                launched.put(tag, round);
                out.target(targetId, Vec3.atCenterOf(launch.target()), Vec3.ZERO);
                out.launchMissile(tag, round.space, launch.muzzle(), launch.bore(), launch.missile(), launch.clear(), targetId);
            }
        }
        ways.clear();
        finds.clear(); // they hold ships and their levels
        work = new FlightWork(waysSearched, blocksWalked, bodies.values().stream().mapToInt(NearBodies::asked).sum(), lookedAt());
        bodies.clear();
        workNanos = System.nanoTime() - start;
    }

    private int spaceOf(ServerLevel level) {
        return spaces.computeIfAbsent(level.dimension(), d -> spaces.size() + 1);
    }

    private Round roundOf(int slot, int generation) {
        Round round = flying.get(slot);
        return round != null && round.generation == generation ? round : null;
    }

    /** Sends what is on this way. False if there was no room for it; the ways after it may still find some. */
    private boolean look(Way way, FlightCommands out) {
        int room = out.room() - KEPT_FOR_LAUNCHES;
        Round round = roundOf(way.slot, way.generation);
        if (round == null) {
            out.look(way.slot, way.generation, 0.0, true);
            return true;
        }
        find(round, way);
        List<Hull> met = finds.all().stream().map(Find::hull).filter(hull -> hull != null && !moved.contains(hull.space())).distinct().toList();
        if (1 + finds.all().size() + shields.commands() + met.size() * FlightCommands.FOR_SHIP > room) {
            return false; // never more than half of an empty batch, so its turn comes
        }
        for (Hull hull : met) {
            out.ship(hull.space(), hull.motion());
            moved.add(hull.space());
        }
        out.look(way.slot, way.generation, finds.seenTo(), ends);
        round.contacts = finds.all().stream().filter(find -> find.at != null && !(find.own && way.inGun)).map(find -> new Contact(find.at, find.hull, find.state, (float) find.share)).toList();
        for (Find find : finds.all()) {
            if (find.at != null) {
                out.block(find.at.space(), find.at.block(), find.armour, find.own, find.normal, find.share);
            } else {
                out.body(find.body, find.share);
            }
        }
        for (NearShields.Near shield : shields.all()) {
            out.shield(shield.id(), shield.seen());
        }
        return true;
    }

    /**
     * Fills {@link #finds} and {@link #shields}, by their time, and says how far it has looked. Up to there nothing is left
     * out. There are never more than {@link #MOST_FINDS} and {@link #MOST_FOR_SHIELDS} of them.
     */
    private void find(Round round, Way way) {
        finds.clear();
        shields.clear();
        round.mayBreak.clear();
        ServerLevel level = round.level;
        LoadedTerrain terrain = new LoadedTerrain(level);
        double end = terrain.look(way.from, way.to, (pos, state, hit, share) ->
            findBlock(round, null, terrain, pos, state, Vec3.atLowerCornerOf(hit.getDirection().getNormal()), share));
        finds.endAt(end);
        waysSearched++;
        blocksWalked += terrain.walked();
        List<Ships.Ship> ships = new ArrayList<>();
        Ships.get().near(level, way.from, way.to, ships::add); // first all of them, as other mods are asked about the blocks
        for (Ships.Ship ship : ships) {
            Hull hull = Hull.of(ship, hulls.computeIfAbsent(new Aboard(level, ship.id()), s -> FIRST_HULL + hulls.size()));
            BlockGetter aboard = hull.view();
            finds.beginSearch();
            blocksWalked += hull.look(way.from, way.to, aboard, (pos, state, side, share) ->
                share <= finds.seenTo() && findBlock(round, hull, aboard, pos, state, side, share));
        }
        finds.beginSearch();
        findBodies(round, way, level);
        finds.sort();
        manager.shieldsNear(level, way.from, way.to, shields::add);
        double shieldsTo = shields.choose(finds.seenTo());
        if (shieldsTo < 0.0) {
            // More shields at one place than anybody can look at. It cannot come any farther, so it ends here.
            finds.clear();
            shields.clear();
            finds.endAt(0.0);
            ends = true;
            return;
        }
        finds.endAt(shieldsTo);
        finds.sort();
        ends = end < 1.0 && finds.seenTo() == end;
    }

    /**
     * @param around what is loaded of the block's level
     * @param side   of it that is met, along the axes of the world
     */
    private boolean findBlock(Round round, @Nullable Hull hull, BlockGetter around, BlockPos block, BlockState state, Vec3 side, double share) {
        ServerLevel level = hull == null ? round.level : hull.host();
        Contact.At here = new Contact.At(hull == null ? round.space : hull.space(), block);
        if (breaking.hasPassed(new Place(level, block))) {
            return true; // another one has been here
        }
        boolean own = level == round.level && round.own.test(block);
        Armour armour = Armour.of(state, around, block);
        if (!own && armour.isBreakable()) {
            // Noted before somebody is asked, as they may change it just then.
            Asked at = asked.computeIfAbsent(new Place(level, block), p -> new Asked(state));
            BlockPos seen = hull == null ? block : BlockPos.containing(hull.middleOf(block, share));
            if (!breaking.isFull(hull == null ? null : new Aboard(round.level, hull.ship().id())) && BreakPermission.given(level, block, state, round.shooter, round.level, seen) && !at.changed) {
                round.mayBreak.put(here, at);
            } else {
                armour = Armour.NEVER;
            }
        }
        return finds.add(new Find(share, here, hull, state, armour, own, side, 0), own || armour.isBreakable());
    }

    /** Finds the first {@link #MOST_FINDS} bodies on the way, those it has not hit yet. They count where they are when the tick begins. */
    private void findBodies(Round round, Way way, ServerLevel level) {
        first.clear();
        int gunner = way.inGun && round.shooter != null ? round.shooter.getId() : NOBODY;
        bodies.computeIfAbsent(level, FlightSystem::bodiesOf).look(way.from, way.to, new NearBodies.Visitor() {
            @Override
            public void meets(int id, double share) {
                if (goesOn(share) && id != gunner && !round.bodies.contains(id)) {
                    first.add(new Find(share, null, null, null, null, false, null, id));
                    if (first.size() > MOST_FINDS) {
                        first.poll();
                    }
                }
            }

            @Override
            public boolean goesOn(double share) {
                return share <= finds.seenTo() && (first.size() < MOST_FINDS || share <= first.peek().share);
            }
        });
        if (first.size() == MOST_FINDS) {
            finds.endAt(first.peek().share); // there may be more behind the last of them
        }
        finds.all().addAll(first);
    }

    private static NearBodies bodiesOf(ServerLevel level) {
        return new NearBodies((box, to) -> level.getEntities((Entity) null, box.inflate(BODY_MARGIN), Entity::canBeHitByProjectile)
            .forEach(body -> to.accept(new NearBodies.Body(body.getId(), body.getBoundingBox().inflate(BODY_MARGIN)))));
    }

    private int lookedAt() {
        int all = 0;
        for (NearBodies near : bodies.values()) {
            all += near.lookedAt();
        }
        return all;
    }

    // --- Rust to Java ---

    /** What was decided is noted, and carried out by {@link #carryOut}. */
    void accept(NativeSimBridge.SimEvent event) {
        int slot = (int) event.primaryU64();
        int generation = (int) (event.primaryU64() >>> 32);
        switch (event.opcode()) {
            case NativeSimBridge.EVT_FLIGHT -> place = event;
            case NativeSimBridge.EVT_FLIGHT_WAY -> {
                Way way = way(place, event);
                ways.add(way);
                Round round = roundOf(way.slot, way.generation);
                if (round != null) {
                    round.from = way.from;
                    round.to = way.to;
                    if (round.missile) {
                        round.pendingWay = way;
                    } else if (round.news >= 0) {
                        Vec3 speed = ShellFlight.speed(way.to.subtract(way.from));
                        NeutronFlightsPayload.Round told = new NeutronFlightsPayload.Round(NeutronFlightsPayload.id(way.slot, way.generation), round.news, way.from, speed, round.gun);
                        newsOf(round).rounds().add(told);
                        if (told.reason() == NeutronFlightsPayload.LAUNCHED) {
                            clouds.get().add(round.level.dimension(), told);
                        }
                        round.news = NOTHING_NEW;
                    }
                }
            }
            case NativeSimBridge.EVT_FLIGHT_ATTITUDE -> {
                Round round = roundOf(slot, generation);
                if (round != null && round.missile && round.pendingWay != null) {
                    Way way = round.pendingWay;
                    round.pendingWay = null;
                    Vec3 speed = way.to.subtract(way.from).scale(20.0);
                    int packedNose = event.a();
                    int packedJet = event.b();
                    int packedThrust = NeutronFlightsPayload.packThrust(Float.intBitsToFloat(event.c()));
                    round.ticksSinceTold++;
                    boolean stateChanged = round.burns != way.burns
                        || speed.distanceToSqr(round.lastSpeed) > 0.01
                        || packedNose != round.lastNose
                        || packedJet != round.lastJet
                        || Math.abs(packedThrust - round.lastThrust) >= 2
                        || round.ticksSinceTold >= MISSILE_REFRESH_TICKS;
                    if (round.news < 0 && stateChanged) {
                        round.news = NeutronFlightsPayload.FLIES_ON;
                    }
                    round.burns = way.burns;
                    round.lastSpeed = speed;
                    round.lastNose = packedNose;
                    round.lastJet = packedJet;
                    round.lastThrust = packedThrust;
                    if (round.news >= 0) {
                        int why = round.news | NeutronFlightsPayload.MISSILE | (way.burns ? NeutronFlightsPayload.BURNS : 0);
                        newsOf(round).rounds().add(new NeutronFlightsPayload.Round(
                            NeutronFlightsPayload.id(way.slot, way.generation), why, way.from, speed, 0, packedNose, packedJet, packedThrust
                        ));
                        round.news = NOTHING_NEW;
                        round.ticksSinceTold = 0;
                    }
                }
            }
            case NativeSimBridge.EVT_LAUNCHED -> {
                Round round = launched.remove(event.tagOrBloc());
                boolean flew = slot != -1;
                if (round != null) {
                    if (flew) {
                        round.generation = generation;
                        flying.put(slot, round);
                    } else {
                        targets.release(round.targetId);
                    }
                    Launch.Result result = new Launch.Result(flew, event.posX(), new Vec3(event.posY(), event.posZ(), Float.intBitsToFloat(event.d())));
                    answered.add(() -> round.after.accept(result));
                }
            }
            case NativeSimBridge.EVT_BLOCK_BROKEN -> {
                Round round = roundOf(slot, generation);
                BlockPos block = new BlockPos(event.a(), event.b(), event.c());
                Contact.At here = new Contact.At(event.tagOrBloc(), block);
                if (round != null) {
                    Contact contact = Contact.with(round.contacts, here);
                    tellHit(round, NeutronFlightsPayload.BROKE, contact, round.to.subtract(round.from));
                    broken.add(here);
                    round.news = NeutronFlightsPayload.FLIES_ON; // where the block stood, players let it wait
                    Asked at = round.mayBreak.get(here);
                    Met met = met(round, Float.intBitsToFloat(event.d()));
                    if (at != null && contact != null) {
                        Hull hull = contact.hull();
                        ShipMotion motion = hull == null ? ShipMotion.REST : hull.motion();
                        Vec3 way = motion.wayAt(round.from, round.to, met.time); // as whoever stands beside the block sees it
                        Vec3 on = middleOn(block, motion.onShipAt(met.at, met.time), way);
                        Aboard aboard = hull == null ? null : new Aboard(round.level, hull.ship().id());
                        Place place = new Place(hull == null ? round.level : hull.host(), block);
                        round.lastBroken = on;
                        round.lastMet = met;
                        round.lastAboard = aboard;
                        decided.add(() -> pass(round, place, met, at, aboard));
                        if (round.holes.bore() > 1.0) {
                            decided.add(() -> tear(round, met, aboard, round.holes.bore(), () -> GunHoles.beside(block, on, way, round.holes.bore())));
                        }
                    }
                }
            }
            case NativeSimBridge.EVT_BODY_HIT -> {
                Round round = roundOf(slot, generation);
                if (round != null) {
                    round.bodies.add(event.tagOrBloc());
                    decided.add(() -> hurt(round.level, round.shooter, event.tagOrBloc(), event.posX()));
                }
            }
            case NativeSimBridge.EVT_FLIGHT_BOUNCED -> {
                Round round = roundOf(slot, generation);
                if (round != null) {
                    round.news = NeutronFlightsPayload.BOUNCED;
                    tellHit(round, NeutronFlightsPayload.GLANCED, contactAt(round, event), new Vec3(event.posX(), event.posY(), event.posZ()));
                }
            }
            case NativeSimBridge.EVT_FLIGHT_OVER -> {
                Round round = roundOf(event.tagOrBloc(), generation);
                if (round != null) {
                    flying.remove(event.tagOrBloc());
                    targets.release(round.targetId);
                    if (slot == NeutronFlightsPayload.STOPPED) {
                        Contact stuck = contactAt(round, event);
                        tellHit(round, NeutronFlightsPayload.STUCK, stuck, round.to.subtract(round.from));
                        // One that has nothing left after its last block bursts there, though its way goes on a little.
                        Met met = stuck != null ? met(round, stuck.share()) : round.lastMet;
                        Hull hull = stuck != null ? stuck.hull() : null;
                        Aboard aboard = stuck == null ? round.lastAboard : hull == null ? null : new Aboard(round.level, hull.ship().id());
                        Vec3 middle = stuck == null ? round.lastBroken : hull == null ? met.at : hull.motion().onShipAt(met.at, met.time);
                        if (middle != null && round.holes.blast() > 0.0) {
                            decided.add(() -> {
                                tear(round, met, aboard, round.holes.blast(), () -> GunHoles.ball(middle, round.holes.blast()));
                                showBlast(round.level, aboard == null ? middle : met.at, round.holes.blast());
                            });
                        }
                    }
                    // In this event the lower half is not the slot but the reason.
                    newsOf(round).ends().add(new NeutronFlightsPayload.End(
                        NeutronFlightsPayload.id(event.tagOrBloc(), generation), slot, round.from.add(event.posX(), event.posY(), event.posZ())
                    ));
                }
            }
            default -> { }
        }
    }

    private Met met(Round round, double share) {
        return new Met(round.from.lerp(round.to, share), share, manager.order());
    }

    /** The place on its way that is nearest to the middle of a block. The round may only get there in the next tick, so it says how a hole lies and not where the round is. */
    private static Vec3 middleOn(BlockPos block, Vec3 from, Vec3 way) {
        return from.add(way.scale(Vec3.atCenterOf(block).subtract(from).dot(way) / way.lengthSqr()));
    }

    /** A block that a round went through. Rust has said that no shield was between, and somebody that it may be broken. */
    private void pass(Round round, Place at, Met met, Asked asked, @Nullable Aboard aboard) {
        if (!asked.changed && (aboard != null || at.level.isLoaded(at.block))) {
            breaking.addPassed(at, new Break(at, asked.was.getBlock(), true, round.shooter, shieldsRound(round.level, met), ticks, aboard));
        }
    }

    /**
     * Decides what else goes, the nearest first, as far as there is room. Only one block in some is heard and seen to break:
     * a hundred at once are one bang. A hole is in what was hit, the ground or one ship, and not in what else is near.
     *
     * @param blocks in the level of what was hit
     */
    private void tear(Round round, Met met, @Nullable Aboard aboard, double width, Supplier<List<GunHoles.Around>> blocks) {
        tried += GunHoles.looksAt(width);
        if (breaking.isFull(aboard) || tried > MOST_TRIED) {
            return;
        }
        Ships.Ship ship = aboard == null ? null : Ships.get().byId(aboard.world, aboard.ship);
        if (aboard != null && ship == null) {
            return; // nothing is left of her
        }
        Hull hull = ship == null ? null : Hull.of(ship, 0);
        ServerLevel level = hull == null ? round.level : hull.host();
        IntSet inside = shieldsRound(round.level, met);
        BlockGetter terrain = hull == null ? new LoadedTerrain(level) : hull.view();
        BreakQueue.Hole<Place, Break> hole = breaking.open(HOLE_GROWS);
        int told = 0;
        for (GunHoles.Around around : blocks.get()) {
            BlockPos block = around.block();
            BlockState state = terrain.getBlockState(block);
            if (state.isAir() || state.getBlock() instanceof LiquidBlock) {
                continue;
            }
            Armour armour = Armour.of(state, terrain, block);
            Vec3 there = hull == null ? Vec3.atCenterOf(block) : hull.middleOf(block, met.time);
            if (!armour.isBreakable() || !around.goes(armour.material()) || manager.isSheltered(round.level, there, met.time, met.order, inside)) {
                continue;
            }
            Place at = new Place(level, block);
            Break job = new Break(at, state.getBlock(), told % TOLD_ONE_IN == 0, round.shooter, inside, ticks, aboard);
            // It waits already while somebody is asked, so it is noticed if they change it.
            if (breaking.add(hole, at, job)) {
                if (BreakPermission.given(level, block, state, round.shooter, round.level, BlockPos.containing(there))) {
                    told++;
                } else {
                    breaking.callOff(at);
                }
            } else if (breaking.isFull(aboard)) {
                return;
            }
        }
    }

    /** Notes it for {@link #shotAway}, if it is still aboard and nothing has changed. */
    private void carryOut(Break job, Aboard aboard) {
        ServerLevel level = job.at.level;
        BlockPos block = job.at.block;
        Ships.Ship ship = Ships.get().byId(aboard.world, aboard.ship);
        if (ship == null || !ship.contains(block)) {
            return;
        }
        if (job.tick != ticks) {
            Vec3 now = ship.now().toWorld(Vec3.atCenterOf(block));
            if (manager.isSheltered(aboard.world, now, 1.0, NeutronSimManager.NOW, job.inside) || !BreakPermission.given(level, block, level.getBlockState(block), job.shooter, aboard.world, BlockPos.containing(now))) {
                return;
            }
        }
        if (breaking.awaits(job.at, job) && level.getBlockState(block).is(job.was)) {
            shotAway.computeIfAbsent(aboard, a -> new ArrayList<>()).add(block);
            going.put(job.at, job);
        }
    }

    /** All that goes from ships in this tick. What stands there now has to be what was hit, also after others of it have gone. */
    private void shootAway() {
        shotAway.forEach((aboard, blocks) -> {
            if (Ships.get().byId(aboard.world, aboard.ship) instanceof Ships.Ship ship) {
                ServerLevel host = ship.host();
                ship.shootAway(blocks, block -> going.get(new Place(host, block)) instanceof Break job && host.getBlockState(block).is(job.was));
            }
        });
        shotAway.clear();
        going.clear();
    }

    private void carryOut(Break job) {
        if (job.aboard != null) {
            carryOut(job, job.aboard);
            return;
        }
        ServerLevel level = job.at.level;
        BlockPos block = job.at.block;
        if (!level.isLoaded(block)) {
            return;
        }
        if (job.tick != ticks) {
            BlockState state = level.getBlockState(block);
            if (manager.isSheltered(level, Vec3.atCenterOf(block), 1.0, NeutronSimManager.NOW, job.inside) || !BreakPermission.given(level, block, state, job.shooter)) {
                return;
            }
        }
        if (!breaking.awaits(job.at, job) || !level.getBlockState(block).is(job.was)) {
            return; // it has changed, maybe only just now by somebody who was asked
        }
        if (job.told) {
            level.destroyBlock(block, false, job.shooter);
        } else {
            level.setBlockAndUpdate(block, level.getFluidState(block).createLegacyBlock());
        }
    }

    private IntSet shieldsRound(ServerLevel level, Met met) {
        IntSet all = new IntOpenHashSet(2);
        manager.shieldsRound(level, met.at, met.time, met.order, all::add);
        return all;
    }

    /** Another block stands there now. */
    void replaced(ServerLevel level, BlockPos block) {
        if (breaking.awaitsAny() || !asked.isEmpty() || !going.isEmpty()) {
            Place at = new Place(level, block);
            breaking.callOff(at);
            going.remove(at);
            if (asked.remove(at) instanceof Asked before) {
                before.changed = true;
            }
        }
    }

    /** What still had to go in this chunk stays, or in the whole level. */
    void forget(ServerLevel level, @Nullable ChunkPos chunk) {
        if (breaking.awaitsAny() || !asked.isEmpty() || !going.isEmpty()) {
            Predicate<Place> gone = at -> at.level == level && (chunk == null || chunk.equals(new ChunkPos(at.block)));
            breaking.callOffAll(gone);
            going.keySet().removeIf(gone);
            asked.forEach((at, before) -> before.changed |= gone.test(at));
            asked.keySet().removeIf(gone);
        }
    }

    /** Plain fire and smoke until the blow has a look of its own. */
    private static void showBlast(ServerLevel level, Vec3 at, double width) {
        double side = width / 4.0;
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, at.x, at.y, at.z, 1, 0.0, 0.0, 0.0, 0.0);
        level.sendParticles(ParticleTypes.LARGE_SMOKE, at.x, at.y, at.z, 60, side, side, side, 0.05);
        level.playSound(null, at.x, at.y, at.z, SoundEvents.GENERIC_EXPLODE, SoundSource.BLOCKS, 8.0f, 0.6f);
    }

    /** The block at which a round was stopped or thrown off, if it was one: a round that is spent ends anywhere. */
    private @Nullable Contact contactAt(Round round, NativeSimBridge.SimEvent event) {
        return Contact.at(round.contacts, Float.intBitsToFloat(event.d()), broken::contains);
    }

    private void tellHit(Round round, int how, @Nullable Contact block, Vec3 way) {
        if (block != null) {
            Vec3 at = round.from.lerp(round.to, block.share());
            int state = Block.getId(block.state());
            newsOf(round).hits().add(block.hull() == null ? new NeutronFlightsPayload.Hit(how, at, way.normalize(), state) : aboard(how, at, way.normalize(), state, block));
        }
    }

    /** Also where aboard it is, as the ship is drawn a little behind where she is. */
    private static NeutronFlightsPayload.Hit aboard(int how, Vec3 at, Vec3 way, int state, Contact block) {
        Hull hull = block.hull();
        Ships.Spot spot = Ships.get().spotOf(hull.host(), block.at().block());
        Vec3 offset = hull.motion().onShipAt(at, block.share()).subtract(Vec3.atLowerCornerOf(block.at().block()));
        return new NeutronFlightsPayload.Hit(how, at, way, state, spot.ship(), Vec3.atLowerCornerOf(spot.block()).add(offset));
    }

    private NeutronFlightsPayload newsOf(Round round) {
        return news.computeIfAbsent(round.level.dimension(), d -> new NeutronFlightsPayload(new ArrayList<>(), new ArrayList<>(), new ArrayList<>()));
    }

    /** What happened since {@link #endSync} that somebody at this place can see. */
    NeutronFlightsPayload newsFor(ResourceKey<Level> dimension, Vec3 eye) {
        NeutronFlightsPayload all = news.get(dimension);
        return all == null ? NO_NEWS : new NeutronFlightsPayload(
            all.rounds().stream().filter(r -> r.concerns(eye)).toList(), all.ends().stream().filter(e -> e.at().closerThan(eye, 2.0 * SEEN_FROM)).toList(),
            all.hits().stream().filter(h -> h.at().closerThan(eye, SEEN_FROM)).toList()
        );
    }

    void endSync() {
        news.clear();
        if (clouds.ifMade() instanceof Clouds hanging) {
            hanging.endSync(ran);
        }
    }

    private static Way way(NativeSimBridge.SimEvent at, NativeSimBridge.SimEvent way) {
        Vec3 from = new Vec3(
            at.a() + (double) Float.intBitsToFloat((int) way.primaryU64()),
            at.b() + (double) Float.intBitsToFloat((int) (way.primaryU64() >>> 32)),
            at.c() + (double) way.posX()
        );
        Vec3 to = from.add(way.posY(), way.posZ(), Float.intBitsToFloat(way.d()));
        return new Way(
            (int) at.primaryU64(), (int) (at.primaryU64() >>> 32), from, to,
            (at.d() >> 16 & 1) != 0, (at.d() >> 17 & 1) != 0, (at.d() >> 18 & 1) != 0
        );
    }

    private static void hurt(ServerLevel level, @Nullable Entity shooter, int id, float damage) {
        Entity body = level.getEntityOrPart(id);
        if (body != null) {
            body.hurt(new DamageSource(level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(SHELL), shooter), damage);
        }
    }

    /**
     * Changes the world. Only when no answer of Rust is being read, as an explosion may ask shields.
     *
     * @param runs false while the game is frozen; then what still has to go waits too
     */
    void carryOut(boolean runs) {
        ran = runs;
        long start = System.nanoTime();
        ticks++;
        tried = 0;
        List<Runnable> now = new ArrayList<>(answered);
        now.addAll(decided);
        answered.clear();
        decided.clear();
        now.forEach(Runnable::run);
        asked.clear();
        if (runs) {
            breaking.work(MOST_BROKEN, MOST_OF_A_SHIP, this::carryOut);
            shootAway();
        }
        lastWorkNanos = workNanos + System.nanoTime() - start;
    }
}
