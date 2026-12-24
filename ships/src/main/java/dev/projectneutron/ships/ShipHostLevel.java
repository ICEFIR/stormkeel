package dev.projectneutron.ships;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.progress.LoggerChunkProgressListener;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;
import net.minecraft.world.level.storage.DerivedLevelData;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The empty level that holds the blocks of every ship. It is a real {@link ServerLevel}, so Create's networks, block
 * entities and capabilities run in it unchanged. Everything that would act at a world position is overridden here to
 * act at the drawn position instead, which replaces most of the mixins this job would otherwise need.
 */
public final class ShipHostLevel extends ServerLevel implements ShipSurroundings.OfShips {
    public static final ResourceKey<Level> KEY = ResourceKey.create(Registries.DIMENSION, id("ship_host"));
    public static final ResourceKey<DimensionType> TYPE = ResourceKey.create(Registries.DIMENSION_TYPE, id("ship_host"));

    private final ServerShips ships;
    /** Blocks are read thousands of times per tick, nearly always from the same ship as last time. */
    @Nullable
    private ServerShip lastShip;
    private boolean seeThroughEdge;
    /** Takes what would appear in this level, while it is set. */
    @Nullable
    private List<Entity> caught;

    private ShipHostLevel(MinecraftServer server, ServerShips ships, LevelStem stem) {
        super(
            server, server.executor, server.storageSource,
            new DerivedLevelData(server.getWorldData(), server.getWorldData().overworldData()),
            KEY, stem, LoggerChunkProgressListener.create(0), false,
            BiomeManager.obfuscateSeed(server.getWorldData().worldGenOptions().seed()),
            List.of(), false, server.overworld().getRandomSequences()
        );
        this.ships = ships;
    }

    static ShipHostLevel create(MinecraftServer server, ServerShips ships) {
        var registries = server.registryAccess();
        var biome = registries.registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.THE_VOID);
        var generator = new FlatLevelSource(new FlatLevelGeneratorSettings(Optional.of(HolderSet.empty()), biome, List.of()));
        var type = registries.registryOrThrow(Registries.DIMENSION_TYPE).getHolderOrThrow(TYPE);
        return new ShipHostLevel(server, ships, new LevelStem(type, generator));
    }

    static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(NeutronShips.MOD_ID, path);
    }

    @Nullable
    private ServerShip shipAt(double x, double z) {
        return ships == null ? null : ships.byHostPos(x, z);
    }

    @Override
    public void tick(java.util.function.BooleanSupplier hasTime) {
        if (ships.any()) {
            resetEmptyTime(); // No player is ever here, but machines must keep running.
        }
        super.tick(hasTime);
    }

    // --- The edge of a ship. Outside its box the host reads as barrier blocks and refuses every write. Players, water,
    // pistons and contraptions already know how to stop at a barrier, and they keep what they could not place. ---

    @Override
    public BlockState getBlockState(BlockPos pos) {
        return seeThroughEdge || isAboard(pos) ? super.getBlockState(pos) : Blocks.BARRIER.defaultBlockState();
    }

    @Override
    public boolean setBlock(BlockPos pos, BlockState state, int flags, int recursion) {
        return isAboard(pos) && super.setBlock(pos, state, flags, recursion);
    }

    /** What this action drops or lets loose is handed over, before anyone else gets to know of it. */
    List<Entity> catchNewEntities(Runnable action) {
        caught = new ArrayList<>();
        try {
            action.run();
            return caught;
        } finally {
            caught = null;
        }
    }

    @Override
    public boolean addFreshEntity(Entity entity) {
        return caught != null ? caught.add(entity) : super.addFreshEntity(entity);
    }

    void forget(ServerShip ship) {
        if (lastShip == ship) {
            lastShip = null;
        }
    }

    /** Whoever asks in here means a block of the world as well: the ship may be inside a protected area. */
    @Override
    public boolean mayInteract(Player player, BlockPos pos) {
        ServerShip ship = shipAt(pos.getX(), pos.getZ());
        return ship != null && ship.contains(pos) && ship.worldAllows(player, pos);
    }

    /** Someone beside or above the ship looks in from outside its box. */
    @Override
    public BlockHitResult clip(ClipContext context) {
        boolean before = seeThroughEdge;
        seeThroughEdge = true;
        try {
            return super.clip(context);
        } finally {
            seeThroughEdge = before;
        }
    }

    @Override
    public boolean isBeyondEdge(BlockPos pos) {
        return !isAboard(pos);
    }

    private boolean isAboard(BlockPos pos) {
        if (lastShip != null && lastShip.contains(pos)) {
            return true;
        }
        ServerShip ship = shipAt(pos.getX(), pos.getZ());
        if (ship == null || !ship.contains(pos)) {
            return false;
        }
        lastShip = ship;
        return true;
    }

    @Override
    public void onBlockStateChange(BlockPos pos, BlockState oldState, BlockState newState) {
        // No call to super: villagers never look for points of interest on a ship.
        ServerShip ship = shipAt(pos.getX(), pos.getZ());
        if (ship != null) {
            ship.unfitUntil = 0; // The engine may take it now.
            if (ShipHelm.isControl(oldState) || ShipHelm.isControl(newState)) {
                ship.helm.partsChanged();
            }
            ship.mark.blockChanged(oldState, newState);
        }
    }

    // --- Effects: sounds play in the world, everything else goes to the client's copy of the ship. ---

    @Override
    public void playSeededSound(
        @Nullable Player except, double x, double y, double z, Holder<SoundEvent> sound, SoundSource source, float volume, float pitch, long seed
    ) {
        ServerShip ship = shipAt(x, z);
        if (ship != null) {
            Vec3 at = ship.pose().toWorld(new Vec3(x, y, z));
            ShipFrame.outside(() -> ship.worldLevel().playSeededSound(except, at.x, at.y, at.z, sound, source, volume, pitch, seed));
        }
    }

    @Override
    public void playSeededSound(
        @Nullable Player except, Entity entity, Holder<SoundEvent> sound, SoundSource source, float volume, float pitch, long seed
    ) {
        playSeededSound(except, entity.getX(), entity.getY(), entity.getZ(), sound, source, volume, pitch, seed);
    }

    @Override
    public void levelEvent(@Nullable Player except, int type, BlockPos pos, int data) {
        ServerShip ship = shipAt(pos.getX(), pos.getZ());
        if (ship != null) {
            ship.broadcast(new ClientboundLevelEventPacket(type, pos, data, false), except instanceof ServerPlayer player ? player : null);
        }
    }

    @Override
    public void destroyBlockProgress(int breakerId, BlockPos pos, int progress) {
        ServerShip ship = shipAt(pos.getX(), pos.getZ());
        if (ship != null) {
            ship.broadcast(new ClientboundBlockDestructionPacket(breakerId, pos, progress), null);
        }
    }

    @Override
    public void blockEvent(BlockPos pos, Block block, int type, int data) {
        super.blockEvent(pos, block, type, data);
        ServerShip ship = shipAt(pos.getX(), pos.getZ());
        if (ship != null) {
            ship.broadcast(new ClientboundBlockEventPacket(pos, block, type, data), null);
        }
    }

    @Override
    public <T extends ParticleOptions> int sendParticles(
        T particle, double x, double y, double z, int count, double dx, double dy, double dz, double speed
    ) {
        ServerShip ship = shipAt(x, z);
        if (ship == null) {
            return 0;
        }
        ship.broadcast(
            new ClientboundLevelParticlesPacket(particle, false, x, y, z, (float) dx, (float) dy, (float) dz, (float) speed, count), null
        );
        return ship.watchers.size();
    }
}
