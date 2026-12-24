package dev.projectneutron.ships;

import dev.projectneutron.neutron.ship.EngineWorld;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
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
 * <p>A flagship is too large to be read in one tick, so this goes on bit by bit, see {@link Budget}. What is shot away in
 * the meantime has to be told to the engine afterwards. Any other change may be seen or not, as if made in flight.
 */
final class HullBlocks {
    /**
     * How much may be read in one tick, for all ships together. Counted in steps and not in time, so that a ship is ready
     * in the same tick on every machine. A step is about the work of looking at one cell.
     */
    static final class Budget {
        static final int PER_TICK = 120_000;
        /** So little that it is read at once, even if a large ship has used up the tick. The next ones make up for it. */
        private static final int SMALL = 20_000;
        private int left = PER_TICK;

        void nextTick() {
            left = Math.min(PER_TICK, left + PER_TICK);
        }

        private boolean allows(HullBlocks hull) {
            return left > 0 || hull.isSmall() && left > -PER_TICK;
        }
    }

    /** What the steps cost, in the time of looking at one cell. */
    private static final int JOIN = 3;
    private static final int LIST = 1;
    private static final int EMPTY_SECTION = 8;

    private final ServerShip ship;
    private final List<ChunkPos> chunks;
    private final int wide;
    private final int layer;
    /** The most steps that all of it can take. */
    private final int most;
    private final int mostBlocks;

    // First, section by section: the place of each cell's material in the list, from 1, or 0 where the engine knows no block.
    private final byte[] cells;
    private final List<EngineWorld.Material> materials = new ArrayList<>();
    private final Map<HullMaterial, Byte> numbers = new HashMap<>();
    private final Map<BlockState, Byte> known = new IdentityHashMap<>();
    /** Cells of thrusters and their like, and of wheels. */
    private final Map<BlockPos, BlockState> parts = new LinkedHashMap<>();
    private int chunk;
    private int section;

    // Then what hangs together. All cells in the order in which they are found, so each piece is one stretch of the list.
    private final BitSet left;
    private final IntArrayList found = new IntArrayList();
    private int next;
    private int searchedTo;
    private int pieceStart;
    private int largestStart;
    private int largestEnd;

    // At last the blocks of the largest piece, in the order of their cells.
    private final BitSet largest;
    private int marked = -1;
    private int listed;
    private EngineWorld.Blocks blocks;
    private double mass;
    private boolean read;

    /** @param mostBlocks that may hang together, see {@link #read} */
    HullBlocks(ServerShip ship, int mostBlocks) {
        this.ship = ship;
        this.mostBlocks = mostBlocks;
        chunks = ship.chunks();
        wide = ship.size.getX();
        layer = wide * ship.size.getZ();
        most = mostSteps(ship);
        cells = new byte[layer * ship.size.getY()];
        left = new BitSet(cells.length);
        largest = new BitSet(cells.length);
    }

    /** From the size of the ship alone. Most ships are hollow and take far less. */
    static int mostSteps(ServerShip ship) {
        long cells = (long) ship.size.getX() * ship.size.getY() * ship.size.getZ();
        return (int) Math.min(Integer.MAX_VALUE, cells * (3 + JOIN + LIST));
    }

    int mostSteps() {
        return most;
    }

    /**
     * Reads on as far as the budget of this tick goes.
     *
     * @throws IllegalArgumentException if the engine could never take this ship. Reading on makes no sense then.
     */
    void read(Budget budget) {
        while (!read && budget.allows(this)) {
            budget.left -= readOn();
        }
    }

    /** So small that the engine can build it within the tick. */
    boolean isSmall() {
        return most <= Budget.SMALL;
    }

    /** For a small one: whether the engine may still have it in this tick. */
    boolean fits(Budget budget) {
        if (!budget.allows(this)) {
            return false;
        }
        budget.left -= blocks.count() * LIST;
        return true;
    }

    boolean isRead() {
        return read;
    }

    List<EngineWorld.Material> materials() {
        return materials;
    }

    EngineWorld.Blocks blocks() {
        return blocks;
    }

    /** What moves and steers the ship, by its cell. */
    Map<BlockPos, BlockState> parts() {
        return parts;
    }

    private static boolean isPart(BlockState state) {
        return state.getBlock() instanceof ShipPartBlock || state.getBlock() instanceof HelmBlock;
    }

    /** In kilograms. */
    double mass() {
        return mass;
    }

    /** Whether the engine gets a block here. Only once all is read. */
    boolean has(BlockPos cell) {
        return largest.get(cell.getY() * layer + cell.getZ() * wide + cell.getX());
    }

    /** One small part of the work. Gives the steps it took. */
    private int readOn() {
        if (chunk < chunks.size()) {
            return readSection();
        }
        if (marked < 0) {
            return join();
        }
        return list();
    }

    private int readSection() {
        ChunkPos at = chunks.get(chunk);
        LevelChunk from = ship.host.getChunk(at.x, at.z);
        BlockPos far = ship.origin.offset(ship.size).offset(-1, -1, -1);
        int first = from.getSectionIndex(ship.origin.getY());
        LevelChunkSection blocks = from.getSection(first + section);
        int low = SectionPos.sectionToBlockCoord(from.getSectionYFromSectionIndex(first + section));
        if (first + ++section > from.getSectionIndex(far.getY())) {
            section = 0;
            chunk++;
        }
        if (blocks.hasOnlyAir()) {
            return EMPTY_SECTION;
        }
        int steps = 0;
        boolean hasParts = blocks.maybeHas(HullBlocks::isPart);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = Math.max(low, ship.origin.getY()); y <= Math.min(low + 15, far.getY()); y++) {
            for (int z = Math.max(at.getMinBlockZ(), ship.origin.getZ()); z <= Math.min(at.getMaxBlockZ(), far.getZ()); z++) {
                for (int x = Math.max(at.getMinBlockX(), ship.origin.getX()); x <= Math.min(at.getMaxBlockX(), far.getX()); x++) {
                    steps++;
                    BlockState state = blocks.getBlockState(x & 15, y & 15, z & 15);
                    if (hasParts && isPart(state)) {
                        parts.put(new BlockPos(x, y, z).subtract(ship.origin), state);
                    }
                    byte number = state.isAir() ? 0 : numberOf(state, pos.set(x, y, z));
                    if (number != 0) {
                        int cell = (y - ship.origin.getY()) * layer + (z - ship.origin.getZ()) * wide + x - ship.origin.getX();
                        cells[cell] = number;
                        left.set(cell);
                        steps++;
                    }
                }
            }
        }
        return steps;
    }

    /** Each kind of block is asked only once, if its shape does not depend on where it is. */
    private byte numberOf(BlockState state, BlockPos pos) {
        Byte number = known.get(state);
        if (number == null) {
            number = isHull(state, ship.host, pos) ? numbers.computeIfAbsent(HullMaterial.of(state), material -> {
                if (materials.size() == EngineWorld.MAX_MATERIALS) {
                    throw new IllegalArgumentException("its blocks are of more than " + EngineWorld.MAX_MATERIALS + " kinds");
                }
                materials.add(material.toEngine());
                return (byte) materials.size();
            }) : 0;
            if (!state.getBlock().hasDynamicShape()) {
                known.put(state, number);
            }
        }
        return number;
    }

    private int join() {
        int steps = 0;
        for (; steps < 1024 && next < found.size(); steps++) {
            int cell = found.getInt(next++);
            int x = cell % wide;
            int inLayer = cell % layer;
            visit(cell - 1, x > 0);
            visit(cell + 1, x < wide - 1);
            visit(cell - wide, inLayer >= wide);
            visit(cell + wide, inLayer < layer - wide);
            visit(cell - layer, cell >= layer);
            visit(cell + layer, cell + layer < cells.length);
        }
        if (found.size() - pieceStart > mostBlocks) {
            throw new IllegalArgumentException("more than " + mostBlocks + " of its blocks hang together");
        }
        if (next == found.size()) {
            if (next - pieceStart > largestEnd - largestStart) {
                largestStart = pieceStart;
                largestEnd = next;
            }
            pieceStart = next;
            // The cells before the start of the last piece are all found, so this never looks twice at the same.
            int start = left.nextSetBit(searchedTo);
            if (start < 0) {
                marked = largestStart;
            } else {
                searchedTo = start;
                visit(start, true);
            }
        }
        return Math.max(1, steps) * JOIN;
    }

    private void visit(int cell, boolean inside) {
        if (inside && left.get(cell)) {
            left.clear(cell);
            found.add(cell);
        }
    }

    private int list() {
        int steps = 0;
        for (; steps < 1024 && marked < largestEnd; steps++) {
            largest.set(found.getInt(marked++));
        }
        if (steps > 0) {
            return steps;
        }
        if (blocks == null) {
            blocks = new EngineWorld.Blocks(largestEnd - largestStart);
        }
        for (; steps < 1024; steps++) {
            int cell = largest.nextSetBit(listed);
            if (cell < 0) {
                read = true;
                break;
            }
            mass += materials.get((cells[cell] & 0xff) - 1).kg();
            blocks.add(cell % wide, cell / layer, cell % layer / wide, cells[cell] & 0xff);
            listed = cell + 1;
        }
        return Math.max(1, steps) * LIST;
    }

    /** Whether the engine knows of a block like this. */
    static boolean isHull(BlockState state, BlockGetter level, BlockPos pos) {
        return state.isCollisionShapeFullBlock(level, pos);
    }
}
