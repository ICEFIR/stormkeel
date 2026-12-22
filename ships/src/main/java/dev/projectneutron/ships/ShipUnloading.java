package dev.projectneutron.ships;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.actors.seat.SeatEntity;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/** Brings what a ship carries into the world when the ship itself goes. */
final class ShipUnloading {
    /** How far around the place itself a safe one is looked for, in blocks. */
    private static final int SEARCH = 16;
    /** A step down that hurts nobody. */
    private static final int DROP = 3;

    private ShipUnloading() {}

    /** Cargo, items, mobs and vehicles, each once, at the place in the world where it is and with the ship's speed there. */
    static void intoTheWorld(ServerShip ship) {
        for (Entity entity : aboard(ship)) {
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
        for (ChunkPos chunk : ship.chunks()) {
            for (BlockPos pos : List.copyOf(ship.host.getChunk(chunk.x, chunk.z).getBlockEntities().keySet())) {
                ship.host.destroyBlock(pos, true); // Some keep their contents in the item, such as shulker boxes, so the block drops too.
            }
        }
        for (Entity entity : aboard(ship)) {
            if (!entity.isPassenger()) { // Passengers go with what they ride.
                EntityTraffic.disembark(entity, ship);
            }
        }
    }

    private static List<Entity> aboard(ServerShip ship) {
        List<Entity> found = new ArrayList<>();
        for (Entity entity : ship.host.getAllEntities()) {
            if (ServerShips.get().byHostPos(entity.getX(), entity.getZ()) == ship) {
                found.add(entity);
            }
        }
        return found;
    }

    /** Where they are if there is ground close below, else on the nearest dry ground around, else at the world's spawn. */
    static Vec3 safePlace(ServerPlayer player, Vec3 at) {
        ServerLevel level = player.serverLevel();
        BlockPos here = BlockPos.containing(at);
        for (int down = 0; down <= DROP; down++) {
            if (isSafe(player, level, here.below(down), at.subtract(0, down, 0))) {
                return at.subtract(0, down, 0);
            }
        }
        for (int around = 0; around <= SEARCH; around++) {
            for (BlockPos column : BlockPos.betweenClosed(here.offset(-around, 0, -around), here.offset(around, 0, around))) {
                if (Math.max(Math.abs(column.getX() - here.getX()), Math.abs(column.getZ() - here.getZ())) != around) {
                    continue; // Looked at already.
                }
                level.getChunk(column); // Or there would be no height to read.
                BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
                if (isSafe(player, level, top, Vec3.atBottomCenterOf(top))) {
                    return Vec3.atBottomCenterOf(top);
                }
            }
        }
        return Vec3.atBottomCenterOf(level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, level.getSharedSpawnPos()));
    }

    private static boolean isSafe(ServerPlayer player, ServerLevel level, BlockPos feet, Vec3 at) {
        BlockPos ground = feet.below();
        return level.getWorldBorder().isWithinBounds(feet) && level.getBlockState(ground).isFaceSturdy(level, ground, net.minecraft.core.Direction.UP)
            && !level.getFluidState(feet).is(FluidTags.LAVA) && !level.getFluidState(ground).is(FluidTags.LAVA)
            && level.noCollision(null, player.getDimensions(player.getPose()).makeBoundingBox(at).deflate(1.0E-5));
    }
}
