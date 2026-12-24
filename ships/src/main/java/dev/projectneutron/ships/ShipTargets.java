package dev.projectneutron.ships;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Our ships as weapons see them, and the one place where blocks of a ship are destroyed. */
final class ShipTargets implements ShipsForWeapons {
    /** Beyond this many blocks a search for loose pieces gives up. It is about a tenth of a second of work. */
    private static final int MOST_SEARCHED = 200_000;

    /** One part in so many of the ship. */
    private static final int SMALL_PIECE = 10;

    private final ServerShips ships;

    ShipTargets(ServerShips ships) {
        this.ships = ships;
    }

    @Override
    public void near(ServerLevel world, Vec3 start, Vec3 end, Consumer<Ship> visit) {
        AABB way = new AABB(start, end);
        for (ServerShip ship : List.copyOf(ships.all())) {
            if (ship.world == world.dimension() && isWhole(ship)
                && box(ship, ship.previousPose()).minmax(box(ship, ship.pose())).intersects(way)) {
                visit.accept(new Target(ship));
            }
        }
    }

    @Nullable
    @Override
    public Ship of(Level level, BlockPos pos) {
        ServerShip ship = level == ships.host() ? ships.byHostPos(pos.getX(), pos.getZ()) : null;
        return ship != null && ship.contains(pos) && isWhole(ship) ? new Target(ship) : null;
    }

    private static boolean isWhole(ServerShip ship) {
        return ship.loaded && ship.removal == null;
    }

    /** The box of the world that the hull lies in, at this pose. */
    static AABB box(ServerShip ship, ShipPose pose) {
        AABB hull = ship.hostBounds();
        AABB box = null;
        for (double x : new double[] {hull.minX, hull.maxX}) {
            for (double y : new double[] {hull.minY, hull.maxY}) {
                for (double z : new double[] {hull.minZ, hull.maxZ}) {
                    Vec3 corner = pose.toWorld(new Vec3(x, y, z));
                    box = box == null ? new AABB(corner, corner) : box.minmax(new AABB(corner, corner));
                }
            }
        }
        return box;
    }

    private record Target(ServerShip ship) implements Ship {
        @Override
        public int id() {
            return ship.id;
        }

        @Override
        public ServerLevel world() {
            return ship.worldLevel();
        }

        @Override
        public ServerLevel host() {
            return ship.host;
        }

        @Override
        public boolean contains(BlockPos hostPos) {
            return ship.contains(hostPos);
        }

        @Override
        public ShipPose before() {
            return ship.previousPose();
        }

        @Override
        public ShipPose now() {
            return ship.pose();
        }

        @Override
        public void shootAway(Collection<BlockPos> hostBlocks) {
            List<BlockPos> gone = new ArrayList<>();
            for (BlockPos pos : hostBlocks) {
                BlockState state = ship.contains(pos) ? ship.host.getBlockState(pos) : null;
                if (state == null || state.isAir() || state.getDestroySpeed(ship.host, pos) < 0) {
                    continue;
                }
                gone.add(pos.immutable());
            }
            breakOff(ship, gone);
            ServerShips.get().tellEngine(ship, gone);
        }

        @Override
        public boolean push(Vec3 hostPoint, Vec3 worldImpulse) {
            return ServerShips.get().push(ship, hostPoint, worldImpulse);
        }
    }

    /**
     * The blocks are gone, without a drop of their own. What they held falls out, and so does what cannot stand without them,
     * such as torches. Many blocks let go of many things at once, so equal ones come out as full stacks.
     */
    private static void destroy(ServerShip ship, Collection<BlockPos> blocks) {
        List<ItemEntity> stacks = new ArrayList<>();
        for (Entity fallen : ship.host.catchNewEntities(() -> blocks.forEach(pos -> {
            takeOut(ship.host, pos);
        }))) {
            if (fallen instanceof ItemEntity item) {
                stacks.stream().filter(stack -> !item.getItem().isEmpty()).forEach(stack -> moveInto(stack, item));
                if (!item.getItem().isEmpty()) {
                    stacks.add(item);
                }
            } else {
                letIn(ship, fallen);
            }
        }
        stacks.forEach(stack -> letIn(ship, stack));
    }

    /** Takes a block out of a level. It drops nothing, but lets go of what it holds. */
    static void takeOut(ServerLevel level, BlockPos pos) {
        // Most blocks do that by themselves. Shulker boxes keep it in their item, and hives their bees.
        BlockEntity holder = level.getBlockEntity(pos);
        if (holder instanceof ShulkerBoxBlockEntity box) {
            Containers.dropContents(level, pos, box);
            box.clearContent();
        } else if (holder instanceof BeehiveBlockEntity hive) {
            hive.emptyAllLivingFromHive(null, hive.getBlockState(), BeehiveBlockEntity.BeeReleaseStatus.EMERGENCY);
        }
        level.removeBlock(pos, false);
    }

    /** If another mod does not want it aboard, it goes to the world. */
    private static void letIn(ServerShip ship, Entity entity) {
        if (!ship.host.addFreshEntity(entity) && !entity.isRemoved()) {
            ship.cargo.take(entity, false);
        }
    }

    private static void moveInto(ItemEntity stack, ItemEntity more) {
        ItemStack into = stack.getItem();
        if (ItemStack.isSameItemSameComponents(into, more.getItem())) {
            int moved = Math.min(more.getItem().getCount(), into.getMaxStackSize() - into.getCount());
            if (moved > 0) {
                stack.setItem(into.copyWithCount(into.getCount() + moved));
                more.setItem(more.getItem().copyWithCount(more.getItem().getCount() - moved));
            }
        }
    }

    // --- What hangs together. ---

    /**
     * Destroys what these holes have cut off from the ship. All blocks count, also those the engine does not know, and they
     * hang together where their faces touch. From every block beside a hole a search spreads out, all at the same pace, and
     * two that meet are one. A search that comes to an end while another still goes on has found a piece that is cut off. So
     * the work is that of the smaller pieces, not of the ship. What was never joined to the ship by blocks is left alone.
     *
     * <p>A piece of more than a tenth of the ship stays with it for now, though nothing holds it any more: a good hit would
     * otherwise make half a ship vanish. That ends when such pieces fly on as ships of their own.
     */
    static void dropLoose(ServerShip ship, Collection<BlockPos> holes) {
        Cells cells = new Cells(ship);
        List<Search> searches = new ArrayList<>();
        Int2ObjectOpenHashMap<Search> found = new Int2ObjectOpenHashMap<>(8 * holes.size());
        for (BlockPos hole : holes) {
            for (Direction side : Direction.values()) {
                int start = cells.indexOf(hole.getX() + side.getStepX(), hole.getY() + side.getStepY(), hole.getZ() + side.getStepZ());
                if (start >= 0 && !found.containsKey(start) && cells.isBlock(start)) {
                    Search search = new Search();
                    search.open.enqueue(start);
                    found.put(start, search);
                    searches.add(search);
                }
            }
        }
        List<Search> cutOff = new ArrayList<>();
        while (searches.size() > 1 && found.size() < MOST_SEARCHED) {
            int going = 0;
            for (Search search : searches) {
                if (search.joined != null) {
                    continue;
                }
                if (search.open.isEmpty()) {
                    cutOff.add(search);
                } else {
                    cells.spread(search, found);
                    searches.set(going++, search);
                }
            }
            searches.subList(going, searches.size()).clear();
        }
        // The last one that goes on is the ship. If all came to an end in the same round, the largest is.
        if (searches.isEmpty() && !cutOff.isEmpty()) {
            cutOff.remove(Collections.max(cutOff, Comparator.comparingInt(search -> search.size)));
        } else if (searches.stream().filter(search -> search.joined == null).count() > 1) {
            NeutronShips.LOGGER.warn("Ship {} is too large to see at once whether it was cut in two; it stays whole", ship.id);
        }
        int most = cutOff.isEmpty() ? 0 : blocksOf(ship) / SMALL_PIECE;
        Set<Search> lost = new HashSet<>(cutOff);
        lost.removeIf(search -> search.size > most);
        if (lost.isEmpty()) {
            return;
        }
        List<BlockPos> gone = new ArrayList<>();
        found.int2ObjectEntrySet().fastForEach(each -> {
            if (lost.contains(each.getValue().whole())) {
                gone.add(cells.at(each.getIntKey()));
            }
        });
        destroy(ship, gone);
        ServerShips.get().tellEngine(ship, gone);
    }

    /** The blocks of a ship by number, read straight from their sections: a search asks for a hundred thousand of them in a tick. */
    private static final class Cells {
        private final ServerShip ship;
        private final int wide;
        private final int layer;
        private final int all;
        private final int firstX;
        private final int firstZ;
        private final int chunksWide;
        private final LevelChunk[] chunks;

        Cells(ServerShip ship) {
            this.ship = ship;
            wide = ship.size.getX();
            layer = wide * ship.size.getZ();
            all = layer * ship.size.getY();
            firstX = ship.origin.getX() >> 4;
            firstZ = ship.origin.getZ() >> 4;
            chunksWide = (ship.origin.getX() + wide - 1 >> 4) - firstX + 1;
            chunks = new LevelChunk[ship.chunks().size()];
            for (ChunkPos at : ship.chunks()) {
                chunks[(at.z - firstZ) * chunksWide + at.x - firstX] = ship.host.getChunk(at.x, at.z);
            }
        }

        /** Below 0 outside the ship. */
        int indexOf(int hostX, int hostY, int hostZ) {
            int x = hostX - ship.origin.getX();
            int y = hostY - ship.origin.getY();
            int z = hostZ - ship.origin.getZ();
            boolean aboard = x >= 0 && y >= 0 && z >= 0 && x < wide && y < ship.size.getY() && z < ship.size.getZ();
            return aboard ? y * layer + z * wide + x : -1;
        }

        BlockPos at(int cell) {
            return ship.at(cell % wide, cell / layer, cell % layer / wide);
        }

        boolean isBlock(int cell) {
            int x = ship.origin.getX() + cell % wide;
            int y = ship.origin.getY() + cell / layer;
            int z = ship.origin.getZ() + cell % layer / wide;
            LevelChunk chunk = chunks[((z >> 4) - firstZ) * chunksWide + (x >> 4) - firstX];
            return holds(chunk.getSection(chunk.getSectionIndex(y)).getBlockState(x & 15, y & 15, z & 15));
        }

        /** One step of one search. */
        void spread(Search search, Int2ObjectOpenHashMap<Search> found) {
            int from = search.open.dequeueInt();
            int x = from % wide;
            int inLayer = from % layer;
            visit(search, found, from - 1, x > 0);
            visit(search, found, from + 1, x < wide - 1);
            visit(search, found, from - wide, inLayer >= wide);
            visit(search, found, from + wide, inLayer < layer - wide);
            visit(search, found, from - layer, from >= layer);
            visit(search, found, from + layer, from < all - layer);
        }

        private void visit(Search search, Int2ObjectOpenHashMap<Search> found, int to, boolean inside) {
            if (!inside) {
                return;
            }
            Search there = found.get(to);
            if (there != null) {
                there = there.whole();
                if (there != search) { // They meet. The one that found out goes on for both.
                    there.joined = search;
                    search.size += there.size;
                    while (!there.open.isEmpty()) {
                        search.open.enqueue(there.open.dequeueInt());
                    }
                }
            } else if (isBlock(to)) {
                found.put(to, search);
                search.size++;
                search.open.enqueue(to);
            }
        }
    }

    /** Water and lava hold nothing together. A stair with water in it does. */
    private static boolean holds(BlockState state) {
        return !state.isAir() && !(state.getBlock() instanceof LiquidBlock) && !state.is(Blocks.BUBBLE_COLUMN);
    }

    /** All blocks aboard that hold something. Minecraft's own count of a section is no help: it has blocks with water twice after loading, and keeps that when they dry. */
    private static int blocksOf(ServerShip ship) {
        int[] blocks = new int[1];
        for (ChunkPos chunk : ship.chunks()) {
            for (LevelChunkSection section : ship.host.getChunk(chunk.x, chunk.z).getSections()) {
                if (section.maybeHas(ShipTargets::holds)) {
                    section.getStates().count((state, count) -> blocks[0] += holds(state) ? count : 0);
                }
            }
        }
        return blocks[0];
    }

    private static final class Search {
        final IntArrayFIFOQueue open = new IntArrayFIFOQueue(4);
        /** Blocks it has found, with those of all that have become a part of it. */
        int size = 1;
        /** The search it has become a part of. */
        @Nullable
        Search joined;

        Search whole() {
            Search last = this;
            while (last.joined != null) {
                last = last.joined;
            }
            for (Search each = this; each != last;) { // Shortens the way for the next time.
                Search next = each.joined;
                each.joined = last;
                each = next;
            }
            return last;
        }
    }

    /** Takes them out of the level. The engine is not told: it may have crushed them itself. */
    static void breakOff(ServerShip ship, Collection<BlockPos> gone) {
        destroy(ship, gone);
        ship.holes.addAll(gone);
        ship.changed();
    }
}
