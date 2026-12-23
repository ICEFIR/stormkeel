package dev.projectneutron.neutron.sim;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * A round that a gun on the ground wants to fire in the next tick.
 *
 * @param muzzle  where it starts, in the world
 * @param bore    where the barrel points, of any length
 * @param gun     which make of gun, by its number in {@code munitions.toml}
 * @param shell   which shell, by its number there
 * @param own     the blocks of the gun, which the round does not meet until it has left them
 * @param shooter whoever fired it, whom it spares until then
 * @param after   is told what became of it, when blocks may be changed again
 */
public record Launch(
    ServerLevel level, Vec3 muzzle, Vec3 bore, int gun, int shell, Predicate<BlockPos> own, @Nullable Entity shooter, Consumer<Result> after
) {
    /**
     * @param flew  false if there was no room for one more round in the air, or if there is no such gun or shell
     * @param push  on the gun, in newton seconds
     * @param speed of the round, in blocks per second
     */
    public record Result(boolean flew, float push, Vec3 speed) {}
}
