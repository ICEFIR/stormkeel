package dev.projectneutron.ships;

/** A chunk that knows whether a hull stands in it, also when nobody else knows of that ship any more. Then it still has to be written, whenever that is. */
public interface ShipChunk {
    void neutron$setHull(boolean hull);

    boolean neutron$isHull();
}
