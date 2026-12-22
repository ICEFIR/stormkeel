package dev.projectneutron.neutron.block.line;

import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.line.LineBlock.Strand;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * Where lines meet. Every line has ends on the edges of its face; two of one family join where their ends are at the same
 * point in the world. That one rule covers straight runs, corners, crossings, inner and outer corners, slabs and slopes.
 * Where one ends straight above another, by up to a block, the lower one climbs to it.
 *
 * `scripts/ship_parts/lines.py` follows the same rules for the ship previews; `line_joints.json` holds both to the same cases.
 */
public final class Joints {
    /**
     * What a line does at one edge: it runs up to it, and may climb from there or fill the notch of an outer corner. Where it ends
     * at a crystal instead of another line, `gap` says how far behind the edge the crystal stands; the line runs on over that.
     */
    public record Arm(int climb, boolean wrap, @Nullable Integer gap) {
        static final Arm PLAIN = new Arm(0, false);

        public Arm(int climb, boolean wrap) {
            this(climb, wrap, null);
        }

    }

    /** A line with the edges where it goes on. */
    public record Piece(Strand strand, Map<Direction, Arm> arms) {}

    private enum End { WHOLE, HALF, FLANK }

    /** The end of a line, in sixteenths of the world. */
    private record Port(Strand strand, Direction toward, End end, Vec3i at, BlockPos space) {
        boolean meets(Port other) {
            return end == End.FLANK ? other.end == End.WHOLE : other.end == End.FLANK ? end == End.WHOLE : end == other.end;
        }
    }

    /**
     * How far away, along each axis, a changed block can still change a joint: two spaces from a line to the end it meets, two
     * more to one that this end may meet instead, and one to the support of that.
     */
    public static final int REACH = 5;

    /** The foot of a crystal may stand this far behind the edge. */
    private static final int WIDEST_GAP = 3;

    private Joints() {}

    /**
     * Whether a change of one block can change how lines around it are drawn: it is a line that lies elsewhere now or is of another family, or the
     * support of one and its surface moved. A line that only shines differently changes no joint.
     */
    public static boolean moved(BlockGetter level, BlockPos pos, BlockState old, BlockState now) {
        LineBlock was = old.getBlock() instanceof LineBlock line ? line : null, is = now.getBlock() instanceof LineBlock line ? line : null;
        if (was != null && is != null && !was.family().equals(is.family()) || (was != null || is != null) && !strands(level, pos, old).equals(strands(level, pos, now))) {
            return true;
        }
        for (Direction face : Direction.values()) {   // of the line's space, seen from the line
            BlockPos space = pos.relative(face.getOpposite());
            BlockState near = SubLevelAdapter.getNeighborState(level, pos, space);
            if (near.getBlock() instanceof LineBlock line && line.strands(level, space, near).stream().anyMatch(strand -> strand.face() == face)
                && !Objects.equals(Surface.behind(level, space, face, old), Surface.behind(level, space, face, now))) {
                return true;
            }
        }
        return false;
    }

    private static List<Strand> strands(BlockGetter level, BlockPos pos, BlockState state) {
        return state.getBlock() instanceof LineBlock line ? line.strands(level, pos, state) : List.of();
    }

    public static List<Piece> of(BlockGetter level, BlockPos pos, BlockState state) {
        List<Piece> pieces = new ArrayList<>();
        if (!(state.getBlock() instanceof LineBlock line)) {
            return pieces;
        }
        for (Strand strand : line.strands(level, pos, state)) {
            Map<Direction, Arm> arms = new EnumMap<>(Direction.class);
            for (Port port : ports(pos, strand)) {
                Arm arm = arm(level, line.family(), port);
                if (arm != null) {
                    arms.put(port.toward, arm);
                }
            }
            Map<Direction, Arm> joined = Map.copyOf(arms);
            crystals(level, line.family(), pos, strand).forEach((toward, gap) -> {
                if (joined.isEmpty() || joined.size() == 1 && joined.containsKey(toward.getOpposite())) {
                    arms.put(toward, new Arm(0, false, gap));
                }
            });
            pieces.add(new Piece(strand, arms));
        }
        return pieces;
    }

    /** Whether there is a crystal ahead of any line in this space: a quick look, before asking `of` which of them end there. */
    static boolean nearCrystal(BlockGetter level, String family, BlockPos pos, List<Strand> strands) {
        return strands.stream().anyMatch(strand -> !crystals(level, family, pos, strand).isEmpty());
    }

    private static Map<Direction, Integer> crystals(BlockGetter level, String family, BlockPos pos, Strand strand) {
        Map<Direction, Integer> out = new EnumMap<>(Direction.class);
        for (Port port : ports(pos, strand)) {
            Integer gap = port.end == End.FLANK ? null : crystal(level, family, port);
            if (gap != null) {
                out.put(port.toward, gap);
            }
        }
        return out;
    }

    /**
     * How far behind the edge a crystal stands that a line may end at, if there is one straight ahead, on or in the same ground. A line
     * that only passes a crystal keeps its side closed. Which blocks count is up to the tag named after the family; without one, none do.
     */
    private static @Nullable Integer crystal(BlockGetter level, String family, Port port) {
        Strand strand = port.strand;
        double height = 1.5 - strand.surface().at(port.toward);   // just above the surface, where the line is
        BlockPos space = height < 0 ? port.space.relative(port.toward).relative(strand.face()) : port.space.relative(port.toward);
        BlockState state = SubLevelAdapter.getNeighborState(level, port.space, space);
        if (!state.is(TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, family + "_ends")))) {
            return null;
        }
        Vec3 at = new Vec3(0.5, 0.5, 0.5).relative(strand.face().getOpposite(), (height < 0 ? height + 16 : height) / 16 - 0.5);
        at = strand.side() == null ? at : at.relative(strand.side(), 4.5 / 16);   // within the half, and on no edge of a foot
        Direction.Axis along = port.toward.getAxis(), a = Direction.Axis.values()[(along.ordinal() + 1) % 3], b = Direction.Axis.values()[(along.ordinal() + 2) % 3];
        VoxelShape shape = state.getShape(level, space);
        double gap = 16 * (port.toward.getAxisDirection() == Direction.AxisDirection.POSITIVE ? shape.min(along, at.get(a), at.get(b)) : 1 - shape.max(along, at.get(a), at.get(b)));
        return gap < 0 || gap > WIDEST_GAP ? null : (Integer) (int) Math.round(gap);
    }

    private static @Nullable Arm arm(BlockGetter level, String family, Port port) {
        List<Port> near = near(level, family, port);
        Port same = meeting(port, near, 0);
        if (same != null) {   // on an outer corner the line on the lower-numbered face fills the notch
            boolean outer = same.strand.face() == port.toward.getOpposite() && !same.space.equals(port.space);
            return outer && port.strand.face().ordinal() < same.strand.face().ordinal() ? new Arm(0, true) : Arm.PLAIN;
        }
        for (int climb = 1; climb <= 16; climb++) {
            Port above = meeting(port, near, climb);
            if (above != null && meeting(above, near(level, family, above), 0) == null) {
                return new Arm(climb, false);
            }
        }
        for (int drop = 1; drop <= 16; drop++) {
            for (Port below : near) {
                if (meeting(below, List.of(port), drop) != null && meeting(below, near(level, family, below), 0) == null) {
                    return Arm.PLAIN;
                }
            }
        }
        return null;
    }

    /** An end that `port` joins `climb` sixteenths further out from its own support; climbing ends on a line facing it, or on one that runs up the same wall. */
    private static @Nullable Port meeting(Port port, List<Port> near, int climb) {
        Vec3i at = port.at.relative(port.strand.face().getOpposite(), climb);
        for (Port other : near) {
            boolean faces = climb == 0
                || other.strand.face() == port.strand.face() && other.toward == port.toward.getOpposite()
                || other.strand.face() == port.toward && other.toward == port.strand.face();
            if (faces && other.at.equals(at) && port.meets(other) && !(other.space.equals(port.space) && other.strand.equals(port.strand))) {
                return other;
            }
        }
        return null;
    }

    private static List<Port> near(BlockGetter level, String family, Port port) {
        Direction face = port.strand.face();
        BlockPos pos = port.space;
        BlockPos next = pos.relative(port.toward);
        Set<BlockPos> spaces = new LinkedHashSet<>(List.of(pos, next, next.relative(face), next.relative(face.getOpposite()), pos.relative(face), pos.relative(face.getOpposite())));
        if (port.strand.surface().at(port.toward) == 16) {   // over the top edge of a steep slope
            spaces.add(next.relative(face, 2));
        }
        spaces.add(next.relative(port.toward).relative(face));
        List<Port> out = new ArrayList<>();
        for (BlockPos space : spaces) {
            BlockState state = SubLevelAdapter.getNeighborState(level, pos, space);
            if (state.getBlock() instanceof LineBlock line && line.family().equals(family)) {
                line.strands(level, space, state).forEach(strand -> out.addAll(ports(space, strand)));
            }
        }
        return out;
    }

    private static List<Port> ports(BlockPos space, Strand strand) {
        List<Port> out = new ArrayList<>();
        for (Direction toward : Direction.values()) {
            if (toward.getAxis() == strand.face().getAxis() || toward == strand.side()) {
                continue;
            }
            Vec3i at = new Vec3i(16 * space.getX() + 8, 16 * space.getY() + 8, 16 * space.getZ() + 8)
                .relative(strand.face(), 8 + strand.surface().at(toward)).relative(toward, 8);
            End end = strand.side() == null ? End.WHOLE : toward == strand.side().getOpposite() ? End.FLANK : End.HALF;
            out.add(new Port(strand, toward, end, end == End.HALF ? at.relative(strand.side(), 6) : at, space));
        }
        return out;
    }
}
