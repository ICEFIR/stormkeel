package dev.projectneutron.neutron.block;

import dev.projectneutron.neutron.block.ForgeFrameBlock.Opening;
import dev.projectneutron.neutron.block.ForgeFrameBlock.Plate;
import dev.projectneutron.neutron.compat.SubLevelAdapter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * The one rule for windows of heat glass and the frame round them; `scripts/ship_parts/forge_windows.py` has the same, and a test holds
 * both against one file.
 *
 * An opening is all glass of one kind that touches side by side in one wall. The box round it is cut into as few columns and rows as will
 * do, none wider than four blocks and as even as can be, the longer ones first. So bars run straight through, whatever outline it has.
 */
final class ForgeWindow {
    static final int PANE = 4;
    /** So wide and high an opening may be; glass that would make it larger cannot be placed. */
    static final int LONGEST = 64;
    /** Quiet: only clients need to know, and no neighbour changes its shape for it. */
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private ForgeWindow() {}

    /** A place in a wall seen from its front: steps to the right and down. */
    record Cell(int x, int y) {
        Cell to(int right, int down) {
            return new Cell(x + right, y + down);
        }
    }

    /** To which sides the pane of a block goes on, and which part of a gleam it shows. */
    record Pane(boolean left, boolean right, boolean up, boolean down, int gleam) {}

    record Beam(Opening opening, Plate plate) {}

    /** All glass that hangs together with a cell, or nothing if that is too large. Each cell is looked at once. */
    static @Nullable Set<Cell> opening(Cell start, Predicate<Cell> glass) {
        Set<Cell> seen = new HashSet<>(Set.of(start)), found = new LinkedHashSet<>(Set.of(start));
        Deque<Cell> todo = new ArrayDeque<>(Set.of(start));
        int x0 = start.x, x1 = x0, y0 = start.y, y1 = y0;
        while (!todo.isEmpty()) {
            Cell at = todo.pop();
            x0 = Math.min(x0, at.x);
            x1 = Math.max(x1, at.x);
            y0 = Math.min(y0, at.y);
            y1 = Math.max(y1, at.y);
            if (Math.max(x1 - x0, y1 - y0) >= LONGEST) {
                return null;
            }
            for (Cell next : new Cell[] {at.to(1, 0), at.to(-1, 0), at.to(0, 1), at.to(0, -1)}) {
                if (seen.add(next) && glass.test(next)) {
                    found.add(next);
                    todo.push(next);
                }
            }
        }
        return found;
    }

    /** Where a place lies in a row cut into panes: number of the pane, place in it, and whether it ends there. */
    record Cut(int pane, int inside, boolean last) {
        static Cut of(int at, int length) {
            int pane = 0;
            while (start(pane + 1, length) <= at) {
                pane++;
            }
            return new Cut(pane, at - start(pane, length), at + 1 == start(pane + 1, length));
        }

        private static int start(int pane, int length) {
            int panes = (length + PANE - 1) / PANE;
            return (pane * length + panes - 1) / panes;
        }
    }

    static Map<Cell, Pane> panes(Set<Cell> cells) {
        int x0 = left(cells), y0 = top(cells);
        int wide = cells.stream().mapToInt(Cell::x).max().orElseThrow() + 1 - x0, high = cells.stream().mapToInt(Cell::y).max().orElseThrow() + 1 - y0;
        Map<Cell, Pane> out = new HashMap<>();
        for (Cell at : cells) {
            Cut column = Cut.of(at.x - x0, wide), row = Cut.of(at.y - y0, high);
            int gleam = column.inside + row.inside;
            boolean shines = (3 * column.pane + 5 * row.pane + column.pane * row.pane) % 4 == 0 && gleam < PANE;
            out.put(at, new Pane(column.inside > 0 && cells.contains(at.to(-1, 0)), !column.last && cells.contains(at.to(1, 0)), row.inside > 0 && cells.contains(at.to(0, -1)), !row.last && cells.contains(at.to(0, 1)), shines ? gleam : 0));
        }
        return out;
    }

    private static int left(Set<Cell> cells) {
        return cells.stream().mapToInt(Cell::x).min().orElseThrow();
    }

    private static int top(Set<Cell> cells) {
        return cells.stream().mapToInt(Cell::y).min().orElseThrow();
    }

    /** The side of a frame on which there is glass, or the corner across which it lies; nothing if there is none. */
    static @Nullable Opening way(Cell at, Predicate<Cell> glass) {
        for (Opening way : Opening.values()) {
            if (glass.test(at.to(way.across, -way.up))) {
                return way;
            }
        }
        return null;
    }

    /** Which end of a plate two blocks long a beam is, counted from the corner of the opening it lies along. */
    static Plate plate(Cell at, Opening way, Set<Cell> cells) {
        int along = way.corner() ? 0 : way.across == 0 ? at.x - left(cells) : at.y - top(cells);
        return along % 2 == 0 ? Plate.FIRST : Plate.SECOND;
    }

    static Set<Cell> around(Set<Cell> cells) {
        Set<Cell> out = new LinkedHashSet<>();
        for (Cell at : cells) {
            for (Opening way : Opening.values()) {
                Cell beside = at.to(way.across, way.up);
                if (!cells.contains(beside)) {
                    out.add(beside);
                }
            }
        }
        return out;
    }

    /** A wall of the world about one of its blocks. It reads every block once. */
    private static final class Wall {
        private final Level level;
        private final BlockPos start;
        private final Direction.Axis axis;
        private final Map<Cell, BlockState> read = new HashMap<>();

        Wall(Level level, BlockPos start, Direction.Axis axis) {
            this.level = level;
            this.start = start;
            this.axis = axis;
        }

        BlockPos pos(Cell at) {
            return start.relative(HeatGlassBlock.right(axis), at.x).below(at.y);
        }

        BlockState get(Cell at) {
            return read.computeIfAbsent(at, cell -> SubLevelAdapter.getNeighborState(level, start, pos(cell)));
        }

        boolean glass(Cell at) {
            return get(at).getBlock() instanceof HeatGlassBlock && get(at).getValue(HeatGlassBlock.AXIS) == axis;
        }

        @Nullable Set<Cell> opening(Cell from, Block glass) {
            return ForgeWindow.opening(from, at -> glass(at) && get(at).is(glass));
        }

        void set(Cell at, BlockState now) {
            if (now != get(at)) {
                level.setBlock(pos(at), now, QUIET);
                read.put(at, now);
            }
        }
    }

    private static final Cell HERE = new Cell(0, 0);

    /** Whether glass may be put there without making an opening larger than one may be. */
    static boolean fits(Level level, BlockPos pos, BlockState glass) {
        return new Wall(level, pos, glass.getValue(HeatGlassBlock.AXIS)).opening(HERE, glass.getBlock()) != null;
    }

    /** Cuts the opening that a block of glass belongs to into panes, and turns the frame round it. */
    static void lay(Level level, BlockPos pos, BlockState glass) {
        Wall wall = new Wall(level, pos, glass.getValue(HeatGlassBlock.AXIS));
        lay(wall, HERE, glass.getBlock());
    }

    private static Set<Cell> lay(Wall wall, Cell from, Block glass) {
        Set<Cell> cells = wall.opening(from, glass);
        if (cells == null) {
            return Set.of();
        }
        panes(cells).forEach((at, pane) -> wall.set(at, HeatGlassBlock.with(wall.get(at), pane)));
        for (Cell at : around(cells)) {
            if (wall.get(at).getBlock() instanceof ForgeFrameBlock && wall.get(at).getValue(ForgeFrameBlock.AXIS) == wall.axis) {
                Opening way = way(at, wall::glass);
                if (way != null && cells.contains(at.to(way.across, -way.up))) {   // else it belongs to the window on its other side
                    wall.set(at, ForgeFrameBlock.with(wall.get(at), new Beam(way, plate(at, way, cells))));
                }
            }
        }
        return cells;
    }

    /** The same for what is left on each side of a block that is gone. */
    static void layBeside(Level level, BlockPos pos, BlockState gone) {
        Wall wall = new Wall(level, pos, gone.getValue(HeatGlassBlock.AXIS));
        Set<Cell> done = new HashSet<>();
        for (Cell at : new Cell[] {HERE.to(1, 0), HERE.to(-1, 0), HERE.to(0, 1), HERE.to(0, -1)}) {
            if (!done.contains(at) && wall.glass(at)) {
                done.addAll(lay(wall, at, wall.get(at).getBlock()));
            }
        }
    }

    /** How a frame lies to the glass beside it, or nothing if there is none. */
    static @Nullable Beam beam(Level level, BlockPos pos, Direction.Axis axis) {
        Wall wall = new Wall(level, pos, axis);
        Opening way = way(HERE, wall::glass);
        if (way == null) {
            return null;
        }
        Cell glass = HERE.to(way.across, -way.up);
        Set<Cell> cells = wall.opening(glass, wall.get(glass).getBlock());
        return new Beam(way, cells == null ? Plate.FIRST : plate(HERE, way, cells));
    }
}
