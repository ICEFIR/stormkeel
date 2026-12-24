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
 * A missile that a ground nest wants to launch in the next tick. Until then it is only a wish, and
 * {@link NeutronSimManager#cancelMissile} takes the wish back.
 *
 * @param muzzle  where it leaves its nest, in the world
 * @param bore    initial launch direction, of any non-zero length
 * @param missile which missile make, by its number in {@code munitions.toml}
 * @param clear   lateral blocks to stay clear of its own hull (0 on the ground)
 * @param target  target block in the same level; never loads an unloaded chunk
 * @param own     the launcher's own blocks, spared until the missile leaves them
 * @param shooter whoever triggered the launch, if anyone
 * @param ready   checked right before launch; if false, nothing flies
 * @param after   told once what became of the launch, when blocks may change again
 */
public record MissileLaunch(
    ServerLevel level, Vec3 muzzle, Vec3 bore, int missile, int clear, BlockPos target,
    Predicate<BlockPos> own, @Nullable Entity shooter, BooleanSupplier ready, Consumer<Launch.Result> after
) {
    public MissileLaunch {
        target = target.immutable();
    }
}
