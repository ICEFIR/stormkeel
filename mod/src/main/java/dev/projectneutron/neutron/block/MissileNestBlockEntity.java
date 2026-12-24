package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.LoadedTerrain;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.sim.Launch;
import dev.projectneutron.neutron.sim.MissileLaunch;
import dev.projectneutron.neutron.sim.MissileTuning;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Server-authoritative state of one ground missile nest: crouch-click starts aiming, standing up locks the first solid
 * block in sight within range, and normal use or redstone launches one Starling straight up.
 */
public final class MissileNestBlockEntity extends BlockEntity {
    public static final double MIN_RANGE = 6.0;
    public static final double MAX_RANGE = 192.0;
    public static final double AIM_REACH = 8.0;
    public static final int AIM_TIMEOUT_TICKS = 15 * 20;

    private static final MissileTuning MISSILE = MissileTuning.STARLING;
    private static final Vec3 BORE = new Vec3(0.0, 1.0, 0.0);

    /** One player aims at most one nest at a time. Server thread only. */
    private static final Map<Player, MissileNestBlockEntity> AIMING = new WeakHashMap<>();

    private @Nullable BlockPos target;
    private long readyAt;
    private @Nullable MissileLaunch pending;
    private @Nullable Player aimer;
    private long aimStartedTick;

    public MissileNestBlockEntity(BlockPos pos, BlockState state) {
        super(CombatBlocks.MISSILE_NEST_ENTITY.get(), pos, state);
    }

    public @Nullable BlockPos target() {
        return target;
    }

    public @Nullable Player aimer() {
        return aimer;
    }

    public void setTarget(@Nullable BlockPos target) {
        this.target = target == null ? null : target.immutable();
        setChanged();
    }

    public Vec3 muzzle() {
        return Vec3.atLowerCornerOf(worldPosition).add(0.5, 1.0, 0.5);
    }

    private Vec3 center() {
        return Vec3.atCenterOf(worldPosition);
    }

    public boolean targetInRange(BlockPos pos) {
        double distSq = Vec3.atCenterOf(pos).distanceToSqr(muzzle());
        return distSq >= MIN_RANGE * MIN_RANGE && distSq <= MAX_RANGE * MAX_RANGE;
    }

    private boolean isWorking() {
        BlockPos pos = getBlockPos();
        return !isRemoved()
            && level instanceof ServerLevel ground
            && ground.isLoaded(pos)
            && ground.getBlockEntity(pos) == this
            && Ships.get().spotOf(ground, pos).ship() == Ships.GROUND;
    }

    private boolean canKeepAiming(Player player) {
        return isWorking()
            && player.level() == level
            && player.isAlive()
            && !player.isRemoved()
            && !player.isSpectator()
            && player.position().closerThan(center(), AIM_REACH);
    }

    private boolean isReloading() {
        if (level == null) {
            return false;
        }
        long left = readyAt - level.getGameTime();
        return left > 0 && left <= MISSILE.rippleTicks();
    }

    private static void tell(Player player, String key, Object... args) {
        player.displayClientMessage(Component.translatable("neutron.missile_nest." + key, args), true);
    }

    /** Crouch-use begins server-side aiming: keep crouching, look at the target, then stand up to lock. */
    void startAiming(Player player) {
        if (!(level instanceof ServerLevel ground)) {
            return;
        }
        if (Ships.get().spotOf(ground, worldPosition).ship() != Ships.GROUND) {
            tell(player, "aboard");
            return;
        }
        if (!canKeepAiming(player)) {
            return;
        }
        if (aimer != null && aimer != player && canKeepAiming(aimer)) {
            tell(player, "taken");
            return;
        }
        if (aimer != null && aimer != player) {
            stopAiming();
        }
        MissileNestBlockEntity previous = AIMING.get(player);
        if (previous != null && previous != this) {
            previous.stopAiming();
        }
        aimer = player;
        aimStartedTick = ground.getGameTime();
        AIMING.put(player, this);
        tell(player, "aiming");
        NeutronSimManager.getInstance().sound(ground, NativeSimBridge.SOUND_RADAR_PING, center(), 0.7f, 0.85f);
    }

    private void stopAiming() {
        if (aimer != null) {
            AIMING.remove(aimer, this);
            aimer = null;
        }
    }

    void serverTick() {
        if (aimer == null) {
            return;
        }
        if (!canKeepAiming(aimer)) {
            stopAiming();
            return;
        }
        ServerLevel ground = (ServerLevel) level;
        long elapsed = ground.getGameTime() - aimStartedTick;
        if (elapsed < 0 || elapsed > AIM_TIMEOUT_TICKS) {
            Player player = aimer;
            stopAiming();
            tell(player, "aim_timeout");
            NeutronSimManager.getInstance().sound(ground, NativeSimBridge.SOUND_BREECH_LOCK, center(), 0.7f, 0.55f);
            return;
        }
        if (!aimer.isShiftKeyDown()) {
            Player player = aimer;
            stopAiming();
            finishLock(player, ground);
        }
    }

    /** Locks onto the first solid block in sight within loaded terrain and valid muzzle range; keeps old target on miss. */
    private void finishLock(Player player, ServerLevel ground) {
        Vec3 eye = player.getEyePosition();
        Vec3 far = eye.add(player.getViewVector(1.0f).scale(MAX_RANGE));
        BlockPos[] firstHit = new BlockPos[1];
        new LoadedTerrain(ground).look(eye, far, (pos, state, hit, share) -> {
            if (pos.equals(worldPosition)) {
                return true;
            }
            firstHit[0] = pos.immutable();
            return false; // stop at the first obstructing solid
        });
        BlockPos hit = firstHit[0];
        if (hit == null) {
            tell(player, "no_target_seen");
            NeutronSimManager.getInstance().sound(ground, NativeSimBridge.SOUND_BREECH_LOCK, center(), 0.7f, 0.55f);
            return;
        }
        double dist = Vec3.atCenterOf(hit).distanceTo(muzzle());
        if (dist < MIN_RANGE) {
            tell(player, "target_too_near");
            NeutronSimManager.getInstance().sound(ground, NativeSimBridge.SOUND_BREECH_LOCK, center(), 0.7f, 0.55f);
            return;
        }
        if (dist > MAX_RANGE) {
            tell(player, "target_too_far");
            NeutronSimManager.getInstance().sound(ground, NativeSimBridge.SOUND_BREECH_LOCK, center(), 0.7f, 0.55f);
            return;
        }
        setTarget(hit);
        tell(player, "locked", hit.getX(), hit.getY(), hit.getZ());
        NeutronSimManager.getInstance().sound(ground, NativeSimBridge.SOUND_RADAR_PING, center(), 0.9f, 1.25f);
        ground.sendParticles(ParticleTypes.ELECTRIC_SPARK, hit.getX() + 0.5, hit.getY() + 0.5, hit.getZ() + 0.5, 16, 0.35, 0.35, 0.35, 0.08);
        ground.sendParticles(ParticleTypes.END_ROD, hit.getX() + 0.5, hit.getY() + 0.5, hit.getZ() + 0.5, 6, 0.25, 0.25, 0.25, 0.04);
    }

    /** Player right-click launch with feedback messages. */
    void trigger(Player player) {
        if (!(level instanceof ServerLevel ground)) {
            return;
        }
        if (Ships.get().spotOf(ground, worldPosition).ship() != Ships.GROUND) {
            tell(player, "aboard");
            return;
        }
        if (!isWorking()) {
            return;
        }
        if (target == null) {
            tell(player, "no_target");
            return;
        }
        if (!targetInRange(target)) {
            tell(player, "target_out_of_range");
            return;
        }
        if (pending != null || isReloading()) {
            tell(player, "reloading");
            return;
        }
        if (!fire(player)) {
            tell(player, "refused");
        }
    }

    /**
     * Queues one Starling missile to launch straight up on the next server tick toward {@link #target()}.
     *
     * @return true if the launch wish was queued; false if unready, reloading, missing/out-of-range target, or queue full
     */
    public boolean fire(@Nullable Entity shooter) {
        if (!isWorking() || target == null || !targetInRange(target) || pending != null || isReloading()) {
            return false;
        }
        ServerLevel ground = (ServerLevel) level;
        BlockPos own = worldPosition;
        BlockPos locked = target;
        MissileLaunch shot = new MissileLaunch(
            ground, muzzle(), BORE, MISSILE.id(), 0, locked, own::equals, shooter,
            () -> isWorking() && locked.equals(target) && targetInRange(locked),
            this::fired
        );
        if (NeutronSimManager.getInstance().launchMissile(shot)) {
            pending = shot;
            return true;
        }
        return false;
    }

    private void fired(Launch.Result result) {
        pending = null;
        if (!result.flew() || !(level instanceof ServerLevel ground)) {
            return;
        }
        readyAt = ground.getGameTime() + MISSILE.rippleTicks();
        setChanged();
        NeutronSimManager.getInstance().sound(ground, NativeSimBridge.SOUND_SWARM_MISSILE_LAUNCH, muzzle(), 1.15f, 1.05f);
    }

    private void cancelShot() {
        if (pending != null) {
            NeutronSimManager.getInstance().cancelMissile(pending);
            pending = null;
        }
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        cancelShot();
        stopAiming();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putLong("ready_at", readyAt);
        if (target != null) {
            tag.putBoolean("has_target", true);
            tag.putInt("target_x", target.getX());
            tag.putInt("target_y", target.getY());
            tag.putInt("target_z", target.getZ());
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        readyAt = tag.getLong("ready_at");
        if (tag.getBoolean("has_target")) {
            target = new BlockPos(tag.getInt("target_x"), tag.getInt("target_y"), tag.getInt("target_z"));
        } else {
            target = null;
        }
    }
}
