package dev.projectneutron.ships;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.DismountHelper;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.EndPlatformFeature;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** The one way home for a player whose ship is gone, whether they stood on it, were away, or its dimension is missing. */
final class ShipReturn {
    /** How far around a place safe ground is looked for, in blocks. */
    private static final int SEARCH = 16;
    /** A step down that hurts nobody. */
    private static final int DROP = 3;

    private ShipReturn() {}

    /** To safe ground at this place in the player's world, else to their own respawn point, else to the world's spawn. */
    static void home(ServerPlayer player, Vec3 from) {
        ServerLevel level = player.serverLevel();
        Vec3 place = near(level, BlockPos.containing(from));
        if (place == null) {
            DimensionTransition own = player.findRespawnPositionAndUseSpawnBlock(true, DimensionTransition.DO_NOTHING); // True: costs an anchor nothing.
            level = own.missingRespawnBlock() || own.newLevel() instanceof ShipHostLevel ? player.server.overworld() : own.newLevel();
            place = near(level, own.missingRespawnBlock() ? level.getSharedSpawnPos() : BlockPos.containing(own.pos()));
        }
        if (place == null) {
            level = player.server.overworld();
            place = near(level, level.getSharedSpawnPos());
        }
        if (place == null) { // A world without any ground at its spawn. The game itself builds this where people come into the End.
            BlockPos spawn = level.getSharedSpawnPos();
            BlockPos feet = spawn.atY(Math.clamp(spawn.getY(), level.getMinBuildHeight() + 1, level.getMaxBuildHeight() - 3));
            EndPlatformFeature.createEndPlatform(level, feet, true);
            place = Vec3.atBottomCenterOf(feet);
            NeutronShips.LOGGER.warn("There is no safe ground for {}, not even at the world's spawn, so a small platform was built there", player);
        }
        player.stopRiding();
        player.teleportTo(level, place.x, place.y, place.z, player.getYRot(), player.getXRot());
        player.resetFallDistance();
        NeutronShips.LOGGER.info("{} was set down at {} in {}, because their ship is gone", player, place, level.dimension().location());
    }

    /** Ground, room to stand and nothing that hurts, by vanilla's own rule for getting off a vehicle. Loads what it looks at. */
    @Nullable
    private static Vec3 near(ServerLevel level, BlockPos here) {
        level.getChunk(here);
        for (int down = 0; down <= DROP; down++) {
            Vec3 safe = safe(level, here.below(down));
            if (safe != null) {
                return safe;
            }
        }
        for (int around = 0; around <= SEARCH; around++) {
            for (int x = -around; x <= around; x++) {
                for (int z = -around; z <= around; z++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) != around) {
                        continue; // Looked at already.
                    }
                    BlockPos column = here.offset(x, 0, z);
                    level.getChunk(column); // Without it the height would be the bottom of the world.
                    Vec3 safe = safe(level, level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column));
                    if (safe != null) {
                        return safe;
                    }
                }
            }
        }
        return null;
    }

    @Nullable
    private static Vec3 safe(ServerLevel level, BlockPos feet) {
        return level.isOutsideBuildHeight(feet.below()) ? null : DismountHelper.findSafeDismountLocation(EntityType.PLAYER, level, feet, true);
    }
}
