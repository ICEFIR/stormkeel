package dev.projectneutron.neutron.compat;

import net.minecraft.world.phys.AABB;

import java.util.function.Consumer;

/** A block entity that moves parts of its own about. For the size of its ship they count only where they are at rest. */
public interface MovesOnItsOwn {
    /** The boxes round its parts at rest, in its level. */
    void atRest(Consumer<AABB> visit);
}
