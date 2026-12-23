package dev.projectneutron.neutron.flora;

import com.mojang.serialization.MapCodec;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/** A shelf of blossoms. On every side it knows whether the tree goes on there: nothing is drawn between two shelves, and strands hang only from an open underside. */
public class ShelfBlock extends Block {
    static final Map<Direction, BooleanProperty> JOINS = PipeBlock.PROPERTY_BY_DIRECTION;
    private static final int SELDOM = 40;   // one petal in so many visits by the game
    private final Supplier<SimpleParticleType> petal;

    ShelfBlock(Supplier<SimpleParticleType> petal, Properties properties) {
        super(properties);
        this.petal = petal;
        BlockState state = defaultBlockState();
        for (BooleanProperty join : JOINS.values()) {
            state = state.setValue(join, false);
        }
        registerDefaultState(state);
    }

    @Override
    protected MapCodec<ShelfBlock> codec() {
        return simpleCodec(p -> new ShelfBlock(petal, p));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        JOINS.values().forEach(builder::add);
    }

    private static boolean goesOn(BlockState neighbor) {
        return neighbor.getBlock() instanceof ShelfBlock || neighbor.getBlock() instanceof TrunkBlock;
    }

    static BlockState joined(BlockState state, BlockGetter level, BlockPos pos) {
        for (Direction way : Direction.values()) {
            state = state.setValue(JOINS.get(way), goesOn(SubLevelAdapter.getNeighborState(level, pos, pos.relative(way))));
        }
        return state;
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return joined(defaultBlockState(), context.getLevel(), context.getClickedPos());
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction way, BlockState neighbor, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return state.setValue(JOINS.get(way), goesOn(neighbor));
    }

    /** Lets a petal go now and then, where it has room to fall. The player's particle setting thins them out. */
    @Override
    public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
        if (!state.getValue(JOINS.get(Direction.DOWN)) && random.nextInt(SELDOM) == 0 && SubLevelAdapter.getNeighborState(level, pos, pos.below()).isAir()) {
            level.addParticle(petal.get(), pos.getX() + random.nextDouble(), pos.getY() - 0.05, pos.getZ() + random.nextDouble(), 0, 0, 0);
        }
    }

    @Override
    protected boolean skipRendering(BlockState state, BlockState beside, Direction way) {
        return beside.getBlock() instanceof ShelfBlock || super.skipRendering(state, beside, way);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        BlockState turned = state;
        for (Direction way : Direction.Plane.HORIZONTAL) {
            turned = turned.setValue(JOINS.get(rotation.rotate(way)), state.getValue(JOINS.get(way)));
        }
        return turned;
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        BlockState turned = state;
        for (Direction way : Direction.Plane.HORIZONTAL) {
            turned = turned.setValue(JOINS.get(mirror.mirror(way)), state.getValue(JOINS.get(way)));
        }
        return turned;
    }
}
