package dev.projectneutron.ships;

/** Where a ship is. */
public interface ShipMotion {
    /** Pose at the end of the given tick; the pivot is in host coordinates. Asked once per tick, in rising order. */
    ShipPose poseAt(long tick);

    record Standing(ShipPose pose) implements ShipMotion {
        @Override
        public ShipPose poseAt(long tick) {
            return pose;
        }
    }

    /** A ship that is not in the engine: parked with nothing near it, being built, or left
     * behind by an engine that failed. */
    static ShipMotion standing(ShipPose pose) {
        return new Standing(pose);
    }
}
