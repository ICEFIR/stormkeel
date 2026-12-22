package dev.projectneutron.neutron.sim;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.ShieldProjectorBlockEntity;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.net.NeutronBattleSnapshotPayload.ShieldDomeDto;
import dev.projectneutron.neutron.net.NeutronShieldStrengthPayload;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.AbstractHurtingProjectile;
import net.minecraft.world.entity.projectile.LargeFireball;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.SmallFireball;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.entity.projectile.windcharge.AbstractWindCharge;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongPredicate;

/**
 * The game's side of shields: which projectors are loaded, what they are fed, and what flies at them. Rust decides
 * everything else ({@code shield_bank.rs}).
 *
 * <p>Shields, helpers and spaces get numbers that are never used twice while the server runs. A space is one ship, or
 * the ground of one dimension.
 */
final class ShieldSystem {
    /** An explosion reaches twice its radius. In the middle it does 14 half hearts for each block of radius, and one more. */
    private static final float BLAST_REACH = 2.0f;
    private static final float BLAST_DAMAGE = 14.0f;
    private static final double BOUNCE_SPEED = 0.6;
    /** The most commands one shield or one shot needs. */
    private static final int ROOM = 5;

    private record Place(ResourceKey<Level> dimension, long shipId) {}

    private static final class Space {
        final int number;
        final ServerLevel level;
        final long shipId;
        final List<Shield> shields = new ArrayList<>();
        /** Around all its shields, in local coordinates; null if they changed. */
        AABB bounds;

        Space(int number, ServerLevel level, long shipId) {
            this.number = number;
            this.level = level;
            this.shipId = shipId;
        }
    }

    private static final class Shield {
        final int id;
        final ShieldProjectorBlockEntity projector;
        final SubLevelAdapter.Anchor anchor;
        final Vec3 center;
        final Space space;
        /** What Rust knows of it. */
        boolean placed;
        int type = -1;
        float power = Float.NaN;
        /** Zero until Rust has told how large it is. */
        float radius;
        boolean refused;

        Shield(int id, ShieldProjectorBlockEntity projector, SubLevelAdapter.Anchor anchor, Space space) {
            this.id = id;
            this.projector = projector;
            this.anchor = anchor;
            this.center = Vec3.atCenterOf(anchor.localPos());
            this.space = space;
        }
    }

    private record Helper(int id, SubLevelAdapter.Anchor anchor, Space space, float bonus) {}

    private final Map<ShieldProjectorBlockEntity, Shield> shields = new LinkedHashMap<>();
    private final Int2ObjectMap<Shield> byId = new Int2ObjectOpenHashMap<>();
    private final Map<BlockEntity, Helper> helpers = new LinkedHashMap<>();
    private final Map<Place, Space> spaces = new LinkedHashMap<>();
    private final Map<ServerLevel, Set<Projectile>> projectiles = new HashMap<>();

    private final Set<Shield> changed = new LinkedHashSet<>();
    private final Set<Helper> changedHelpers = new LinkedHashSet<>();
    private final IntArrayList removed = new IntArrayList();
    private final IntArrayList removedHelpers = new IntArrayList();
    private final Set<Shield> refused = new LinkedHashSet<>();
    private final Map<ResourceKey<Level>, List<Shield>> news = new HashMap<>();
    private boolean clearFirst;
    private int lastNumber;

    private static final Vec3 MIDDLE = new Vec3(0.5, 0.5, 0.5);

    /** A projectile, and the block its path was sent from. */
    private record Shot(Projectile projectile, BlockPos block) {}

    private final List<Shot> shots = new ArrayList<>();
    private final NeutronSimManager manager;

    ShieldSystem(NeutronSimManager manager) {
        this.manager = manager;
    }

    /** The blocks carry their shields. Those in a stored simulation belong to blocks that are not loaded yet. */
    void start() {
        clearFirst = true;
    }

    void clear() {
        shields.clear();
        byId.clear();
        helpers.clear();
        spaces.clear();
        projectiles.clear();
        changed.clear();
        changedHelpers.clear();
        removed.clear();
        removedHelpers.clear();
        refused.clear();
        news.clear();
        shots.clear();
        clearFirst = false;
    }

    // --- Blocks come, change and go ---

    /** Call when a projector is loaded or anything about it changed. */
    void update(ShieldProjectorBlockEntity projector) {
        if (!(projector.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Shield shield = shields.get(projector);
        if (shield == null) {
            SubLevelAdapter.Anchor anchor = SubLevelAdapter.anchorOf(level, projector);
            if (anchor == null) {
                return;
            }
            shield = new Shield(++lastNumber, projector, anchor, spaceOf(level, anchor));
            shields.put(projector, shield);
            byId.put(shield.id, shield);
            shield.space.shields.add(shield);
            shield.space.bounds = null;
        }
        changed.add(shield);
        manager.snapshotChanged(level.dimension());
    }

    void remove(ShieldProjectorBlockEntity projector) {
        Shield shield = shields.remove(projector);
        if (shield != null) {
            drop(shield);
        }
    }

    private void drop(Shield shield) {
        byId.remove(shield.id);
        changed.remove(shield);
        refused.remove(shield);
        if (shield.placed) {
            removed.add(shield.id);
        }
        shield.space.shields.remove(shield);
        shield.space.bounds = null;
        dropIfEmpty(shield.space);
        manager.snapshotChanged(shield.space.level.dimension());
        // There is room now for one that was turned away.
        refused.stream().findFirst().ifPresent(changed::add);
    }

    /** See {@link NeutronSimManager#reportShieldBonus}. */
    void report(BlockEntity block, float bonus) {
        Helper old = helpers.get(block);
        if (bonus > 0.0f && Float.isFinite(bonus)) {
            if ((old == null || old.bonus != bonus) && block.getLevel() instanceof ServerLevel level) {
                SubLevelAdapter.Anchor anchor = old != null ? old.anchor : SubLevelAdapter.anchorOf(level, block);
                if (anchor != null) {
                    Helper helper = new Helper(old != null ? old.id : ++lastNumber, anchor, old != null ? old.space : spaceOf(level, anchor), bonus);
                    changedHelpers.remove(old);
                    helpers.put(block, helper);
                    changedHelpers.add(helper);
                }
            }
        } else if (helpers.remove(block) != null) {
            drop(old);
        }
    }

    private void drop(Helper helper) {
        changedHelpers.remove(helper);
        removedHelpers.add(helper.id);
        dropIfEmpty(helper.space);
    }

    void releaseShip(long shipId) {
        List.copyOf(shields.values()).stream().filter(s -> s.anchor.subLevelId() == shipId).forEach(s -> remove(s.projector));
        for (Map.Entry<BlockEntity, Helper> entry : List.copyOf(helpers.entrySet())) {
            if (entry.getValue().anchor.subLevelId() == shipId) {
                helpers.remove(entry.getKey());
                drop(entry.getValue());
            }
        }
    }

    private Space spaceOf(ServerLevel level, SubLevelAdapter.Anchor anchor) {
        return spaces.computeIfAbsent(new Place(level.dimension(), anchor.subLevelId()), p -> new Space(++lastNumber, level, p.shipId));
    }

    private void dropIfEmpty(Space space) {
        if (space.shields.isEmpty() && helpers.values().stream().noneMatch(h -> h.space == space)) {
            spaces.remove(new Place(space.level.dimension(), space.shipId));
        }
    }

    // --- Java to Rust ---

    /** Queues what changed since the last batch. What does not fit waits for the next one. */
    void queueChanges(NativeSimBridge bridge) {
        if (clearFirst) {
            clearFirst = !bridge.queueShieldsClear();
        }
        while (!removed.isEmpty() && bridge.queueShieldRemove(removed.topInt())) {
            removed.popInt();
        }
        while (!removedHelpers.isEmpty() && bridge.queueShieldHelper(removedHelpers.topInt(), Vec3.ZERO, 0.0f)) {
            removedHelpers.popInt();
        }
        for (var it = changedHelpers.iterator(); it.hasNext() && bridge.room() >= ROOM; it.remove()) {
            Helper h = it.next();
            bridge.queueHitFrame(h.space.number, h.space.shipId, h.anchor.localPos());
            bridge.queueShieldHelper(h.id, MIDDLE, h.bonus);
        }
        for (var it = changed.iterator(); it.hasNext() && bridge.room() >= ROOM; it.remove()) {
            queue(bridge, it.next());
        }
    }

    private void queue(NativeSimBridge bridge, Shield shield) {
        ShieldProjectorBlockEntity projector = shield.projector;
        if (!projector.isActive()) {
            return;
        }
        if (!shield.placed) {
            bridge.queueHitFrame(shield.space.number, shield.space.shipId, shield.anchor.localPos());
            bridge.queueShieldPlace(shield.id, MIDDLE, projector.shieldType());
            bridge.queueShieldRestore(shield.id, projector.strength(), projector.quietSeconds(), projector.brokenSeconds(), projector.isBroken());
            shield.placed = true;
            shield.type = projector.shieldType();
        } else if (shield.type != projector.shieldType()) {
            bridge.queueShieldTune(shield.id, projector.shieldType());
            shield.type = projector.shieldType();
        }
        if (shield.power != projector.power()) {
            shield.power = projector.power();
            bridge.queueShieldPower(shield.id, shield.power);
        }
    }

    // --- Rust to Java ---

    void acceptState(NativeSimBridge.SimEvent event) {
        Shield shield = byId.get(event.tagOrBloc());
        if (shield == null) {
            return;
        }
        if (shield.radius != event.shieldRadius()) {
            shield.radius = event.shieldRadius();
            shield.space.bounds = null;
            manager.snapshotChanged(shield.space.level.dimension());
        }
        shield.refused = false;
        refused.remove(shield);
        shield.projector.acceptState(event.shieldStep(), event.shieldShare(), event.shieldQuietSeconds(), event.shieldBrokenSeconds());
        news.computeIfAbsent(shield.space.level.dimension(), d -> new ArrayList<>()).add(shield);
    }

    void acceptRefusal(NativeSimBridge.SimEvent event) {
        Shield shield = byId.get(event.tagOrBloc());
        if (event.shieldRefusedIsHelper()) {
            NeutronMod.LOGGER.warn("There is no room for another block that helps shields: {} are the most", event.primaryU64());
        } else if (shield != null) {
            shield.placed = false;
            shield.power = Float.NaN;
            if (!shield.refused) {
                NeutronMod.LOGGER.warn("There is no room for the shield at {}: {} are the most a server can hold", shield.anchor, event.primaryU64());
            }
            shield.refused = true;
            refused.add(shield);
        }
    }

    boolean isRefused(ShieldProjectorBlockEntity projector) {
        Shield shield = shields.get(projector);
        return shield != null && shield.refused;
    }

    int count() {
        int active = 0;
        for (ShieldProjectorBlockEntity projector : shields.keySet()) {
            active += projector.isActive() ? 1 : 0;
        }
        return active;
    }

    List<ShieldDomeDto> domes(ResourceKey<Level> dimension, LongPredicate visibleShips) {
        List<ShieldDomeDto> domes = new ArrayList<>();
        for (Shield s : shields.values()) {
            if (s.radius > 0.0f && !s.refused && s.space.level.dimension() == dimension && visibleShips.test(s.space.shipId)) {
                domes.add(new ShieldDomeDto(
                    s.id, s.space.shipId, (float) s.center.x, (float) s.center.y, (float) s.center.z, s.radius,
                    s.projector.shieldType(), s.projector.strengthStep()
                ));
            }
        }
        return domes;
    }

    /** The shields a player can see that look different since the last {@link #endNews}; null if there are none. */
    NeutronShieldStrengthPayload newsFor(ResourceKey<Level> dimension, LongPredicate visibleShips) {
        List<Shield> here = news.get(dimension);
        if (here == null) {
            return null;
        }
        List<NeutronShieldStrengthPayload.Entry> entries = new ArrayList<>(here.size());
        for (Shield s : here) {
            if (visibleShips.test(s.space.shipId)) {
                entries.add(new NeutronShieldStrengthPayload.Entry(s.id, s.projector.strengthStep()));
            }
        }
        return entries.isEmpty() ? null : new NeutronShieldStrengthPayload(entries);
    }

    void endNews() {
        news.clear();
    }

    // --- Shots ---

    void track(Entity entity) {
        if (entity.level() instanceof ServerLevel level && (entity instanceof AbstractArrow || entity instanceof AbstractHurtingProjectile)) {
            projectiles.computeIfAbsent(level, l -> new LinkedHashSet<>()).add((Projectile) entity);
        }
    }

    void untrack(Entity entity) {
        if (entity instanceof Projectile && entity.level() instanceof ServerLevel level && projectiles.get(level) instanceof Set<Projectile> flying) {
            flying.remove(entity);
            if (flying.isEmpty()) {
                projectiles.remove(level);
            }
        }
    }

    /** Before anything moves: whatever would fly into a shield this tick is stopped where it touches it. */
    void stopShots() {
        NativeSimBridge bridge = manager.bridge();
        if (bridge == null || projectiles.isEmpty() || shields.isEmpty()) {
            return;
        }
        for (ServerLevel level : List.copyOf(projectiles.keySet())) {
            List<Projectile> flying = List.copyOf(projectiles.get(level));
            if (spaces.values().stream().noneMatch(s -> s.level == level && !s.shields.isEmpty())) {
                continue;
            }
            // One batch for each dimension, so that its players hear it. A very full one takes several.
            for (Space space : spaces.values()) {
                if (space.level == level && !space.shields.isEmpty()) {
                    aimAt(bridge, space, flying);
                }
            }
            shoot(level);
        }
    }

    private void aimAt(NativeSimBridge bridge, Space space, List<Projectile> flying) {
        AABB bounds = boundsOf(space);
        for (Projectile shot : flying) {
            Vec3 way = shot.getDeltaMovement();
            double speed = way.length();
            if (shot.isRemoved() || speed < 0.01) {
                continue;
            }
            Vec3 at = SubLevelAdapter.outOfPlot(space.level, shot.position());
            Vec3 from = SubLevelAdapter.toLocalPos(space.level, space.shipId, at);
            if (from == null) {
                return;
            }
            // The ship moves as well: seen from it, the shot also goes the way the ship comes to meet it.
            Vec3 to = SubLevelAdapter.toLocalPos(space.level, space.shipId, at.add(way)).add(SubLevelAdapter.localDrift(space.level, space.shipId, at));
            if (!bounds.inflate(from.distanceTo(to)).contains(from)) {
                continue;
            }
            if (bridge.room() < ROOM) {
                shoot(space.level);
            }
            BlockPos block = BlockPos.containing(from);
            Vec3 corner = Vec3.atLowerCornerOf(block);
            bridge.queueHitFrame(space.number, space.shipId, block);
            bridge.queueShotFrom(from.subtract(corner));
            bridge.queueShotTo(shots.size(), to.subtract(corner), shot instanceof AbstractArrow ? NativeSimBridge.DMG_KINETIC_AP : NativeSimBridge.DMG_EXPLOSIVE_HE, damageOf(shot, speed));
            shots.add(new Shot(shot, block));
        }
    }

    private void shoot(ServerLevel level) {
        if (shots.isEmpty()) {
            return;
        }
        for (NativeSimBridge.SimEvent event : manager.executeCommandBatch(level, SubLevelAdapter.Anchor.WORLD_ORIGIN, b -> { })) {
            if (event.opcode() == NativeSimBridge.EVT_SHIELD_HIT && byId.get(event.shieldId()) instanceof Shield shield) {
                Shot shot = shots.get(event.tagOrBloc());
                if (!shot.projectile.isRemoved()) {
                    Vec3 point = Vec3.atLowerCornerOf(shot.block).add(event.posX(), event.posY(), event.posZ());
                    stop(shot.projectile, shield, point, event.shieldBounced());
                }
            }
        }
        shots.clear();
    }

    private static void stop(Projectile shot, Shield shield, Vec3 localPoint, boolean bounced) {
        Vec3 point = SubLevelAdapter.toWorldPos(shield.space.level, shield.space.shipId, localPoint);
        Vec3 center = SubLevelAdapter.toWorldPos(shield.space.level, shield.space.shipId, shield.center);
        if (bounced && point != null && center != null) {
            Vec3 outward = point.subtract(center).normalize();
            Vec3 way = shot.getDeltaMovement();
            shot.setPos(point.add(outward.scale(0.3)));
            shot.setDeltaMovement(way.subtract(outward.scale(2.0 * way.dot(outward))).scale(BOUNCE_SPEED));
            shot.hasImpulse = true;
            return;
        }
        // An arrow burns up; a trident somebody owns falls down before the shield.
        if (shot instanceof AbstractArrow arrow && arrow.pickup == AbstractArrow.Pickup.ALLOWED && arrow.getPickupItemStackOrigin().isDamageableItem()) {
            if (point != null) {
                arrow.setPos(point);
            }
            arrow.spawnAtLocation(arrow.getPickupItemStackOrigin().copy());
        }
        shot.discard();
    }

    /** In half hearts, as if it had hit somebody. */
    private static float damageOf(Projectile shot, double speed) {
        return switch (shot) {
            case AbstractArrow arrow -> Mth.ceil(Mth.clamp(speed * arrow.getBaseDamage(), 0.0, 1.0e6));
            case AbstractWindCharge gust -> 1.0f;
            case SmallFireball fire -> 5.0f;
            case WitherSkull skull -> 8.0f + BLAST_DAMAGE;
            case LargeFireball ball -> 6.0f + BLAST_DAMAGE;
            default -> 6.0f;
        };
    }

    // --- Explosions ---

    /** Every shield the explosion is outside of takes its share, and what is behind it is spared. */
    void shelter(ServerLevel level, Explosion explosion, List<BlockPos> blocks, List<Entity> entities) {
        NativeSimBridge bridge = manager.bridge();
        float reach = explosion.radius() * BLAST_REACH;
        if (bridge == null || shields.isEmpty() || !(reach > 0.0f) || explosion.getBlockInteraction() == Explosion.BlockInteraction.TRIGGER_BLOCK) {
            return;
        }
        Vec3 center = SubLevelAdapter.outOfPlot(level, explosion.center());
        boolean any = false;
        for (Space space : spaces.values()) {
            if (space.level != level || space.shields.isEmpty() || bridge.room() < ROOM) {
                continue;
            }
            Vec3 local = SubLevelAdapter.toLocalPos(level, space.shipId, center);
            if (local != null && boundsOf(space).inflate(reach).contains(local)) {
                BlockPos block = BlockPos.containing(local);
                bridge.queueHitFrame(space.number, space.shipId, block);
                bridge.queueBlast(0, local.subtract(Vec3.atLowerCornerOf(block)), reach, 1.0f + BLAST_DAMAGE * explosion.radius());
                any = true;
            }
        }
        if (!any) {
            return;
        }
        List<Shield> held = new ArrayList<>();
        for (NativeSimBridge.SimEvent event : manager.executeCommandBatch(level, SubLevelAdapter.Anchor.WORLD_ORIGIN, b -> { })) {
            if (event.opcode() == NativeSimBridge.EVT_SHIELD_HIT && byId.get(event.shieldId()) instanceof Shield shield) {
                held.add(shield);
            }
        }
        if (!held.isEmpty()) {
            blocks.removeIf(pos -> isBehind(held, SubLevelAdapter.outOfPlot(level, Vec3.atCenterOf(pos))));
            entities.removeIf(entity -> isBehind(held, SubLevelAdapter.outOfPlot(level, entity.position())));
        }
    }

    private static boolean isBehind(List<Shield> held, Vec3 worldPos) {
        for (Shield shield : held) {
            Vec3 local = SubLevelAdapter.toLocalPos(shield.space.level, shield.space.shipId, worldPos);
            if (local != null && local.distanceToSqr(shield.center) <= shield.radius * shield.radius) {
                return true;
            }
        }
        return false;
    }

    private static AABB boundsOf(Space space) {
        if (space.bounds == null) {
            AABB all = null;
            for (Shield s : space.shields) {
                AABB one = AABB.ofSize(s.center, 2.0 * s.radius + 2.0, 2.0 * s.radius + 2.0, 2.0 * s.radius + 2.0);
                all = all == null ? one : all.minmax(one);
            }
            space.bounds = all;
        }
        return space.bounds;
    }
}
