package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.mixin.PlayerConnectionAccessor;
import dev.projectneutron.neutron.module.Moved.Moving;
import dev.projectneutron.neutron.module.Moved.Pose;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.jetbrains.annotations.Nullable;

/**
 * On the server: how machines behave to somebody whom they cannot push aside, or only over an edge. They wait, a second at most; then
 * whoever is in the way is put to the nearest good place, unharmed, and only when nobody is left there do they go on.
 */
public final class MachineManners {
    /** A player hears of a wait some ticks late, so the server looks so far ahead for them. */
    private static final int AHEAD = 4;
    /** For so many ticks the machine should not come after them to their new place. */
    private static final int SOON = 20;
    private static final double REACH = 6, HIGHEST = 64, ABOUT = 2, HARMLESS = 3, LIFT = 0.3;
    /** How far off a part's top the server may have the feet of a player who stands on it. */
    private static final double TREAD = 0.3;

    private enum Trouble { NONE, NO_ROOM, AN_EDGE }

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
        Map<LivingEntity, List<MachineBody>> people = new LinkedHashMap<>();
        for (MachineBody body : all) {
            if (body.room() != null) {
                level.getEntitiesOfClass(LivingEntity.class, body.room().inflate(ABOUT), MachinePeople::counts).forEach(one -> people.computeIfAbsent(one, o -> MachineNear.about(level, o.getBoundingBox())));
            }
        }
        Map<MachineBody, Map<LivingEntity, Trouble>> stuck = new HashMap<>();
        people.forEach((one, about) -> {
            List<MachineBody> moving = about.stream().filter(body -> (body.moves() || body.leapt()) && body.room().inflate(ABOUT).intersects(one.getBoundingBox())).toList();
            Trouble trouble = moving.isEmpty() ? Trouble.NONE : trouble(one, about);
            if (trouble != Trouble.NONE) {
                moving.forEach(body -> stuck.computeIfAbsent(body, b -> new LinkedHashMap<>()).put(one, trouble));
            }
            if (one instanceof ServerPlayer player && about.stream().anyMatch(body -> Moved.stands(body.solid(), player.getBoundingBox(), TREAD))) {
                ((PlayerConnectionAccessor) player.connection).neutron$setAboveGroundTickCount(0);   // no block is under them, but they do not fly
            }
        });
        boolean searched = false;   // it takes long if there is no place, so one a tick for the whole level
        for (MachineBody body : all) {
            Map<LivingEntity, Trouble> its = stuck.getOrDefault(body, Map.of());
            boolean blocked = !its.isEmpty();
            if (blocked && !searched && (body.leapt() || body.foot().outOfPatience())) {
                searched = true;
                if (!helpOne(body, its)) {
                    body.foot().lookAgainLater();
                }
            }
            body.foot().waits(!its.isEmpty(), blocked, tick);
            if (!its.isEmpty()) {
                body.step(tick - 1);    // back to where it was, and there it stays
                body.step(tick);
            }
        }
    }

    /** What keeps somebody from being moved by all about them. A player's own computer moves them and is some ticks ahead of what we see, so for them it is asked that early. */
    private static Trouble trouble(LivingEntity one, List<MachineBody> about) {
        AABB person = one.getBoundingBox();
        if (about.stream().anyMatch(body -> body.leapt() && Moved.cuts(body.solid(), person))) {
            return Trouble.NO_ROOM;
        }
        List<Pose> ships = about.stream().map(body -> body.ship(false)).toList();
        Moved.World blocks = MachinePeople.blocks(one, about, ships);
        List<Moving> parts = new ArrayList<>(), later = new ArrayList<>();
        for (int i = 0; i < about.size(); i++) {
            parts.addAll(about.get(i).moving(ships.get(i), ships.get(i)));
            if (one instanceof ServerPlayer) {
                later.addAll(about.get(i).ahead(ships.get(i), AHEAD));
            }
        }
        Vec3 moved = Moved.carry(blocks, parts, person);
        Vec3 then = moved == null ? null : later.isEmpty() ? Vec3.ZERO : Moved.carry(blocks, later, person.move(moved));
        if (moved == null || then == null) {
            return Trouble.NO_ROOM;
        }
        Vec3 way = moved.add(then);
        boolean edge = way.lengthSqr() > 1e-8 && MachineBody.under(parts, person) == null && floor(blocks, person) && !footing(blocks, person.move(way));
        return edge ? Trouble.AN_EDGE : Trouble.NONE;   // who rides on a part goes where it goes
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

    /** Puts the first of them aside, and takes them off the list. False if there is no place for them. */
    private static boolean helpOne(MachineBody body, Map<LivingEntity, Trouble> stuck) {
        Iterator<Map.Entry<LivingEntity, Trouble>> first = stuck.entrySet().iterator();
        Map.Entry<LivingEntity, Trouble> next = first.next();
        LivingEntity one = next.getKey();
        Vec3 way = place(body, one, next.getValue());
        if (way == null && next.getValue() == Trouble.NO_ROOM) {
            return false;
        }
        first.remove();
        if (way != null) {   // else no ground is near, and nobody may stop a machine for ever from a perch
            Vec3 to = one.position().add(way);
            one.teleportTo(to.x, to.y, to.z);
            if (body.aboard()) {
                MachinePeople.left(one, body);
            }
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
            way = way != null ? way : Moved.nearestRoom(blocks, free, solid, person, REACH);   // no ground at all: they were in the air before
        }
        return way == null ? null : way.add(0, lift, 0);
    }
}
