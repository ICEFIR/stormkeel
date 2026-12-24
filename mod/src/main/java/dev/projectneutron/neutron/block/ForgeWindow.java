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
 * do, none wider than four blocks and as even as can be. So bars run straight through, whatever outline it has.
 */
final class ForgeWindow {
    static final int PANE = 4;
    /** So wide and high an opening may be; glass that would make it larger cannot be placed. */
    static final int LONGEST = 64;
    /** Quiet: only clients need to know, and no neighbour changes its shape for it. */
    static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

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

    /** To which sides a block of glass in a floor goes on: back and forth along its strip, and to either side of it. */
    record Lying(boolean back, boolean forth, boolean up, boolean down) {}

    /** The same rule for glass that lies in a floor, whose strips run to the right. */
    static Map<Cell, Lying> floor(Set<Cell> cells) {
        int start = left(cells), length = cells.stream().mapToInt(Cell::x).max().orElseThrow() + 1 - start;
        Map<Cell, Lying> out = new HashMap<>();
        for (Cell at : cells) {
            Cut cut = Cut.of(at.x - start, length);
            out.put(at, new Lying(cut.inside > 0 && cells.contains(at.to(-1, 0)), !cut.last && cells.contains(at.to(1, 0)), cells.contains(at.to(0, -1)), cells.contains(at.to(0, 1))));
        }
        return out;
    }

    /** A wall about one of its blocks, which is at `HERE`. */
    interface Wall {
        /** The kind of glass there, or nothing. */
        @Nullable Object glass(Cell at);

        boolean frame(Cell at);

        void set(Cell at, Pane pane);

        void set(Cell at, Beam beam);
    }

    static final Cell HERE = new Cell(0, 0);
    /** A frame that has no glass yet lies as under a window. */
    private static final Beam NEW = new Beam(Opening.UP, Plate.FIRST);

    private static @Nullable Set<Cell> opening(Wall wall, Cell from) {
        Object kind = wall.glass(from);
        return opening(from, at -> kind.equals(wall.glass(at)));
    }

    /** Cuts the opening that a block of glass belongs to into panes, and turns the frame round it. A larger one than may be stays as it is. */
    static Set<Cell> lay(Wall wall, Cell from) {
        Set<Cell> cells = opening(wall, from);
        if (cells == null) {
            return Set.of();
        }
        panes(cells).forEach(wall::set);
        for (Cell at : around(cells)) {
            if (wall.frame(at)) {
                Opening way = way(at, cell -> wall.glass(cell) != null);
                if (way != null && cells.contains(at.to(way.across, -way.up))) {   // else it belongs to the window on its other side
                    wall.set(at, new Beam(way, plate(at, way, cells)));
                }
            }
        }
        return cells;
    }

    /** What changes when the glass at `HERE` is gone: the openings beside it, and frames that lay to it and now turn to another window, or to none. */
    static void layBeside(Wall wall) {
        Set<Cell> done = new HashSet<>();
        for (Cell at : new Cell[] {HERE.to(1, 0), HERE.to(-1, 0), HERE.to(0, 1), HERE.to(0, -1)}) {
            if (!done.contains(at) && wall.glass(at) != null) {
                done.addAll(lay(wall, at));
            }
        }
        for (Cell at : around(Set.of(HERE))) {
            if (wall.frame(at)) {
                wall.set(at, beam(wall, at));
            }
        }
    }

    /** How a frame lies to the glass beside it. */
    static Beam beam(Wall wall, Cell at) {
        Opening way = way(at, cell -> wall.glass(cell) != null);
        if (way == null) {
            return NEW;
        }
        Set<Cell> cells = opening(wall, at.to(way.across, -way.up));
        return cells == null ? new Beam(way, Plate.FIRST) : new Beam(way, plate(at, way, cells));
    }

    /** A wall of the world. It reads every block once. */
    private record Placed(Level level, BlockPos start, Direction.Axis axis, Map<Cell, BlockState> read) implements Wall {
        Placed(Level level, BlockPos start, Direction.Axis axis) {
            this(level, start, axis, new HashMap<>());
        }

        private BlockPos pos(Cell at) {
            return start.relative(HeatGlassBlock.right(axis), at.x).below(at.y);
        }

        private BlockState get(Cell at) {
            return read.computeIfAbsent(at, cell -> SubLevelAdapter.getNeighborState(level, start, pos(cell)));
        }

        @Override
        public @Nullable Object glass(Cell at) {
            BlockState state = get(at);
            return state.getBlock() instanceof HeatGlassBlock && state.getValue(HeatGlassBlock.AXIS) == axis ? state.getBlock() : null;
        }

        @Override
        public boolean frame(Cell at) {
            BlockState state = get(at);
            return state.getBlock() instanceof ForgeFrameBlock && state.getValue(ForgeFrameBlock.AXIS) == axis;
        }

        @Override
        public void set(Cell at, Pane pane) {
            set(at, HeatGlassBlock.with(get(at), pane));
        }

        @Override
        public void set(Cell at, Beam beam) {
            set(at, ForgeFrameBlock.with(get(at), beam));
        }

        private void set(Cell at, BlockState now) {
            if (now != get(at)) {
                level.setBlock(pos(at), now, QUIET);
                read.put(at, now);
            }
        }
    }

    /** Whether glass may be put there without making an opening larger than one may be. */
    static boolean fits(Level level, BlockPos pos, BlockState glass) {
        Wall wall = new Placed(level, pos, glass.getValue(HeatGlassBlock.AXIS));
        return opening(HERE, at -> glass.getBlock().equals(wall.glass(at))) != null;
    }

    /** Glass was placed there by hand. */
    static void placed(Level level, BlockPos pos, BlockState glass) {
        lay(new Placed(level, pos, glass.getValue(HeatGlassBlock.AXIS)), HERE);
    }

    /** Glass was broken there by hand. */
    static void broken(Level level, BlockPos pos, BlockState glass) {
        layBeside(new Placed(level, pos, glass.getValue(HeatGlassBlock.AXIS)));
    }

    /** How a frame would lie there. */
    static Beam beam(Level level, BlockPos pos, Direction.Axis axis) {
        return beam(new Placed(level, pos, axis), HERE);
    }
}
