package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.block.ShieldPeople;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.mixin.AbstractArrowAccessor;
import dev.projectneutron.neutron.mixin.LargeFireballAccessor;
import dev.projectneutron.neutron.mixin.ProjectileAccessor;
import dev.projectneutron.neutron.net.NeutronShieldsPayload;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Dome;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Hit;
import dev.projectneutron.neutron.net.NeutronShieldsPayload.Push;
import dev.projectneutron.neutron.net.PlayerSyncState;
import dev.projectneutron.neutron.net.NeutronSimEventsPayload.AudioCueDto;
import dev.projectneutron.neutron.net.NeutronSimEventsPayload.VfxCueDto;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.AbstractHurtingProjectile;
import net.minecraft.world.entity.projectile.LargeFireball;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.projectile.SmallFireball;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.entity.projectile.windcharge.AbstractWindCharge;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.LongPredicate;
import java.util.function.LongSupplier;
import java.util.function.ObjDoubleConsumer;

/**
 * The game's side of shields: which projectors are loaded, what they are fed, and what flies at them. Rust decides
 * everything else ({@code shield_bank.rs}).
 *
 * <p>The order of a tick, before anything in the world moves: what changed about projectors goes to Rust, then every
 * arrow and fireball that comes near a shield, then time passes. Each of them is one shot, however many shields it may
 * meet, and whatever Minecraft would let it hit first comes first. Explosions ask for themselves when they happen, by a
 * way of their own that touches nothing but the shields around ({@link NativeSimBridge#sendShieldsNow}). After the
 * world's tick each player is told once what looks different.
 *
 * <p>Shields, helpers and spaces get numbers that are never used twice while the server runs. A space is one ship, or
 * the ground of one dimension.
 */
final class ShieldSystem {
    /** An explosion reaches twice its radius. */
    private static final float BLAST_REACH = 2.0f;
    /**
     * How far from its middle an explosion reaches blocks, for each block of its radius. Minecraft sends out rays with up
     * to 1.3 times the radius, which lose at least 0.225 for each 0.3 blocks. Rounded up.
     */
    private static final double BLAST_BLOCK_REACH = 1.734;
    /** From any point of a block to its middle, rounded up. */
    private static final double HALF_DIAGONAL = 0.867;
    /** The most commands one shield needs, and so many are kept free for the end of a batch. */
    private static final int ROOM = 6;
    private static final Vec2[] NO_SHEETS = {};
    /** So often it is looked whether a ship was built on. */
    private static final int LOOK_TICKS = 20;
    /** Who builds on and on gets a new shield after so many looks, though it does not rest. */
    private static final int MOST_LOOKS = 10;
    /** A shot that comes this close may touch a shield, for all that rounding and the ship's own turn can do. */
    private static final double MARGIN = 0.5;
    /** So many hits of one shield players see in one tick. */
    private static final int HITS_SHOWN = 8;
    /** Minecraft gives everybody this much more room when it looks whom a shot hits. */
    private static final float BODY_MARGIN = 0.3f;
    /** So far before a shield a shot is put that waits for it. */
    private static final double BEFORE_SHIELD = 0.02;


    private record Place(ResourceKey<Level> dimension, long shipId) {}

    private static final class Space {
        final int number;
        final ServerLevel level;
        final long shipId;
        final List<Shield> shields = new ArrayList<>();
        /** The same shields by the section of 16 blocks their centre is in: the ground of a world may hold thousands. */
        final Long2ObjectMap<List<Shield>> bySection = new Long2ObjectOpenHashMap<>();
        /** How the ship moves in this tick; null if it is not loaded. */
        @Nullable ShipMotion motion;
        /** What {@link Ships.Ship#blocksMark} said when the body was made, and at the last look. */
        long madeFor;
        long lastMark;
        /** So often it was seen to be another ship than the body was made for. */
        int looks;
        boolean isMade;
        /** The body round all of her, its middle counted from the ship's corner; null before the first. */
        @Nullable ShieldBody body;
        ShieldFit.@Nullable Fit fit;
        boolean isOfSheets;
        /** The same as what a shot is asked about. */
        @Nullable Target oval;
        /** From a place aboard, counted from the ship's corner, to the same in its level. */
        final Vec3i offset;

        Space(int number, ServerLevel level, long shipId, Vec3i offset) {
            this.number = number;
            this.level = level;
            this.shipId = shipId;
            this.offset = offset;
        }

        boolean isShip() {
            return shipId != Ships.GROUND;
        }

        BlockPos aboard(BlockPos inLevel) {
            return inLevel.subtract(offset);
        }
    }

    private static final class Shield {
        final int id;
        final ShieldSource source;
        /** In the level that the ship's blocks are in, as all places here. */
        final BlockPos block;
        final Vec3 center;
        /** Counted from the center of its block. */
        ShieldBody body;
        /** Whether Rust has another body of it, or none. */
        boolean reshaped;
        final Space space;
        /** What Rust knows of it. */
        boolean placed;
        int type = -1;
        ShieldPeople people = ShieldPeople.PLAIN;
        float power = Float.NaN;
        int step;
        boolean refused;
        /** What a hit since the last sync did, for its sound. */
        boolean hit;
        boolean bounced;
        boolean broke;
        Vec3 hitAt = Vec3.ZERO;
        /** All hits since the last sync, for the eye. */
        final List<Hit> hits = new ArrayList<>();
        /** How far each of its sheets of light is to be from its place; null if it has none. */
        Vec2 @Nullable [] goals;
        /** How those sheets move that are not at rest, by their number. */
        final Map<Integer, SheetWay> ways = new TreeMap<>();
        /** The sheets that were told to go somewhere else since the last sync. */
        final List<Push> pushes = new ArrayList<>();

        Shield(int id, ShieldSource source, BlockPos block, ShieldBody body, Space space) {
            this.id = id;
            this.source = source;
            this.body = body;
            this.block = block;
            this.center = Vec3.atCenterOf(block);
            this.space = space;
        }
    }

    private static final class Helper {
        final int id;
        final BlockPos block;
        final Space space;
        float bonus;

        Helper(int id, BlockPos block, Space space) {
            this.id = id;
            this.block = block;
            this.space = space;
        }
    }

    /** An arrow or fireball, and how far each ship and the ground have seen it fly. */
    private static final class Flight {
        final Projectile shot;
        long sweptAt = -1L;
        /** In the coordinates of the ship's level, for those spaces with a shield near by. The next sweep starts there, so nothing slips through. */
        final Map<Space, Vec3> seenTo = new IdentityHashMap<>(2);
        /**
         * Somebody is in its way before a shield, and only Minecraft knows whether that stops it: it may pierce or spare
         * them. So in this tick it gets no farther than to the shield, whose turn is in the next.
         */
        List<Path> guards = List.of();
        Vec3 guardedFrom = Vec3.ZERO;
        Vec3 guardedWay = Vec3.ZERO;
        /** It was left right before a shield, with everybody on the way behind it. */
        boolean atShield;

        Flight(Projectile shot) {
            this.shot = shot;
        }
    }

    /**
     * What a shot is asked about: one shield, or the oval round a whole ship, whichever of her projectors holds it.
     *
     * @param number of the shield or of the space
     * @param center of its block or, for a ship, of her oval; the body is counted from there
     * @param one    null for a ship
     */
    private record Target(int number, Space space, Vec3 center, ShieldBody body, @Nullable Shield one) {}

    /** One target a shot may meet, the flight in the world, and how it looks from there, see {@link ShieldWay}. */
    private record Path(Target target, Vec3 start, Vec3 end, Vec3[] seen) {}

    private final Map<ShieldSource, Shield> shields = new LinkedHashMap<>();
    private final Int2ObjectMap<Shield> byId = new Int2ObjectOpenHashMap<>();
    private final Map<BlockEntity, Helper> helpers = new LinkedHashMap<>();
    private final Int2ObjectMap<Helper> helpersById = new Int2ObjectOpenHashMap<>();
    private final Map<Place, Space> spaces = new LinkedHashMap<>();
    private final Map<Projectile, Flight> flights = new LinkedHashMap<>();

    private final Set<Shield> changed = new LinkedHashSet<>();
    private final Set<Helper> changedHelpers = new LinkedHashSet<>();
    private final IntArrayList removed = new IntArrayList();
    private final IntArrayList removedHelpers = new IntArrayList();
    /** Turned away for want of room, in the order they came. */
    private final Set<Shield> waiting = new LinkedHashSet<>();
    private final Set<Helper> waitingHelpers = new LinkedHashSet<>();
    private int freed;
    private int freedHelpers;
    private boolean clearFirst;
    private int lastNumber;
    private long motionsOf = -1L;

    /** Shields that changed since players were last told, each once. */
    private final Set<Shield> news = new LinkedHashSet<>();
    /** Those with sheets of light that are not at rest. */
    private final Set<Shield> gliding = new LinkedHashSet<>();
    private final Set<ResourceKey<Level>> stale = new LinkedHashSet<>();

    private final ShotQueue<Flight> shots = new ShotQueue<>(ROOM);
    private final List<Path> paths = new ArrayList<>();
    private final List<Target> near = new ArrayList<>();
    private final List<Held> held = new ArrayList<>();
    private int blasts;
    /** Everything shields cost in this tick. */
    private long workNanos;
    private long longestNanos;
    /** Counted all the time and never set back, see {@link ExplosionMeter.Work}. */
    private int looks;
    private int blockLooks;
    /** Only while a test measures. */
    private @Nullable ExplosionMeter meter;
    private int lastBlasts;
    private long lastWorkNanos;
    private long lastLongestNanos;

    private final ShieldTuning tuning = ShieldTuning.SHIPPED;
    private final NeutronSimManager manager;
    private final Runnable sendNow = this::sendNow;

    ShieldSystem(NeutronSimManager manager) {
        this.manager = manager;
    }

    /** The blocks carry their shields. Those in a stored simulation belong to blocks that are not loaded yet. */
    void start() {
        clearFirst = true;
    }

    void clear() {
        shields.clear();
        byId.clear();
        helpers.clear();
        helpersById.clear();
        spaces.clear();
        flights.clear();
        changed.clear();
        changedHelpers.clear();
        removed.clear();
        removedHelpers.clear();
        waiting.clear();
        waitingHelpers.clear();
        freed = 0;
        freedHelpers = 0;
        news.clear();
        gliding.clear();
        stale.clear();
        shots.clear();
        forgetAsked();
        motionsOf = -1L;
        clearFirst = false;
    }

    /** What was found for the last question. Each of them leads to a world, which could not go while it is here. */
    private void forgetAsked() {
        paths.clear();
        near.clear();
        held.clear();
    }

    // --- Blocks come, change and go ---

    /** Call when a projector is loaded or anything about it changed. */
    void update(ShieldSource source) {
        if (!(source.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Shield shield = shields.get(source);
        if (shield == null) {
            Ships.Spot spot = Ships.get().spotOf(level, source.block());
            if (spot == null) {
                return;
            }
            BlockPos block = source.block().getBlockPos();
            shield = new Shield(++lastNumber, source, block, ShieldBody.ball(tuning.radius(source.maker())), spaceOf(level, spot, block));
            shields.put(source, shield);
            byId.put(shield.id, shield);
            shield.space.shields.add(shield);
            shield.space.bySection.computeIfAbsent(SectionPos.asLong(shield.block), s -> new ArrayList<>()).add(shield);
        }
        if (source.isActive()) {
            wear(shield); // it may have been tuned only now
            dress(shield.space);
            changed.add(shield);
        }
    }

    /** Only for blocks of the server: a client in the same process has projectors as well, on a thread of its own. */
    void remove(ShieldSource source) {
        if (source.getLevel() instanceof ServerLevel) {
            Shield shield = shields.get(source);
            if (shield != null) {
                keepExact(shield);
                shields.remove(source);
                drop(shield);
            }
        }
    }

    private void drop(Shield shield) {
        byId.remove(shield.id);
        changed.remove(shield);
        waiting.remove(shield);
        news.remove(shield);
        gliding.remove(shield);
        if (shield.placed) {
            removed.add(shield.id);
            freed++;
        }
        shield.space.shields.remove(shield);
        List<Shield> section = shield.space.bySection.get(SectionPos.asLong(shield.block));
        section.remove(shield);
        if (section.isEmpty()) {
            shield.space.bySection.remove(SectionPos.asLong(shield.block));
        }
        dress(shield.space);
        dropIfEmpty(shield.space);
        stale.add(shield.space.level.dimension());
    }

    /** See {@link NeutronSimManager#reportShieldBonus}. */
    void report(BlockEntity block, float bonus) {
        if (!(block.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Helper helper = helpers.get(block);
        if (bonus > 0.0f && Float.isFinite(bonus)) {
            if (helper == null) {
                Ships.Spot spot = Ships.get().spotOf(level, block);
                if (spot == null) {
                    return;
                }
                helper = new Helper(++lastNumber, block.getBlockPos(), spaceOf(level, spot, block.getBlockPos()));
                helpers.put(block, helper);
                helpersById.put(helper.id, helper);
            }
            if (helper.bonus != bonus) {
                helper.bonus = bonus;
                changedHelpers.add(helper);
            }
        } else if (helper != null) {
            helpers.remove(block);
            drop(helper);
        }
    }

    private void drop(Helper helper) {
        helpersById.remove(helper.id);
        changedHelpers.remove(helper);
        if (!waitingHelpers.remove(helper)) {
            removedHelpers.add(helper.id);
            freedHelpers++;
        }
        dropIfEmpty(helper.space);
    }

    void releaseShip(long shipId) {
        List.copyOf(shields.values()).stream().filter(s -> s.space.shipId == shipId).forEach(s -> remove(s.source));
        for (Map.Entry<BlockEntity, Helper> entry : List.copyOf(helpers.entrySet())) {
            if (entry.getValue().space.shipId == shipId) {
                helpers.remove(entry.getKey());
                drop(entry.getValue());
            }
        }
    }

    private Space spaceOf(ServerLevel level, Ships.Spot spot, BlockPos inLevel) {
        return spaces.computeIfAbsent(new Place(level.dimension(), spot.ship()), p -> new Space(++lastNumber, level, p.shipId, inLevel.subtract(spot.block())));
    }

    private void dropIfEmpty(Space space) {
        if (space.shields.isEmpty() && helpers.values().stream().noneMatch(h -> h.space == space)) {
            spaces.remove(new Place(space.level.dimension(), space.shipId));
            flights.values().forEach(f -> f.seenTo.remove(space));
        }
    }

    // --- Exact state, for saves ---

    /** Gives a projector the exact strength and waits of its shield, if Rust has it. */
    void keepExact(ShieldSource source) {
        Shield shield = shields.get(source);
        if (shield != null) {
            keepExact(shield);
        }
    }

    private void keepExact(Shield shield) {
        NativeSimBridge bridge = manager.bridge();
        int at = bridge == null || !shield.placed ? -1 : bridge.mirrorIndex(shield.id);
        if (at >= 0) {
            shield.source.charge().keep(bridge.mirrorStrength(at), bridge.mirrorFullStrength(at), bridge.mirrorQuietSeconds(at), bridge.mirrorBroken(at), bridge.mirrorBrokenSeconds(at));
        }
    }

    /** Minecraft writes only chunks that changed, and a shield that recharges changes nothing it knows of. */
    void beforeSaving(ChunkAccess chunk) {
        for (BlockPos pos : chunk.getBlockEntitiesPos()) {
            if (chunk.getBlockEntity(pos) instanceof ShieldSource source && source.isActive()) {
                chunk.setUnsaved(true);
                return;
            }
        }
    }

    void beforeLastSave() {
        shields.keySet().forEach(ShieldSource::setChanged);
    }

    // --- Java to Rust ---

    /** Queues all that changed, before anything that depends on it. A full slab goes off and is filled again. */
    private void queueChanges(ShieldCommands out, Runnable send) {
        if (clearFirst) {
            makeRoom(out, send);
            out.clearAll();
            clearFirst = false;
        }
        while (!removed.isEmpty()) {
            makeRoom(out, send);
            out.remove(removed.popInt());
        }
        while (!removedHelpers.isEmpty()) {
            makeRoom(out, send);
            out.helper(removedHelpers.popInt(), 0, false, BlockPos.ZERO, 0.0f);
        }
        freed = readmit(waiting, changed, freed);
        freedHelpers = readmit(waitingHelpers, changedHelpers, freedHelpers);
        while (!changed.isEmpty()) {
            makeRoom(out, send);
            Shield shield = changed.iterator().next();
            changed.remove(shield);
            if (!waiting.contains(shield)) { // else all of it is told when it gets a place
                queue(out, shield);
            }
        }
        while (!changedHelpers.isEmpty()) {
            makeRoom(out, send);
            Helper h = changedHelpers.iterator().next();
            changedHelpers.remove(h);
            out.helper(h.id, h.space.number, h.space.isShip(), h.space.aboard(h.block), h.bonus);
        }
    }

    /** For each place that became free one that was turned away tries again. */
    private static <T> int readmit(Set<T> waiting, Set<T> changed, int places) {
        for (var it = waiting.iterator(); it.hasNext() && places > 0; places--) {
            changed.add(it.next());
            it.remove();
        }
        return 0;
    }

    private static void makeRoom(ShieldCommands out, Runnable send) {
        if (out.room() < ROOM) {
            send.run();
        }
    }

    private void queue(ShieldCommands out, Shield shield) {
        ShieldSource source = shield.source;
        int type = source.shieldType();
        if (!shield.placed) {
            out.place(shield.id, shield.space.number, shield.space.isShip(), shield.space.aboard(shield.block), source.maker(), type);
            ShieldCharge held = source.charge();
            out.restore(shield.id, held.strength(), held.fullStrength(), held.quietSeconds(), held.brokenSeconds(), held.isBroken());
            shield.placed = true;
            if (shield.refused) { // players near by were told of no shield here
                shield.refused = false;
                stale.add(shield.space.level.dimension());
            }
            shield.step = held.step();
            shield.reshaped = !shield.body.equals(ShieldBody.ball(tuning.radius(source.maker())));
        } else if (shield.type != type) {
            out.tune(shield.id, type);
        }
        if (shield.reshaped) {
            shield.reshaped = false;
            out.body(shield.id, shield.body);
        }
        if (shield.type != type || shield.people != source.people()) {
            shield.type = type;
            shield.people = source.people();
            stale.add(shield.space.level.dimension());
        }
        float power = source.power();
        if (shield.power != power) {
            shield.power = power;
            out.power(shield.id, power);
        }
    }

    /**
     * The shield of a ship goes round all of her. Looks now and then whether a ship was built on, and makes a new body when
     * nothing has changed since the look before, or when she has been built on for long. The first body comes at once, or shots would
     * pass where it is missing. Ships look in different ticks.
     */
    void shapeShips(long tick) {
        for (Space space : spaces.values()) {
            if (!space.isShip() || space.isMade && (tick + space.number) % LOOK_TICKS != 0 || space.shields.stream().noneMatch(ShieldSystem::isRoundShip)) {
                continue;
            }
            Ships.Ship ship = Ships.get().byId(space.level, space.shipId);
            long mark = ship == null ? 0L : ship.blocksMark();
            boolean rests = !space.isMade || mark == space.lastMark;
            space.lastMark = mark;
            if (ship == null || space.isMade && mark == space.madeFor) {
                space.looks = 0;
            } else if (rests || ++space.looks >= MOST_LOOKS) {
                space.looks = 0;
                space.isMade = true;
                space.madeFor = mark;
                shape(space, ship);
            }
        }
    }

    /**
     * Before anybody asks about shields between two ticks, or is told of them: who waited gets the place that became free, and a ship that has just come has
     * her body. So what is asked, and what Rust is told before it, fit together.
     */
    private void makeReady(ResourceKey<Level> dimension) {
        freed = readmit(waiting, changed, freed);
        for (Space space : spaces.values()) {
            if (space.level.dimension() == dimension && space.isShip() && space.body == null && space.shields.stream().anyMatch(ShieldSystem::isRoundShip)
                && Ships.get().byId(space.level, space.shipId) instanceof Ships.Ship ship) {
                shape(space, ship);
            }
        }
    }

    private static boolean isRoundShip(Shield shield) {
        return shield.space.isShip() && shield.source.maker() == ShieldSource.Maker.PROJECTOR && shield.source.isActive();
    }

    private void shape(Space space, Ships.Ship ship) {
        ShieldFit.Outline outline = new ShieldFit.Outline();
        Vec3i corner = space.offset;
        ship.eachColumn((x, z, low, high) -> outline.add(x - corner.getX(), z - corner.getZ(), low - corner.getY(), high - corner.getY()));
        if (!outline.isEmpty()) {
            space.fit = ShieldFit.around(outline);
            space.isOfSheets = hasSheets(space);
            putOn(space);
        }
    }

    /** A ship has sheets if the first of her projectors is dwarven. */
    private static boolean hasSheets(Space space) {
        for (Shield shield : space.shields) {
            if (isRoundShip(shield)) {
                return shield.source.people() == ShieldPeople.DWARF;
            }
        }
        return false;
    }

    /** Another people may have taken over her shield. */
    private void dress(Space space) {
        if (space.fit != null && hasSheets(space) != space.isOfSheets && space.shields.stream().anyMatch(ShieldSystem::isRoundShip)) {
            space.isOfSheets = !space.isOfSheets;
            putOn(space);
        }
    }

    private void putOn(Space space) {
        space.body = space.isOfSheets ? space.fit.sheets() : space.fit.oval();
        space.oval = new Target(space.number, space, space.body.middle().add(Vec3.atLowerCornerOf(space.offset)), space.body.at(Vec3.ZERO), null);
        space.shields.forEach(this::wear);
    }

    /** Gives a shield the body round its ship, if it goes round one and there is a body yet. */
    private void wear(Shield shield) {
        ShieldBody made = shield.space.body;
        if (made == null || !isRoundShip(shield)) {
            return;
        }
        ShieldBody body = made.at(made.middle().add(Vec3.atLowerCornerOf(shield.space.offset)).subtract(shield.center));
        if (!body.equals(shield.body)) {
            if (body.sheets() == null || shield.body.sheets() == null || !body.sheets().equals(shield.body.sheets())) {
                shield.goals = body.sheets() == null ? null : new Vec2[ShieldSheets.COUNT]; // as in Rust, all of a new body are at rest
                shield.ways.clear();
                shield.pushes.clear();
                shield.hits.clear(); // they were told as places on the old body
                if (shield.goals != null) {
                    Arrays.fill(shield.goals, Vec2.ZERO);
                }
            }
            shield.body = body;
            shield.reshaped = true;
            changed.add(shield);
            stale.add(shield.space.level.dimension());
        }
    }

    /** All that belongs into any batch before its own commands. */
    void queueChanges(NativeSimBridge bridge) {
        queueChanges(bridge.shields(), manager::sendFullBatch);
    }

    // --- Rust to Java ---

    void accept(NativeSimBridge.SimEvent event) {
        switch (event.opcode()) {
            case NativeSimBridge.EVT_SHIELD_STATE -> {
                Shield shield = byId.get(event.tagOrBloc());
                if (shield != null) {
                    changedStep(shield, event.shieldStep());
                }
            }
            case NativeSimBridge.EVT_SHIELD_SHEET -> {
                Shield shield = byId.get(event.tagOrBloc());
                int sheet = event.shieldSheetMoved();
                if (shield != null && shield.goals != null && sheet < ShieldSheets.COUNT) {
                    SheetWay way = event.shieldSheetWay();
                    shield.goals[sheet] = way.goal();
                    shield.ways.put(sheet, way);
                    shield.pushes.add(Push.of(shield.id, sheet, way));
                    gliding.add(shield);
                    news.add(shield);
                }
            }
            case NativeSimBridge.EVT_SHIELD_HIT -> {
                Shield shield = byId.get(event.shieldId());
                Vec3 seen = new Vec3(event.posX() - 0.5, event.posY() - 0.5, event.posZ() - 0.5);
                if (shield != null && (event.shieldFlags() & NativeSimBridge.SHIELD_BY_ROUND) != 0) {
                    wasHit(shield, shield.space.motion == null ? shield.center.add(seen) : ShieldWay.onShip(shield.space.motion, shield.body, shield.center, seen, event.shieldHitTime()), event.shieldFlags());
                } else if (shield != null && shots.get(event.tagOrBloc()) instanceof Flight flight) {
                    wasHit(shield, stop(flight, shield, seen, event.shieldHitTime(), event.shieldBounced(), event.shieldSheet()), event.shieldFlags());
                }
            }
            case NativeSimBridge.EVT_SHIELD_REFUSED -> refuse(event.tagOrBloc(), event.shieldRefusedIsHelper(), event.primaryU64());
            default -> { }
        }
    }

    private void changedStep(Shield shield, int step) {
        if (shield.step != step) {
            shield.step = step;
            news.add(shield);
        }
        shield.source.setChanged();
    }

    /** All sheets of light move as Rust has just moved them: it tells first and moves them then. Call it after the events of each step of time, not of a batch that only brings commands. */
    void stepped() {
        gliding.removeIf(shield -> {
            shield.ways.replaceAll((sheet, way) -> way.after(1.0f));
            shield.ways.values().removeIf(SheetWay::isAtRest);
            return shield.ways.isEmpty();
        });
    }

    /** If there are too many, the lightest is not shown. The one that broke the shield always is. */
    static void show(List<Hit> hits, Hit hit) {
        if (hits.size() == HITS_SHOWN) {
            Hit least = Collections.min(hits, Comparator.comparingDouble(Hit::matters));
            if (least.matters() >= hit.matters()) {
                return;
            }
            hits.remove(least);
        }
        hits.add(hit);
    }

    private void wasHit(Shield shield, Vec3 point, int flags) {
        shield.hit = true;
        shield.hitAt = point;
        show(shield.hits, Hit.on(shield.id, shield.body, NativeSimBridge.sheetOf(flags), point.subtract(shield.center).subtract(shield.body.middle()), NativeSimBridge.blowOf(flags)).breaking((flags & NativeSimBridge.SHIELD_BROKE) != 0));
        shield.bounced = (flags & NativeSimBridge.SHIELD_BOUNCED) != 0;
        if (news.add(shield)) {
            shield.source.setChanged(); // also if nobody can see it: the wait begins anew
        }
        if ((flags & NativeSimBridge.SHIELD_BROKE) != 0) {
            shield.broke = true;
            shield.step = NeutronShieldsPayload.STEP_BROKEN;
        }
    }

    private void refuse(int id, boolean isHelper, long most) {
        if (isHelper) {
            Helper helper = helpersById.get(id);
            if (helper != null && waitingHelpers.add(helper)) {
                Neutron.LOGGER.warn("There is no room for the block at {} to help shields: {} are the most", helper.block, most);
            }
        } else if (byId.get(id) instanceof Shield shield) {
            shield.placed = false;
            shield.power = Float.NaN;
            waiting.add(shield);
            stale.add(shield.space.level.dimension());
            if (!shield.refused) {
                shield.refused = true;
                Neutron.LOGGER.warn("There is no room for the shield at {}: {} are the most a server can hold", shield.block, most);
            }
        }
    }

    boolean isRefused(ShieldSource source) {
        return shields.get(source) instanceof Shield shield && waiting.contains(shield);
    }

    int count() {
        int active = 0;
        for (ShieldSource source : shields.keySet()) {
            active += source.isActive() ? 1 : 0;
        }
        return active;
    }

    // --- To the players ---

    boolean isStale(ResourceKey<Level> dimension) {
        return stale.contains(dimension);
    }

    /** @param eye leaves out what is on the ground too far from here; null: takes all. Ships come and go for a player as they track them. */
    List<Dome> domes(ResourceKey<Level> dimension, LongPredicate visibleShips, @Nullable Vec3 eye) {
        makeReady(dimension);
        List<Dome> domes = new ArrayList<>();
        for (Shield s : shields.values()) {
            boolean near = eye == null || s.space.isShip() || s.center.closerThan(eye, PlayerSyncState.SHIELDS_TOLD + s.body.reach());
            if (near && s.space.level.dimension() == dimension && visibleShips.test(s.space.shipId) && dome(s) instanceof Dome dome) {
                domes.add(dome);
            }
        }
        return domes;
    }

    /** A shield as it is now, or null if there is none with this number. */
    @Nullable Dome dome(int id) {
        return byId.get(id) instanceof Shield shield ? dome(shield) : null;
    }

    private @Nullable Dome dome(Shield s) {
        ShieldSource p = s.source;
        return !p.isActive() || waiting.contains(s) ? null : new Dome(
            s.id, s.space.shipId, s.space.aboard(s.block), s.body, p.shieldType(), p.people(), s.placed ? s.step : p.charge().step()
        );
    }

    /** How the sheets of light of this shield move that are not at rest. */
    List<Push> pushed(int id) {
        return byId.get(id) instanceof Shield shield ? shield.ways.entrySet().stream().map(way -> Push.of(id, way.getKey(), way.getValue())).toList() : List.of();
    }

    /** Each shield that looks different since the last sync, once, and where it was hit, with how far that shield is from the eye: below 0 inside. */
    void eachNews(ResourceKey<Level> dimension, Vec3 eye, IntConsumer tell, ObjDoubleConsumer<Hit> tellHit, Consumer<Push> tellPush) {
        for (Shield shield : news) {
            if (shield.space.level.dimension() == dimension) {
                tell.accept(shield.id);
                shield.pushes.forEach(tellPush);
                ShipMotion motion = shield.hits.isEmpty() ? null : ShipMotion.of(shield.space.level, shield.space.shipId);
                if (motion != null) {
                    double away = shield.body.gap(motion.onShipAt(eye, 0.0).subtract(shield.center));
                    shield.hits.forEach(hit -> tellHit.accept(hit, away));
                }
            }
        }
    }

    /** One sound for each shield that was hit since the last sync, and sparks where something bounced. */
    void sound(ServerLevel level, List<AudioCueDto> sounds, List<VfxCueDto> sparks) {
        for (Shield s : news) {
            if (!s.hit || s.space.level != level) {
                continue;
            }
            Vec3 aboard = s.hitAt.subtract(Vec3.atLowerCornerOf(s.space.offset));
            float x = (float) aboard.x;
            float y = (float) aboard.y;
            float z = (float) aboard.z;
            int style = NativeSimBridge.EMPIRE_INDEPENDENT;
            if (s.broke) {
                sounds.add(new AudioCueDto(NativeSimBridge.SOUND_SHIELD_OVERLOAD_SHATTER, NativeSimBridge.AUDIO_PRIORITY_P0_CRITICAL, style, s.space.shipId, x, y, z, 1.25f, 1.0f, 0.0f, 0));
            } else if (s.bounced) {
                sounds.add(new AudioCueDto(NativeSimBridge.SOUND_ARMOR_RICOCHET, NativeSimBridge.AUDIO_PRIORITY_P1_COMBAT, style, s.space.shipId, x, y, z, 1.0f, 1.15f, 0.0f, 0));
                sparks.add(new VfxCueDto(NativeSimBridge.VFX_RICOCHET_SPARKS, style, s.space.shipId, x, y, z, 1.0f));
            } else {
                // The weaker it is, the higher it rings.
                float weakness = 1.0f - Math.min(1.0f, (float) s.step / NeutronShieldsPayload.STRENGTH_STEPS);
                sounds.add(new AudioCueDto(NativeSimBridge.SOUND_SHIELD_HEX_HIT, NativeSimBridge.AUDIO_PRIORITY_P1_COMBAT, style, s.space.shipId, x, y, z, 0.95f, 0.85f + 0.6f * weakness, 0.0f, 0));
            }
        }
    }

    void endSync() {
        for (Shield shield : news) {
            shield.source.setChanged(); // once more, for all that came after a save within the tick
            shield.hit = false;
            shield.hits.clear();
            shield.pushes.clear();
            shield.bounced = false;
            shield.broke = false;
        }
        news.clear();
        stale.clear();
        forgetAsked();
        lastBlasts = blasts;
        lastWorkNanos = workNanos;
        blasts = 0;
        workNanos = 0L;
        lastLongestNanos = longestNanos;
        longestNanos = 0L;
    }

    /** For the time that shields cost outside of explosions. */
    void addWork(long nanos) {
        workNanos += nanos;
    }

    /** Explosions that asked shields in the last tick. */
    int lastBlasts() {
        return lastBlasts;
    }

    /** Everything shields cost in the last tick, also for explosions that had nothing to ask. */
    long lastWorkMicros() {
        return lastWorkNanos / 1000L;
    }

    /** The most one explosion took in the last tick. Far more than the others means that the whole game stood still. */
    long lastLongestMicros() {
        return lastLongestNanos / 1000L;
    }

    /** Measures these explosions and what shields take of them. Both run on the thread that calls this and on no other. */
    ExplosionMeter.Result measure(LongSupplier clock, Runnable explosions) {
        NativeSimBridge bridge = manager.bridge();
        meter = new ExplosionMeter(clock, () -> new ExplosionMeter.Work(looks, bridge.shieldsAsked(), bridge.shieldCalls(), blockLooks));
        try {
            return meter.measure(explosions);
        } finally {
            meter = null;
        }
    }

    // --- Shots ---

    void track(Entity entity) {
        if (entity.level() instanceof ServerLevel && (entity instanceof AbstractArrow || entity instanceof AbstractHurtingProjectile)) {
            flights.put((Projectile) entity, new Flight((Projectile) entity));
        }
    }

    void untrack(Entity entity) {
        if (entity.level() instanceof ServerLevel && entity instanceof Projectile) {
            flights.remove(entity);
        }
    }

    /** How each ship with a shield moves in this tick. Asked once, before anything moves. */
    private void lookAtShips(long tick) {
        if (motionsOf != tick) {
            motionsOf = tick;
            for (Space space : spaces.values()) {
                space.motion = space.shields.isEmpty() ? null : ShipMotion.of(space.level, space.shipId);
            }
        }
    }

    /** See {@link NeutronSimManager#shieldsNear}. */
    void near(ServerLevel level, Vec3 start, Vec3 end, long tick, ShieldVisitor visit) {
        if (shields.isEmpty()) {
            return;
        }
        lookAtShips(tick);
        for (Space space : spaces.values()) {
            if (space.level == level && space.motion != null) {
                findNear(space, start, end);
                for (Target target : near) {
                    visit.near(target.number, target.body, ShieldWay.seen(space.motion, target.body, target.center, start, end));
                }
            }
        }
    }

    /** See {@link NeutronSimManager#shieldsRound}. Ships are where this tick takes them. */
    void round(ServerLevel level, Vec3 at, long tick, IntConsumer visit) {
        if (shields.isEmpty()) {
            return;
        }
        lookAtShips(tick);
        for (Space space : spaces.values()) {
            if (space.level == level && space.motion != null) {
                Vec3 here = space.motion.onShipAt(at, 1.0);
                findNear(space, here, here, 0.0);
                for (Target target : near) {
                    if (target.body.holds(here.subtract(target.center)) && stands(target)) {
                        visit.accept(target.number);
                    }
                }
            }
        }
    }

    /** See {@link NeutronSimManager#isSheltered}. Ships and sheets are where this tick takes them. */
    boolean covers(ServerLevel level, Vec3 blow, Vec3 place, IntSet cameThrough, long tick) {
        if (shields.isEmpty()) {
            return false;
        }
        lookAtShips(tick);
        for (Space space : spaces.values()) {
            if (space.level == level && space.motion != null) {
                Vec3 from = space.motion.onShipAt(blow, 1.0);
                Vec3 to = space.motion.onShipAt(place, 1.0);
                findNear(space, from, to, 0.0);
                for (Target target : near) {
                    if (stands(target) && target.body.covers(from.subtract(target.center), to.subtract(target.center), pushes(target), cameThrough.contains(target.number))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** How far each sheet of light is from its place now, if there are any. */
    private Vec2[] pushes(Target target) {
        if (target.body.sheets() == null) {
            return NO_SHEETS;
        }
        Vec2[] pushes = new Vec2[ShieldSheets.COUNT];
        Arrays.fill(pushes, Vec2.ZERO);
        if (holder(target.space) instanceof Shield shield) {
            shield.ways.forEach((sheet, way) -> pushes[sheet] = way.now());
        }
        return pushes;
    }

    /** Before anything moves: every way that leads near a shield in this tick. */
    void queueShots(NativeSimBridge bridge, long tick) {
        if (flights.isEmpty() || shields.isEmpty()) {
            return;
        }
        lookAtShips(tick);
        ShieldCommands out = bridge.shields();
        for (Flight flight : List.copyOf(flights.values())) {
            flight.sweptAt = tick;
            flight.guards = List.of();
            ServerLevel level = (ServerLevel) flight.shot.level();
            if (!flies(level, flight)) {
                flight.seenTo.clear();
                continue;
            }
            if (!level.tickRateManager().runsNormally() || !level.isPositionEntityTicking(flight.shot.blockPosition())) {
                continue; // it stands still in this tick
            }
            Vec3 at = Ships.get().inWorld(level, flight.shot.position());
            Vec3 way = flight.shot.getDeltaMovement();
            findPaths(level, flight, at, way);
            boolean atShield = flight.atShield;
            flight.atShield = false;
            if (paths.isEmpty()) {
                continue;
            }
            float limit = blockAfter(level, flight.shot, way);
            for (Path path : paths) {
                flight.seenTo.put(path.target.space, path.target.space.motion.onShipAt(path.start.lerp(path.end, limit), limit));
            }
            double body = atShield ? Double.POSITIVE_INFINITY : bodyAfter(level, flight.shot, way, limit);
            if (body <= limit) {
                flight.guards = List.copyOf(paths);
                flight.guardedFrom = flight.shot.position();
                flight.guardedWay = way;
                limit = (float) body;
            }
            int kind = flight.shot instanceof AbstractArrow ? NativeSimBridge.DMG_KINETIC_AP : NativeSimBridge.DMG_EXPLOSIVE_HE;
            List<ShotQueue.Way> ways = paths.stream().map(path -> new ShotQueue.Way(path.target.number, path.seen)).toList();
            shots.add(out, manager::sendFullBatch, flight, kind, damageOf(flight.shot, way.length()), limit, ways);
        }
    }

    // --- Shots that somebody else may stop before a shield ---

    /** Whether a shot is about to hit something that lies behind a shield it has not come through. */
    boolean isSheltered(Projectile shot, HitResult hit) {
        if (!(flights.get(shot) instanceof Flight flight) || flight.guards.isEmpty()) {
            return false;
        }
        double entry = guard(flight) instanceof Path path ? entry(path) : Double.POSITIVE_INFINITY;
        if (entry > 1.0) {
            return false;
        }
        Vec3 from = flight.guardedFrom;
        double after = hit instanceof EntityHitResult body ? distanceTo(body.getEntity(), from, from.add(flight.guardedWay))
            : Ships.get().inWorld((ServerLevel) shot.level(), hit.getLocation()).distanceTo(from);
        return after > entry * flight.guardedWay.length();
    }

    /** A shot that flew on past somebody waits right before the shield it reached. It is the shield's turn in the next tick. */
    void afterFlight(Projectile shot) {
        if (!(flights.get(shot) instanceof Flight flight) || flight.guards.isEmpty()) {
            return;
        }
        Path path = flies((ServerLevel) shot.level(), flight) ? guard(flight) : null;
        flight.guards = List.of();
        if (path == null) {
            return;
        }
        double entry = entry(path);
        double flown = shot.position().subtract(flight.guardedFrom).dot(flight.guardedWay) / flight.guardedWay.lengthSqr();
        if (flown > entry) {
            shot.setPos(ShieldWay.inWorld(path.target.space.motion, path.target.body, path.target.center, ShieldWay.before(path.seen, entry, BEFORE_SHIELD), 1.0));
            shot.hasImpulse = true;
            flight.seenTo.clear();
            flight.atShield = true;
        }
    }

    private double entry(Path path) {
        ShieldSheets sheets = path.target.body.sheets();
        if (sheets == null) {
            return ShieldWay.entry(path.seen, path.target.body);
        }
        Shield holds = holder(path.target.space);
        return holds == null ? Double.POSITIVE_INFINITY : ShieldWay.entry(path.seen, (from, to) -> sheets.entry(from, to, holds.goals));
    }

    /** Whose sheets of light stand round a ship: as in Rust, those of the shield with the lowest number. Null if none stand. */
    private @Nullable Shield holder(Space space) {
        return space.shields.stream().filter(s -> isRoundShip(s) && stands(s) && s.goals != null).min(Comparator.comparingInt(s -> s.id)).orElse(null);
    }

    /** The way to the first shield that a guarded shot comes to, of those that are up at this moment. */
    private @Nullable Path guard(Flight flight) {
        Path first = null;
        double best = 1.0;
        for (Path path : flight.guards) {
            double entry = entry(path);
            Shield one = path.target.one;
            if (entry <= best && stands(path.target)) {
                first = path;
                best = entry;
            }
        }
        return first;
    }

    void endBatch() {
        shots.clear();
    }

    private static boolean flies(ServerLevel level, Flight flight) {
        return !flight.shot.isRemoved() && !(flight.shot instanceof AbstractArrow && ((AbstractArrowAccessor) flight.shot).neutron$isStuck());
    }

    /**
     * Something that was launched after the sweep of this tick, as by a dispenser, would fly its first bit unseen. Near a
     * shield it waits for the next tick.
     */
    boolean mustWait(Entity entity, long tick) {
        if (!(entity instanceof Projectile) || shields.isEmpty() || !(flights.get(entity) instanceof Flight flight) || flight.sweptAt == tick || flight.shot.tickCount > 1) {
            return false;
        }
        ServerLevel level = (ServerLevel) entity.level();
        makeReady(level.dimension());
        for (Space space : spaces.values()) {
            if (space.level == level && !space.shields.isEmpty()) {
                space.motion = ShipMotion.of(level, space.shipId);
            }
        }
        findPaths(level, flight, Ships.get().inWorld(level, entity.position()), entity.getDeltaMovement());
        return !paths.isEmpty();
    }

    /** Fills {@link #paths} with the shields near this way. */
    private void findPaths(ServerLevel level, Flight flight, Vec3 at, Vec3 way) {
        paths.clear();
        for (Space space : spaces.values()) {
            if (space.level != level || space.motion == null) {
                continue;
            }
            Vec3 end = at.add(way);
            Vec3 seen = flight.seenTo.get(space);
            Vec3 start = seen != null ? space.motion.worldAt(seen, 0.0) : at;
            findNear(space, start, end);
            if (near.isEmpty()) {
                flight.seenTo.remove(space);
            }
            for (Target target : near) {
                paths.add(new Path(target, start, end, ShieldWay.seen(space.motion, target.body, target.center, start, end)));
            }
        }
    }

    /** Fills {@link #near} with the shields that something may touch on this way through the world in this tick. */
    private void findNear(Space space, Vec3 start, Vec3 end) {
        findNear(space, space.motion.onShipAt(start, 0.0), space.motion.onShipAt(end, 1.0), MARGIN + space.motion.bulge(start, end));
    }

    /** Fills {@link #near} with the shields that come within reach of the line from one point to the other. On the ground all are balls round their block. */
    private void findNear(Space space, Vec3 from, Vec3 to, double reach) {
        near.clear();
        if (space.isShip()) {
            addNear(space.shields, from, to, reach);
            Vec3 ahead = !space.isOfSheets ? to : to.add(to.subtract(from).scale(ShieldSheets.LOOK_AHEAD)); // so early a sheet begins to move
            if (space.oval != null && comesNear(space.oval.center, space.oval.body, from, ahead, reach) && mayStand(space)) {
                near.add(space.oval);
            }
            return;
        }
        double most = reach + tuning.largestRadius();
        int x0 = SectionPos.blockToSectionCoord(Math.min(from.x, to.x) - most);
        int x1 = SectionPos.blockToSectionCoord(Math.max(from.x, to.x) + most);
        int y0 = SectionPos.blockToSectionCoord(Math.min(from.y, to.y) - most);
        int y1 = SectionPos.blockToSectionCoord(Math.max(from.y, to.y) + most);
        int z0 = SectionPos.blockToSectionCoord(Math.min(from.z, to.z) - most);
        int z1 = SectionPos.blockToSectionCoord(Math.max(from.z, to.z) + most);
        if ((x1 - x0 + 1L) * (y1 - y0 + 1L) * (z1 - z0 + 1L) > space.bySection.size()) {
            addNear(space.shields, from, to, reach);
            return;
        }
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    List<Shield> here = space.bySection.get(SectionPos.asLong(x, y, z));
                    if (here != null) {
                        addNear(here, from, to, reach);
                    }
                }
            }
        }
    }

    /** Whether a projector that makes the oval round the ship may be up. Which one takes a hit, Rust decides. */
    private boolean mayStand(Space ship) {
        for (Shield shield : ship.shields) {
            if (isRoundShip(shield) && !waiting.contains(shield) && !isDown(manager.bridge(), shield)) {
                return true;
            }
        }
        return false;
    }

    /** Whether the line from one point to the other comes within reach of a body. Asked for thousands in a tick, so it makes no objects. */
    private static boolean comesNear(Vec3 center, ShieldBody body, Vec3 from, Vec3 to, double reach) {
        double wx = to.x - from.x;
        double wy = to.y - from.y;
        double wz = to.z - from.z;
        double length = wx * wx + wy * wy + wz * wz;
        Vec3 middle = body.middle();
        double x = center.x + middle.x - from.x;
        double y = center.y + middle.y - from.y;
        double z = center.z + middle.z - from.z;
        double t = length > 0.0 ? Mth.clamp((x * wx + y * wy + z * wz) / length, 0.0, 1.0) : 0.0;
        x -= t * wx;
        y -= t * wy;
        z -= t * wz;
        double far = reach + body.reach();
        return x * x + y * y + z * z <= far * far;
    }

    private void addNear(List<Shield> some, Vec3 from, Vec3 to, double reach) {
        for (int i = 0; i < some.size(); i++) {
            looks++;
            Shield s = some.get(i);
            if (!isRoundShip(s) && comesNear(s.center, s.body, from, to, reach) && s.source.isActive() && !waiting.contains(s)) {
                near.add(new Target(s.id, s.space, s.center, s.body, s));
            }
        }
    }

    /** The share of its way after which a block stops the shot; 1 if none is in its way. */
    private static float blockAfter(ServerLevel level, Projectile shot, Vec3 way) {
        double length = way.length();
        Vec3 from = shot.position();
        return length < 1.0e-6 ? 1.0f : (float) Mth.clamp(Ships.get().freeWay(level, shot, from, from.add(way)) / length, 0.0, 1.0);
    }

    /** The share of its way after which it meets the first it may hit, or infinity if nobody is in its way so far. */
    private static double bodyAfter(ServerLevel level, Projectile shot, Vec3 way, double limit) {
        double length = way.length();
        if (length < 1.0e-6) {
            return Double.POSITIVE_INFINITY;
        }
        Vec3 from = shot.position();
        Vec3 to = from.add(way.scale(limit));
        EntityHitResult body = ProjectileUtil.getEntityHitResult(
            level, shot, from, to, shot.getBoundingBox().expandTowards(way).inflate(1.0), ((ProjectileAccessor) shot)::neutron$canHit, BODY_MARGIN
        );
        return body == null ? Double.POSITIVE_INFINITY : distanceTo(body.getEntity(), from, to) / length;
    }

    private static double distanceTo(Entity body, Vec3 from, Vec3 to) {
        return body.getBoundingBox().inflate(BODY_MARGIN).clip(from, to).map(p -> p.distanceTo(from)).orElse(0.0);
    }

    /** Stops the shot or lets it bounce. {@code seen} is where, from the middle of the shield. Returns the place on the ship. */
    private Vec3 stop(Flight flight, Shield shield, Vec3 seen, float time, boolean bounced, int sheet) {
        Projectile shot = flight.shot;
        ShipMotion motion = shield.space.motion;
        if (motion == null) {
            return shield.center.add(seen);
        }
        Vec3 point = ShieldWay.inWorld(motion, shield.body, shield.center, seen, time);
        Vec3 onShip = ShieldWay.onShip(motion, shield.body, shield.center, seen, time);
        if (shot.isRemoved()) {
            return onShip;
        }
        flight.guards = List.of();
        if (bounced) {
            Vec3 outward = ShieldWay.inWorld(motion, shield.body, shield.center, seen.add(shield.body.outward(seen, sheet)), time).subtract(point);
            // Seen from the shield it flies off as light from a mirror; the shield itself may move.
            Vec3 carried = motion.worldAt(onShip, 1.0).subtract(motion.worldAt(onShip, 0.0));
            Vec3 way = shot.getDeltaMovement().subtract(carried);
            shot.setPos(point.add(outward.scale(0.05)));
            shot.setDeltaMovement(way.subtract(outward.scale(2.0 * way.dot(outward))).scale(tuning.bounceSpeed()).add(carried));
            shot.hasImpulse = true;
            flight.seenTo.clear();
            return onShip;
        }
        // An arrow burns up; a trident somebody owns falls down before the shield.
        shot.setPos(point);
        if (shot instanceof AbstractArrow arrow && arrow.pickup == AbstractArrow.Pickup.ALLOWED && arrow.getPickupItemStackOrigin().isDamageableItem()) {
            arrow.spawnAtLocation(arrow.getPickupItemStackOrigin().copy());
        }
        shot.discard();
        return onShip;
    }

    /** In half hearts, as if it had hit somebody, and with its explosion. */
    private float damageOf(Projectile shot, double speed) {
        return switch (shot) {
            case AbstractArrow arrow -> Mth.ceil(Mth.clamp(speed * arrow.getBaseDamage(), 0.0, 1.0e6));
            case AbstractWindCharge gust -> tuning.windCharge();
            case SmallFireball fire -> tuning.smallFireball();
            case WitherSkull skull -> tuning.witherSkull() + blastDamage(1.0f);
            case LargeFireball ball -> tuning.largeFireball() + blastDamage(((LargeFireballAccessor) ball).neutron$explosionPower());
            default -> tuning.otherFireball();
        };
    }

    private float blastDamage(float radius) {
        return 1.0f + tuning.blastPerBlock() * radius;
    }

    // --- Explosions ---

    /**
     * Every shield the explosion is outside of takes its share, and what is behind it is spared.
     *
     * <p>Minecraft needs the answer at once: the next explosion of a chain finds the blocks this one left. So each asks
     * for itself, but only if a shield near by can stop anything.
     */
    void shelter(ServerLevel level, Explosion explosion, List<BlockPos> blocks, List<Entity> entities) {
        NativeSimBridge bridge = manager.bridge();
        float reach = explosion.radius() * BLAST_REACH;
        if (bridge == null || shields.isEmpty() || !(reach > 0.0f) || explosion.getBlockInteraction() == Explosion.BlockInteraction.TRIGGER_BLOCK) {
            return;
        }
        ExplosionMeter meter = this.meter;
        long begun = meter == null ? 0L : meter.now();
        long start = System.nanoTime();
        bridge.begin();
        try {
            shelter(bridge, level, explosion, reach, blocks, entities);
        } finally {
            bridge.end();
            forgetAsked();
            long took = System.nanoTime() - start;
            workNanos += took;
            longestNanos = Math.max(longestNanos, took);
            if (meter != null) {
                meter.add(begun);
            }
        }
    }

    private void shelter(NativeSimBridge bridge, ServerLevel level, Explosion explosion, float reach, List<BlockPos> blocks, List<Entity> entities) {
        Vec3 middle = Ships.get().inWorld(level, explosion.center());
        ShieldCommands out = bridge.shieldsNow();
        held.clear();
        makeReady(level.dimension());
        boolean open = false;
        for (Space space : spaces.values()) {
            ShipMotion motion = space.level != level || space.shields.isEmpty() ? null : ShipMotion.of(level, space.shipId);
            if (motion == null) {
                continue;
            }
            Vec3 local = motion.onShipAt(middle, 0.0);
            findNear(space, local, local, reach);
            for (int i = 0; i < near.size(); i++) {
                Target target = near.get(i);
                if (target.one != null && isDown(bridge, target.one) || isInside(target.body, local.subtract(target.center))) {
                    continue; // surely down, or surely around the explosion; at the surface Rust decides
                }
                if (!open) {
                    queueChanges(out, sendNow);
                }
                if (!open || out.room() == 0) {
                    if (out.room() < 2) {
                        sendNow.run();
                    }
                    out.blast(0, reach, blastDamage(explosion.radius()));
                    open = true;
                }
                out.blastAt(target.number, local.subtract(target.center));
            }
        }
        if (open) {
            sendNow.run();
            blasts++;
            if (!held.isEmpty()) {
                // An explosion of TNT has a thousand blocks. Most that a shield survives by the hundred are too far off to reach behind it.
                boolean reaches = reachesBehind(middle, explosion.radius() * BLAST_BLOCK_REACH + HALF_DIAGONAL);
                if (reaches || !entities.isEmpty()) {
                    Ships.Places places = Ships.get().placesNear(level, middle);
                    if (reaches) {
                        spare(blocks, places);
                    }
                    entities.removeIf(entity -> isBehind(places, entity.getX(), entity.getY(), entity.getZ()));
                }
            }
        }
    }

    /** On the ship's side of a shield, or beside all sheets. */
    private static boolean isInside(ShieldBody body, Vec3 place) {
        return body.sheets() == null ? body.gap(place) < -0.01 : !body.sheets().isBefore(place.subtract(body.middle()));
    }

    /** Whether it stood after the last call to Rust, whatever is to be told next. */
    private boolean stands(Shield shield) {
        int at = byId.get(shield.id) == shield && shield.placed ? manager.bridge().mirrorIndex(shield.id) : -1;
        return at >= 0 && manager.bridge().mirrorStrength(at) > 0.0f;
    }

    private boolean stands(Target target) {
        return target.one != null ? stands(target.one) : target.space.shields.stream().anyMatch(s -> isRoundShip(s) && stands(s));
    }

    /** Whether it surely stops nothing: Rust has it, nothing about it waits to be sent, and it is broken or empty. */
    private boolean isDown(NativeSimBridge bridge, Shield shield) {
        if (!shield.placed || changed.contains(shield)) {
            return false;
        }
        int at = bridge.mirrorIndex(shield.id);
        return at >= 0 && bridge.mirrorStrength(at) <= 0.0f;
    }

    private void sendNow() {
        NativeSimBridge bridge = manager.bridge();
        int facts = bridge.sendShieldsNow();
        for (int i = 0; i < facts; i++) {
            if (bridge.factOpcode(i) == NativeSimBridge.EVT_SHIELD_REFUSED) {
                refuse(bridge.factTag(i), bridge.factRefusedIsHelper(i), bridge.factShield(i));
            } else if (byId.get(bridge.factShield(i)) instanceof Shield shield) {
                hold(shield);
                wasHit(shield, Vec3.atLowerCornerOf(shield.block).add(bridge.factX(i), bridge.factY(i), bridge.factZ(i)), bridge.factFlags(i));
            }
        }
    }

    /** A shield that held, and the ball round it as it is in the world now. Each block of the explosion is compared with that first. */
    private record Held(double x, double y, double z, double reach, Shield shield, ShipMotion motion) {}

    private void hold(Shield shield) {
        ShipMotion motion = ShipMotion.of(shield.space.level, shield.space.shipId);
        if (motion != null) {
            Vec3 middle = motion.worldAt(shield.center.add(shield.body.middle()), 0.0);
            held.add(new Held(middle.x, middle.y, middle.z, shield.body.reach(), shield, motion));
        }
    }

    /**
     * Takes the blocks behind the shields out of the list. An explosion has a thousand and there may be a thousand
     * explosions, so most blocks have to be done with after a look at one whole number.
     */
    private void spare(List<BlockPos> blocks, Ships.Places places) {
        int x0 = Integer.MAX_VALUE, y0 = x0, z0 = x0, x1 = Integer.MIN_VALUE, y1 = x1, z1 = x1;
        for (int i = 0; i < held.size(); i++) {
            Held ball = held.get(i);
            x0 = Math.min(x0, Mth.floor(ball.x - ball.reach) - 1);
            y0 = Math.min(y0, Mth.floor(ball.y - ball.reach) - 1);
            z0 = Math.min(z0, Mth.floor(ball.z - ball.reach) - 1);
            x1 = Math.max(x1, Mth.ceil(ball.x + ball.reach));
            y1 = Math.max(y1, Mth.ceil(ball.y + ball.reach));
            z1 = Math.max(z1, Mth.ceil(ball.z + ball.reach));
        }
        int kept = 0;
        int all = blocks.size();
        for (int i = 0; i < all; i++) {
            blockLooks++;
            BlockPos pos = blocks.get(i);
            int x = pos.getX();
            int y = pos.getY();
            int z = pos.getZ();
            boolean outside = x < x0 || x > x1 || z < z0 || z > z1 || y < y0 || y > y1;
            if (outside && places.isInWorld(x, z) || !isBehind(places, x + 0.5, y + 0.5, z + 0.5)) {
                if (kept < i) {
                    blocks.set(kept, pos);
                }
                kept++;
            }
        }
        if (kept < all) {
            blocks.subList(kept, all).clear();
        }
    }

    private boolean reachesBehind(Vec3 middle, double reach) {
        for (Held ball : held) {
            if (isWithin(ball, middle.x, middle.y, middle.z, ball.reach + reach)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isWithin(Held ball, double x, double y, double z, double distance) {
        double dx = x - ball.x;
        double dy = y - ball.y;
        double dz = z - ball.z;
        return dx * dx + dy * dy + dz * dz <= distance * distance;
    }

    private boolean isBehind(Ships.Places places, double x, double y, double z) {
        if (!places.isInWorld(x, z)) {
            Vec3 world = places.inWorld(new Vec3(x, y, z));
            x = world.x;
            y = world.y;
            z = world.z;
        }
        for (int i = 0; i < held.size(); i++) {
            Held ball = held.get(i);
            if (isWithin(ball, x, y, z, ball.reach)) {
                Shield shield = ball.shield;
                if (shield.body.isBall() || shield.body.holds(ball.motion.onShipAt(new Vec3(x, y, z), 0.0).subtract(shield.center))) {
                    return true;
                }
            }
        }
        return false;
    }
}
