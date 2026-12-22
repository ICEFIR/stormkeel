package dev.projectneutron.neutron.ship;

import java.util.List;

/**
 * A bug inside the ship engine ended a tick. The world is spent and can only be closed. Nothing of the tick was
 * published, so the poses of the tick before are the last good ones.
 */
public final class EngineFault extends Exception {
    private static final long serialVersionUID = 1L;

    private final transient List<Long> ships;

    EngineFault(List<Long> ships) {
        super("The ship engine failed" + (ships.isEmpty() ? "" : " among the ships " + ships));
        this.ships = List.copyOf(ships);
    }

    /** The ships it happened among, if that is known. */
    public List<Long> ships() {
        return ships;
    }
}
