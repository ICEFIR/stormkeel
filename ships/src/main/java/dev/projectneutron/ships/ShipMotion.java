package dev.projectneutron.ships;

/** Where a ship is. */
public interface ShipMotion {
    /** Pose at the end of the given tick; the pivot is in host coordinates. Asked once per tick, in rising order. */
    ShipPose poseAt(long tick);

    /** A ship that is not in the engine: being built, just loaded, or left behind by an engine that failed. */
    static ShipMotion standing(ShipPose pose) {
        return tick -> pose;
    }
}
