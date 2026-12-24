package dev.projectneutron.neutron.module;

import com.google.common.collect.MapMaker;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.module.Moved.Moving;
import dev.projectneutron.neutron.module.Moved.Pose;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

/**
 * People at machines: who stands on a part goes along, who is in its way is pushed gently aside. All machines about somebody move them at once,
 * so none pushes them into another one. A player's own computer moves them, the server everybody else; whether a machine has to wait for
 * somebody is the business of {@link MachineManners}.
 */
public final class MachinePeople {
    private static final double JUMP = 3;
    /** Nobody gets further than this on their own in a tick. */
    private static final double PUT = 1;
    /** How far off a part's top the server may have the feet of a player who stands on it. */
    static final double TREAD = 0.3;

    /** What somebody stands on or has jumped from. */
    private record Ride(MachineBody on, Moving part) {}

    /** Where somebody was at the end of their last tick, from a foot aboard. */
    private record Left(MachineBody from, Vec3 at) {}

    // By the very object: the game takes a player and the same one on the server for equal, and in single player both are asked for here.
    private static final Map<Entity, Ride> RIDERS = new MapMaker().weakKeys().makeMap();
    private static final Map<Entity, Left> LEFT = new MapMaker().weakKeys().makeMap();
    /** In which of their ticks a part last took somebody along together with its ship. */
    private static final Map<Entity, Integer> TAKEN = new MapMaker().weakKeys().makeMap();

    /** What a machine did in this tick with the player of this client: by how much it turned them, and how far it took them along. */
    private record Carried(float turn, Vec3 way) {}

    private static final Map<Entity, Carried> CARRIED = new MapMaker().weakKeys().makeMap();

    private MachinePeople() {}

    /**
     * What is still missing of that turn between two ticks. The game draws everybody else's look from tick to tick, but a player's own as it
     * is, for the mouse sets it; so to somebody who rides on a machine all that turns with them would shiver.
     */
    public static float yetToTurn(Entity player, float partial) {
        return (CARRIED.get(player) instanceof Carried carried ? carried.turn * (1 - partial) : 0);
    }

    /** How far they were taken along in this tick, which is not their own way; null if nothing carried them. */
    static @Nullable Vec3 along(Entity player) {
        return CARRIED.get(player) instanceof Carried carried ? carried.way : null;
    }

    /** The machine is gone. */
    static void forget(MachineBody body) {
        RIDERS.values().removeIf(ride -> ride.on == body);
        LEFT.values().removeIf(left -> left.from == body);
    }

    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof Level level) {
            MachineNear.forget(level);
            RIDERS.keySet().removeIf(one -> one.level() == level);
            LEFT.keySet().removeIf(one -> one.level() == level);
        }
    }

    /** On a client, before anything else in a tick. People tick before its clock goes on, and the picture then leads to the tick after that. */
    public static void onClientTick(Level level) {
        List<MachineBody> all = MachineFeet.of(level).stream().map(MachineFootEntity::body).filter(MachineBody::here).toList();
        all.forEach(body -> body.step(level.getGameTime() + 2));
        MachineNear.set(level, all);
    }

    /** On which of the solid parts of a machine somebody rides. */
    record On(MachineBody body, int part) {}

    static @Nullable On on(LivingEntity one) {
        Ride ride = counts(one) ? RIDERS.get(one) : null;
        int part = ride == null ? -1 : ride.on.index(ride.part);
        return part < 0 ? null : new On(ride.on, part);
    }

    static boolean counts(LivingEntity one) {
        return !one.isPassenger() && !one.noPhysics && !one.isSpectator() && one.isAlive();
    }

    /** What is solid but no machine, for whoever is moved by one: the game asks the world's blocks, and here each ship's are asked as well. */
    static Moved.World blocks(Entity entity, List<MachineBody> about, List<Pose> ships) {
        Moved.World world = (person, way) -> Entity.collideBoundingBox(entity, way, person, entity.level(), List.of());
        List<Integer> aboard = new ArrayList<>();
        for (int i = 0; i < about.size(); i++) {
            MachineBody body = about.get(i);
            if (body.aboard() && aboard.stream().noneMatch(k -> body.shipId().equals(about.get(k).shipId()))) {
                aboard.add(i);
            }
        }
        return aboard.isEmpty() ? world : (person, way) -> {
            Vec3 allowed = world.go(person, way);
            List<Turned> near = new ArrayList<>();
            aboard.forEach(i -> near.addAll(about.get(i).shipBlocks(ships.get(i), person.expandTowards(allowed).inflate(0.1))));
            return Moved.walk((p, w) -> w, near, person, allowed);
        };
    }

    /** Whether a part has already taken them along with its ship in this tick. */
    public static boolean taken(Entity one) {
        return TAKEN.getOrDefault(one, -1) == one.tickCount;
    }

    /** In somebody's own tick, so that what is drawn between two ticks glides. */
    public static void onEntityTick(EntityTickEvent.Pre event) {
        CARRIED.remove(event.getEntity());   // also if no machine may move them now
        if (!(event.getEntity() instanceof LivingEntity one) || !counts(one)) {
            return;
        }
        if (one.level().isClientSide && !(one instanceof Player player && player.isLocalPlayer())) {
            return;
        }
        List<MachineBody> about = MachineNear.about(one.level(), one.getBoundingBox());
        if (about.isEmpty()) {
            RIDERS.remove(one);
        } else if (one instanceof ServerPlayer) {
            see(about, one);
        } else {
            take(about, one);
        }
    }

    /** The server does not move players, but has to know as they do what they stand on or have jumped from, also while nothing moves. */
    private static void see(List<MachineBody> about, LivingEntity one) {
        List<Moving> parts = new ArrayList<>();
        List<MachineBody> of = new ArrayList<>();
        about.forEach(body -> add(parts, of, body, body.still(body.ship(false))));
        Moving on = jumping(parts, one);
        for (Moving part : parts) {
            on = Moved.stands(part.to().of(part.boxes()), one.getBoundingBox(), TREAD) ? part : on;
        }
        note(one, on, parts, of);
    }

    /** At the end of their tick: where they are from the ship, to see in the next one who has moved them already. */
    public static void onEntityTicked(EntityTickEvent.Post event) {
        if (event.getEntity() instanceof LivingEntity one) {
            for (MachineBody body : MachineNear.about(one.level(), one.getBoundingBox())) {
                if (body.aboard()) {
                    left(one, body);
                    return;
                }
            }
            LEFT.remove(one);
        }
    }

    static void left(LivingEntity one, MachineBody body) {
        LEFT.put(one, new Left(body, body.ship(false).in(one.position())));
    }

    /** Whether somebody or something has taken them along with this one's ship already in this tick. */
    private static boolean movedAlong(MachineBody body, List<MachineBody> about, LivingEntity one) {
        if (taken(one)) {
            return true;
        }
        if (!(LEFT.get(one) instanceof Left left) || !about.contains(left.from) || !body.shipId().equals(left.from.shipId())) {
            return false;   // a tick begins with the ship ahead of everybody on it
        }
        double before = left.from.ship(true).in(one.position()).distanceToSqr(left.at), now = left.from.ship(false).in(one.position()).distanceToSqr(left.at);
        return now <= before && now < PUT * PUT;   // who was put elsewhere since then is not moved along yet either
    }

    /** The ship as it was when somebody last stood where they are now: that is what they and all parts about them must be counted from. */
    private static Pose shipOf(MachineBody body, List<MachineBody> about, LivingEntity one) {
        return body.ship(body.aboard() && !movedAlong(body, about, one));
    }

    /** Whether a ship moves them later in this tick. While a part pushes them its own answer changes from tick to tick, so its deck is asked as well. */
    private static boolean onDeck(List<MachineBody> about, LivingEntity one) {
        AABB person = one.getBoundingBox();
        return SubLevelAdapter.ridesOnBlocks(one) || one.onGround() && about.stream().anyMatch(body -> body.aboard() && Moved.on(body.shipBlocks(shipOf(body, about, one), person.inflate(0.1)), person));
    }

    private static void take(List<MachineBody> about, LivingEntity one) {
        AABB person = one.getBoundingBox();
        List<Pose> to = new ArrayList<>(), from = new ArrayList<>();
        List<Moving> parts = new ArrayList<>();
        List<MachineBody> of = new ArrayList<>();   // of each part its machine
        boolean ships = false;
        for (MachineBody body : about) {
            Pose now = body.ship(false), before = shipOf(body, about, one);
            ships |= !before.equals(now);
            from.add(before);
            to.add(now);
            add(parts, of, body, Moved.around(body.moving(before, now), person));
        }
        Moving under = MachineBody.under(parts, person);
        if (under == null && onDeck(about, one)) {   // the ship moves them later in this tick; until then all is as it was
            ships = false;
            to.clear();
            parts.clear();
            of.clear();
            for (MachineBody body : about) {
                Pose before = shipOf(body, about, one);
                to.add(before);
                add(parts, of, body, Moved.around(body.moving(before, before), person));
            }
        }
        Moving with = rides(one, parts);
        note(one, with, parts, of);
        if (!ships && about.stream().noneMatch(MachineBody::moves)) {
            return;
        }
        Vec3 feet = one.position();
        Moved.World blocks = blocks(one, about, to);
        Vec3 moved = Moved.carry(blocks, parts, person, with);
        if (moved == null) {
            return;   // without room they stay, and the server sees to it
        }
        if (moved.lengthSqr() > 0) {
            one.setPos(feet.add(moved));
        }
        if (with != null && ships && of.get(parts.indexOf(with)) instanceof MachineBody carrier && !carrier.ship(false).equals(from.get(about.indexOf(carrier)))) {
            TAKEN.put(one, one.tickCount);   // by a part of that ship; one that stands on the ground has not taken them along with any
        }
        if (with != null) {
            float turn = yaw(with);
            one.setYRot(one.getYRot() + turn);
            one.setYHeadRot(one.getYHeadRot() + turn);
            if (one.level().isClientSide) {
                CARRIED.put(one, new Carried(turn, moved));
            }
        }
    }

    /** What somebody goes along with: what they stand on, or have jumped from and are still above. To ask changes nothing. */
    static @Nullable Moving rides(LivingEntity one, List<Moving> parts) {
        Moving under = MachineBody.under(parts, one.getBoundingBox());
        return under != null ? under : jumping(parts, one);
    }

    /** `of` has the machine of each part. */
    private static void note(LivingEntity one, @Nullable Moving with, List<Moving> parts, List<MachineBody> of) {
        if (with == null) {
            RIDERS.remove(one);
        } else {
            RIDERS.put(one, new Ride(of.get(parts.indexOf(with)), with));
        }
    }

    private static void add(List<Moving> parts, List<MachineBody> of, MachineBody body, List<Moving> own) {
        parts.addAll(own);
        own.forEach(part -> of.add(body));
    }

    /** What somebody jumped from and is still above. */
    private static @Nullable Moving jumping(List<Moving> parts, LivingEntity one) {
        if (one.onGround() || !(RIDERS.get(one) instanceof Ride ride) || !(MachineBody.again(parts, ride.part) instanceof Moving part)) {
            return null;
        }
        Vec3 there = part.from().in(one.position());
        return above(part.boxes(), there) ? part : null;
    }

    /** Whether somebody whose feet are there, as seen from these boxes, may have jumped from them. */
    static boolean above(List<AABB> boxes, Vec3 there) {
        return boxes.stream().anyMatch(b -> b.inflate(0.3, 0, 0.3).expandTowards(0, JUMP, 0).contains(there));
    }

    /** By how much whoever rides on it turns, in the game's degrees. */
    static float yaw(Moving part) {
        Vector3d before = part.from().turn().transform(new Vector3d(0, 0, 1)), now = part.to().turn().transform(new Vector3d(0, 0, 1));
        return (float) Mth.wrapDegrees(Math.toDegrees(Math.atan2(-now.x, now.z) - Math.atan2(-before.x, before.z)));
    }

    /** Whether a part is in the way of somebody who wants to be this high, see {@link Moved#over}. */
    public static boolean over(LivingEntity one, float height) {
        AABB person = one.getBoundingBox();
        return Moved.taller(person, height) && counts(one) && MachineNear.about(one.level(), person.setMaxY(person.minY + height)).stream().anyMatch(body -> Moved.over(body.solid(), person, height));
    }

    /** How far somebody gets who walks this way. `blocks` says it for blocks alone, for where they are when it is asked. */
    public static Vec3 walk(Entity entity, Vec3 way, UnaryOperator<Vec3> blocks) {
        if (!(entity instanceof LivingEntity one) || entity instanceof ServerPlayer || !counts(one)) {
            return blocks.apply(way);   // the server takes a player's word for their own steps
        }
        AABB person = entity.getBoundingBox(), all = person.expandTowards(way).inflate(0.2);
        List<MachineBody> about = MachineNear.about(entity.level(), all);
        List<Pose> ships = about.stream().map(body -> shipOf(body, about, one)).toList();
        List<Turned> solid = IntStream.range(0, about.size()).boxed().flatMap(i -> about.get(i).solid(ships.get(i)).stream()).filter(box -> box.around().intersects(all)).toList();
        if (solid.isEmpty()) {
            return blocks.apply(way);
        }
        try {
            return Moved.walk((at, to) -> {
                entity.setBoundingBox(at);
                return blocks.apply(to);
            }, blocks(entity, about, ships), solid, person, way);   // `blocks` knows no ship's deck when a part pushes
        } finally {
            entity.setBoundingBox(person);
        }
    }
}
