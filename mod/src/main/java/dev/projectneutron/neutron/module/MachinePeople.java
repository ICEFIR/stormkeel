package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.mixin.PlayerConnectionAccessor;
import dev.projectneutron.neutron.module.Moved.Moving;
import dev.projectneutron.neutron.module.Moved.Pose;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.UnaryOperator;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

/**
 * People at machines: who stands on a part goes along, who is in its way is pushed gently aside. Only if there is no room at all the machine
 * waits, a second at most; then they are put to the nearest place, unharmed. A player's own computer moves them, the server everybody else,
 * and the server alone lets a machine wait.
 */
public final class MachinePeople {
    /** A player hears of a wait some ticks late, so the server looks so far ahead for them. */
    private static final int AHEAD = 4;
    private static final double REACH = 6, NEAR = 2, JUMP = 3, FAR = 8;   // no ship goes further in a tick than the last one

    private record Ride(MachineBody on, Moving part) {}

    private record Left(MachineBody from, Vec3 at) {}

    private static final Map<Level, Set<MachineFootEntity>> FEET = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Entity, Ride> RIDERS = Collections.synchronizedMap(new WeakHashMap<>());

    private static final Map<Entity, Left> LEFT = Collections.synchronizedMap(new WeakHashMap<>());

    private MachinePeople() {}

    static void add(MachineFootEntity foot) {
        FEET.computeIfAbsent(foot.getLevel(), level -> new LinkedHashSet<>()).add(foot);
    }

    static void remove(MachineFootEntity foot) {
        Set<MachineFootEntity> here = FEET.get(foot.getLevel());
        if (here != null) {
            here.remove(foot);
        }
    }

    private static List<MachineBody> bodies(Level level) {
        Set<MachineFootEntity> here = FEET.get(level);
        return here == null || here.isEmpty() ? List.of() : here.stream().map(MachineFootEntity::body).filter(body -> body.here() && body.around() != null).toList();
    }

    /** On a client, before anything else in a tick. People tick before its clock goes on, and the picture then leads to the tick after that. */
    public static void onClientTick(Level level) {
        if (FEET.get(level) instanceof Set<MachineFootEntity> here) {
            here.stream().map(MachineFootEntity::body).filter(MachineBody::here).forEach(body -> body.step(level.getGameTime() + 2));
        }
    }

    /** Before anybody moves in this tick, the machines do, or wait. */
    public static void onLevelTick(LevelTickEvent.Pre event) {
        if (event.getLevel() instanceof ServerLevel level && FEET.get(level) instanceof Set<MachineFootEntity> here && !here.isEmpty()) {
            long tick = level.getGameTime() + (level.tickRateManager().runsNormally() ? 1 : 0);
            List.copyOf(here).stream().filter(foot -> foot.body().here()).forEach(foot -> step(level, foot, tick));
        }
    }

    private static void step(ServerLevel level, MachineFootEntity foot, long tick) {
        MachineBody body = foot.body();
        foot.tryOn(tick);
        body.step(tick);
        if (body.around() == null) {
            foot.waits(false, tick);
            return;
        }
        List<LivingEntity> near = level.getEntitiesOfClass(LivingEntity.class, body.around().inflate(NEAR), MachinePeople::counts);
        List<LivingEntity> stuck = !body.moves() ? List.of() : near.stream().filter(one -> stuck(body, one)).toList();
        if (foot.waits(!stuck.isEmpty(), tick)) {
            body.step(tick - 1);    // back to where it was, and there it stays
            body.step(tick);
        } else {
            stuck.forEach(one -> putAside(body, one));
        }
        for (LivingEntity one : near) {
            if (one instanceof ServerPlayer player && Moved.on(body.solid(), player.getBoundingBox().inflate(0.1, 0.1, 0.1))) {
                ((PlayerConnectionAccessor) player.connection).neutron$setAboveGroundTickCount(0);   // no block is under them, but they do not fly
            }
        }
    }

    private static boolean counts(LivingEntity one) {
        return !one.isPassenger() && !one.noPhysics && !one.isSpectator() && one.isAlive();
    }

    private static Moved.World blocks(Entity entity, MachineBody body, Pose ship) {
        Moved.World world = (person, way) -> Entity.collideBoundingBox(entity, way, person, entity.level(), List.of());
        return !body.aboard() ? world : (person, way) -> {
            Vec3 allowed = world.go(person, way);
            return Moved.walk((p, w) -> w, body.shipBlocks(ship, person.expandTowards(allowed).inflate(0.1)), person, allowed);
        };
    }

    private static boolean stuck(MachineBody body, LivingEntity one) {
        Pose ship = body.ship(false);
        Moved.World blocks = blocks(one, body, ship);
        Vec3 moved = Moved.carry(blocks, body.moving(ship, ship), one.getBoundingBox());
        return moved == null || one instanceof ServerPlayer && Moved.carry(blocks, body.ahead(ship, AHEAD), one.getBoundingBox().move(moved)) == null;
    }

    private static void putAside(MachineBody body, LivingEntity one) {
        AABB person = one.getBoundingBox();
        Pose ship = body.ship(false);
        Moved.World blocks = blocks(one, body, ship);
        if (Moved.carry(blocks, body.moving(ship, ship), person) == null
            && Moved.nearestRoom(blocks, there -> one.level().noCollision(one, there) && (!body.aboard() || !Moved.cuts(body.shipBlocks(ship, there), there)), body.solid(), person, REACH) instanceof Vec3 way) {
            one.teleportTo(one.getX() + way.x, one.getY() + way.y, one.getZ() + way.z);
        }
    }

    /** In somebody's own tick, so that what is drawn between two ticks glides. */
    public static void onEntityTick(EntityTickEvent.Pre event) {
        if (!(event.getEntity() instanceof LivingEntity one) || one instanceof ServerPlayer || !counts(one)) {
            return;
        }
        Level level = one.level();
        if (level.isClientSide && !(one instanceof Player player && player.isLocalPlayer())) {
            return;
        }
        for (MachineBody body : bodies(level)) {
            if (body.near(one.getBoundingBox(), FAR)) {
                take(body, one);
            }
        }
    }

    /** At the end of their tick: where they are from the ship, to see in the next one who has moved them already. */
    public static void onEntityTicked(EntityTickEvent.Post event) {
        if (event.getEntity() instanceof LivingEntity one) {
            for (MachineBody body : bodies(one.level())) {
                if (body.aboard() && body.near(one.getBoundingBox(), FAR)) {
                    LEFT.put(one, new Left(body, body.ship(false).in(one.position())));
                    return;
                }
            }
            LEFT.remove(one);
        }
    }

    /** Whether somebody or something has taken them along with the ship already in this tick. */
    private static boolean movedAlong(MachineBody body, LivingEntity one, Pose before, Pose now) {
        if (!(LEFT.get(one) instanceof Left left) || left.from != body) {
            return SubLevelAdapter.ridesOnBlocks(one);
        }
        return before.in(one.position()).distanceToSqr(left.at) >= now.in(one.position()).distanceToSqr(left.at);
    }

    private static void take(MachineBody body, LivingEntity one) {
        AABB person = one.getBoundingBox();
        Pose now = body.ship(false), before = body.aboard() ? body.ship(true) : now;
        Pose from = before == now || movedAlong(body, one, before, now) ? now : before, to = now;
        List<Moving> parts = body.moving(from, to);
        Moving under = MachineBody.under(parts, person);
        if (body.aboard() && under == null && SubLevelAdapter.ridesOnBlocks(one)) {
            from = to = before;   // the ship moves them later in this tick; until then all is as it was
            parts = body.moving(from, to);
        }
        Moving with = under != null ? under : jumping(body, parts, one);
        if (with == null) {
            if (RIDERS.get(one) instanceof Ride ride && ride.on == body) {
                RIDERS.remove(one);
            }
        } else {
            RIDERS.put(one, new Ride(body, with));
        }
        if (!body.moves() && from.equals(to)) {
            return;
        }
        Vec3 feet = one.position();
        Moved.World blocks = blocks(one, body, to);
        Vec3 moved = with != null && under == null ? blocks.go(person, with.to().out(with.from().in(feet)).subtract(feet)) : Moved.carry(blocks, parts, person);
        if (moved == null) {
            return;   // without room they stay, and the server sees to it
        }
        if (moved.lengthSqr() > 0) {
            one.setPos(feet.add(moved));
        }
        if (with != null) {
            float turn = yaw(with);
            one.setYRot(one.getYRot() + turn);
            one.setYHeadRot(one.getYHeadRot() + turn);
        }
    }

    /** What somebody jumped from and is still above. */
    private static @Nullable Moving jumping(MachineBody body, List<Moving> parts, LivingEntity one) {
        if (one.onGround() || !(RIDERS.get(one) instanceof Ride ride) || ride.on != body || !(MachineBody.again(parts, ride.part) instanceof Moving part)) {
            return null;
        }
        Vec3 there = part.from().in(one.position());
        return part.boxes().stream().anyMatch(b -> b.inflate(0.3, 0, 0.3).expandTowards(0, JUMP, 0).contains(there)) ? part : null;
    }

    /** By how much whoever rides on it turns, in the game's degrees. */
    static float yaw(Moving part) {
        Vector3d before = part.from().turn().transform(new Vector3d(0, 0, 1)), now = part.to().turn().transform(new Vector3d(0, 0, 1));
        return (float) Mth.wrapDegrees(Math.toDegrees(Math.atan2(-now.x, now.z) - Math.atan2(-before.x, before.z)));
    }

    /** How far somebody gets who walks this way. `blocks` says it for blocks alone, for where they are when it is asked. */
    public static Vec3 walk(Entity entity, Vec3 way, UnaryOperator<Vec3> blocks) {
        if (!(entity instanceof LivingEntity one) || entity instanceof ServerPlayer || !counts(one)) {
            return blocks.apply(way);   // the server takes a player's word for their own steps
        }
        AABB person = entity.getBoundingBox(), all = person.expandTowards(way).inflate(0.2);
        List<Turned> solid = bodies(entity.level()).stream().filter(body -> body.near(all, FAR)).flatMap(body -> body.solid().stream()).filter(box -> box.around().intersects(all)).toList();
        if (solid.isEmpty()) {
            return blocks.apply(way);
        }
        try {
            return Moved.walk((at, to) -> {
                entity.setBoundingBox(at);
                return blocks.apply(to);
            }, solid, person, way);
        } finally {
            entity.setBoundingBox(person);
        }
    }
}
