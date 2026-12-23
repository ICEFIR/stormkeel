package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec3;

/** Is told of each shield near a way, see {@link NeutronSimManager#shieldsNear}. */
@FunctionalInterface
public interface ShieldVisitor {
    /**
     * @param shield its number in Rust
     * @param body   its shape
     * @param seen   where the way is as seen from its block, see {@link ShieldWay}, at even times from the beginning of the tick to its end: two
     *               places for a straight way, more for a shield that swings about with a turning ship
     */
    void near(int shield, ShieldBody body, Vec3[] seen);
}
