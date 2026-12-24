package dev.projectneutron.neutron.module;

import com.google.common.collect.MapMaker;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.module.Moved.Moving;
import dev.projectneutron.neutron.module.Moved.Pose;
import dev.projectneutron.neutron.net.PlayerSyncState;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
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
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * How others see somebody who rides on a machine. Everybody hears of a machine and of a person at different times, so a place in the world would
 * show them beside the part or in it. So the server alone decides who rides on which part and where on it, and tells whoever sees them; each
 * computer then has them there, wherever that part is just now. Nothing that a player's computer says is passed on, and the server's own box and
 * all that hits it stay as they are.
 */
public final class MachineRiders {
    /** Bytes for one player in a tick, and ticks from one small step of somebody to the next. */
    private static final int SHARE = 512, PAUSE = 2;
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
        int bytes() {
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
        private static final int RESTS = 5;
        private static final double SAME = 0.02;
        private @Nullable Vec3 at;
        private int rests;

        /** Once a tick. `seen` says where on the part they are if their word took so many ticks, there and back. */
        Vec3 next(IntFunction<Vec3> seen, int late) {
            Vec3 now = seen.apply(late);
            // One word that comes a tick early or late does not move somebody who stands still.
            if (at != null && (now.closerThan(at, SAME) || rests >= RESTS && (seen.apply(late + 1).closerThan(at, SAME) || late > 0 && seen.apply(late - 1).closerThan(at, SAME)))) {
                rests++;
                return at;
            }
            rests = 0;
            at = now;
            return now;
        }
    }

    /** A player on a part, as the server knows them. */
    private static final class Known {
        /** So many ticks in a row may a word that comes late have them beside the part. */
        private static final int MISSES = 2;
        private final MachineBody body;
        private final int kind, part;
        private final Heard heard = new Heard();
        private int missed;

        private Known(MachineBody body, int part) {
            this.body = body;
            this.kind = body.kind();
            this.part = part;
        }

        private boolean on(MachineBody other, int part) {
            return body == other && kind == other.kind() && this.part == part;
        }
    }

    /** What a player was last told of somebody they see, and in which of their own ticks. */
    private static final class Told {
        private @Nullable Place place;
        private int tick;
    }

    /** Somebody else on this computer. */
    private static final class Shown {
        private @Nullable Place goal;   // null when they have left it
        private Place on;
        private Vec3 at;
        private int steps;
        private double share;   // 0: where the game has them, 1: on the part
        private double pace;
        private boolean rode;
        private Vec3 off = Vec3.ZERO, set = Vec3.ZERO;
    }

    // By the very object, see `MachinePeople`.
    private static final Map<Entity, Place> NOW = new MapMaker().weakKeys().makeMap();
    private static final Map<Entity, Known> KNOWN = new MapMaker().weakKeys().makeMap();
    private static final Map<Entity, Map<Entity, Told>> SEES = new MapMaker().weakKeys().makeMap();
    private static final Map<Entity, Shown> SHOWN = new MapMaker().weakKeys().makeMap();

    private MachineRiders() {}

    /** Until their own tick is over, everybody is where the game has them. */
    public static void onEntityTick(EntityTickEvent.Pre event) {
        if (event.getEntity().level().isClientSide && SHOWN.get(event.getEntity()) instanceof Shown shown) {
            if (!event.getEntity().position().equals(shown.set)) {
                shown.off = Vec3.ZERO;   // they were put elsewhere since then
            }
            shift(event.getEntity(), shown.off.reverse(), shown.off.reverse());
        }
    }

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

    /** The same, and takes it as told: whoever has waited longest comes first. */
    public static List<One> news(ServerPlayer player, int bytes) {
        Map<Entity, Told> sees = SEES.getOrDefault(player, Map.of());
        List<Map.Entry<Entity, Told>> waiting = new ArrayList<>();
        for (Map.Entry<Entity, Told> entry : sees.entrySet()) {
            Place now = NOW.get(entry.getKey());
            Told told = entry.getValue();
            if ((now == null ? told.place != null : !now.same(told.place)) && (now == null || !now.on(told.place) || player.tickCount - told.tick >= PAUSE)) {
                waiting.add(entry);
            }
        }
        waiting.sort(Comparator.comparingInt(entry -> entry.getValue().tick));
        List<One> news = new ArrayList<>();
        for (Map.Entry<Entity, Told> entry : waiting) {
            One one = new One(entry.getKey().getId(), NOW.get(entry.getKey()));
            bytes -= one.bytes();
            if (bytes < 0) {
                break;
            }
            entry.getValue().place = one.place;
            entry.getValue().tick = player.tickCount;
            news.add(one);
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
                    Moving part = shown.share > 0 ? part(other.level(), one.place) : null;
                    shown.at = part == null ? one.place.at : part.to().in(other.position());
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
        List<Moving> parts = on == null ? List.of() : on.body().still(on.body().ship(false));
        return on == null || on.part() >= parts.size() ? null : new Place(on.body().foot().getBlockPos(), on.body().kind(), on.part(), parts.get(on.part()).to().in(one.position()));
    }

    /**
     * What a player's computer says of their place in the world belongs to where their ship and the part were some ticks ago. So that moment is
     * asked for both, whether they stand on a part and where on it; with any other they would slide about on it, or fall off a narrow one.
     */
    private static @Nullable Place placeOf(ServerPlayer player) {
        AABB person = player.getBoundingBox();
        List<MachineBody> about = MachinePeople.counts(player) ? MachineNear.about(player.level(), person.inflate(CLOSE)) : List.of();
        about.forEach(MachineBody::remember);
        int late = Math.round(player.connection.latency() / (float) A_TICK);
        Known was = KNOWN.get(player), known = null;
        for (MachineBody body : about) {
            List<Moving> parts = body.ago(late);
            for (int i = 0; i < parts.size(); i++) {
                Pose at = parts.get(i).to();
                if (Moved.stands(at.of(parts.get(i).boxes()), person, MachinePeople.TREAD)) {
                    known = was != null && was.on(body, i) ? was : new Known(body, i);
                    known.missed = 0;
                } else if (known == null && was != null && was.on(body, i) && (!player.onGround() && MachinePeople.above(parts.get(i).boxes(), at.in(player.position())) || was.missed++ < Known.MISSES)) {
                    known = was;
                }
            }
        }
        if (known == null) {
            KNOWN.remove(player);
            return null;
        }
        KNOWN.put(player, known);
        MachineBody body = known.body;
        int part = known.part;
        return new Place(body.foot().getBlockPos(), known.kind, part, known.heard.next(ticks -> body.ago(ticks).get(part).to().in(player.position()), late));
    }

    /** This part from the last tick to this one, with its ship; null if it is not there, or another machine is. */
    private static @Nullable Moving part(Level level, Place place) {
        if (!level.isLoaded(place.foot) || !(level.getBlockEntity(place.foot) instanceof MachineFootEntity foot) || !foot.body().ready() || foot.body().kind() != place.kind) {
            return null;
        }
        List<Moving> parts = foot.body().moving(foot.body().ship(true), foot.body().ship(false));
        return place.part < parts.size() ? parts.get(place.part) : null;
    }

    /** Their box goes along with the picture, so one hits what one sees. */
    private static void show(LivingEntity one, Shown shown) {
        Vec3 there = null;
        if (shown.goal != null) {
            shown.at = shown.steps > 0 && !shown.at.closerThan(shown.goal.at, FAR) ? shown.goal.at : shown.steps > 0 ? shown.at.lerp(shown.goal.at, 1.0 / shown.steps--) : shown.at;
        }
        if (part(one.level(), shown.on) instanceof Moving part) {
            there = part.to().out(shown.at);
        }
        boolean rides = shown.goal != null && there != null && there.closerThan(one.position(), FAR);
        if (rides != shown.rode) {
            shown.rode = rides;
            double way = rides ? there.distanceTo(one.position()) * (1 - shown.share) : shown.off.length();
            shown.pace = 1 / Math.clamp(Math.ceil(way / GLIDE), STEPS, LONGEST);
        }
        double was = shown.share;
        shown.share = Math.clamp(was + (rides ? shown.pace : -shown.pace), 0, 1);
        Vec3 before = shown.off;
        // Who has left the part goes back to the game's own way from where they are, and does not follow the part.
        shown.off = rides ? there.subtract(one.position()).scale(shown.share) : was > 0 ? shown.off.scale(shown.share / was) : Vec3.ZERO;
        if (shown.goal == null && shown.share == 0) {
            SHOWN.remove(one);
        }
        shift(one, before, shown.off);
        shown.set = one.position();
    }

    /** Moves them, and where they were a tick ago as well, for from there to here the game draws them and lets their legs run. */
    private static void shift(Entity one, Vec3 before, Vec3 now) {
        one.setPos(one.position().add(now));
        one.xo += before.x;
        one.yo += before.y;
        one.zo += before.z;
        one.xOld += before.x;
        one.yOld += before.y;
        one.zOld += before.z;
    }
}
