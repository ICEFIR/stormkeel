package dev.projectneutron.neutron.client.look;

import dev.projectneutron.neutron.client.module.DrawnSolids;
import dev.projectneutron.neutron.compat.BlocksMark;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import it.unimi.dsi.fastutil.objects.Reference2ByteOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The ships a client knows, as their maps need them. Render thread. */
final class ShipChunks {
    private static final Reference2ByteOpenHashMap<BlockState> HALVES = new Reference2ByteOpenHashMap<>();

    private ShipChunks() {}

    private record Chunk(LevelChunk chunk, long mark) implements ShipMap.Column {
        private LevelChunkSection section(int y) {
            int index = chunk.getSectionIndexFromSectionY(y);
            return index < 0 || index >= chunk.getSectionsCount() ? null : chunk.getSection(index);
        }

        @Override
        public boolean isEmpty(int sectionY) {
            LevelChunkSection section = section(sectionY);
            return section == null || section.hasOnlyAir();
        }

        @Override
        public void halves(int sectionY, byte[] into) {
            LevelChunkSection section = section(sectionY);
            for (int i = 0; i < into.length; i++) {
                into[i] = ShipChunks.halves(section.getBlockState(i & 15, i >> 8, i >> 4 & 15));
            }
        }
    }

    static List<ShipMaps.Ship> of(Level level) {
        return SubLevelAdapter.shipsDrawn(level).stream().map(ship -> {
            Map<Long, ShipMap.Column> columns = new HashMap<>();
            ship.chunks().forEach(chunk -> columns.put(chunk.getPos().toLong(), new Chunk(chunk, ((BlocksMark) chunk).neutron$shapesMark())));
            return new ShipMaps.Ship(ship.id(), ship.self(), ship.low(), ship.high(), columns, () -> things(ship.chunks()), ship.aboard());
        }).toList();
    }

    private static List<DrawnThing> things(List<LevelChunk> chunks) {
        return chunks.stream().flatMap(chunk -> chunk.getBlockEntities().values().stream()).map(DrawnSolids::of).filter(Objects::nonNull).toList();
    }

    /** Which of its eight half blocks a block fills and keeps the light from: bit x + 2y + 4z. Glass, bars and plants fill none. */
    private static byte halves(BlockState state) {
        if (HALVES.containsKey(state)) {
            return HALVES.getByte(state);
        }
        int halves = 0;
        if (state.canOcclude()) {
            for (AABB box : state.getOcclusionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs()) {
                for (int i = 0; i < 8; i++) {
                    if (box.contains(0.25 + 0.5 * (i & 1), 0.25 + 0.5 * (i >> 1 & 1), 0.25 + 0.5 * (i >> 2))) {
                        halves |= 1 << i;
                    }
                }
            }
        }
        HALVES.put(state, (byte) halves);
        return (byte) halves;
    }
}
