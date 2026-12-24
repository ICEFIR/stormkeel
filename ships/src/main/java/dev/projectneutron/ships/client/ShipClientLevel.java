package dev.projectneutron.ships.client;

import dev.projectneutron.ships.ShipSurroundings;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.engine_room.flywheel.api.visualization.VisualizationLevel;
import dev.projectneutron.ships.ShipHostLevel;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The client's copy of one ship's plot. Block entities tick and Flywheel builds visuals in it as in any client level.
 * Light is read from the world around the drawn position; sounds and particles are sent there.
 */
public final class ShipClientLevel extends ClientLevel implements VisualizationLevel, ShipSurroundings.OfShips {
    private final ClientShip ship;
    private final ClientLevel world;
    private final Renderer renderer;
    private boolean seeThroughEdge;

    private ShipClientLevel(ClientShip ship, ClientLevel world, ClientPacketListener connection, Renderer renderer, int chunkRadius) {
        super(
            connection, new ClientLevelData(world.getDifficulty(), world.getLevelData().isHardcore(), true), ShipHostLevel.KEY,
            connection.registryAccess().registryOrThrow(Registries.DIMENSION_TYPE).getHolderOrThrow(ShipHostLevel.TYPE),
            chunkRadius, chunkRadius, Minecraft.getInstance()::getProfiler, renderer, false, 0
        );
        this.ship = ship;
        this.world = world;
        this.renderer = renderer;
        renderer.ship = ship;
        renderer.level = this;
        chunkSource = new ShipChunkCache(this, chunkRadius);
    }

    static ShipClientLevel create(ClientShip ship, ClientLevel world, ClientPacketListener connection, BlockPos origin, Vec3i size) {
        int radius = Math.max(size.getX(), size.getZ()) / 32 + 2;
        ShipClientLevel level = new ShipClientLevel(ship, world, connection, new Renderer(Minecraft.getInstance()), radius);
        ChunkPos centre = new ChunkPos(origin.offset(size.getX() / 2, 0, size.getZ() / 2));
        level.getChunkSource().updateViewCenter(centre.x, centre.z);
        return level;
    }

    /** Frees what the graphics card holds for this level. On the render thread, once. */
    void free() {
        List.of(renderer.starBuffer, renderer.skyBuffer, renderer.darkBuffer).forEach(VertexBuffer::close);
    }

    boolean isClosed() {
        return renderer.starBuffer.isInvalid() && renderer.skyBuffer.isInvalid() && renderer.darkBuffer.isInvalid();
    }

    /** Vanilla only runs the light engine of the level it renders. */
    void updateLight() {
        ClientFrame.run(ship, null, this::pollLightUpdates);
        getLightEngine().runLightUpdates();
    }

    /** Relights the ship's mesh when the ship's own light changes. */
    private static final class ShipChunkCache extends ClientChunkCache {
        private final ShipClientLevel level;

        ShipChunkCache(ShipClientLevel level, int chunkRadius) {
            super(level, chunkRadius);
            this.level = level;
        }

        @Override
        public void onLightUpdate(LightLayer layer, SectionPos section) {
            super.onLightUpdate(layer, section); // Flywheel listens here.
            level.ship.markDirty(section.asLong());
        }
    }

    // --- The edge of the ship, as the server sees it (ShipHostLevel), so that nobody predicts a block it will refuse. ---

    @Override
    public boolean isBeyondEdge(BlockPos pos) {
        return ship != null && !ship.contains(pos);
    }

    @Override
    public BlockState getBlockState(BlockPos pos) {
        return ship == null || seeThroughEdge || ship.contains(pos) ? super.getBlockState(pos) : Blocks.BARRIER.defaultBlockState();
    }

    @Override
    public BlockHitResult clip(ClipContext context) {
        return throughEdge(() -> super.clip(context));
    }

    /** Whoever looks or draws must not meet the barriers at the edge: they would shade the hull's outer faces like rock. */
    <T> T throughEdge(Supplier<T> action) {
        boolean before = seeThroughEdge;
        seeThroughEdge = true;
        try {
            return action.get();
        } finally {
            seeThroughEdge = before;
        }
    }

    private Vec3 drawn(double x, double y, double z) {
        return ship.pose().toWorld(new Vec3(x, y, z));
    }

    // --- Light: lamps shine from the ship or from the world; daylight must get through the sky and then the hull. ---

    @Override
    public int getBrightness(LightLayer layer, BlockPos pos) {
        if (ship == null) {
            return 0; // Still inside the super constructor.
        }
        int outside = world.getBrightness(layer, BlockPos.containing(ship.pose().toWorld(Vec3.atCenterOf(pos))));
        if (!ship.contains(pos)) {
            return outside; // The faces of the outermost blocks take their light here, where the ship's plot may have no chunk.
        }
        int aboard = super.getBrightness(layer, pos);
        return layer == LightLayer.BLOCK ? Math.max(aboard, outside) : Math.min(aboard, outside);
    }

    @Override
    public int getRawBrightness(BlockPos pos, int darkening) {
        return Math.max(getBrightness(LightLayer.BLOCK, pos), getBrightness(LightLayer.SKY, pos) - darkening);
    }

    // --- Particles and sounds. ---

    @Override
    public void addParticle(ParticleOptions particle, double x, double y, double z, double dx, double dy, double dz) {
        addParticle(particle, false, x, y, z, dx, dy, dz);
    }

    @Override
    public void addParticle(ParticleOptions particle, boolean force, double x, double y, double z, double dx, double dy, double dz) {
        Vec3 at = drawn(x, y, z);
        Vec3 speed = ship.pose().directionToWorld(new Vec3(dx, dy, dz));
        world.addParticle(particle, force, at.x, at.y, at.z, speed.x, speed.y, speed.z);
    }

    @Override
    public void addAlwaysVisibleParticle(ParticleOptions particle, double x, double y, double z, double dx, double dy, double dz) {
        addParticle(particle, true, x, y, z, dx, dy, dz);
    }

    @Override
    public void addAlwaysVisibleParticle(
        ParticleOptions particle, boolean ignoreRange, double x, double y, double z, double dx, double dy, double dz
    ) {
        addParticle(particle, true, x, y, z, dx, dy, dz);
    }

    @Override
    public void addDestroyBlockEffect(BlockPos pos, BlockState state) {
        for (int i = 0; i < 64; i++) {
            double x = random.nextDouble();
            double y = random.nextDouble();
            double z = random.nextDouble();
            addParticle(new BlockParticleOption(ParticleTypes.BLOCK, state).setPos(pos),
                pos.getX() + x, pos.getY() + y, pos.getZ() + z, x - 0.5, y - 0.5, z - 0.5);
        }
    }

    @Override
    public void playSeededSound(
        @Nullable Player player, double x, double y, double z, Holder<SoundEvent> sound, SoundSource source, float volume, float pitch, long seed
    ) {
        Vec3 at = drawn(x, y, z);
        world.playSeededSound(player, at.x, at.y, at.z, sound, source, volume, pitch, seed);
    }

    @Override
    public void playLocalSound(double x, double y, double z, SoundEvent sound, SoundSource source, float volume, float pitch, boolean delay) {
        Vec3 at = drawn(x, y, z);
        world.playLocalSound(at.x, at.y, at.z, sound, source, volume, pitch, delay);
    }

    /**
     * Receives "this block changed" calls and turns them into ship mesh rebuilds. It also runs vanilla's level events
     * (block break, dispenser, door) against the ship level, which then moves their sound and particles.
     */
    private static final class Renderer extends LevelRenderer {
        private ClientShip ship;

        Renderer(Minecraft minecraft) {
            super(minecraft, minecraft.getEntityRenderDispatcher(), minecraft.getBlockEntityRenderDispatcher(), minecraft.renderBuffers());
        }

        @Override
        public void setSectionDirty(int x, int y, int z) {
            if (ship != null) {
                ship.markDirty(SectionPos.asLong(x, y, z));
            }
        }

        @Override
        public void setSectionDirtyWithNeighbors(int x, int y, int z) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        setSectionDirty(x + dx, y + dy, z + dz);
                    }
                }
            }
        }

        @Override
        public void setBlocksDirty(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
            SectionPos.betweenClosedStream(
                (minX - 1) >> 4, (minY - 1) >> 4, (minZ - 1) >> 4, (maxX + 1) >> 4, (maxY + 1) >> 4, (maxZ + 1) >> 4
            ).forEach(section -> setSectionDirty(section.x(), section.y(), section.z()));
        }

        @Override
        public void blockChanged(net.minecraft.world.level.BlockGetter getter, BlockPos pos, BlockState oldState, BlockState newState, int flags) {
            setBlocksDirty(pos.getX(), pos.getY(), pos.getZ(), pos.getX(), pos.getY(), pos.getZ());
        }

        @Override
        public void onChunkLoaded(ChunkPos pos) {}
    }
}
