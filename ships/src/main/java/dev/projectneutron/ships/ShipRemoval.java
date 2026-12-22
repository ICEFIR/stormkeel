package dev.projectneutron.ships;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.actors.seat.SeatEntity;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.level.ChunkPos;

/**
 * A ship on its way out of the game. This is a state that is saved, not a moment: the plot stays loaded until everything
 * aboard has been seen, moved into the world and counted there. What cannot leave keeps the plot, however long it takes.
 */
final class ShipRemoval {
    /** Keeps the land under the ship loaded while things go there. Ends by itself after two seconds. */
    private static final TicketType<ChunkPos> LAND = TicketType.create("neutron_ship_removal", Comparator.comparingLong(ChunkPos::toLong), 40);
    /** Ticks between two attempts with what was refused. */
    private static final int RETRY = 20;

    private final ServerShip ship;
    private int ticks;
    private boolean reported;

    ShipRemoval(ServerShip ship) {
        this.ship = ship;
    }

    /** Once per tick. True when nothing is left aboard, so that the plot can be given up. */
    boolean tick() {
        ServerLevel world = ship.worldLevel();
        for (ChunkPos land : landBelow()) {
            world.getChunkSource().addRegionTicket(LAND, land, 2, land);
        }
        // Entities are read from disk later than blocks. Until they are there, nobody can say that nothing is left.
        if (!ring().stream().allMatch(chunk -> ship.host.areEntitiesLoaded(chunk.toLong())) || ticks++ % RETRY != 0) {
            return false;
        }
        takeApart();
        dropCargo();
        List<Entity> refused = new ArrayList<>();
        for (Entity entity : aboard()) {
            if (!entity.isPassenger() && !leaves(entity, world)) { // Passengers go with what they ride.
                refused.add(entity);
            }
        }
        if (refused.isEmpty() && aboard().isEmpty() && cargo().isEmpty()) {
            return true;
        }
        if (!refused.isEmpty() && ticks > RETRY && !reported) {
            reported = true;
            NeutronShips.LOGGER.warn("Ship {} cannot be removed yet, because something keeps {} aboard. It is tried again every second", ship.id, refused);
        }
        return false;
    }

    /** One at a time and each confirmed: what is in the world is no longer aboard, so another attempt never repeats it. */
    private boolean leaves(Entity entity, ServerLevel world) {
        BlockPos to = BlockPos.containing(ship.pose().toWorld(entity.position()));
        if (!world.areEntitiesLoaded(ChunkPos.asLong(to))) {
            return false; // It would come into a chunk that has not read its own yet.
        }
        Entity there = EntityTraffic.disembark(entity, ship);
        return there != null && there.level() == world;
    }

    private void takeApart() {
        for (Entity entity : aboard()) {
            if (entity instanceof AbstractContraptionEntity contraption) {
                contraption.disassemble(); // Its blocks, and what they hold, are the ship's again.
            } else if (entity instanceof HangingEntity hanging) {
                hanging.dropItem(null);
                hanging.discard();
            } else if (entity instanceof SeatEntity || entity instanceof SuperGlueEntity) {
                entity.ejectPassengers();
                entity.discard();
            }
        }
    }

    /** Some keep their contents in the item, such as shulker boxes, so the block drops too. It is gone then, and drops once. */
    private void dropCargo() {
        cargo().forEach(pos -> ship.host.destroyBlock(pos, true));
    }

    private List<BlockPos> cargo() {
        return ship.chunks().stream().flatMap(chunk -> ship.host.getChunk(chunk.x, chunk.z).getBlockEntities().keySet().stream()).toList();
    }

    private List<Entity> aboard() {
        List<Entity> found = new ArrayList<>();
        for (Entity entity : ship.host.getAllEntities()) {
            if (ServerShips.get().byHostPos(entity.getX(), entity.getZ()) == ship) {
                found.add(entity);
            }
        }
        return found;
    }

    /** The hull's chunks and those around it, through which things go overboard. */
    private List<ChunkPos> ring() {
        ChunkPos first = new ChunkPos(ship.origin);
        ChunkPos last = new ChunkPos(ship.origin.offset(ship.size).offset(-1, -1, -1));
        return ChunkPos.rangeClosed(new ChunkPos(first.x - 1, first.z - 1), new ChunkPos(last.x + 1, last.z + 1)).toList();
    }

    private List<ChunkPos> landBelow() {
        return ring().stream().map(chunk -> new ChunkPos(BlockPos.containing(ship.pose().toWorld(chunk.getMiddleBlockPosition(ship.origin.getY()).getCenter()))))
            .distinct().toList();
    }
}
