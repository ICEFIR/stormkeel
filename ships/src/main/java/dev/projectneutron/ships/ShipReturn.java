package dev.projectneutron.ships;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.DismountHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import org.jetbrains.annotations.Nullable;

/** The one way home for a player whose ship is gone, whether they stood on it, were away, or its dimension is missing. */
final class ShipReturn {
    /** How far around a place safe ground is looked for, in blocks. */
    private static final int SEARCH = 16;
    /** A step down that hurts nobody. */
    private static final int DROP = 3;
    /** Where a platform is tried around the spawn, beyond what is protected there by default. */
    private static final int[] PLATFORM_DISTANCES = {0, 32, 64};

    private ShipReturn() {}

    /**
     * To safe ground at this place in the player's world, else to their own respawn point, else to the world's spawn, else
     * to a small platform in the empty air there. Each is tried until the player really is there: a refusal leads to the
     * next, never to nothing. False if none is possible now; then the player has not moved.
     */
    static boolean home(ServerPlayer player, Vec3 from) {
        ServerLevel here = player.serverLevel();
        ServerLevel overworld = player.server.overworld();
        if (arrives(player, here, near(here, BlockPos.containing(from)))) {
            return true;
        }
        DimensionTransition own = player.findRespawnPositionAndUseSpawnBlock(true, DimensionTransition.DO_NOTHING); // True: costs an anchor nothing.
        if (!own.missingRespawnBlock() && !(own.newLevel() instanceof ShipHostLevel)
            && arrives(player, own.newLevel(), near(own.newLevel(), BlockPos.containing(own.pos())))) {
            return true;
        }
        return arrives(player, overworld, near(overworld, overworld.getSharedSpawnPos())) || arrives(player, overworld, platform(player, overworld));
    }

    /** Another mod can forbid the journey, so the player is asked afterwards where they are. */
    private static boolean arrives(ServerPlayer player, ServerLevel level, @Nullable Vec3 place) {
        if (place == null) {
            return false;
        }
        player.stopRiding();
        player.teleportTo(level, place.x, place.y, place.z, player.getYRot(), player.getXRot());
        if (player.level() != level || !player.position().closerThan(place, 1)) {
            return false;
        }
        player.resetFallDistance();
        NeutronShips.LOGGER.info("{} was set down at {} in {}, because their ship is gone", player, place, level.dimension().location());
        return true;
    }

    /**
     * A world without safe ground at its spawn. The game builds the same where people come into the End, but clears what is
     * in its way; here it goes only into empty air, and only where this player may build.
     */
    @Nullable
    private static Vec3 platform(ServerPlayer player, ServerLevel level) {
        BlockPos spawn = level.getSharedSpawnPos();
        if (player.level() != level && !CommonHooks.onTravelToDimension(player, level.dimension())) {
            return null; // Nothing is built for someone who may not come.
        }
        int lowest = Math.clamp(spawn.getY(), level.getMinBuildHeight() + 1, level.getMaxBuildHeight() - 4);
        for (int distance : PLATFORM_DISTANCES) {
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    if (distance == 0 ? x != 0 || z != 0 : x == 0 && z == 0) {
                        continue;
                    }
                    for (int y = lowest; y <= level.getMaxBuildHeight() - 4; y += 4) {
                        BlockPos feet = new BlockPos(spawn.getX() + x * distance, y, spawn.getZ() + z * distance);
                        level.getChunk(feet);
                        Vec3 before = safe(level, feet); // From the last time.
                        if (before != null) {
                            return before;
                        }
                        if (mayBuildAt(player, level, feet)) {
                            if (build(player, level, feet)) {
                                NeutronShips.LOGGER.warn("There is no safe ground for {}, not even at the world's spawn, so a small platform was built at {}", player, feet);
                                return Vec3.atBottomCenterOf(feet);
                            }
                            break; // Refused here, so hardly allowed a little higher.
                        }
                    }
                }
            }
        }
        return null;
    }

    private static boolean mayBuildAt(ServerPlayer player, ServerLevel level, BlockPos feet) {
        if (!player.mayBuild()) { // Adventure mode.
            return false;
        }
        for (BlockPos pos : BlockPos.betweenClosed(feet.offset(-2, -1, -2), feet.offset(2, 2, 2))) {
            if (!level.isEmptyBlock(pos) || !level.mayInteract(player, pos)) {
                return false;
            }
        }
        return true;
    }

    /** Other mods are asked as when a player places blocks. If one says no, all is as it was. */
    private static boolean build(ServerPlayer player, ServerLevel level, BlockPos feet) {
        List<BlockSnapshot> before = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(feet.offset(-2, -1, -2), feet.offset(2, -1, 2))) {
            before.add(BlockSnapshot.create(level.dimension(), level, pos.immutable()));
            level.setBlockAndUpdate(pos, Blocks.OBSIDIAN.defaultBlockState());
        }
        boolean refused = EventHooks.onMultiBlockPlace(player, before, Direction.UP);
        if (refused) {
            before.forEach(BlockSnapshot::restore);
        }
        return !refused && safe(level, feet) != null;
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
        Vec3 place = level.isOutsideBuildHeight(feet.below()) ? null : DismountHelper.findSafeDismountLocation(EntityType.PLAYER, level, feet, true);
        if (place == null) {
            return null;
        }
        // Vanilla looks at the block below and the one at the feet. On top of a low block, such as a chest, those are not where the body is.
        boolean harmless = level.getBlockStates(EntityType.PLAYER.getDimensions().makeBoundingBox(place)).noneMatch(EntityType.PLAYER::isBlockDangerous)
            && level.getFluidState(BlockPos.containing(place.add(0, EntityType.PLAYER.getDimensions().eyeHeight(), 0))).isEmpty();
        return harmless ? place : null;
    }
}
