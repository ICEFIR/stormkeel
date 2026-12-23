package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.net.NeutronFlightsPayload;
import dev.projectneutron.neutron.net.ShellFlight;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The game's side of rounds in the air. Rust flies them and decides what they do ({@code flights.rs}); here somebody looks
 * along the ways it told, and carries out what it decided.
 *
 * <p>The order of a tick, before anything in the world moves: along each way that was told in the tick before, blocks,
 * bodies and shields are found and sent, each with its share of the way. Then new rounds are launched. When the call is over
 * and nobody reads the answer any more, blocks break and bodies are hurt, because that sets off whatever else the world
 * does.
 *
 * <p>If there is not enough room for all, a round is looked for as far as the room goes, and no find is ever left out. The
 * rest stand still for that tick and are the first in the next: Rust tells the ways in this order.
 *
 * <p>Rounds are not kept over a restart. Those in a stored simulation are unknown here, and end.
 */
final class FlightSystem {
    static final ResourceKey<DamageType> SHELL = ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "shell"));

    /** More finds than this on one way wait for the next tick. Hardly any round gets through so many. */
    private static final int MOST_FINDS = 16;
    /** So many launches always find room. */
    private static final int KEPT_FOR_LAUNCHES = 64 * FlightCommands.FOR_LAUNCH;
    /** A round is thick: it still hits a body so far beside its way. */
    private static final double BODY_MARGIN = 0.1;

    /** Players this near are told of a round. */
    private static final double SEEN_FROM = 384.0;
    private static final int NOTHING_NEW = -1;
    private static final NeutronFlightsPayload NO_NEWS = new NeutronFlightsPayload(List.of(), List.of());

    private static final class Round {
        final Launch launch;
        final int space;
        int generation;
        /** Whom it has hit already. */
        final IntSet bodies = new IntOpenHashSet(2);
        /** Why players have to be told of it when its next way is known, or less than 0. */
        int news = NeutronFlightsPayload.LAUNCHED;
        /** Where its last way began. */
        Vec3 from = Vec3.ZERO;

        Round(Launch launch, int space) {
            this.launch = launch;
            this.space = space;
        }
    }

    /** A way as Rust told it. */
    private record Way(int slot, int generation, Vec3 from, Vec3 to, boolean inGun) {}

    private record Find(double share, BlockPos block, Armour armour, boolean own, Vec3 normal, int body) {}

    private record NearShield(int id, Vec3[] seen) {}

    private final NeutronSimManager manager;
    private final Deque<Launch> waiting = new ArrayDeque<>();
    /** Launched, but Rust has not said yet what became of them. */
    private final Int2ObjectMap<Round> launched = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectMap<Round> flying = new Int2ObjectOpenHashMap<>();
    private final Map<ResourceKey<Level>, Integer> spaces = new HashMap<>();
    private final List<Way> ways = new ArrayList<>();
    private final List<Runnable> decided = new ArrayList<>();
    /** What players in each dimension have to know of this tick. */
    private final Map<ResourceKey<Level>, NeutronFlightsPayload> news = new HashMap<>();

    private final List<Find> finds = new ArrayList<>();
    private final List<NearShield> shields = new ArrayList<>();
    private NativeSimBridge.SimEvent place;
    private double seenTo;
    private boolean ends;
    private int blocks;
    private LevelChunk chunk;
    private long workNanos;
    private long lastWorkNanos;

    FlightSystem(NeutronSimManager manager) {
        this.manager = manager;
    }

    void clear() {
        waiting.clear();
        launched.clear();
        flying.clear();
        spaces.clear();
        ways.clear();
        decided.clear();
        news.clear();
    }

    void launch(Launch launch) {
        waiting.add(launch);
    }

    int inTheAir() {
        return flying.size();
    }

    /** Everything rounds in the air cost the game in the last tick, without what Rust did. */
    long lastWorkMicros() {
        return lastWorkNanos / 1000L;
    }

    // --- Java to Rust ---

    /** @param runs false while the game is frozen; then every round stands still, and nothing is launched */
    void queue(NativeSimBridge bridge, boolean runs) {
        long start = System.nanoTime();
        if (runs) {
            if (!ways.isEmpty() && bridge.shields().room() < NativeSimBridge.MAX_COMMANDS_PER_TICK / 2) {
                manager.sendFullBatch();
            }
            FlightCommands out = new FlightCommands(bridge.shields());
            boolean room = true;
            for (Way way : ways) {
                room = room && look(way, out);
                Round round = roundOf(way.slot, way.generation);
                if (round != null && round.news < 0 && (!room || seenTo < 1.0)) {
                    round.news = NeutronFlightsPayload.FLIES_ON; // later than players think
                }
            }
            while (!waiting.isEmpty() && out.room() >= FlightCommands.FOR_LAUNCH) {
                Launch launch = waiting.poll();
                Round round = new Round(launch, spaceOf(launch.level()));
                int tag = manager.nextTag();
                launched.put(tag, round);
                out.launch(tag, round.space, launch.muzzle(), launch.bore(), launch.gun(), launch.shell());
            }
        }
        ways.clear();
        workNanos = System.nanoTime() - start;
    }

    private int spaceOf(ServerLevel level) {
        return spaces.computeIfAbsent(level.dimension(), d -> spaces.size() + 1);
    }

    private Round roundOf(int slot, int generation) {
        Round round = flying.get(slot);
        return round != null && round.generation == generation ? round : null;
    }

    /** Sends what is on this way. False if there was no room for it. */
    private boolean look(Way way, FlightCommands out) {
        int room = out.room() - KEPT_FOR_LAUNCHES;
        Round round = roundOf(way.slot, way.generation);
        if (round == null) {
            if (room > 0) {
                out.look(way.slot, way.generation, 0.0, true);
            }
            return room > 0;
        }
        find(round, way);
        int needed = 1 + shields.stream().mapToInt(s -> FlightCommands.forShield(s.seen.length)).sum();
        int most = room - needed;
        if (most < Math.min(1, finds.size())) {
            return false;
        }
        if (finds.size() > most) {
            finds.subList(most, finds.size()).clear();
            seenTo = finds.getLast().share;
            ends = false;
        }
        out.look(way.slot, way.generation, seenTo, ends);
        for (Find find : finds) {
            if (find.block != null) {
                out.block(round.space, find.block, find.armour, find.own, find.normal, find.share);
            } else {
                out.body(find.body, find.share);
            }
        }
        for (NearShield shield : shields) {
            out.shield(shield.id, shield.seen);
        }
        return true;
    }

    /** Fills {@link #finds}, by their time, and {@link #shields}, and says how far it has looked. */
    private void find(Round round, Way way) {
        finds.clear();
        shields.clear();
        seenTo = 1.0;
        ends = false;
        blocks = 0;
        chunk = null;
        ServerLevel level = round.launch.level();
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        VoxelWalk.walk(way.from, way.to, (x, y, z, share) -> findBlock(round, way, level, at.set(x, y, z), share));
        findBodies(round, way, level);
        finds.sort(Comparator.comparingDouble(Find::share));
        manager.shieldsNear(level, way.from, way.to, (id, seen) -> shields.add(new NearShield(id, seen)));
    }

    private boolean findBlock(Round round, Way way, ServerLevel level, BlockPos.MutableBlockPos at, double share) {
        int chunkX = SectionPos.blockToSectionCoord(at.getX());
        int chunkZ = SectionPos.blockToSectionCoord(at.getZ());
        if (chunk == null || chunk.getPos().x != chunkX || chunk.getPos().z != chunkZ) {
            chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
        }
        if (chunk == null || at.getY() < level.getMinBuildHeight()) {
            seenTo = share;
            ends = true;
            return false;
        }
        BlockState state = chunk.getBlockState(at);
        if (state.isAir()) {
            return true;
        }
        VoxelShape shape = state.getCollisionShape(level, at);
        BlockHitResult hit = shape.isEmpty() ? null : shape.clip(way.from, way.to, at);
        if (hit == null) {
            return true;
        }
        BlockPos block = at.immutable();
        double met = Math.clamp(hit.getLocation().distanceTo(way.from) / way.to.distanceTo(way.from), 0.0, 1.0);
        finds.add(new Find(met, block, Armour.of(state, level, block), round.launch.own().test(block), Vec3.atLowerCornerOf(hit.getDirection().getNormal()), 0));
        if (++blocks < MOST_FINDS) {
            return true;
        }
        seenTo = met;
        return false;
    }

    /** Bodies count where they are when the tick begins. */
    private void findBodies(Round round, Way way, ServerLevel level) {
        Vec3 to = way.from.lerp(way.to, seenTo);
        double length = way.to.distanceTo(way.from);
        for (Entity body : level.getEntities((Entity) null, new AABB(way.from, to).inflate(BODY_MARGIN), Entity::canBeHitByProjectile)) {
            if (round.bodies.contains(body.getId()) || way.inGun && body == round.launch.shooter()) {
                continue;
            }
            AABB box = body.getBoundingBox().inflate(BODY_MARGIN);
            if (box.contains(way.from)) {
                finds.add(new Find(0.0, null, null, false, null, body.getId()));
            } else {
                box.clip(way.from, to).ifPresent(hit -> finds.add(new Find(Math.clamp(hit.distanceTo(way.from) / length, 0.0, seenTo), null, null, false, null, body.getId())));
            }
        }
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
                    if (round.news >= 0) {
                        newsOf(round).rounds().add(new NeutronFlightsPayload.Round(
                            NeutronFlightsPayload.id(way.slot, way.generation), round.news, way.from, ShellFlight.speed(way.to.subtract(way.from))
                        ));
                        round.news = NOTHING_NEW;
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
                    }
                    Launch.Result result = new Launch.Result(flew, event.posX(), new Vec3(event.posY(), event.posZ(), Float.intBitsToFloat(event.d())));
                    decided.add(() -> round.launch.after().accept(result));
                }
            }
            case NativeSimBridge.EVT_BLOCK_BROKEN -> {
                Round round = roundOf(slot, generation);
                BlockPos block = new BlockPos(event.a(), event.b(), event.c());
                if (round != null) {
                    round.news = NeutronFlightsPayload.FLIES_ON; // where the block stood, players let it wait
                    decided.add(() -> round.launch.level().destroyBlock(block, false, round.launch.shooter()));
                }
            }
            case NativeSimBridge.EVT_BODY_HIT -> {
                Round round = roundOf(slot, generation);
                if (round != null) {
                    round.bodies.add(event.tagOrBloc());
                    decided.add(() -> hurt(round.launch, event.tagOrBloc(), event.posX()));
                }
            }
            case NativeSimBridge.EVT_FLIGHT_BOUNCED -> {
                Round round = roundOf(slot, generation);
                if (round != null) {
                    round.news = NeutronFlightsPayload.BOUNCED;
                }
            }
            case NativeSimBridge.EVT_FLIGHT_OVER -> {
                Round round = roundOf(event.tagOrBloc(), generation);
                if (round != null) {
                    flying.remove(event.tagOrBloc());
                    // In this event the lower half is not the slot but the reason.
                    newsOf(round).ends().add(new NeutronFlightsPayload.End(
                        NeutronFlightsPayload.id(event.tagOrBloc(), generation), slot, round.from.add(event.posX(), event.posY(), event.posZ())
                    ));
                }
            }
            default -> { }
        }
    }

    private NeutronFlightsPayload newsOf(Round round) {
        return news.computeIfAbsent(round.launch.level().dimension(), d -> new NeutronFlightsPayload(new ArrayList<>(), new ArrayList<>()));
    }

    /** What happened since {@link #endSync} that somebody at this place can see. */
    NeutronFlightsPayload newsFor(ResourceKey<Level> dimension, Vec3 eye) {
        NeutronFlightsPayload all = news.get(dimension);
        return all == null ? NO_NEWS : new NeutronFlightsPayload(
            all.rounds().stream().filter(r -> r.at().closerThan(eye, SEEN_FROM)).toList(), all.ends().stream().filter(e -> e.at().closerThan(eye, 2.0 * SEEN_FROM)).toList()
        );
    }

    void endSync() {
        news.clear();
    }

    private static Way way(NativeSimBridge.SimEvent at, NativeSimBridge.SimEvent way) {
        Vec3 from = new Vec3(
            at.a() + (double) Float.intBitsToFloat((int) way.primaryU64()),
            at.b() + (double) Float.intBitsToFloat((int) (way.primaryU64() >>> 32)),
            at.c() + (double) way.posX()
        );
        Vec3 to = from.add(way.posY(), way.posZ(), Float.intBitsToFloat(way.d()));
        return new Way((int) at.primaryU64(), (int) (at.primaryU64() >>> 32), from, to, (at.d() >> 16 & 1) != 0);
    }

    private static void hurt(Launch launch, int id, float damage) {
        Entity body = launch.level().getEntityOrPart(id);
        if (body != null) {
            body.hurt(new DamageSource(launch.level().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(SHELL), launch.shooter()), damage);
        }
    }

    /** Changes the world. Only when no answer of Rust is being read, as an explosion may ask shields. */
    void carryOut() {
        long start = System.nanoTime();
        List<Runnable> now = List.copyOf(decided);
        decided.clear();
        now.forEach(Runnable::run);
        lastWorkNanos = workNanos + System.nanoTime() - start;
    }
}
