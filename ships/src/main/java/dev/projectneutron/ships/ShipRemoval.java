package dev.projectneutron.ships;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.actors.seat.SeatEntity;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.level.ChunkPos;

/**
 * A ship on its way out of the game. This is a state that is saved, not a moment. First its plot is loaded, with everything
 * aboard. Then, in one tick, all of that goes into the ship's {@link CargoLedger}, and the plot is never looked at again.
 * The ship itself is forgotten when the ledger is empty, however long that takes.
 */
final class ShipRemoval {
    private final ServerShip ship;
    private boolean emptied;

    ShipRemoval(ServerShip ship, boolean emptied) {
        this.ship = ship;
        this.emptied = emptied;
    }

    /** Whether everything aboard is in the ledger. What the plot still holds on disk then no longer counts. */
    boolean isEmptied() {
        return emptied;
    }

    /** Once per tick. True in the one in which the plot has been emptied. */
    boolean empty() {
        // Entities are read from disk later than blocks. Until they are there, nobody can say what is aboard.
        if (emptied || !ring().stream().allMatch(chunk -> ship.host.areEntitiesLoaded(chunk.toLong()))) {
            return false;
        }
        List<Entity> loose = ship.host.catchNewEntities(() -> {
            takeApart();
            // Some keep their contents in the item, such as shulker boxes, so the block drops too.
            cargo().forEach(pos -> ship.host.destroyBlock(pos, true));
            for (Entity entity : aboard()) {
                if (!entity.isPassenger()) { // Passengers go with what they ride.
                    ship.cargo.take(entity, false);
                }
            }
        });
        loose.forEach(entity -> ship.cargo.take(entity, false));
        emptied = true;
        return true;
    }

    private void takeApart() {
        for (Entity entity : aboard()) {
            if (entity instanceof AbstractContraptionEntity contraption) {
                contraption.disassemble(); // Its blocks, and what they hold, are the ship's again.
            }
        }
        for (Entity entity : aboard()) {
            if (entity instanceof HangingEntity hanging) {
                hanging.dropItem(null);
                hanging.discard();
            } else if (entity instanceof SeatEntity || entity instanceof SuperGlueEntity) {
                entity.ejectPassengers();
                entity.discard();
            }
        }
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
}
