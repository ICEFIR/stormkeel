package dev.projectneutron.neutron.client.look;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.lighting.LayerLightEventListener;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/** The game's own light, block by block, where the watcher is: in the level, or aboard a ship, which lies far away in the same level. Render thread. */
final class LampBlocks implements LampMap.Blocks {
    /** So long, in nanoseconds, until it is asked again which ships there are. */
    private static final long AGAIN = 250_000_000L;
    /** Whoever stands so close to a ship, in blocks, sees her light and not that of the land. */
    private static final double BESIDE = 6.0;

    private static final int SIZE = LampMap.PART;
    private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
    private final Function<Level, List<SubLevelAdapter.DrawnShip>> all;
    private @Nullable Level level;
    private List<SubLevelAdapter.DrawnShip> ships = List.of();
    private long next;

    LampBlocks() {
        this(SubLevelAdapter::shipsDrawn);
    }

    /** @param all the ships of a level */
    LampBlocks(Function<Level, List<SubLevelAdapter.DrawnShip>> all) {
        this.all = all;
    }

    /**
     * Whose blocks light the watcher.
     *
     * @param self   the ship or the level
     * @param eye    the watcher among them
     * @param turned from the world, seen from the watcher, into theirs
     */
    record Home(Object self, Vec3 eye, Matrix4f turned) {}

    /** All ships, asked for anew only now and then. */
    List<SubLevelAdapter.DrawnShip> ships(Level now, long time) {
        if (now != level || time - next >= 0) {
            level = now;
            next = time + AGAIN;
            ships = all.apply(now);
        }
        return ships;
    }

    Home home(Level now, Vec3 eye, long time) {
        ships(now, time);
        SubLevelAdapter.DrawnShip aboard = null;
        double least = Double.MAX_VALUE;
        for (SubLevelAdapter.DrawnShip ship : ships) { // of a boat in a hangar and the ship round her it is the boat
            AABB box = AABB.encapsulatingFullBlocks(ship.low(), ship.high()).inflate(BESIDE);
            if (box.getSize() < least && box.contains(ship.aboard().apply(eye))) {
                least = box.getSize();
                aboard = ship;
            }
        }
        if (aboard == null) {
            return new Home(now, eye, new Matrix4f());
        }
        Vec3 start = aboard.aboard().apply(eye);
        Vec3 x = aboard.aboard().apply(eye.add(1, 0, 0)).subtract(start), y = aboard.aboard().apply(eye.add(0, 1, 0)).subtract(start), z = aboard.aboard().apply(eye.add(0, 0, 1)).subtract(start);
        return new Home(aboard.self(), start, new Matrix4f(
            (float) x.x, (float) x.y, (float) x.z, 0.0f, (float) y.x, (float) y.y, (float) y.z, 0.0f, (float) z.x, (float) z.y, (float) z.z, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f));
    }

    @Override
    public void read(int partX, int partY, int partZ, byte[] cells) {
        ChunkAccess chunk = level == null ? null : level.getChunk(partX, partZ, ChunkStatus.FULL, false);
        if (chunk == null) {
            Arrays.fill(cells, (byte) 0);
            return;
        }
        int index = chunk.getSectionIndexFromSectionY(partY);
        LevelChunkSection section = index < 0 || index >= chunk.getSectionsCount() || chunk.getSection(index).hasOnlyAir() ? null : chunk.getSection(index);
        Layer lamps = new Layer(LightLayer.BLOCK, partX, partY, partZ), sky = new Layer(LightLayer.SKY, partX, partY, partZ);
        for (int i = 0; i < SIZE * SIZE * SIZE; i++) {
            int x = i & 15, y = i >> 4 & 15, z = i >> 8;
            BlockState state = section == null ? null : section.getBlockState(x, y, z);
            // In solid blocks there is no light. They take that of their brightest neighbour, or every wall would be dim along its edges.
            boolean solid = state != null && ShipChunks.halves(state) == -1;
            cells[4 * i] = (byte) (17 * (solid ? lamps.beside(x, y, z) : lamps.at(x, y, z)));
            cells[4 * i + 1] = (byte) (17 * (solid ? sky.beside(x, y, z) : sky.at(x, y, z)));
            cells[4 * i + 2] = (byte) (state == null ? 0 : 17 * state.getLightEmission());
        }
    }

    /** One kind of light in one part, and round it. */
    private final class Layer {
        private final LayerLightEventListener all;
        private final @Nullable DataLayer here;
        private final int lowX;
        private final int lowY;
        private final int lowZ;

        Layer(LightLayer kind, int partX, int partY, int partZ) {
            all = level.getLightEngine().getLayerListener(kind);
            here = all.getDataLayerData(SectionPos.of(partX, partY, partZ));
            lowX = partX * SIZE;
            lowY = partY * SIZE;
            lowZ = partZ * SIZE;
        }

        int at(int x, int y, int z) {
            return here != null && (x | y | z) >= 0 && (x | y | z) < SIZE ? here.get(x, y, z) : all.getLightValue(LampBlocks.this.at.set(lowX + x, lowY + y, lowZ + z));
        }

        int beside(int x, int y, int z) {
            return Math.max(at(x, y, z), Math.max(Math.max(Math.max(at(x - 1, y, z), at(x + 1, y, z)), Math.max(at(x, y - 1, z), at(x, y + 1, z))), Math.max(at(x, y, z - 1), at(x, y, z + 1))));
        }
    }

    /** Holds no level and no ship any more. */
    void release() {
        level = null;
        ships = List.of();
        next = 0L;
    }

    boolean isEmpty() {
        return level == null && ships.isEmpty();
    }
}
