package dev.projectneutron.ships;

import java.util.Collection;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * What weapons need of flying ships. Server thread only. Ships move at the start of a server tick, in
 * {@code ServerTickEvent.Pre} at normal priority; whoever listens later in the same event sees both poses of the tick. Only
 * ships that are loaded as a whole are given; those on their way out of the game are not.
 */
public interface ShipsForWeapons {
    /**
     * Every ship of this dimension that something could touch which flies straight from start to end during this tick. Both
     * are places in the world, start at the tick's beginning and end at its end; {@link Ship#before} and {@link Ship#now}
     * turn them into places on the ship.
     */
    void near(ServerLevel world, Vec3 start, Vec3 end, Consumer<Ship> visit);

    /** The ship this block of the ships' level is aboard, or null. */
    @Nullable
    Ship of(Level level, BlockPos pos);

    /** One ship, for the length of this tick. */
    interface Ship {
        int id();

        /** The dimension it flies in. */
        ServerLevel world();

        /** The level that holds its blocks, and the creatures and things aboard. Players aboard stand in {@link #world}. */
        ServerLevel host();

        boolean contains(BlockPos hostPos);

        /** At the beginning of this tick. */
        ShipPose before();

        /** At its end. */
        ShipPose now();

        /**
         * Takes these blocks away at once. They drop nothing, but what they held falls out. The engine hears of it with its
         * next tick. What does not fit into that waits here and goes to it in one of the next, in the same order; none is lost.
         * What this cuts off from the ship is lost at the start of the next tick; for now no part flies on as a ship of its own.
         * A piece of more than a tenth of the ship stays on it.
         */
        void shootAway(Collection<BlockPos> hostBlocks);

        /**
         * Pushes the ship in its next tick.
         *
         * @param hostPoint    where, in the ships' level
         * @param worldImpulse newton seconds along the axes of the world
         * @return false if nobody has launched the ship, or if that is no push. A parked ship only loses blocks
         */
        boolean push(Vec3 hostPoint, Vec3 worldImpulse);
    }
}
