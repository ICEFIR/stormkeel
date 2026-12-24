package dev.projectneutron.ships;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;

/** Something that moves a ship: a full cube, because the engine knows no other blocks. */
class ShipPartBlock extends Block {
    /** Its {@code id} in {@code config/balance/drives.toml}. */
    final int make;

    ShipPartBlock(int make, Properties properties) {
        super(properties);
        this.make = make;
    }

    /** Which way the ship is pushed. A lift core pushes up however the ship lies. */
    Direction way(BlockState state) {
        return Direction.UP;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!(level instanceof ShipHostLevel) || !(placer instanceof ServerPlayer player)) {
            return;
        }
        ServerShip ship = ServerShips.get().byHostPos(pos.getX(), pos.getZ());
        ShipFleet fleet = ship == null ? null : ServerShips.get().fleet(ship.world);
        if (fleet != null && fleet.carries(ship)) {
            player.displayClientMessage(Component.translatable("message.neutron_ships.part_waits", getName()), true);
        }
    }

    /** One that pushes the ship the way it faces. Placed, it pushes where the player looks. */
    static class Facing extends ShipPartBlock {
        static final DirectionProperty FACING = BlockStateProperties.FACING;

        Facing(int make, Properties properties) {
            super(make, properties);
            registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
        }

        @Override
        Direction way(BlockState state) {
            return state.getValue(FACING);
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACING);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState().setValue(FACING, context.getNearestLookingDirection());
        }

        @Override
        protected BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        }

        @Override
        protected BlockState mirror(BlockState state, Mirror mirror) {
            return state.rotate(mirror.getRotation(state.getValue(FACING)));
        }
    }

    /** A rudder or a fin: placed along the ship, it pushes to the sides. */
    static final class Blade extends Facing {
        Blade(int make, Properties properties) {
            super(make, properties);
        }

        @Override
        Direction way(BlockState state) {
            Direction along = super.way(state);
            return along.getAxis().isVertical() ? Direction.EAST : along.getClockWise();
        }
    }
}
