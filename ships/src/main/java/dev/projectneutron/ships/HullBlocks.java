package dev.projectneutron.ships;

import dev.projectneutron.neutron.ship.EngineWorld;
import java.nio.charset.StandardCharsets;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The hull as the physics engine wants it: full solid cubes in ship-local cells, each with a material. Torches, shafts,
 * stairs and all else that is no full cube stay out, as the contract with the engine says. The engine takes only blocks
 * that hang together by their faces. A real ship can have more pieces, held by stairs, a chest or a rope, or left so by a
 * hit. The largest goes to the engine; the others fly along in the level, but neither weigh anything nor collide.
 */
record HullBlocks(List<EngineWorld.Material> materials, EngineWorld.Blocks blocks) {
    static HullBlocks of(ServerShip ship) {
        Map<Block, Integer> numbers = new LinkedHashMap<>();
        List<EngineWorld.Material> materials = new ArrayList<>();
        EngineWorld.Blocks blocks = new EngineWorld.Blocks();
        BlockPos far = ship.at(ship.size.getX() - 1, ship.size.getY() - 1, ship.size.getZ() - 1);
        BitSet joined = largestPiece(ship);
        for (BlockPos pos : BlockPos.betweenClosed(ship.origin, far)) {
            if (!joined.get(indexOf(ship, pos))) {
                continue;
            }
            BlockState state = ship.host.getBlockState(pos);
            int number = numbers.computeIfAbsent(state.getBlock(), block -> {
                materials.add(materialOf(state));
                return materials.size();
            });
            BlockPos cell = pos.subtract(ship.origin);
            blocks.add(cell.getX(), cell.getY(), cell.getZ(), number);
        }
        return new HullBlocks(materials, blocks);
    }

    private static int indexOf(ServerShip ship, BlockPos pos) {
        BlockPos cell = pos.subtract(ship.origin);
        return (cell.getY() * ship.size.getZ() + cell.getZ()) * ship.size.getX() + cell.getX();
    }

    private static BitSet largestPiece(ServerShip ship) {
        BitSet hull = new BitSet();
        BlockPos far = ship.at(ship.size.getX() - 1, ship.size.getY() - 1, ship.size.getZ() - 1);
        for (BlockPos pos : BlockPos.betweenClosed(ship.origin, far)) {
            if (isHull(ship.host.getBlockState(pos), ship.host, pos)) {
                hull.set(indexOf(ship, pos));
            }
        }
        int wide = ship.size.getX();
        int layer = wide * ship.size.getZ();
        int all = layer * ship.size.getY();
        BitSet left = (BitSet) hull.clone();
        BitSet largest = new BitSet();
        IntArrayList open = new IntArrayList();
        for (int start = left.nextSetBit(0); start >= 0 && left.cardinality() > largest.cardinality(); start = left.nextSetBit(start)) {
            BitSet piece = new BitSet();
            left.clear(start);
            open.add(start);
            while (!open.isEmpty()) {
                int cell = open.popInt();
                piece.set(cell);
                int x = cell % wide;
                int z = cell / wide % ship.size.getZ();
                visit(left, open, cell - 1, x > 0);
                visit(left, open, cell + 1, x < wide - 1);
                visit(left, open, cell - wide, z > 0);
                visit(left, open, cell + wide, z < ship.size.getZ() - 1);
                visit(left, open, cell - layer, cell >= layer);
                visit(left, open, cell + layer, cell + layer < all);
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

    /** Rough weights by the sound a block makes: the first flight needs a ship with a sensible centre, not a table. */
    private static EngineWorld.Material materialOf(BlockState state) {
        SoundType sound = state.getSoundType();
        int kilograms = 2000;
        if (sound == SoundType.WOOD || sound == SoundType.CHERRY_WOOD || sound == SoundType.BAMBOO_WOOD || sound == SoundType.NETHER_WOOD) {
            kilograms = 600;
        } else if (sound == SoundType.METAL || sound == SoundType.COPPER || sound == SoundType.NETHERITE_BLOCK) {
            kilograms = 4000; // Hull plates are not cast solid.
        } else if (sound == SoundType.WOOL) {
            kilograms = 100;
        }
        return new EngineWorld.Material(keyOf(state.getBlock()), kilograms, 2.0E7);
    }

    /** FNV-1a over the block's registry name. */
    private static long keyOf(Block block) {
        long hash = 0xcbf29ce484222325L;
        for (byte each : BuiltInRegistries.BLOCK.getKey(block).toString().getBytes(StandardCharsets.UTF_8)) {
            hash = (hash ^ each & 0xff) * 0x100000001b3L;
        }
        return hash;
    }
}
