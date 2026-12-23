package dev.projectneutron.neutron.module;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import org.joml.Vector3d;

/**
 * How a block lies since it was placed: where its north points now, and whether it was mirrored. A ship may land turned and a copy may
 * be mirrored; the game then turns the block's state but not its data. The data is saved with the lie it had, so whoever loads it can
 * tell the two apart and turn it as well.
 */
record Lie(Direction ahead, boolean mirrored) {
    static final DirectionProperty AHEAD = DirectionProperty.create("ahead", Direction.Plane.HORIZONTAL);
    static final BooleanProperty MIRRORED = BooleanProperty.create("mirrored");

    static Lie of(BlockState state) {
        return new Lie(state.getValue(AHEAD), state.getValue(MIRRORED));
    }

    static BlockState asPlaced(BlockState state) {
        return state.setValue(AHEAD, Direction.NORTH).setValue(MIRRORED, false);
    }

    static BlockState rotate(BlockState state, Rotation by) {
        return state.setValue(AHEAD, by.rotate(state.getValue(AHEAD)));
    }

    static BlockState mirror(BlockState state, Mirror by) {
        return by == Mirror.NONE ? state : state.setValue(AHEAD, by.mirror(state.getValue(AHEAD))).setValue(MIRRORED, !state.getValue(MIRRORED));
    }

    private Direction right() {
        return mirrored ? ahead.getCounterClockWise() : ahead.getClockWise();
    }

    /** Where something lies now that lay at `v` when the lie was `before`. */
    Vector3d from(Lie before, Vector3d v) {
        Vector3d a = Turned.step(before.ahead), r = Turned.step(before.right());
        double along = v.dot(a), across = v.dot(r);
        return Turned.step(ahead).mul(along).add(Turned.step(right()).mul(across)).add(0, v.y, 0);
    }

    BlockPos from(Lie before, BlockPos v) {
        Vector3d now = from(before, new Vector3d(v.getX(), v.getY(), v.getZ()));
        return BlockPos.containing(Math.rint(now.x), Math.rint(now.y), Math.rint(now.z));
    }

    void save(CompoundTag tag) {
        tag.putInt("lie", ahead.get2DDataValue() | (mirrored ? 4 : 0));
    }

    /** The lie the data was saved in; without one it is taken as it is. */
    Lie saved(CompoundTag tag) {
        int lie = tag.getInt("lie");
        return tag.contains("lie") ? new Lie(Direction.from2DDataValue(lie & 3), (lie & 4) != 0) : this;
    }
}
