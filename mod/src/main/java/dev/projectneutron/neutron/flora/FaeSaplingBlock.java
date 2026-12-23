package dev.projectneutron.neutron.flora;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

/** Grows into one of the trees of its kind, turned to any side, as soon as one of them has room. */
public class FaeSaplingBlock extends LowFlowerBlock implements BonemealableBlock {
    private final FaeCherry.Kind kind;

    FaeSaplingBlock(FaeCherry.Kind kind, Properties properties) {
        super(new FaeFlora.Row(kind.id() + "_sapling", "low", 0, "fae_soil", 0), 14, properties);
        this.kind = kind;
    }

    @Override
    protected MapCodec<? extends FaeSaplingBlock> codec() {
        return simpleCodec(p -> new FaeSaplingBlock(kind, p));
    }

    @Override
    protected void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (random.nextInt(14) == 0 && level.getMaxLocalRawBrightness(pos.above()) >= 9) {
            grow(level, pos, random);
        }
    }

    /** Tries every shape in every turn, in a drawn order, and plants the first that has room. */
    public boolean grow(ServerLevel level, BlockPos foot, RandomSource random) {
        List<String> shapes = Util.toShuffledList(FaeCherry.trees().keySet().stream(), random);
        for (String shape : shapes) {
            for (Rotation turn : Util.toShuffledList(Stream.of(Rotation.values()), random)) {
                Map<BlockPos, BlockState> tree = tree(shape, turn, foot);
                if (tree.keySet().stream().allMatch(at -> at.equals(foot) || free(level, foot, at))) {
                    plant(level, tree);
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean free(Level level, BlockPos foot, BlockPos at) {
        BlockState there = SubLevelAdapter.getNeighborState(level, foot, at);
        return !level.isOutsideBuildHeight(at) && !there.is(Blocks.VOID_AIR) && (there.isAir() || there.canBeReplaced() && there.getFluidState().isEmpty());
    }

    /** The blocks of a tree by place, not yet joined. */
    public Map<BlockPos, BlockState> tree(String shape, Rotation turn, BlockPos foot) {
        Map<BlockPos, BlockState> tree = new LinkedHashMap<>();
        for (FaeCherry.Piece piece : FaeCherry.trees().get(shape)) {
            tree.put(foot.offset(piece.at().rotate(turn)), (piece.form() == null ? kind.crown().get().defaultBlockState()
                : kind.trunk().get().defaultBlockState().setValue(TrunkBlock.FORM, piece.form()).setValue(TrunkBlock.FACING, turn.rotate(piece.way()))));
        }
        return tree;
    }

    /** Puts a tree into the world, its shelves joined among themselves and with what already stands beside them. */
    public static void plant(ServerLevel level, Map<BlockPos, BlockState> tree) {
        tree.replaceAll((at, state) -> {
            if (state.getBlock() instanceof ShelfBlock) {
                for (Direction way : Direction.values()) {
                    state = state.setValue(ShelfBlock.JOINS.get(way), tree.containsKey(at.relative(way)) || ShelfBlock.goesOn(SubLevelAdapter.getNeighborState(level, at, at.relative(way))));
                }
            }
            return state;
        });
        tree.forEach((at, state) -> level.setBlock(at, state, Block.UPDATE_ALL));
    }

    @Override
    public boolean isValidBonemealTarget(LevelReader level, BlockPos pos, BlockState state) {
        return true;
    }

    @Override
    public boolean isBonemealSuccess(Level level, RandomSource random, BlockPos pos, BlockState state) {
        return random.nextFloat() < 0.45f;
    }

    @Override
    public void performBonemeal(ServerLevel level, RandomSource random, BlockPos pos, BlockState state) {
        grow(level, pos, random);
    }
}
