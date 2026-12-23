package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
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
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.WeakHashMap;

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

    /** Who mans which gun. Only the thread of the server uses it. */
    private static final Map<Player, DeckGunBlockEntity> MANNED = new WeakHashMap<>();
    /** The gun that the player of this client mans. Only the thread of the client uses it. */
    private static @Nullable DeckGunBlockEntity mine;

    private GunAim aim = GunAim.AHEAD;
    private boolean loaded;
    private int wait;
    /** A round is on its way out, and nobody knows yet whether it will fly. */
    private boolean firing;
    private @Nullable Player gunner;

    // As the client sees it.
    private GunAim shownBefore = GunAim.AHEAD;
    private GunAim shown = GunAim.AHEAD;
    private int gunnerId = NOBODY;
    private int kick;

    public DeckGunBlockEntity(BlockPos pos, BlockState state) {
        super(NeutronBlocks.DECK_GUN_ENTITY.get(), pos, state);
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

    /** @return whether it took the shell */
    boolean load(Player player) {
        if (loaded || firing) {
            tell(player, "already_loaded");
            return false;
        }
        if (wait > 0) {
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
        if (SubLevelAdapter.anchorOf((ServerLevel) level, worldPosition).subLevelId() != SubLevelAdapter.MAIN_WORLD_SUBLEVEL_ID) {
            tell(player, "aboard");
        } else if (gunner != null && gunner != player) {
            tell(player, "taken");
        } else if (gunner == null) {
            DeckGunBlockEntity before = MANNED.put(player, this);
            if (before != null) {
                before.gunner = null;
                before.sync();
            }
            gunner = player;
            tell(player, "manned");
            sync();
        }
    }

    private void leave() {
        if (gunner != null) {
            MANNED.remove(gunner, this);
            gunner = null;
        }
    }

    /** The player who asks may be anybody, so it only counts if they man a gun. */
    public static void pullTrigger(Player player) {
        DeckGunBlockEntity gun = MANNED.get(player);
        if (gun != null && gun.level == player.level()) {
            gun.fire(player);
        }
    }

    private void fire(Player player) {
        if (firing || wait > 0) {
            tell(player, "reloading");
            return;
        }
        if (!loaded) {
            tell(player, "empty");
            return;
        }
        firing = true;
        loaded = false;
        setChanged();
        ServerLevel ground = (ServerLevel) level;
        BlockPos own = worldPosition;
        // It starts inside the gun, so nothing that stands right before the barrel is skipped.
        NeutronSimManager.getInstance().launch(new Launch(ground, pivot(), aim.direction(front()), GUN.id(), ARMOUR_PIERCING, own::equals, player, this::fired));
    }

    private void fired(Launch.Result result) {
        firing = false;
        if (isRemoved()) {
            return;
        }
        if (!result.flew()) {
            loaded = true;
        } else {
            wait = GUN.reloadTicks();
            level.blockEvent(worldPosition, getBlockState().getBlock(), EVENT_KICK, 0);
            NeutronSimManager.getInstance().sound((ServerLevel) level, NativeSimBridge.SOUND_LEVIATHAN_CANNON, pivot(), 1.2f, 1.45f);
        }
        setChanged();
    }

    void serverTick() {
        if (wait > 0) {
            wait--;
        }
        if (gunner == null) {
            return;
        }
        if (gunner.isRemoved() || !gunner.isAlive() || gunner.level() != level || gunner.isShiftKeyDown() || !gunner.position().closerThan(pivot(), REACH)) {
            leave();
            sync();
            return;
        }
        GunAim next = aim.towards(GunAim.at(lookedAt(gunner).subtract(pivot()), front()), GUN);
        if (!next.equals(aim)) {
            aim = next;
            setChanged();
            sync();
        }
    }

    /** The place in the world that somebody looks at. */
    private Vec3 lookedAt(Player player) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getViewVector(1.0f);
        Vec3 far = eye.add(look.scale(SIGHT));
        Vec3 hit = level.clip(new ClipContext(eye, far, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).getLocation();
        return hit.closerThan(pivot(), TOO_NEAR) ? far : hit;
    }

    /** Tells everybody near how it stands, without a new picture of the blocks around, as a whole update would mean. */
    private void sync() {
        Packet<ClientGamePacketListener> packet = getUpdatePacket();
        ((ServerLevel) level).getChunkSource().chunkMap.getPlayers(new ChunkPos(worldPosition), false).forEach(player -> player.connection.send(packet));
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        leave();
        if (mine == this) {
            mine = null;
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
        tag.putBoolean("loaded", loaded || firing);
        tag.putInt("wait", wait);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        aim = new GunAim(tag.getFloat("side"), tag.getFloat("up"));
        loaded = tag.getBoolean("loaded");
        wait = Math.clamp(tag.getInt("wait"), 0, GUN.reloadTicks());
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
            mine = this;
        } else if (mine == this) {
            mine = null;
        }
    }

    /** Whether the player of this client mans a gun. */
    public static boolean isLocalPlayerAtGun() {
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
