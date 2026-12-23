package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.mixin.PlayerConnectionAccessor;
import dev.projectneutron.neutron.module.Moved.Moving;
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
    private static final double REACH = 6, NEAR = 2, JUMP = 3;

    private record Ride(MachineBody on, Moving part) {}

    private static final Map<Level, Set<MachineFootEntity>> FEET = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Entity, Ride> RIDERS = Collections.synchronizedMap(new WeakHashMap<>());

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

    private static Moved.World blocks(Entity entity) {
        return (person, way) -> Entity.collideBoundingBox(entity, way, person, entity.level(), List.of());
    }

    private static boolean stuck(MachineBody body, LivingEntity one) {
        Vec3 moved = Moved.carry(blocks(one), body.moving(), one.getBoundingBox());
        return moved == null || one instanceof ServerPlayer && Moved.carry(blocks(one), body.ahead(AHEAD), one.getBoundingBox().move(moved)) == null;
    }

    private static void putAside(MachineBody body, LivingEntity one) {
        AABB person = one.getBoundingBox();
        if (Moved.carry(blocks(one), body.moving(), person) == null
            && Moved.nearestRoom(blocks(one), there -> one.level().noCollision(one, there), body.solid(), person, REACH) instanceof Vec3 way) {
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
            if (body.around().inflate(NEAR + JUMP).intersects(one.getBoundingBox())) {
                take(body, one);
            }
        }
    }

    private static void take(MachineBody body, LivingEntity one) {
        AABB person = one.getBoundingBox();
        Moving under = body.under(person);
        Moving with = under != null ? under : jumping(body, one);
        if (with == null) {
            if (RIDERS.get(one) instanceof Ride ride && ride.on == body) {
                RIDERS.remove(one);
            }
        } else {
            RIDERS.put(one, new Ride(body, with));
        }
        if (!body.moves()) {
            return;
        }
        Vec3 feet = one.position();
        Vec3 moved = with != null && under == null ? blocks(one).go(person, with.to().out(with.from().in(feet)).subtract(feet)) : Moved.carry(blocks(one), body.moving(), person);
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
    private static @Nullable Moving jumping(MachineBody body, LivingEntity one) {
        if (one.onGround() || !(RIDERS.get(one) instanceof Ride ride) || ride.on != body || !(body.again(ride.part) instanceof Moving part)) {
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
        List<Turned> solid = bodies(entity.level()).stream().filter(body -> body.around().intersects(all)).flatMap(body -> body.solid().stream()).filter(box -> box.around().intersects(all)).toList();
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
