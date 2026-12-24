package dev.projectneutron.ships;

import dev.projectneutron.neutron.ship.EngineWorld;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * The hull as the physics engine wants it: full solid cubes in ship-local cells, each with a material. Torches, shafts,
 * stairs and all else that is no full cube stay out, as the contract with the engine says. The engine takes only blocks
 * that hang together by their faces. A real ship can have more pieces, held by stairs, a chest or a rope, or left so by a
 * hit. The largest goes to the engine; the others fly along in the level, but neither weigh anything nor collide.
 *
 * @param mass in kilograms
 */
record HullBlocks(List<EngineWorld.Material> materials, EngineWorld.Blocks blocks, double mass) {
    static HullBlocks of(ServerShip ship) {
        List<EngineWorld.Material> materials = new ArrayList<>();
        byte[] cells = read(ship, materials);
        BitSet joined = largestPiece(ship, cells);
        EngineWorld.Blocks blocks = new EngineWorld.Blocks();
        int wide = ship.size.getX();
        int deep = ship.size.getZ();
        double mass = 0;
        for (int cell = joined.nextSetBit(0); cell >= 0; cell = joined.nextSetBit(cell + 1)) {
            blocks.add(cell % wide, cell / wide / deep, cell / wide % deep, cells[cell] & 0xff);
            mass += materials.get((cells[cell] & 0xff) - 1).kg();
        }
        return new HullBlocks(materials, blocks, mass);
    }

    /**
     * The place of each cell's material in the list, from 1, or 0 where the engine knows no block. A parked flagship is read
     * within one tick when something comes near, so this goes by section, and asks each kind of block only once.
     */
    private static byte[] read(ServerShip ship, List<EngineWorld.Material> materials) {
        byte[] cells = new byte[ship.size.getX() * ship.size.getY() * ship.size.getZ()];
        Map<HullMaterial, Byte> numbers = new HashMap<>();
        Map<BlockState, Byte> known = new IdentityHashMap<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (ChunkPos at : ship.chunks()) {
            LevelChunk chunk = ship.host.getChunk(at.x, at.z);
            for (int i = 0; i < chunk.getSectionsCount(); i++) {
                LevelChunkSection section = chunk.getSection(i);
                if (section.hasOnlyAir()) {
                    continue;
                }
                int low = SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(i));
                for (int cell = 0; cell < 4096; cell++) {
                    BlockState state = section.getBlockState(cell & 15, cell >> 8, cell >> 4 & 15);
                    if (state.isAir()) {
                        continue;
                    }
                    pos.set(at.getMinBlockX() + (cell & 15), low + (cell >> 8), at.getMinBlockZ() + (cell >> 4 & 15));
                    Byte number = known.get(state);
                    if (number == null) {
                        number = isHull(state, ship.host, pos) ? numbers.computeIfAbsent(HullMaterial.of(state), material -> {
                            materials.add(material.toEngine());
                            return (byte) materials.size();
                        }) : 0;
                        if (!state.getBlock().hasDynamicShape()) {
                            known.put(state, number);
                        }
                    }
                    if (number != 0) {
                        cells[((pos.getY() - ship.origin.getY()) * ship.size.getZ() + pos.getZ() - ship.origin.getZ()) * ship.size.getX()
                            + pos.getX() - ship.origin.getX()] = number;
                    }
                }
            }
        }
        return cells;
    }

    private static BitSet largestPiece(ServerShip ship, byte[] cells) {
        int wide = ship.size.getX();
        int layer = wide * ship.size.getZ();
        BitSet left = new BitSet(cells.length);
        for (int cell = 0; cell < cells.length; cell++) {
            if (cells[cell] != 0) {
                left.set(cell);
            }
        }
        BitSet largest = new BitSet();
        IntArrayList open = new IntArrayList();
        for (int start = left.nextSetBit(0); start >= 0 && left.cardinality() > largest.cardinality(); start = left.nextSetBit(start)) {
            BitSet piece = new BitSet(cells.length);
            left.clear(start);
            open.add(start);
            while (!open.isEmpty()) {
                int cell = open.popInt();
                piece.set(cell);
                int x = cell % wide;
                int z = cell % layer / wide;
                visit(left, open, cell - 1, x > 0);
                visit(left, open, cell + 1, x < wide - 1);
                visit(left, open, cell - wide, z > 0);
                visit(left, open, cell + wide, z < ship.size.getZ() - 1);
                visit(left, open, cell - layer, cell >= layer);
                visit(left, open, cell + layer, cell + layer < cells.length);
            }
            if (piece.cardinality() > largest.cardinality()) {
                largest = piece;
            }
        }
        return largest;
    }

    private static void visit(BitSet left, IntArrayList open, int cell, boolean inside) {
        if (inside && left.get(cell)) {
            left.clear(cell);
            open.add(cell);
        }
    }

    /** Whether the engine knows of a block like this. */
    static boolean isHull(BlockState state, BlockGetter level, BlockPos pos) {
        return state.isCollisionShapeFullBlock(level, pos);
    }
}
