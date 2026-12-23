package dev.projectneutron.ships;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.fluids.tank.FluidTankBlockEntity;
import com.simibubi.create.content.kinetics.base.HorizontalKineticBlock;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.kinetics.belt.item.BeltConnectorItem;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlock;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.simibubi.create.content.logistics.funnel.BeltFunnelBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;

/**
 * The 16 x 8 x 16 test ship. Line one: motor, shaft, gearbox, cogwheels, pump, pipes, two tanks. Line two: chest,
 * funnel, belt under a press, depot, funnel, chest; it turns iron ingots into iron sheets.
 */
public final class DemoDeck {
    public static final Vec3i SIZE = new Vec3i(16, 8, 16);
    public static final int INGOTS = 16;
    public static final int WATER = 6000;
    public static final int MOTOR_SPEED = 64;

    public static final Vec3i MOTOR = new Vec3i(1, 1, 2);
    public static final Vec3i SHAFT = new Vec3i(2, 1, 2);
    public static final Vec3i GEARBOX = new Vec3i(4, 1, 2);
    public static final Vec3i COG = new Vec3i(5, 1, 3);
    public static final Vec3i PUMP = new Vec3i(6, 1, 3);
    public static final Vec3i SOURCE_TANK = new Vec3i(6, 1, 1);
    public static final Vec3i TARGET_TANK = new Vec3i(6, 1, 6);
    public static final Vec3i BELT_MOTOR = new Vec3i(3, 1, 11);
    public static final Vec3i BELT_START = new Vec3i(3, 1, 10);
    public static final Vec3i BELT_END = new Vec3i(8, 1, 10);
    public static final Vec3i PRESS = new Vec3i(6, 3, 10);
    public static final Vec3i PRESS_MOTOR = new Vec3i(6, 3, 9);
    public static final Vec3i INPUT_CHEST = new Vec3i(4, 2, 9);
    public static final Vec3i DEPOT = new Vec3i(9, 1, 10);
    public static final Vec3i OUTPUT_CHEST = new Vec3i(10, 2, 10);

    private final Level level;
    private final BlockPos origin;

    public DemoDeck(Level level, BlockPos origin) {
        this.level = level;
        this.origin = origin;
    }

    public static DemoDeck on(ServerShip ship) {
        return new DemoDeck(ship.host, ship.origin);
    }

    public BlockPos at(Vec3i local) {
        return origin.offset(local);
    }

    private void set(Vec3i local, BlockState state) {
        level.setBlockAndUpdate(at(local), state);
    }

    public DemoDeck build() {
        for (int x = 0; x < SIZE.getX(); x++) {
            for (int z = 0; z < SIZE.getZ(); z++) {
                set(new Vec3i(x, 0, z), (x + z) % 2 == 0 ? Blocks.SMOOTH_STONE.defaultBlockState() : Blocks.SPRUCE_PLANKS.defaultBlockState());
            }
        }
        buildFluidLine();
        buildItemLine();
        return this;
    }

    private void buildFluidLine() {
        BlockState shaftX = AllBlocks.SHAFT.getDefaultState().setValue(BlockStateProperties.AXIS, Direction.Axis.X);
        BlockState cogZ = AllBlocks.COGWHEEL.getDefaultState().setValue(BlockStateProperties.AXIS, Direction.Axis.Z);
        BlockState pipeZ = AllBlocks.FLUID_PIPE.getDefaultState()
            .setValue(BlockStateProperties.NORTH, true).setValue(BlockStateProperties.SOUTH, true)
            .setValue(BlockStateProperties.EAST, false).setValue(BlockStateProperties.WEST, false)
            .setValue(BlockStateProperties.UP, false).setValue(BlockStateProperties.DOWN, false);
        motor(MOTOR, Direction.EAST, MOTOR_SPEED);
        set(SHAFT, shaftX);
        set(new Vec3i(3, 1, 2), shaftX);
        set(GEARBOX, AllBlocks.GEARBOX.getDefaultState().setValue(BlockStateProperties.AXIS, Direction.Axis.Y));
        set(new Vec3i(4, 1, 3), cogZ);
        set(COG, cogZ);
        set(SOURCE_TANK, AllBlocks.FLUID_TANK.getDefaultState());
        set(new Vec3i(6, 1, 2), pipeZ);
        set(PUMP, AllBlocks.MECHANICAL_PUMP.getDefaultState().setValue(BlockStateProperties.FACING, Direction.SOUTH));
        set(new Vec3i(6, 1, 4), pipeZ);
        set(new Vec3i(6, 1, 5), pipeZ);
        set(TARGET_TANK, AllBlocks.FLUID_TANK.getDefaultState());
        tank(SOURCE_TANK).getTankInventory().fill(new FluidStack(Fluids.WATER, WATER), FluidAction.EXECUTE);
    }

    private void buildItemLine() {
        BlockState shaftZ = AllBlocks.SHAFT.getDefaultState().setValue(BlockStateProperties.AXIS, Direction.Axis.Z);
        set(BELT_START, shaftZ);
        set(BELT_END, shaftZ);
        BeltConnectorItem.createBelts(level, at(BELT_START), at(BELT_END));
        motor(BELT_MOTOR, Direction.NORTH, 32);
        set(PRESS, AllBlocks.MECHANICAL_PRESS.getDefaultState().setValue(HorizontalKineticBlock.HORIZONTAL_FACING, Direction.SOUTH));
        motor(PRESS_MOTOR, Direction.SOUTH, 256);
        set(DEPOT, AllBlocks.DEPOT.getDefaultState());
        set(new Vec3i(9, 1, 9), Blocks.SPRUCE_PLANKS.defaultBlockState());
        set(INPUT_CHEST, Blocks.BARREL.defaultBlockState());
        set(OUTPUT_CHEST, Blocks.BARREL.defaultBlockState());
        set(new Vec3i(4, 2, 10), AllBlocks.ANDESITE_BELT_FUNNEL.getDefaultState()
            .setValue(BeltFunnelBlock.HORIZONTAL_FACING, Direction.SOUTH).setValue(BeltFunnelBlock.SHAPE, BeltFunnelBlock.Shape.PUSHING));
        set(new Vec3i(9, 2, 10), AllBlocks.ANDESITE_BELT_FUNNEL.getDefaultState()
            .setValue(BeltFunnelBlock.HORIZONTAL_FACING, Direction.WEST).setValue(BeltFunnelBlock.SHAPE, BeltFunnelBlock.Shape.PULLING));
        ((Container) level.getBlockEntity(at(INPUT_CHEST))).setItem(0, new ItemStack(Items.IRON_INGOT, INGOTS));
    }

    private void motor(Vec3i local, Direction facing, int speed) {
        set(local, AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(CreativeMotorBlock.FACING, facing));
        ((CreativeMotorBlockEntity) level.getBlockEntity(at(local))).getBehaviour(
            com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour.TYPE
        ).setValue(speed);
    }

    public FluidTankBlockEntity tank(Vec3i local) {
        return (FluidTankBlockEntity) level.getBlockEntity(at(local));
    }

    public int water(Vec3i local) {
        return tank(local).getTankInventory().getFluidAmount();
    }

    public float speed(Vec3i local) {
        return level.getBlockEntity(at(local)) instanceof KineticBlockEntity kinetic ? kinetic.getSpeed() : 0;
    }

    public int count(Vec3i chest, Item item) {
        return ((Container) level.getBlockEntity(at(chest))).countItem(item);
    }
}
