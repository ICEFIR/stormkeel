package dev.projectneutron.neutron.module;

import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.item.NeutronItems;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/** The game's level as a place for modules. It keeps nothing: every body is a block entity. */
public final class LevelSite extends Site {
    private final Level level;

    public LevelSite(Level level) {
        this.level = level;
    }

    @Override
    boolean loaded(BlockPos at) {
        return level.isLoaded(at);
    }

    @Override
    @Nullable Fills at(BlockPos from, BlockPos space) {
        if (!level.isLoaded(space) || level.isOutsideBuildHeight(space)) {
            return null;
        }
        BlockState state = state(from, space);
        if (state.is(NeutronBlocks.MODULE_BODY.get())) {
            return level.getBlockEntity(space) instanceof ModuleBodyEntity body ? body.fills() : Fills.NONE;
        }
        return state.isAir() && !state.is(Blocks.VOID_AIR) ? Fills.NONE : null;
    }

    @Override
    void write(BlockPos space, Fills fills) {
        BlockState before = level.getBlockState(space);
        if (fills.parts().isEmpty()) {
            level.setBlock(space, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            return;
        }
        if (before.isAir()) {
            level.setBlock(space, NeutronBlocks.MODULE_BODY.get().defaultBlockState(), Block.UPDATE_KNOWN_SHAPE);   // told to clients once it is filled
        }
        if (level.getBlockEntity(space) instanceof ModuleBodyEntity body) {
            body.set(fills, before);
        }
    }

    /** The owner of a part in a space, if it is loaded, aboard the same ship and has a use for the space. */
    @Nullable BodyOwner owner(BlockPos space, Part part) {
        BlockPos at = part.owner();
        return level.isLoaded(at) && !state(space, at).is(Blocks.VOID_AIR) && level.getBlockEntity(at) instanceof BodyOwner owner && (level.isClientSide || owner.owns(space, part.number())) ? owner : null;
    }

    @Override
    boolean owned(BlockPos space, Part part) {
        return owner(space, part) != null;
    }

    @Override
    BodyWork work() {
        return BodyWork.of((ServerLevel) level);   // a client does no work and knows nothing of it
    }

    @Override
    long time() {
        return level.getGameTime();
    }

    @Override
    boolean looksOnly() {
        return level.isClientSide;
    }

    @Override
    BlockState state(BlockPos from, BlockPos at) {
        return SubLevelAdapter.getNeighborState(level, from, at);
    }

    /** Also water, plants and torches: no body could be put there. */
    @Override
    VoxelShape shape(BlockPos from, BlockPos at) {
        BlockState state = state(from, at);
        if (state.isAir()) {
            return Shapes.empty();
        }
        VoxelShape shape = state.getCollisionShape(level, at);
        return !state.getFluidState().isEmpty() ? Shapes.block() : shape.isEmpty() ? state.getShape(level, at) : shape;
    }

    @Override
    VoxelShape wall(BlockPos from, BlockPos at) {
        BlockState state = level.isLoaded(at) ? state(from, at) : Blocks.AIR.defaultBlockState();
        return state.is(NeutronBlocks.MODULE_BODY.get()) ? Shapes.empty() : state.getCollisionShape(level, at);
    }

    @Override
    @Nullable PlateKeeper keeper(BlockPos from, BlockPos at) {
        return level.isLoaded(at) && state(from, at).is(NeutronBlocks.MODULE_BODY.get()) && level.getBlockEntity(at) instanceof ModuleBodyEntity body ? body.plates() : null;
    }

    @Override
    void lookAtPlates(BlockPos keeper, int ticks) {
        level.scheduleTick(keeper, NeutronBlocks.MODULE_BODY.get(), ticks);
    }

    @Override
    void dropPlates(BlockPos at, int count) {
        for (int left = count, most = new ItemStack(NeutronItems.ARMOR_PLATE.get()).getMaxStackSize(); left > 0; left -= most) {
            Block.popResource(level, at, new ItemStack(NeutronItems.ARMOR_PLATE.get(), Math.min(left, most)));
        }
    }

    @Override
    boolean signal(BlockPos from, BlockPos at) {
        return SubLevelAdapter.hasSignal(level, from, at);
    }

    @Override
    List<AABB> creatures(BlockPos from, AABB area) {
        return SubLevelAdapter.creaturesNear(level, from, area);
    }

    @Override
    Vec3 down(BlockPos from) {
        return SubLevelAdapter.downAt(level, from);
    }
}
