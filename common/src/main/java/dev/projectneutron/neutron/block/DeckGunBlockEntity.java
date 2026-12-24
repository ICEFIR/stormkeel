package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.LoadedTerrain;
import dev.projectneutron.neutron.compat.Ships;
import dev.projectneutron.neutron.life.Full;
import dev.projectneutron.neutron.life.Held;
import dev.projectneutron.neutron.life.Keeper;
import dev.projectneutron.neutron.life.LimitedMap;
import dev.projectneutron.neutron.life.Scope;
import dev.projectneutron.neutron.sim.GunTuning;
import dev.projectneutron.neutron.sim.Launch;
import dev.projectneutron.neutron.sim.NativeSimBridge;
import dev.projectneutron.neutron.sim.NeutronSimManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;


/**
 * Where a gun points, whether it is loaded and who mans it. The server decides all of it: whoever mans the gun only looks
 * somewhere, and the gun turns there as fast as it can and as far as it may.
 */
public final class DeckGunBlockEntity extends BlockEntity {
    /** What the barrel turns about, from the corner of the block. */
    public static final Vec3 PIVOT = new Vec3(0.5, 0.75, 0.5);
    public static final int KICK_TICKS = 8;

    private static final GunTuning GUN = GunTuning.DECK_GUN;
    /** The number of `ap_capped` in `munitions.toml`. */
    private static final int ARMOUR_PIERCING = 1;
    /** Whoever goes farther away leaves the gun. */
    private static final double REACH = 3.5;
    /** The gun points at what its gunner looks at, so far away at most. */
    private static final double SIGHT = 192.0;
    /** What is closer than this to the gun is not aimed at: the barrel would swing about wildly. */
    private static final double TOO_NEAR = 4.0;
    private static final int NOBODY = -1;
    private static final int EVENT_KICK = 1;
    private static final int MOST_PLAYERS = 4096;

    /** Who mans which gun. Only the thread of the server uses it. */
    private static final Keeper<LimitedMap<Player, DeckGunBlockEntity>> MANNED =
        new Keeper<>(Scope.SERVER, "manned guns", 1, life -> new LimitedMap<>(life, MOST_PLAYERS, Full.refuseNew()));
    /** The gun that the player of this client mans. Only the thread of the client uses it. */
    private static final Held<DeckGunBlockEntity> MINE = new Held<>(Scope.CLIENT_WORLD, "manned gun");

    private GunAim aim = GunAim.AHEAD;
    /** Until the shell has really flown it is in the gun, whatever happens to the gun in between. */
    private boolean loaded;
    /** The level's time from which on it can be loaded again. */
    private long readyAt;
    private @Nullable Launch pending;
    private @Nullable Player gunner;
    /** The level's time of the last pull. Only the first in a tick counts. */
    private long pulledAt = Long.MIN_VALUE;

    // As the client sees it.
    private GunAim shownBefore = GunAim.AHEAD;
    private GunAim shown = GunAim.AHEAD;
    private int gunnerId = NOBODY;
    private int kick;

    public DeckGunBlockEntity(BlockPos pos, BlockState state) {
        super(CombatBlocks.DECK_GUN_ENTITY.get(), pos, state);
    }

    public boolean isLoaded() {
        return loaded;
    }

    public GunAim aim() {
        return aim;
    }

    public @Nullable Player gunner() {
        return gunner;
    }

    private float front() {
        return getBlockState().getValue(DeckGunBlock.FACING).toYRot();
    }

    private Vec3 pivot() {
        return Vec3.atLowerCornerOf(worldPosition).add(PIVOT);
    }

    private static void tell(Player player, String key) {
        player.displayClientMessage(Component.translatable("neutron.gun." + key), true);
    }

    // --- Server ---

    /** The one rule for who may serve this gun: asked when somebody takes it, in every tick, and at every shot. */
    private boolean mayServe(Player player) {
        return isWorking() && player.level() == level && player.isAlive() && !player.isRemoved() && !player.isSpectator()
            && !player.isShiftKeyDown() && player.position().closerThan(pivot(), REACH);
    }

    /** Whether this very gun still stands in the world. */
    private boolean isWorking() {
        BlockPos pos = getBlockPos();
        return !isRemoved() && level instanceof ServerLevel ground && ground.isLoaded(pos) && ground.getBlockEntity(pos) == this;
    }

    private boolean isReloading() {
        long left = readyAt - level.getGameTime();
        return left > 0 && left <= GUN.reloadTicks(); // more is left over from another time of the world
    }

    /** @return whether it took the shell */
    boolean load(Player player) {
        if (loaded) {
            tell(player, "already_loaded");
            return false;
        }
        if (isReloading()) {
            tell(player, "reloading");
            return false;
        }
        loaded = true;
        setChanged();
        tell(player, "loaded");
        NeutronSimManager.getInstance().sound((ServerLevel) level, NativeSimBridge.SOUND_BREECH_LOCK, pivot(), 0.9f, 1.1f);
        return true;
    }

    void man(Player player) {
        if (Ships.get().spotOf((ServerLevel) level, worldPosition).ship() != Ships.GROUND) {
            tell(player, "aboard");
        } else if (!mayServe(player)) {
            return;
        } else if (gunner != null && gunner != player && mayServe(gunner)) {
            tell(player, "taken");
        } else if (gunner != player) {
            leave();
            DeckGunBlockEntity before = MANNED.get().get(player);
            if (before != null) {
                before.leave();
            }
            if (!MANNED.get().put(player, this)) {
                return;
            }
            gunner = player;
            tell(player, "manned");
            sync();
        }
    }

    private void leave() {
        if (gunner != null) {
            LimitedMap<Player, DeckGunBlockEntity> manned = MANNED.get();
            if (manned.get(gunner) == this) {
                manned.remove(gunner);
            }
            gunner = null;
            if (isWorking()) {
                sync();
            }
        }
    }

    /** The player who asks may be anybody, so it only counts if they man a gun, and may still do so at this moment. */
    public static void pullTrigger(Player player) {
        DeckGunBlockEntity gun = MANNED.get().get(player);
        if (gun == null) {
            return;
        }
        if (!gun.mayServe(player)) {
            gun.leave();
        } else if (gun.pulledAt != gun.level.getGameTime()) {
            gun.pulledAt = gun.level.getGameTime();
            gun.fire(player);
        }
    }

    private void fire(Player player) {
        if (pending != null || isReloading()) {
            tell(player, "reloading");
            return;
        }
        if (!loaded) {
            tell(player, "empty");
            return;
        }
        BlockPos own = worldPosition;
        // It starts inside the gun, so nothing that stands right before the barrel is skipped.
        Launch shot = new Launch(
            (ServerLevel) level, pivot(), aim.direction(front()), GUN.id(), ARMOUR_PIERCING, own::equals, player, () -> loaded && isWorking(), this::fired
        );
        if (NeutronSimManager.getInstance().launch(shot)) {
            pending = shot;
        }
    }

    private void fired(Launch.Result result) {
        pending = null;
        if (!result.flew()) {
            return; // the shell is still there
        }
        loaded = false;
        readyAt = level.getGameTime() + GUN.reloadTicks();
        setChanged();
        level.blockEvent(worldPosition, getBlockState().getBlock(), EVENT_KICK, 0);
    }

    /** What is wanted of a gun that goes, or is no longer loaded, is not done. Its shell stays where it is. */
    private void cancelShot() {
        if (pending != null) {
            NeutronSimManager.getInstance().cancel(pending);
            pending = null;
        }
    }

    void serverTick() {
        if (gunner == null) {
            return;
        }
        if (!mayServe(gunner)) {
            leave();
            return;
        }
        GunAim next = aim.towards(GunAim.at(lookedAt(gunner).subtract(pivot()), front()), GUN);
        if (!next.equals(aim)) {
            aim = next;
            setChanged();
            sync();
        }
    }

    /** The place in the world that somebody looks at, as far as the world is loaded. */
    private Vec3 lookedAt(Player player) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getViewVector(1.0f);
        Vec3 far = eye.add(look.scale(SIGHT));
        Vec3[] seen = {far};
        new LoadedTerrain((ServerLevel) level).look(eye, far, (pos, state, hit, share) -> {
            seen[0] = hit.getLocation();
            return false;
        });
        return seen[0].closerThan(pivot(), TOO_NEAR) ? far : seen[0];
    }

    /** Tells everybody near how it stands, without a new picture of the blocks around, as a whole update would mean. */
    private void sync() {
        Packet<ClientGamePacketListener> packet = getUpdatePacket();
        ((ServerLevel) level).getChunkSource().chunkMap.getPlayers(new ChunkPos(worldPosition), false).forEach(player -> player.connection.send(packet));
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        cancelShot();
        leave();
        if (MINE.get() == this) {
            MINE.clear();
        }
    }

    // --- Both ---

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = saveWithoutMetadata(registries);
        tag.putInt("gunner", gunner != null ? gunner.getId() : NOBODY);
        return tag;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putFloat("side", aim.side());
        tag.putFloat("up", aim.up());
        tag.putBoolean("loaded", loaded);
        tag.putLong("ready_at", readyAt);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        aim = new GunAim(tag.getFloat("side"), tag.getFloat("up"));
        loaded = tag.getBoolean("loaded");
        readyAt = tag.getLong("ready_at");
        gunnerId = tag.contains("gunner") ? tag.getInt("gunner") : NOBODY;
    }

    @Override
    public boolean triggerEvent(int event, int value) {
        if (event != EVENT_KICK) {
            return super.triggerEvent(event, value);
        }
        kick = KICK_TICKS;
        return true;
    }

    // --- Client ---

    void clientTick() {
        shownBefore = shown;
        shown = aim;
        if (kick > 0) {
            kick--;
        }
        boolean isMine = gunnerId != NOBODY && level.getEntity(gunnerId) instanceof Player player && player.isLocalPlayer();
        if (isMine) {
            MINE.set(this);
        } else if (MINE.get() == this) {
            MINE.clear();
        }
    }

    /** Whether the player of this client mans a gun. */
    public static boolean isLocalPlayerAtGun() {
        DeckGunBlockEntity mine = MINE.get();
        return mine != null && !mine.isRemoved();
    }

    /** Minecraft's angle for the barrel, for a moment between two ticks. */
    public float shownYaw(float partial) {
        return front() + shownBefore.side() + (shown.side() - shownBefore.side()) * partial;
    }

    public float shownUp(float partial) {
        return shownBefore.up() + (shown.up() - shownBefore.up()) * partial;
    }

    /** How far the barrel is thrown back: 1 at the shot, then back to 0. */
    public float shownKick(float partial) {
        float left = Math.max(0.0f, kick - partial) / KICK_TICKS;
        return left * left;
    }
}
