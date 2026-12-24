package dev.projectneutron.neutron.compat;

import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Flying ships as gun and shield see them, whichever engine moves them. The mod that has the ships puts them in once, when it
 * starts. A ship has a number that is never 0: that is the ground.
 *
 * <p>Three kinds of places. In the world: where things are seen. In a ship's level: as Minecraft passes them to the
 * callbacks of a block; they may be millions of blocks out, so a float cannot hold them. And aboard, see {@link Spot}:
 * counted from the ship's own corner. Those are small and stay the same when the ship is loaded elsewhere, so they are what
 * is sent to players.
 */
public abstract class Ships {
    public static final long GROUND = 0L;

    /**
     * A block aboard a ship, or on the ground.
     *
     * @param ship  its number, or {@link #GROUND}
     * @param block counted from the ship's own corner; on the ground the place in the world
     */
    public record Spot(long ship, BlockPos block) {}

    private static @Nullable Ships ships;

    public static void use(Ships engine) {
        if (ships != null) {
            throw new IllegalStateException("there is one engine for ships already");
        }
        ships = engine;
    }

    public static Ships get() {
        return Objects.requireNonNull(ships, "nobody has said which ships there are");
    }

    // --- Server thread. Ships move in ServerTickEvent.Pre at normal priority; who comes later sees where they go in this tick. ---

    /**
     * Every ship of this dimension that something could touch which flies straight from start to end during this tick, and
     * maybe some more. Both are places in the world: start at the beginning of the tick, end at its end.
     */
    public abstract void near(ServerLevel world, Vec3 start, Vec3 end, Consumer<Ship> visit);

    /** Whose block this is. */
    public abstract Spot spotOf(ServerLevel level, BlockPos pos);

    /** The same for a block entity; null if it is not the one that its ship or the ground has there now. */
    public abstract @Nullable Spot spotOf(ServerLevel level, BlockEntity block);

    /** A ship by its number, or null if it is not loaded as a whole. */
    public abstract @Nullable Ship byId(ServerLevel world, long id);

    /** The ships whose blocks and movement a player is being sent. */
    public abstract LongSet seenBy(ServerPlayer player);

    /** From now on this player is told of things aboard some more ships, and no longer of some others. Their game must know which are meant. */
    public abstract void introduce(ServerPlayer player, Collection<Long> more, Collection<Long> noLonger);

    /** Where a position of the level is in the world. */
    public Vec3 inWorld(ServerLevel level, Vec3 position) {
        return placesNear(level, position).inWorld(position);
    }

    /** For many positions near each other, such as those of one explosion: the ship is searched once. Only for use at once. */
    public abstract Places placesNear(ServerLevel level, Vec3 somewhere);

    /** How far something flies from start towards end, both in the world, before a block of the ground or of a ship stops it. */
    public abstract double freeWay(ServerLevel world, Entity flying, Vec3 start, Vec3 end);

    public interface Places {
        /** Whether a position is surely no ship's, known without a search. */
        boolean isInWorld(double x, double z);

        /** Where a position of the level is in the world. */
        Vec3 inWorld(Vec3 position);
    }

    @FunctionalInterface
    public interface Columns {
        /** From the bottom of its lowest block to the top of its highest. */
        void column(int x, int z, int low, int high);
    }

    /** One ship, for the length of this tick. */
    public interface Ship {
        /** Stays the same when the ship is saved and loaded. */
        long id();

        /** The dimension it flies in. */
        ServerLevel world();

        /** The level that holds its blocks. Those that it {@link #contains} are loaded. */
        ServerLevel host();

        boolean contains(BlockPos hostPos);

        /** Where it is at the beginning of this tick. */
        ShipPose before();

        /** Where it is at its end. That may be foreseen, from how it moved in the tick before, and not be quite where it gets to. */
        ShipPose now();

        /** Another number as soon as the places change where she has blocks, and sometimes also if none did. Costs little. */
        long blocksMark();

        /**
         * Every column of its blocks, in its level. What a machine moves about counts where it stands at rest. Costs
         * milliseconds for a large ship.
         */
        void eachColumn(Columns visit);

        /**
         * Takes blocks away at once. They drop nothing, but what was in them falls out where the ship is. What the engine cannot take in
         * this tick waits; none is lost. A ship may end with her last block, so nobody uses her after this. Give all that goes in a
         * tick in one call.
         *
         * @param still whether one is still to go. It is asked right before, as others that went, or somebody who was told of them, may
         *              have put another block there
         */
        default void shootAway(Collection<BlockPos> hostBlocks, Predicate<BlockPos> still) {
            ServerLevel host = host();
            ShipPose pose = now();
            for (BlockPos pos : hostBlocks) {
                BlockState state = contains(pos) ? host.getBlockState(pos) : null;
                if (state == null || state.isAir() || state.getDestroySpeed(host, pos) < 0.0f || !still.test(pos)) {
                    continue;
                }
                List<ItemStack> held = new ArrayList<>();
                if (host.getBlockEntity(pos) instanceof Container box) {
                    for (int slot = 0; slot < box.getContainerSize(); slot++) {
                        held.add(box.removeItemNoUpdate(slot));
                    }
                }
                host.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS);
                Vec3 place = pose.toWorld(Vec3.atCenterOf(pos)); // only now: others are told of what falls, and may build there
                held.forEach(stack -> Containers.dropItemStack(world(), place.x, place.y, place.z, stack));
            }
        }

        /**
         * @param hostPoint    where, in the ship's level
         * @param worldImpulse in newton seconds, along the axes of the world
         * @return false if nothing was pushed
         */
        boolean push(Vec3 hostPoint, Vec3 worldImpulse);
    }

    // --- Client ---

    /**
     * Whether a ship is drawn as large as its blocks are, in this frame. One that is not counts as not loaded on the server
     * and its shields stop nothing, so none may be shown.
     */
    public boolean isTrueToSize(Level level, long ship) {
        return true;
    }

    /** Where a point aboard, counted as in {@link Spot}, is drawn in this frame; null if the ship is not there. */
    public abstract @Nullable Vec3 drawnAt(Level level, long ship, Vec3 aboard);

    /** World hit point and outward unit normal of a client ray clip (projecting ship hits into world space). */
    public record WorldHit(Vec3 point, Vec3 normal) {}

    /**
     * Clips a world-space ray against terrain (and any ship in this engine), returning world coordinates and face
     * normal, or {@code null} on miss.
     */
    public @Nullable WorldHit clipWorld(Level level, Vec3 from, Vec3 to) {
        BlockHitResult hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        if (hit.getType() == HitResult.Type.MISS) {
            return null;
        }
        return new WorldHit(hit.getLocation(), Vec3.atLowerCornerOf(hit.getDirection().getNormal()));
    }

    /** The player has left the server. */
    public abstract void forgetAll();
}
