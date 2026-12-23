package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.item.NeutronItems;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.common.SoundActions;
import net.neoforged.neoforge.event.entity.living.LivingFallEvent;
import net.neoforged.neoforge.fluids.FluidType;

/**
 * The liquid of {@link StillWaterBlock}. One swims, drowns and rows in it as in water, but it is no water to the game: it has no current, runs
 * nowhere, makes no new source, and flowing water does not push it away. It costs nothing at rest, for it never ticks.
 */
public final class StillWater extends Fluid {
    static final float HEIGHT = 14 / 16f;

    static FluidType type() {
        return new FluidType(FluidType.Properties.create().descriptionId("block.neutron.still_water").fallDistanceModifier(0).canExtinguish(true).supportsBoating(true).canHydrate(true)
            .sound(SoundActions.BUCKET_FILL, SoundEvents.BUCKET_FILL).sound(SoundActions.BUCKET_EMPTY, SoundEvents.BUCKET_EMPTY));
    }

    /** Whoever lands in a pond is not hurt. The game does this for water; in a mod's liquid it lessens the fall a tick after one is in, and a shallow pond has a floor before that. */
    public static void onFall(LivingFallEvent event) {
        if (event.getEntity().isInFluidType(NeutronBlocks.STILL_WATER_TYPE.get())) {
            event.setDistance(0);
        }
    }

    @Override
    protected void createFluidStateDefinition(StateDefinition.Builder<Fluid, FluidState> builder) {
        builder.add(StillWaterBlock.LOOK, StillWaterBlock.AXIS);
    }

    @Override
    public FluidType getFluidType() {
        return NeutronBlocks.STILL_WATER_TYPE.get();
    }

    @Override
    public Item getBucket() {
        return NeutronItems.STILL_WATER_BUCKET.get();
    }

    @Override
    protected boolean canBeReplacedWith(FluidState state, BlockGetter level, BlockPos pos, Fluid fluid, Direction direction) {
        return false;
    }

    @Override
    protected Vec3 getFlow(BlockGetter level, BlockPos pos, FluidState state) {
        return Vec3.ZERO;
    }

    @Override
    public int getTickDelay(LevelReader level) {
        return 5;
    }

    @Override
    protected float getExplosionResistance() {
        return 100;
    }

    @Override
    public float getHeight(FluidState state, BlockGetter level, BlockPos pos) {
        return SubLevelAdapter.getNeighborState(level, pos, pos.above()).getBlock() instanceof StillWaterBlock ? 1 : HEIGHT;
    }

    @Override
    public float getOwnHeight(FluidState state) {
        return HEIGHT;
    }

    @Override
    protected BlockState createLegacyBlock(FluidState state) {
        return NeutronBlocks.STILL_WATER.get().defaultBlockState().setValue(StillWaterBlock.LOOK, state.getValue(StillWaterBlock.LOOK)).setValue(StillWaterBlock.AXIS, state.getValue(StillWaterBlock.AXIS));
    }

    @Override
    public boolean isSource(FluidState state) {
        return true;
    }

    @Override
    public int getAmount(FluidState state) {
        return 8;
    }

    @Override
    public VoxelShape getShape(FluidState state, BlockGetter level, BlockPos pos) {
        return Shapes.box(0, 0, 0, 1, getHeight(state, level, pos), 1);
    }
}
