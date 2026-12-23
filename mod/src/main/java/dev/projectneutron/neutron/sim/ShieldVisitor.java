package dev.projectneutron.neutron.sim;

import net.minecraft.world.phys.Vec3;

/** Is told of each shield near a way, see {@link NeutronSimManager#shieldsNear}. */
@FunctionalInterface
public interface ShieldVisitor {
    /**
     * @param shield its number in Rust
     * @param radius how far it reaches from its middle, which is not the same for all
     * @param seen   where the way is as seen from its middle, at even times from the beginning of the tick to its end: two
     *               places for a straight way, more for a shield that swings about with a turning ship
     */
    void near(int shield, double radius, Vec3[] seen);
}
