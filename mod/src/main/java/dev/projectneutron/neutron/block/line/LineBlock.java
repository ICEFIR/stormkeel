package dev.projectneutron.neutron.block.line;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/** A thin line that joins its neighbours by itself. Nothing about its joints is stored: `Joints` works them out from where the lines end. */
public interface LineBlock {
    /** Lines join only within their family, such as whole and half conduits. */
    String family();

    /** The lines of one space, each lying on one of its faces. */
    List<Strand> strands(BlockGetter level, BlockPos pos, BlockState state);

    /**
     * A line on a face. A whole one runs through the middle and can join on all four edges; a half one lies against `side`,
     * runs along it, and meets whole ones on the opposite edge.
     */
    record Strand(Direction face, @Nullable Direction side, Surface surface) {}
}
