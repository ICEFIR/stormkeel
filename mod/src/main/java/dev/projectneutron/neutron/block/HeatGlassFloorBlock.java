package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.block.ForgeWindow.Cell;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.TransparentBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.FluidState;
import org.jetbrains.annotations.Nullable;

/**
 * Heat glass that lies in a floor over a stream of lava: thick and dark, a whole block that one walks on. Its strips run along `AXIS`, with an
 * iron bar where a pane ends. The four sides say where the glass goes on. As with the upright glass, a hand that lays or breaks a block sets
 * this for the whole floor, see `ForgeWindow`, and whatever else builds it keeps what was given.
 */
public class HeatGlassFloorBlock extends TransparentBlock {
    public static final EnumProperty<Direction.Axis> AXIS = BlockStateProperties.HORIZONTAL_AXIS;

    HeatGlassFloorBlock(Properties properties) {
        super(properties);
        BlockState state = defaultBlockState().setValue(AXIS, Direction.Axis.Z);
        for (Direction side : Direction.Plane.HORIZONTAL) {
            state = state.setValue(PipeBlock.PROPERTY_BY_DIRECTION.get(side), false);
        }
        registerDefaultState(state);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(AXIS, PipeBlock.NORTH, PipeBlock.EAST, PipeBlock.SOUTH, PipeBlock.WEST);
    }

    /** A floor about one of its blocks: cells count to the right along its strips and down beside them, east and south in the world. It reads every block once. */
    private record Floor(Level level, BlockPos start, BlockState glass, Map<Cell, BlockState> read) {
        Floor(Level level, BlockPos start, BlockState glass) {
            this(level, start, glass, new HashMap<>());
        }

        BlockPos pos(Cell at) {
            return glass.getValue(AXIS) == Direction.Axis.X ? start.offset(at.x(), 0, at.y()) : start.offset(at.y(), 0, at.x());
        }

        BlockState get(Cell at) {
            return read.computeIfAbsent(at, cell -> SubLevelAdapter.getNeighborState(level, start, pos(cell)));
        }

        boolean glass(Cell at) {
            return get(at).is(glass.getBlock()) && get(at).getValue(AXIS) == glass.getValue(AXIS);
        }

        @Nullable Set<Cell> opening(Cell from) {
            return ForgeWindow.opening(from, this::glass);
        }

        Set<Cell> lay(Cell from) {
            Set<Cell> cells = opening(from);
            if (cells == null) {
                return Set.of();
            }
            boolean east = glass.getValue(AXIS) == Direction.Axis.X;
            ForgeWindow.floor(cells).forEach((at, on) -> {
                BlockState now = get(at).setValue(east ? PipeBlock.WEST : PipeBlock.NORTH, on.back()).setValue(east ? PipeBlock.EAST : PipeBlock.SOUTH, on.forth())
                    .setValue(east ? PipeBlock.NORTH : PipeBlock.WEST, on.up()).setValue(east ? PipeBlock.SOUTH : PipeBlock.EAST, on.down());
                if (now != get(at)) {
                    level.setBlock(pos(at), now, ForgeWindow.QUIET);
                }
            });
            return cells;
        }
    }

    /** Runs the way one looks, or on from the glass it is put against; nowhere if the floor would become too large. */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        Direction face = context.getClickedFace();
        BlockState on = SubLevelAdapter.getNeighborState(context.getLevel(), pos, pos.relative(face.getOpposite()));
        BlockState state = defaultBlockState().setValue(AXIS, on.is(this) && face.getAxis().isHorizontal() ? on.getValue(AXIS) : context.getHorizontalDirection().getAxis());
        return new Floor(context.getLevel(), pos, state).opening(ForgeWindow.HERE) == null ? null : state;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide) {
            new Floor(level, pos, state).lay(ForgeWindow.HERE);
        }
    }

    @Override
    public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player, boolean willHarvest, FluidState fluid) {
        boolean gone = super.onDestroyedByPlayer(state, level, pos, player, willHarvest, fluid);
        if (gone && !level.isClientSide) {
            Floor floor = new Floor(level, pos, state);
            Set<Cell> done = new HashSet<>();
            for (Cell at : new Cell[] {ForgeWindow.HERE.to(1, 0), ForgeWindow.HERE.to(-1, 0), ForgeWindow.HERE.to(0, 1), ForgeWindow.HERE.to(0, -1)}) {
                if (!done.contains(at) && floor.glass(at)) {
                    done.addAll(floor.lay(at));
                }
            }
        }
        return gone;
    }

    /** Between two blocks of one floor there is nothing to see. */
    @Override
    protected boolean skipRendering(BlockState state, BlockState other, Direction side) {
        return side.getAxis().isHorizontal() && other.is(this);
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return true;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        BlockState out = state;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            out = out.setValue(PipeBlock.PROPERTY_BY_DIRECTION.get(rotation.rotate(side)), state.getValue(PipeBlock.PROPERTY_BY_DIRECTION.get(side)));
        }
        return rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90 ? out.cycle(AXIS) : out;
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        BlockState out = state;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            out = out.setValue(PipeBlock.PROPERTY_BY_DIRECTION.get(mirror.mirror(side)), state.getValue(PipeBlock.PROPERTY_BY_DIRECTION.get(side)));
        }
        return out;
    }
}
