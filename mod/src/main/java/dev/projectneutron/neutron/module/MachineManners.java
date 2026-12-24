package dev.projectneutron.neutron.module;

import com.google.common.collect.MapMaker;
import dev.projectneutron.neutron.mixin.PlayerConnectionAccessor;
import dev.projectneutron.neutron.module.Moved.Moving;
import dev.projectneutron.neutron.module.Moved.Pose;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.jetbrains.annotations.Nullable;

/**
 * On the server: when machines move and when they wait. The rule, by which every change here is measured:
 *
 * <ol>
 * <li>Everybody at a machine aboard is counted in the ship's own frame, their place and the part's from the same moment, so the speed of the ship cannot matter.
 * <li>All machines that touch the same people are one group, and a group makes its step as a whole or not at all.
 * <li>Before the step it is tried for everybody in the group, riders, people beside it and people in a jump, with the very calculation that then moves them; if one of them would be left in a part, in a wall or over a deep drop, the whole group stays.
 * <li>After one second of waiting, one person at a time is put on good ground near by; groups take turns, and whoever finds no place waits a second before the next search, also after a leap.
 * <li>If there is no place, the group stands until there is one.
 * </ol>
 *
 * One exception: with only a drop and no ground within {@link #REACH} blocks it goes on and pushes them, or a perch would hold it for ever.
 */
public final class MachineManners {
    /** A player hears of a wait some ticks late, so the server looks so far ahead for them. */
    private static final int AHEAD = 4;
    /** For so many ticks the machine should not come after them to their new place. */
    private static final int SOON = 20;
    /** Ticks until there is another search for the same person. */
    private static final int LATER = 20;
    private static final double REACH = 6, HIGHEST = 64, ABOUT = 2, HARMLESS = 3, LIFT = 0.3;

    private enum Trouble { NONE, NO_ROOM, AN_EDGE }

    /** Machines that go together or not at all, and whom of the people about them they would leave in trouble. */
    private static final class Group {
        final Set<MachineBody> machines = new LinkedHashSet<>();
        final Map<LivingEntity, Trouble> stuck = new LinkedHashMap<>();
        boolean blocked;
    }

    /** Whoever is in the way, and from which tick on there may be a search for them: first come, first served, and later again if there was no place. */
    private static final Map<LivingEntity, Long> NEXT = new MapMaker().weakKeys().makeMap();

    private MachineManners() {}

    /** Before anybody moves in this tick, the machines do, or wait. */
    public static void onLevelTick(LevelTickEvent.Pre event) {
        if (event.getLevel() instanceof ServerLevel level) {
            step(level, level.getGameTime() + (level.tickRateManager().runsNormally() ? 1 : 0));
        }
    }

    private static void step(ServerLevel level, long tick) {
        List<MachineBody> all = MachineFeet.of(level).stream().map(MachineFootEntity::body).filter(MachineBody::here).toList();
        for (MachineBody body : all) {
            body.foot().tryOn(tick);
            body.step(tick);
        }
        MachineNear.set(level, all);
        Collection<Group> groups = groups(level, all, tick);
        helpOne(groups, tick);
        for (Group group : groups) {
            for (MachineBody body : group.machines) {
                body.foot().waits(!group.stuck.isEmpty(), group.blocked, tick);
                if (!group.stuck.isEmpty()) {
                    body.step(tick - 1);    // back to where it was, and there it stays
                    body.step(tick);
                }
            }
        }
    }

    /** Every machine is in one of them, most of them alone. */
    private static Collection<Group> groups(ServerLevel level, List<MachineBody> all, long tick) {
        Map<MachineBody, Group> of = new LinkedHashMap<>();
        Set<LivingEntity> people = new LinkedHashSet<>();
        for (MachineBody body : all) {
            of.computeIfAbsent(body, b -> new Group()).machines.add(body);
            if (body.room() != null) {
                people.addAll(level.getEntitiesOfClass(LivingEntity.class, body.room().inflate(ABOUT), MachinePeople::counts));
            }
        }
        for (LivingEntity one : people) {
            List<MachineBody> about = MachineNear.about(level, one.getBoundingBox());
            if (one instanceof ServerPlayer player && about.stream().anyMatch(body -> Moved.stands(body.solid(), player.getBoundingBox(), MachinePeople.TREAD))) {
                ((PlayerConnectionAccessor) player.connection).neutron$setAboveGroundTickCount(0);   // no block is under them, but they do not fly
            }
            List<MachineBody> moving = about.stream().filter(body -> body.moves() || body.leapt()).toList();
            if (moving.isEmpty()) {
                NEXT.remove(one);
                continue;
            }
            Group group = of.get(moving.getFirst());
            for (MachineBody body : moving) {
                Group other = of.get(body);
                if (other != group) {
                    group.machines.addAll(other.machines);
                    group.stuck.putAll(other.stuck);
                    other.machines.forEach(b -> of.put(b, group));
                }
            }
            Trouble trouble = about.stream().anyMatch(body -> body.leapt() && Moved.cuts(body.solid(), one.getBoundingBox())) ? Trouble.NO_ROOM
                : trouble(one, about, MachineBody::moving, one instanceof ServerPlayer);
            if (trouble != Trouble.NONE) {
                group.stuck.put(one, trouble);
                NEXT.putIfAbsent(one, tick);
            } else {
                NEXT.remove(one);
            }
        }
        Set<Group> out = new LinkedHashSet<>(of.values());
        out.forEach(group -> group.blocked = !group.stuck.isEmpty());
        return out;
    }

    private interface Parts {
        List<Moving> of(MachineBody body, Pose from, Pose to);
    }

    /**
     * What keeps somebody from being moved by all about them. This runs before ships move in a tick, so everybody's place and every ship are of
     * the same moment, the one from which {@link MachinePeople} moves them. A player's own computer moves them and is some ticks ahead of what we see, so for them
     * it is asked that early.
     */
    private static Trouble trouble(LivingEntity one, List<MachineBody> about, Parts move, boolean early) {
        AABB person = one.getBoundingBox();
        List<Pose> ships = about.stream().map(body -> body.ship(false)).toList();
        Moved.World blocks = MachinePeople.blocks(one, about, ships);
        List<Moving> parts = new ArrayList<>(), later = new ArrayList<>();
        for (int i = 0; i < about.size(); i++) {
            parts.addAll(move.of(about.get(i), ships.get(i), ships.get(i)));
            if (early) {
                later.addAll(about.get(i).ahead(ships.get(i), AHEAD));
            }
        }
        if (Moved.comesInto(parts, person)) {
            return Trouble.NO_ROOM;
        }
        Moving with = MachinePeople.rides(one, parts);
        Vec3 moved = Moved.carry(blocks, parts, person, with);
        Vec3 then = moved == null ? null : later.isEmpty() ? Vec3.ZERO : Moved.carry(blocks, later, person.move(moved), with == null ? null : MachineBody.again(later, with));
        if (moved == null || then == null || Moved.comesInto(later, person.move(moved))) {
            return Trouble.NO_ROOM;
        }
        Vec3 way = moved.add(then);
        boolean edge = way.lengthSqr() > 1e-8 && with == null && floor(blocks, person) && !footing(blocks, person.move(way));
        return edge ? Trouble.AN_EDGE : Trouble.NONE;   // who rides on a part goes where it goes
    }

    /** Whether nobody would be in trouble if one joint went to a place at once. To ask changes nothing. False if it is not known yet where the machine is. */
    static boolean mayKick(MachineBody body, String joint, double goal) {
        if (!(body.foot().getLevel() instanceof ServerLevel level) || !body.here()) {
            return false;
        }
        if (body.room() == null && !body.empty()) {
            return false;
        }
        AABB room = Stream.concat(Stream.ofNullable(body.room()), body.kick(body.ship(false), joint, goal).stream().flatMap(part -> part.to().of(part.boxes()).stream()).map(Turned::around)).reduce(AABB::minmax).orElse(null);
        return room == null || level.getEntitiesOfClass(LivingEntity.class, room.inflate(ABOUT), MachinePeople::counts).stream().allMatch(one -> {
            List<MachineBody> about = new ArrayList<>(MachineNear.about(level, one.getBoundingBox()));
            if (!about.contains(body)) {
                about.add(body);
            }
            return trouble(one, about, (other, from, to) -> other == body ? body.kick(to, joint, goal) : other.moving(from, to), false) == Trouble.NONE;
        });
    }

    /** Whether there is ground so near below that a fall does not hurt. */
    private static boolean floor(Moved.World blocks, AABB person) {
        return blocks.go(person, new Vec3(0, -HARMLESS, 0)).y > -HARMLESS + 1e-3;
    }

    /** The same under the middle of the body: who has ground only under a corner stands, but the next small push takes them off it. */
    private static boolean footing(Moved.World blocks, AABB person) {
        return floor(blocks, person.deflate(person.getXsize() / 2 - 0.05, 0, person.getZsize() / 2 - 0.05));
    }

    /** The same under all four corners. A moving ship and a player's own computer disagree a little about where they land, so this leaves room for it. */
    private static boolean firm(Moved.World blocks, AABB person) {
        double x = person.getXsize() / 2 - 0.05, z = person.getZsize() / 2 - 0.05;
        AABB middle = person.deflate(x, 0, z);
        for (int i = 0; i < 4; i++) {
            if (!floor(blocks, middle.move((i & 1) == 0 ? x : -x, 0, (i & 2) == 0 ? z : -z))) {
                return false;
            }
        }
        return true;
    }

    /** A search takes long if there is no place, so there is one a tick for the whole level, for whoever has waited longest for it. */
    private static void helpOne(Collection<Group> groups, long tick) {
        Group group = null;
        LivingEntity one = null;
        long since = tick + 1;
        for (Group g : groups) {
            if (g.blocked && g.machines.stream().anyMatch(body -> body.foot().outOfPatience())) {
                for (LivingEntity who : g.stuck.keySet()) {
                    long next = NEXT.getOrDefault(who, tick);
                    if (next < since) {
                        since = next;
                        group = g;
                        one = who;
                    }
                }
            }
        }
        if (one == null) {
            return;
        }
        NEXT.put(one, tick + LATER);
        if (put(group, one) || group.stuck.get(one) == Trouble.NO_ROOM) {
            return;
        }
        // On a perch, and there is no ground near. Nobody may stop a machine for ever from there, so all go over the edge now if there is no place for any
        // of them in this very tick. What was found earlier does not count, for somebody may have built ground since.
        if (group.stuck.containsValue(Trouble.NO_ROOM)) {
            return;
        }
        for (LivingEntity other : List.copyOf(group.stuck.keySet())) {
            if (other != one && put(group, other)) {
                NEXT.put(one, tick + 1);
                return;
            }
        }
        group.stuck.keySet().forEach(who -> NEXT.put(who, tick + 1));   // a slow push asks again, but after everybody who waits already
        group.stuck.clear();
    }

    /** Puts somebody on good ground near by, if there is any. */
    private static boolean put(Group group, LivingEntity one) {
        MachineBody body = group.machines.stream().filter(MachineBody::aboard).findFirst().orElse(group.machines.iterator().next());
        Vec3 way = place(body, one, group.stuck.get(one));
        if (way == null) {
            return false;
        }
        group.stuck.remove(one);
        Vec3 to = one.position().add(way);
        one.teleportTo(to.x, to.y, to.z);
        if (body.aboard()) {
            MachinePeople.left(one, body);
        }
        return true;
    }

    /**
     * Where to put somebody whom a machine would press or push over an edge, as a way from where they are. Best is ground near by where it does
     * not come right after them. Aboard it is a little above the deck, which tilts and lifts until their own computer hears of it; along the
     * ship's way nothing must be added, for Sable takes them along.
     */
    private static @Nullable Vec3 place(MachineBody body, LivingEntity one, Trouble trouble) {
        double lift = body.aboard() ? LIFT : 0;
        AABB person = one.getBoundingBox().move(0, lift, 0);
        // All machines that any place may meet, not only those about the person.
        List<MachineBody> about = MachineNear.about(one.level(), person.inflate(REACH).expandTowards(0, HIGHEST, 0));
        List<Pose> ships = about.stream().map(other -> other.ship(false)).toList();
        Moved.World blocks = MachinePeople.blocks(one, about, ships);
        List<Turned> solid = about.stream().flatMap(other -> other.solid().stream()).toList();
        List<Turned> soon = new ArrayList<>(solid);
        for (int i = 0; i < about.size(); i++) {
            soon.addAll(about.get(i).until(ships.get(i), SOON));
        }
        Predicate<AABB> free = there -> {
            if (!one.level().noCollision(one, there)) {
                return false;
            }
            for (int i = 0; i < about.size(); i++) {
                if (about.get(i).aboard() && Moved.cuts(about.get(i).shipBlocks(ships.get(i), there), there)) {
                    return false;
                }
            }
            return true;
        };
        Predicate<AABB> ground = there -> free.test(there) && footing(blocks, there), firm = there -> free.test(there) && firm(blocks, there);
        Vec3 way = Moved.nearestRoom(blocks, firm, soon, person, REACH);
        way = way != null ? way : Moved.nearestRoom(blocks, firm, solid, person, REACH);
        way = way != null ? way : Moved.nearestRoom(blocks, ground, solid, person, REACH);
        if (way == null && trouble == Trouble.NO_ROOM) {
            for (double up = REACH; way == null && up <= HIGHEST; up += 0.5) {   // shut in on all sides: on top of it all
                AABB there = person.move(0, up, 0);
                way = !Moved.cuts(solid, there) && ground.test(there) ? new Vec3(0, up, 0) : null;
            }
        }
        return way == null ? null : way.add(0, lift, 0);
    }
}
