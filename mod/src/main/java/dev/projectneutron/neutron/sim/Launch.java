package dev.projectneutron.neutron.sim;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * A round that a gun on the ground wants to fire in the next tick. Until then it is only a wish: the round is still in the
 * gun, and {@link NeutronSimManager#cancel} takes the wish back.
 *
 * @param muzzle  where it starts, in the world
 * @param bore    where the barrel points, of any length
 * @param gun     which make of gun, by its number in {@code munitions.toml}
 * @param shell   which shell, by its number there
 * @param own     the blocks of the gun, which the round does not meet until it has left them
 * @param shooter whoever fired it, whom it spares until then
 * @param ready   is asked right before it is fired; if the gun is not, nothing happens
 * @param after   is told once what became of it, when blocks may be changed again. If the round flew, this comes before
 *                anything else of that tick, so nobody finds it in the gun as well.
 */
public record Launch(
    ServerLevel level, Vec3 muzzle, Vec3 bore, int gun, int shell, Predicate<BlockPos> own, @Nullable Entity shooter, BooleanSupplier ready,
    Consumer<Result> after
) {
    static final Result REFUSED = new Result(false, 0.0f, Vec3.ZERO);

    /**
     * @param flew  false if there was no room for one more round in the air, if there is no such gun or shell, or if the gun
     *              was not ready any more
     * @param push  on the gun, in newton seconds
     * @param speed of the round, in blocks per second
     */
    public record Result(boolean flew, float push, Vec3 speed) {}
}
