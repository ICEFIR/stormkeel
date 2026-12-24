package dev.projectneutron.neutron.module;

import com.google.common.collect.MapMaker;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.module.Moved.Moving;
import dev.projectneutron.neutron.module.Moved.Pose;
import dev.projectneutron.neutron.net.Delay;
import dev.projectneutron.neutron.net.PlayerSyncState;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.IntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * How others see somebody who rides on a machine. Everybody hears of a machine and of a person at different times, so a place in the world would
 * show them beside the part or in it. So the server alone decides who rides on which part and where on it, and tells whoever sees them; each
 * computer then draws them there and lets the crosshair find them there, wherever that part is just now. Where the game itself has them is never
 * touched, on no computer: the difference is only added where somebody asks what to draw or to aim at. Nothing that a player's computer says is
 * passed on, and all that hits somebody is decided by the server as before.
 */
public final class MachineRiders {
    /** Bytes for one player in a tick. {@link #PAUSE}: ticks from one small step of somebody to the next. */
    public static final int SHARE = 512;
    private static final int PAUSE = 2;
    /** Too small a step to tell. */
    private static final double NOTHING = 1e-3;
    /** Ticks in which somebody goes to a new place, as the game does it for everybody. */
    private static final int STEPS = 3;
    /** From here on somebody was put elsewhere and does not glide there. */
    private static final double FAR = 8;
    /** Blocks in a tick by which the picture of somebody goes over to a part or back from it, beside its own way; a tenth of the way at least. */
    private static final double GLIDE = 0.3;
    private static final int LONGEST = 10;
    /** How far a ship and its people may have gone since a player's computer said where they are, and milliseconds. */
    private static final double CLOSE = 8;
    private static final int A_TICK = 50;

    /** `part` counts the solid parts of the machine at `foot`, and `kind` says which machine that must be; `at` is seen from that part. */
    public record Place(BlockPos foot, int kind, int part, Vec3 at) {
        boolean on(@Nullable Place other) {
            return other != null && foot.equals(other.foot) && kind == other.kind && part == other.part;
        }

        boolean same(@Nullable Place other) {
            return on(other) && at.closerThan(other.at, NOTHING);
        }
    }

    /** Where somebody is now; `place` is null if they ride on nothing any more. */
    public record One(int who, @Nullable Place place) {
        /** The most that it takes on the wire. */
        public int bytes() {
            return place == null ? 6 : 5 + 5 + 8 + 4 + 12;
        }
    }

    public record Payload(List<One> all) implements CustomPacketPayload {
        private static final int MOST = SHARE / 2;
        public static final Type<Payload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "riders"));
        public static final StreamCodec<FriendlyByteBuf, Payload> CODEC = StreamCodec.of((buf, payload) -> buf.writeCollection(payload.all, (b, one) -> {
            b.writeVarInt(one.who);
            b.writeVarInt(one.place == null ? 0 : one.place.part + 1);
            if (one.place != null) {
                b.writeBlockPos(one.place.foot);
                b.writeInt(one.place.kind);
                b.writeFloat((float) one.place.at.x).writeFloat((float) one.place.at.y).writeFloat((float) one.place.at.z);
            }
        }), buf -> new Payload(buf.readCollection(FriendlyByteBuf.limitValue(ArrayList::new, MOST), b -> {
            int who = b.readVarInt(), part = b.readVarInt() - 1;
            return new One(who, part < 0 ? null : new Place(b.readBlockPos(), b.readInt(), part, new Vec3(b.readFloat(), b.readFloat(), b.readFloat())));
        })));

        @Override
        public Type<Payload> type() {
            return TYPE;
        }
    }

    /** Where somebody stands on a part whom the server hears of late. */
    static final class Heard {
        private static final int RESTS = 5, HOLDS = 3;
        private static final double SAME = 0.02;
        private @Nullable Vec3 at;
        private int rests, held;

        /** Once a tick. `seen` says where on the part they are if their word took so many ticks, there and back; null if the part was not there then. For `late` it was. */
        Vec3 next(IntFunction<Vec3> seen, int late) {
            Vec3 now = seen.apply(late);
            if (at != null && now.closerThan(at, SAME)) {
                rests++;
                held = 0;
                return at;
            }
            // One word that comes a tick early or late does not move somebody who stands still. If it goes on so, they have made a step.
            if (at != null && rests >= RESTS && held < HOLDS && (there(seen.apply(late + 1)) || late > 0 && there(seen.apply(late - 1)))) {
                held++;
                return at;
            }
            held = 0;
            rests = 0;
            at = now;
            return now;
        }

        private boolean there(@Nullable Vec3 other) {
            return other != null && other.closerThan(at, SAME);
        }
    }

    /** A player on a part, as the server knows them. */
    private static final class Known {
        /** So many ticks in a row may a word that comes late have them beside the part. */
        private static final int MISSES = 2;
        /** Weakly, as it leads to its world, and the map below may hold on to this for long after the player is gone. */
        private final WeakReference<MachineBody> body;
        private final int kind, part;
        private final Heard heard = new Heard();
        private int missed;

        private Known(MachineBody body, int part) {
            this.body = new WeakReference<>(body);
            this.kind = body.kind();
            this.part = part;
        }

        private boolean on(MachineBody other, int part) {
            return body.refersTo(other) && kind == other.kind() && this.part == part;
        }
    }

    /** What a player was last told of somebody they see, and in which of their own ticks. */
    static final class Told {
        private @Nullable Place place;
        private int tick;
    }

    /** Somebody else on this computer. */
    private static final class Shown {
        private @Nullable Place goal;   // null when they have left it
        private Place on;
        private Vec3 at;
        private int steps;
        private double stride;   // on the part, in this tick
        private final Glide glide = new Glide();
    }

    /** From where the game has somebody over to their part, and back again without a jump. It only looks at the game's place and never changes it. */
    static final class Glide {
        private double share, pace;   // 0: where the game has them, 1: on the part
        private boolean rode;
        private Vec3 before = Vec3.ZERO, off = Vec3.ZERO;   // from where the game has them, a tick ago and now

        /** Once a tick. `there` is their spot on the part, null if they ride on none. */
        void next(@Nullable Vec3 there, Vec3 game) {
            boolean rides = there != null && there.closerThan(game, FAR);
            if (rides != rode) {
                rode = rides;
                double way = rides ? there.distanceTo(game) * (1 - share) : off.length();
                pace = 1 / Math.clamp(Math.ceil(way / GLIDE), STEPS, LONGEST);
            }
            double was = share;
            share = Math.clamp(was + (rides ? pace : -pace), 0, 1);
            before = off;
            // Who has left the part goes back from where they are, and does not follow the part.
            off = rides ? there.subtract(game).scale(share) : was > 0 ? off.scale(share / was) : Vec3.ZERO;
        }

        Vec3 off(float partial) {
            return before.lerp(off, partial);
        }

        boolean over() {
            return share == 0 && before.lengthSqr() == 0;
        }
    }

    // By the very object, see `MachinePeople`.
    private static final Map<Entity, Place> NOW = new MapMaker().weakKeys().makeMap();
    private static final Map<Entity, Known> KNOWN = new MapMaker().weakKeys().makeMap();
    private static final Map<Entity, Map<Entity, Told>> SEES = new MapMaker().weakKeys().makeMap();
    private static final Map<Entity, Shown> SHOWN = new MapMaker().weakKeys().makeMap();

    private MachineRiders() {}

    /** After {@link MachinePeople#onEntityTicked}. */
    public static void onEntityTicked(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof LivingEntity one)) {
            return;
        }
        if (one.level().isClientSide) {
            if (SHOWN.get(one) instanceof Shown shown) {
                show(one, shown);
            }
            return;
        }
        Place now = place(one);
        if (now == null) {
            NOW.remove(one);
        } else {
            NOW.put(one, now);
        }
    }

    public static void onLevelUnload(LevelEvent.Unload event) {
        for (Map<Entity, ?> all : event.getLevel().isClientSide() ? List.of(SHOWN) : List.of(NOW, KNOWN, SEES)) {
            all.keySet().removeIf(one -> one.level() == event.getLevel());
        }
    }

    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getTarget() instanceof LivingEntity one) {
            SEES.computeIfAbsent(event.getEntity(), k -> new MapMaker().weakKeys().makeMap()).put(one, new Told());
        }
    }

    public static void onStopTracking(PlayerEvent.StopTracking event) {
        if (SEES.get(event.getEntity()) instanceof Map<Entity, Told> sees) {
            sees.remove(event.getTarget());
        }
    }

    /** Tells a player what is new of those they see. What does not fit any more waits, and then it is told as it is by then. */
    public static void tell(ServerPlayer player, PlayerSyncState sync) {
        List<One> news = news(player, Math.min(SHARE, sync.remainingBytes()));
        if (!news.isEmpty()) {
            sync.spend(news.stream().mapToInt(One::bytes).sum());
            PacketDistributor.sendToPlayer(player, new Payload(news));
        }
    }

    /** The same, and takes it as told. */
    private static List<One> news(ServerPlayer player, int bytes) {
        return news(SEES.getOrDefault(player, Map.of()), NOW::get, Entity::getId, player.tickCount, bytes);
    }

    /** Whoever has waited longest comes first, as far as there is room. */
    static <T> List<One> news(Map<T, Told> sees, Function<T, Place> where, Function<T, Integer> id, int tick, int bytes) {
        List<Map.Entry<T, Told>> waiting = new ArrayList<>();
        for (Map.Entry<T, Told> entry : sees.entrySet()) {
            Place now = where.apply(entry.getKey());
            Told told = entry.getValue();
            if ((now == null ? told.place != null : !now.same(told.place)) && (now == null || !now.on(told.place) || tick - told.tick >= PAUSE)) {
                waiting.add(entry);
            }
        }
        waiting.sort(Comparator.comparingInt(entry -> entry.getValue().tick));
        List<One> news = new ArrayList<>();
        for (Map.Entry<T, Told> entry : waiting) {
            One one = new One(id.apply(entry.getKey()), where.apply(entry.getKey()));
            if (one.bytes() <= bytes) {
                bytes -= one.bytes();
                entry.getValue().place = one.place;
                entry.getValue().tick = tick;
                news.add(one);
            }
        }
        return news;
    }

    /** On a client. */
    public static void accept(Payload payload, Player player) {
        for (One one : payload.all) {
            if (!(player.level().getEntity(one.who) instanceof LivingEntity other) || other == player) {
                continue;
            }
            Shown shown = SHOWN.get(other);
            if (one.place == null) {
                if (shown != null) {
                    shown.goal = null;
                }
            } else if (one.place.at.lengthSqr() < Double.MAX_VALUE) {   // else it is no number
                if (shown == null) {
                    SHOWN.put(other, shown = new Shown());
                }
                if (!one.place.on(shown.on)) {
                    // From one part to another they glide as well.
                    Moving part = shown.on != null ? part(other.level(), one.place) : null;
                    shown.at = part == null ? one.place.at : part.to().in(other.position().add(shown.glide.off(1)));
                    shown.on = one.place;
                }
                shown.goal = one.place;
                shown.steps = STEPS;
            }
        }
    }

    /** Where on which part the server has somebody; null if they ride on nothing. */
    public static @Nullable Place now(LivingEntity one) {
        return NOW.get(one);
    }

    /** That place in the world, as the part is now; null if there is no such part. */
    public static @Nullable Vec3 world(Level level, Place place) {
        return part(level, place) instanceof Moving part ? part.to().out(place.at) : null;
    }

    private static @Nullable Place place(LivingEntity one) {
        if (one instanceof ServerPlayer player) {
            return placeOf(player);
        }
        MachinePeople.On on = MachinePeople.on(one);
        Moving part = on == null ? null : on.body().part(on.body().still(on.body().ship(false)), on.part());
        return part == null ? null : new Place(on.body().foot().getBlockPos(), on.body().kind(), on.part(), part.to().in(one.position()));
    }

    /**
     * What a player's computer says of their place in the world belongs to where their ship and the part were some ticks ago. So that moment is
     * asked for both, whether they stand on a part and where on it; with any other they would slide about on it, or fall off a narrow one.
     */
    private static @Nullable Place placeOf(ServerPlayer player) {
        AABB person = player.getBoundingBox();
        List<MachineBody> about = MachinePeople.counts(player) ? MachineNear.about(player.level(), person.inflate(CLOSE)) : List.of();
        about.forEach(MachineBody::remember);
        int late = Math.round(Delay.of(player.connection).ms() / A_TICK);
        Known was = KNOWN.get(player), known = null;
        for (MachineBody body : about) {
            for (Moving part : body.ago(late)) {
                int i = body.index(part);
                Pose at = part.to();
                if (Moved.stands(at.of(part.boxes()), person, MachinePeople.TREAD)) {
                    known = was != null && was.on(body, i) ? was : new Known(body, i);
                    known.missed = 0;
                } else if (known == null && was != null && was.on(body, i) && (!player.onGround() && MachinePeople.above(part.boxes(), at.in(player.position())) || was.missed++ < Known.MISSES)) {
                    known = was;
                }
            }
        }
        if (known == null) {
            KNOWN.remove(player);
            return null;
        }
        KNOWN.put(player, known);
        MachineBody body = known.body.get();   // one of those about, so it is there
        int part = known.part;
        return new Place(body.foot().getBlockPos(), known.kind, part, known.heard.next(ticks -> body.part(body.ago(ticks), part) instanceof Moving there ? there.to().in(player.position()) : null, late));
    }

    /** This part from the last tick to this one, with its ship; null if it is not there, or another machine is. */
    private static @Nullable Moving part(Level level, Place place) {
        if (!level.isLoaded(place.foot) || !(level.getBlockEntity(place.foot) instanceof MachineFootEntity foot) || !foot.body().ready() || foot.body().kind() != place.kind) {
            return null;
        }
        return foot.body().part(foot.body().moving(foot.body().ship(true), foot.body().ship(false)), place.part);
    }

    private static void show(LivingEntity one, Shown shown) {
        Vec3 before = shown.at;
        if (shown.goal != null && shown.steps > 0) {
            shown.at = shown.at.closerThan(shown.goal.at, FAR) ? shown.at.lerp(shown.goal.at, 1.0 / shown.steps--) : shown.goal.at;
        }
        shown.stride = shown.at.subtract(before).horizontalDistance();
        shown.glide.next(shown.goal != null && part(one.level(), shown.on) instanceof Moving part ? part.to().out(shown.at) : null, one.position());
        if (shown.goal == null && shown.glide.over()) {
            SHOWN.remove(one);
        }
    }

    /**
     * On a client: how far somebody has gone with their own legs in this tick, if they went so far in the world. Who rides goes only as far as
     * they get on the part.
     */
    public static float stride(LivingEntity one, float world) {
        if (!one.level().isClientSide) {
            return world;
        }
        if (SHOWN.get(one) instanceof Shown shown && shown.glide.rode) {
            return (float) shown.stride;
        }
        return MachinePeople.along(one) instanceof Vec3 along ? stride(new Vec3(one.getX() - one.xo, 0, one.getZ() - one.zo), along) : world;
    }

    static float stride(Vec3 way, Vec3 along) {
        return (float) way.subtract(along).horizontalDistance();
    }

    /** On a client: how far from where the game has somebody they are to be seen, between the last tick and this one. */
    public static Vec3 off(Entity one, float partial) {
        return SHOWN.get(one) instanceof Shown shown ? shown.glide.off(partial) : Vec3.ZERO;
    }

    /**
     * Whom the crosshair finds: the game searches by its own rules, and has the riders where they are drawn at this moment. Their boxes go there
     * for the search alone.
     */
    public static @Nullable EntityHitResult aimed(float partial, Search game) {
        Map<Entity, Vec3> shifts = new IdentityHashMap<>();
        SHOWN.keySet().forEach(one -> shifts.put(one, one.getPosition(partial).add(off(one, partial)).subtract(one.position())));
        return aimed(shifts, game);
    }

    /** The same with everybody shifted by so much. */
    public static @Nullable EntityHitResult aimed(Map<Entity, Vec3> shifts, Search game) {
        Map<Entity, AABB> own = new IdentityHashMap<>();
        shifts.keySet().forEach(one -> own.put(one, one.getBoundingBox()));
        try {
            shifts.forEach((one, shift) -> one.setBoundingBox(own.get(one).move(shift)));
            EntityHitResult hit = game.within(shifts.values().stream().mapToDouble(Vec3::length).max().orElse(0));
            return hit != null && shifts.get(hit.getEntity()) instanceof Vec3 shift ? new Drawn(hit, shift) : hit;
        } finally {
            own.forEach(Entity::setBoundingBox);
        }
    }

    /** The game's own search; `further` says by how much more than usual it has to look around for whom it may meet. */
    public interface Search {
        @Nullable EntityHitResult within(double further);
    }

    /** Somebody was hit where they are drawn. */
    private static final class Drawn extends EntityHitResult {
        private final Vec3 shift;

        private Drawn(EntityHitResult hit, Vec3 shift) {
            super(hit.getEntity(), hit.getLocation());
            this.shift = shift;
        }
    }

    /** The same hit beside the place where the game has them, as whoever asks which part of them it was counts from there. */
    public static EntityHitResult onThem(EntityHitResult hit) {
        return hit instanceof Drawn drawn ? new EntityHitResult(hit.getEntity(), hit.getLocation().subtract(drawn.shift)) : hit;
    }
}
