package dev.projectneutron.neutron.module;

import com.google.common.collect.MapMaker;
import dev.projectneutron.neutron.Neutron;
import dev.projectneutron.neutron.module.Moved.Moving;
import java.util.List;
import java.util.Map;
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
 * show them beside the part or in it. So the server tells on which part they are and where on it, and each computer draws them there, wherever
 * that part is just now. Who stands still on a part is told once.
 */
public final class MachineRiders {
    /** Ticks in which somebody goes to a new place, as the game does it for everybody. */
    private static final int STEPS = 3;
    /** From here on somebody was put elsewhere and does not glide there. */
    private static final double FAR = 8;
    private static final double SAME = 1e-3;
    /** Parts and people move between two messages, so somebody may touch what is beside them by so much. */
    private static final double TOUCH = 0.1;
    /** Of what the server believes of a player's word: what counts as no difference, how far one runs in a tick, and by how many ticks one may be late at most. */
    private static final double TENTHS = 0.3, RUN = 0.3, QUICKEST = 2;
    private static final int LATEST = 10, AHEAD = 3, A_TICK = 50;

    /** `part` counts the solid parts of the machine at `foot`; `at` is seen from that part. */
    private record Place(BlockPos foot, int part, Vec3 at) {
        boolean near(@Nullable Place other) {
            return other != null && foot.equals(other.foot) && part == other.part;
        }
    }

    /** From the server: where somebody is. From a player: where they are themselves, and `who` does not count. Below 0 `part` says that they ride on nothing. */
    public record Payload(int who, BlockPos foot, int part, Vec3 at) implements CustomPacketPayload {
        public static final Type<Payload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Neutron.MOD_ID, "rider"));
        public static final StreamCodec<FriendlyByteBuf, Payload> CODEC = StreamCodec.of((buf, one) -> {
            buf.writeVarInt(one.who);
            buf.writeVarInt(one.part + 1);
            if (one.part >= 0) {
                buf.writeBlockPos(one.foot);
                buf.writeFloat((float) one.at.x).writeFloat((float) one.at.y).writeFloat((float) one.at.z);
            }
        }, buf -> {
            int who = buf.readVarInt(), part = buf.readVarInt() - 1;
            return part < 0 ? new Payload(who, BlockPos.ZERO, -1, Vec3.ZERO) : new Payload(who, buf.readBlockPos(), part, new Vec3(buf.readFloat(), buf.readFloat(), buf.readFloat()));
        });

        private static Payload of(Entity who, @Nullable Place is) {
            return is == null ? new Payload(who.getId(), BlockPos.ZERO, -1, Vec3.ZERO) : new Payload(who.getId(), is.foot, is.part, is.at);
        }

        private @Nullable Place place() {
            return part < 0 ? null : new Place(foot, part, at);
        }

        @Override
        public Type<Payload> type() {
            return TYPE;
        }
    }

    /** Somebody else, as this computer draws them. */
    private static final class Shown {
        private Place goal;
        private @Nullable Vec3 at;   // on the same part, null until it is known where they come from
        private int steps = STEPS;
    }

    // By the very object, see `MachinePeople`.
    private static final Map<Entity, Place> TOLD = new MapMaker().weakKeys().makeMap(), SAID = new MapMaker().weakKeys().makeMap();
    private static final Map<Entity, Shown> SHOWN = new MapMaker().weakKeys().makeMap();

    private MachineRiders() {}

    /** After {@link MachinePeople#onEntityTicked}. */
    public static void onEntityTicked(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof LivingEntity one)) {
            return;
        }
        if (one instanceof ServerPlayer player) {
            Place said = SAID.get(player);
            tell(one, said == null || believes(player, said) ? said : place(one));
        } else if (!one.level().isClientSide || one instanceof Player player && player.isLocalPlayer()) {
            tell(one, place(one));
        } else {
            show(one);
        }
    }

    /** Whoever comes near hears of those who stand still, too. */
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer player && TOLD.get(event.getTarget()) instanceof Place is) {
            PacketDistributor.sendToPlayer(player, Payload.of(event.getTarget(), is));
        }
    }

    /** On either side, in its own thread. */
    public static void accept(Payload one, Player player) {
        Place is = one.place();
        if (player instanceof ServerPlayer) {
            put(SAID, player, is);
        } else if (player.level().getEntity(one.who) instanceof LivingEntity other && other != player) {
            if (is == null) {
                SHOWN.remove(other);
                return;
            }
            Shown shown = SHOWN.computeIfAbsent(other, k -> new Shown());
            shown.at = is.near(shown.goal) ? shown.at : null;
            shown.goal = is;
            shown.steps = STEPS;
        }
    }

    /** Where the others were told that somebody is, in the world as it is now; null if they ride on nothing. */
    public static @Nullable Vec3 told(LivingEntity one) {
        return TOLD.get(one) instanceof Place is && part(one.level(), is) instanceof Moving part ? part.to().out(is.at) : null;
    }

    /** The same as it was told, seen from the part. */
    public static @Nullable Vec3 seenFrom(LivingEntity one) {
        return TOLD.get(one) instanceof Place is ? is.at : null;
    }

    private static void put(Map<Entity, Place> map, Entity one, @Nullable Place is) {
        if (is == null) {
            map.remove(one);
        } else {
            map.put(one, is);
        }
    }

    private static @Nullable Place place(LivingEntity one) {
        MachinePeople.On on = MachinePeople.on(one);
        return on == null || !(part(one.level(), new Place(on.foot(), on.part(), Vec3.ZERO)) instanceof Moving part) ? null : new Place(on.foot(), on.part(), part.to().in(one.position()));
    }

    /** This part from the last tick to this one, with its ship; null if it is not there. */
    private static @Nullable Moving part(Level level, Place is) {
        if (!level.isLoaded(is.foot) || !(level.getBlockEntity(is.foot) instanceof MachineFootEntity foot) || !foot.body().here() || !(is.at.lengthSqr() < Double.MAX_VALUE)) {
            return null;
        }
        List<Moving> parts = foot.body().moving(foot.body().ship(true), foot.body().ship(false));
        return is.part < parts.size() ? parts.get(is.part) : null;
    }

    /**
     * A player's own computer knows best where they are, and the server hears of it late; but it may lie. So its word counts only as far as the
     * delay explains the difference, and only for a place where one can be. Even then it is only what others are shown: where the player really
     * is, and what hits them, is the server's business alone.
     */
    private static boolean believes(ServerPlayer player, Place said) {
        if (!(part(player.level(), said) instanceof Moving part)) {
            return false;
        }
        Vec3 there = part.to().out(said.at);
        double carried = Math.min(part.from().out(said.at).distanceTo(there), QUICKEST), most = TENTHS + Math.clamp(player.connection.latency() / A_TICK + AHEAD, 1, LATEST) * (RUN + carried);
        return there.distanceToSqr(player.position()) <= most * most && clear(player, there);
    }

    /** Whether they would be in no block and in no part there. */
    private static boolean clear(ServerPlayer player, Vec3 there) {
        AABB person = player.getBoundingBox().move(there.subtract(player.position())).deflate(TOUCH);
        List<MachineBody> about = MachineNear.about(player.level(), person);
        return about.stream().noneMatch(body -> Moved.cuts(body.solid(), person) || body.aboard() && Moved.cuts(body.shipBlocks(body.ship(false), person), person)) && player.level().noBlockCollision(player, person);
    }

    /** The server tells whoever sees them, a player's computer the server. Only what is new, and small steps every other tick. */
    private static void tell(LivingEntity one, @Nullable Place is) {
        Place was = TOLD.get(one);
        if (is == null ? was == null : is.near(was) && (is.at.distanceToSqr(was.at) < SAME * SAME || one.tickCount % 2 != 0)) {
            return;
        }
        put(TOLD, one, is);
        if (one.level().isClientSide) {
            PacketDistributor.sendToServer(Payload.of(one, is));
        } else {
            PacketDistributor.sendToPlayersTrackingEntity(one, Payload.of(one, is));
        }
    }

    private static void show(LivingEntity one) {
        Shown shown = SHOWN.get(one);
        Moving part = shown == null ? null : part(one.level(), shown.goal);
        if (part != null) {
            Vec3 at = shown.at == null ? part.to().in(one.position()) : shown.at;
            if (at.distanceToSqr(shown.goal.at) > FAR * FAR) {
                at = shown.goal.at;
            }
            shown.at = shown.steps > 0 ? at.lerp(shown.goal.at, 1.0 / shown.steps--) : at;
            one.setPos(part.to().out(shown.at));
            return;
        }
        // Whoever is only beside it is told as always, some ticks late, and the part has moved on: here it pushes them as it did for them.
        if (!MachinePeople.counts(one)) {
            return;
        }
        List<Turned> solid = MachineNear.about(one.level(), one.getBoundingBox()).stream().filter(MachineBody::moves).flatMap(body -> body.solid().stream()).toList();
        AABB person = one.getBoundingBox();
        for (int i = 0; i < 6 && Moved.outOf(solid, person) instanceof Vec3 out; i++) {
            person = person.move(out);
        }
        Vec3 pushed = person.getMinPosition().subtract(one.getBoundingBox().getMinPosition());
        if (pushed.lengthSqr() > 0) {
            one.setPos(one.position().add(pushed));
        }
    }
}
