package dev.projectneutron.neutron.client;

import dev.projectneutron.neutron.compat.ShaderPacks;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.List;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

/**
 * The light of places in and beside a ship, one rule for all that is drawn there and is no block: still models, machines, wings and plates.
 * Beside the chunks of a ship the client has none, and the game says that it is dark in some of those places; but nothing of her is there
 * that could keep the sky away. A small ship has few chunks, so a barrel soon reaches beyond them.
 */
public final class ShipLight {
    private ShipLight() {}

    /** What the game knows of a place. */
    interface Places {
        /** Whether it has a chunk there. */
        boolean there(BlockPos at);

        int light(BlockPos at);
    }

    private record Of(Level level) implements Places {
        @Override
        public boolean there(BlockPos at) {
            return !level.getChunkAt(at).isEmpty();
        }

        @Override
        public int light(BlockPos at) {
            return LevelRenderer.getLightColor(level, at);
        }
    }

    /**
     * What a thread that builds the mesh of a section has to know of the world itself, asked before on the client's own: whether there is a
     * sky, and which chunks are there, of the section's own and those beside it. Farther out nobody has looked, and that thread cannot.
     */
    public record Chunks(boolean sky, ChunkPos middle, Set<ChunkPos> there) {
        public static Chunks round(Level level, BlockPos section) {
            return new Chunks(level.dimensionType().hasSkyLight(), new ChunkPos(section), ChunkPos.rangeClosed(new ChunkPos(section), 1).filter(at -> !level.getChunk(at.x, at.z).isEmpty()).collect(Collectors.toUnmodifiableSet()));
        }

        /** The brightest of these places, with the light from what that thread was given to read. Those too far out do not count; if all are, `home` does. */
        public int brightest(BlockAndTintGetter region, List<BlockPos> places, BlockPos home) {
            return brightest(at -> LevelRenderer.getLightColor(region, at), places, home);
        }

        public int brightest(ToIntFunction<BlockPos> light, List<BlockPos> places, BlockPos home) {
            List<BlockPos> near = places.stream().filter(at -> new ChunkPos(at).getChessboardDistance(middle) <= 1).toList();
            return ShipLight.brightest(new Places() {
                @Override
                public boolean there(BlockPos at) {
                    return there.contains(new ChunkPos(at));
                }

                @Override
                public int light(BlockPos at) {
                    return light.applyAsInt(at);
                }
            }, sky, near.isEmpty() ? List.of(home) : near);
        }
    }

    /** The brightest of these places: a single one may lie in shade or in a solid block. On the client's own thread. */
    public static int brightest(Level level, Iterable<BlockPos> places) {
        return brightest(new Of(level), level.dimensionType().hasSkyLight(), places);
    }

    static int brightest(Places known, boolean sky, Iterable<BlockPos> places) {
        int block = 0, high = 0;
        for (BlockPos at : places) {
            int light = known.there(at) ? known.light(at) : LightTexture.pack(0, sky ? 15 : 0);
            block = Math.max(block, LightTexture.block(light));
            high = Math.max(high, LightTexture.sky(light));
        }
        return LightTexture.pack(block, high);
    }

    /**
     * The world round a ship as her parts meet it now. `ship` is null on the ground, where a place knows its own light, and with a shader
     * pack: that has its own light for the blocks of a ship and does not darken them in a hall, so her parts would be darker than she is.
     * Shaders of our own are no pack, and with them the sky stays limited.
     */
    public record Around(Level level, BlockPos home, SubLevelAdapter.@Nullable View ship) {
        public static Around of(Level level, BlockPos home) {
            return new Around(level, home, ShaderPacks.inUse() || SubLevelAdapter.shipAt(level, home) == null ? null : SubLevelAdapter.viewOf(level, home));
        }

        /** The brightest of these places, limited at `middle`. */
        public int light(Iterable<BlockPos> places, Vec3 middle) {
            return limit(brightest(level, places), middle);
        }

        /** This light, its sky no brighter than in the world at `middle`. */
        public int limit(int light, Vec3 middle) {
            if (ship == null) {
                return light;
            }
            Vector3d off = ship.turn().transform(new Vector3d(middle.x - home.getX(), middle.y - home.getY(), middle.z - home.getZ()));
            BlockPos there = BlockPos.containing(ship.corner().x + off.x, ship.corner().y + off.y, ship.corner().z + off.z);
            return level.isLoaded(there) ? LightTexture.pack(LightTexture.block(light), Math.min(LightTexture.sky(light), level.getBrightness(LightLayer.SKY, there))) : light;
        }
    }
}
