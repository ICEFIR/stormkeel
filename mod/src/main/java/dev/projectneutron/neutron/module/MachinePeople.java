package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.mixin.PlayerConnectionAccessor;
import dev.projectneutron.neutron.module.Moved.Moving;
import dev.projectneutron.neutron.module.Moved.Pose;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

/**
 * People at machines: who stands on a part goes along, who is in its way is pushed gently aside. Only if there is no room, or an edge, the machine
 * waits, a second at most; then they are put to the nearest place, unharmed. A player's own computer moves them, the server everybody else,
 * and the server alone lets a machine wait.
 */
public final class MachinePeople {
    /** A player hears of a wait some ticks late, so the server looks so far ahead for them. */
    private static final int AHEAD = 4;
    private static final double REACH = 6, HIGHEST = 64, ABOUT = 2, JUMP = 3, HARMLESS = 3, LIFT = 0.3;
    /** Added to the room of a machine, for its ship may go on after it was measured. */
    private static final double FAR = 8;
    /** How far off a part's top the server may have the feet of a player who stands on it. */
    private static final double TREAD = 0.3;
    private static final int SQUARE = 32, MOST_SQUARES = 1024;

    private record Ride(MachineBody on, Moving part) {}

    private record Left(MachineBody from, Vec3 at) {}

    private static final Map<Level, Squares> NEAR = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Entity, Ride> RIDERS = Collections.synchronizedMap(new WeakHashMap<>());

    private static final Map<Entity, Left> LEFT = Collections.synchronizedMap(new WeakHashMap<>());

    /** By how much a machine has turned the player of this client in this tick. */
    private static float turned;

    private MachinePeople() {}

    /**
     * What is still missing of that turn between two ticks. The game draws everybody else's look from tick to tick, but a player's own as it
     * is, for the mouse sets it; so to somebody who rides on a machine all that turns with them would shiver.
     */
    public static float yetToTurn(float partial) {
        return turned * (1 - partial);
    }

    /** The machine is gone. */
    static void forget(MachineBody body) {
        RIDERS.values().removeIf(ride -> ride.on == body);
        LEFT.values().removeIf(left -> left.from == body);
    }

    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof Level level) {
            NEAR.remove(level);
            RIDERS.keySet().removeIf(one -> one.level() == level);
            LEFT.keySet().removeIf(one -> one.level() == level);
        }
    }

    // --- who is near what ---

    /** All machines of a level by squares of the map, as they are in this tick. Somebody far from any of them asks one square and is done. */
    private record Squares(Map<Long, List<MachineBody>> squares, List<MachineBody> everywhere) {
        private static final Squares NOTHING = new Squares(Map.of(), List.of());

        static Squares of(List<MachineBody> all) {
            Squares out = new Squares(new HashMap<>(), new ArrayList<>());
            for (MachineBody body : all) {
                if (body.room() == null) {
                    continue;
                }
                AABB room = body.room().inflate(FAR);
                if (!(room.getXsize() * room.getZsize() <= MOST_SQUARES * SQUARE * SQUARE)) {
                    out.everywhere.add(body);
                    continue;
                }
                for (int x = square(room.minX); x <= square(room.maxX); x++) {
                    for (int z = square(room.minZ); z <= square(room.maxZ); z++) {
                        out.squares.computeIfAbsent(ChunkPos.asLong(x, z), k -> new ArrayList<>()).add(body);
                    }
                }
            }
            return out;
        }

        private static int square(double at) {
            return Mth.floor(at / SQUARE);
        }

        List<MachineBody> about(AABB person) {
            List<MachineBody> here = squares.getOrDefault(ChunkPos.asLong(square(person.getCenter().x), square(person.getCenter().z)), everywhere);
            if (here.isEmpty()) {
                return here;
            }
            List<MachineBody> out = new ArrayList<>(here);
            if (here != everywhere) {
                out.addAll(everywhere);
            }
            out.removeIf(body -> body.foot().isRemoved() || !body.here() || body.room() == null || !body.room().inflate(FAR).intersects(person));
            return out;
        }
    }

    private static List<MachineBody> about(Level level, AABB person) {
        return NEAR.getOrDefault(level, Squares.NOTHING).about(person);
    }

    private static List<MachineBody> standing(List<MachineFootEntity> feet) {
        return feet.stream().map(MachineFootEntity::body).filter(MachineBody::here).toList();
    }

    // --- the machines move ---

    /** On a client, before anything else in a tick. People tick before its clock goes on, and the picture then leads to the tick after that. */
    public static void onClientTick(Level level) {
        List<MachineBody> all = standing(MachineFeet.of(level));
        all.forEach(body -> body.step(level.getGameTime() + 2));
        index(level, all);
    }

    /** Before anybody moves in this tick, the machines do, or wait. */
    public static void onLevelTick(LevelTickEvent.Pre event) {
        if (event.getLevel() instanceof ServerLevel level) {
            long tick = level.getGameTime() + (level.tickRateManager().runsNormally() ? 1 : 0);
            List<MachineBody> all = standing(MachineFeet.of(level));
            all.forEach(body -> step(level, body, tick));
            index(level, all);
        }
    }

    private static void index(Level level, List<MachineBody> all) {
        if (all.isEmpty()) {
            NEAR.remove(level);
        } else {
            NEAR.put(level, Squares.of(all));
        }
    }

    private static void step(ServerLevel level, MachineBody body, long tick) {
        MachineFootEntity foot = body.foot();
        foot.tryOn(tick);
        body.step(tick);
        if (body.room() == null) {
            foot.waits(false, false, tick);
            return;
        }
        List<LivingEntity> near = level.getEntitiesOfClass(LivingEntity.class, body.room().inflate(ABOUT), MachinePeople::counts);
        Map<LivingEntity, Trouble> stuck = new HashMap<>();
        for (LivingEntity one : near) {
            Trouble trouble = trouble(body, one);
            if (trouble != Trouble.NONE) {
                stuck.put(one, trouble);
            }
        }
        Map<LivingEntity, Vec3> aside = !stuck.isEmpty() && (body.leapt() || foot.outOfPatience()) ? places(body, stuck) : null;
        foot.waits(!stuck.isEmpty() && aside == null, !stuck.isEmpty(), tick);
        if (!stuck.isEmpty() && aside == null) {
            body.step(tick - 1);    // back to where it was, and there it stays
            body.step(tick);
        } else if (aside != null) {
            aside.forEach((one, way) -> putAside(body, one, way));
        }
        for (LivingEntity one : near) {
            if (one instanceof ServerPlayer player && Moved.stands(body.solid(), player.getBoundingBox(), TREAD)) {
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

    private enum Trouble { NONE, NO_ROOM, AN_EDGE }

    /** What keeps somebody from being pushed. A player's own computer pushes them and is some ticks ahead of what we see, so for them it is asked that early. */
    private static Trouble trouble(MachineBody body, LivingEntity one) {
        if (body.leapt()) {
            return Moved.cuts(body.solid(), one.getBoundingBox()) ? Trouble.NO_ROOM : Trouble.NONE;
        }
        if (!body.moves()) {
            return Trouble.NONE;
        }
        Pose ship = body.ship(false);
        Moved.World blocks = blocks(one, body, ship);
        List<Moving> parts = body.moving(ship, ship);
        AABB person = one.getBoundingBox();
        Vec3 moved = Moved.carry(blocks, parts, person);
        Vec3 later = moved == null || !(one instanceof ServerPlayer) ? Vec3.ZERO : Moved.carry(blocks, body.ahead(ship, AHEAD), person.move(moved));
        return moved == null || later == null ? Trouble.NO_ROOM : overAnEdge(blocks, parts, person, moved.add(later)) ? Trouble.AN_EDGE : Trouble.NONE;
    }

    /** Whether a push takes somebody from where they stand to where they would fall. Who rides on a part goes where it goes. */
    private static boolean overAnEdge(Moved.World blocks, List<Moving> parts, AABB person, Vec3 moved) {
        return moved.lengthSqr() > 1e-8 && MachineBody.under(parts, person) == null && floor(blocks, person) && !footing(blocks, person.move(moved));
    }

    /** Whether there is ground so near below that a fall does not hurt. */
    private static boolean floor(Moved.World blocks, AABB person) {
        return blocks.go(person, new Vec3(0, -HARMLESS, 0)).y > -HARMLESS + 1e-3;
    }

    /** The same under the middle of the body: who has ground only under a corner stands, but the next small push takes them off it. */
    private static boolean footing(Moved.World blocks, AABB person) {
        return floor(blocks, person.deflate(person.getXsize() / 2 - 0.05, 0, person.getZsize() / 2 - 0.05));
    }

    /** Where to put everybody whom the machine would press or push over an edge, counted from where they are, before it does; null if one of them has no place at all, for then it may not go on. */
    private static @Nullable Map<LivingEntity, Vec3> places(MachineBody body, Map<LivingEntity, Trouble> stuck) {
        Map<LivingEntity, Vec3> out = new HashMap<>();
        for (LivingEntity one : stuck.keySet()) {
            AABB person = one.getBoundingBox();
            Pose ship = body.ship(false);
            Moved.World blocks = blocks(one, body, ship);
            List<Turned> solid = new ArrayList<>(body.solid());
            about(one.level(), person).stream().filter(other -> other != body).forEach(other -> solid.addAll(other.solid()));
            Predicate<AABB> free = at -> {
                AABB there = body.aboard() ? at.expandTowards(0, LIFT, 0) : at;
                return one.level().noCollision(one, there) && (!body.aboard() || !Moved.cuts(body.shipBlocks(ship, there), there));
            };
            Predicate<AABB> ground = there -> free.test(there) && footing(blocks, there);
            List<Turned> soon = new ArrayList<>(solid);
            soon.addAll(body.until(ship, 20));
            Vec3 way = Moved.nearestRoom(blocks, ground, soon, person, REACH);   // where it does not come right after them
            way = way != null ? way : Moved.nearestRoom(blocks, ground, solid, person, REACH);
            if (way == null && stuck.get(one) == Trouble.AN_EDGE) {
                continue;   // no ground anywhere near: nobody may stop a machine for ever from a perch
            }
            for (double up = REACH; way == null && up <= HIGHEST; up += 0.5) {   // shut in on all sides: on top of it all
                AABB there = person.move(0, up, 0);
                way = ground.test(there) && !Moved.cuts(solid, there) ? new Vec3(0, up, 0) : null;
            }
            way = way != null ? way : Moved.nearestRoom(blocks, free, solid, person, REACH);   // no ground at all: they were in the air before
            if (way == null) {
                return null;
            }
            out.put(one, way);
        }
        return out;
    }

    /** Aboard they are put a little above the deck, which tilts and lifts until their own computer hears of it. Along the ship's way nothing must be added: Sable takes them along. */
    private static void putAside(MachineBody body, LivingEntity one, Vec3 way) {
        Vec3 to = one.position().add(way);
        if (body.aboard()) {
            to = to.add(0, LIFT, 0);
            LEFT.put(one, new Left(body, body.ship(false).in(to)));
        }
        one.teleportTo(to.x, to.y, to.z);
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
        if (level.isClientSide) {
            turned = 0;
        }
        List<MachineBody> about = about(level, one.getBoundingBox());
        if (RIDERS.get(one) instanceof Ride ride && !about.contains(ride.on)) {
            RIDERS.remove(one);
        }
        about.forEach(body -> take(body, one));
    }

    /** At the end of their tick: where they are from the ship, to see in the next one who has moved them already. */
    public static void onEntityTicked(EntityTickEvent.Post event) {
        if (event.getEntity() instanceof LivingEntity one) {
            for (MachineBody body : about(one.level(), one.getBoundingBox())) {
                if (body.aboard()) {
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
            turned += one.level().isClientSide ? turn : 0;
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
        List<Turned> solid = about(entity.level(), all).stream().flatMap(body -> body.solid().stream()).filter(box -> box.around().intersects(all)).toList();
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
