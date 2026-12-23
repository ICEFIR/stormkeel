package dev.projectneutron.neutron.compat;

import net.minecraft.world.phys.Vec3;

/** Every block, or other cube of one unit, that a straight line goes through, in the order in which it comes to them. */
public final class VoxelWalk {
    public interface Visitor {
        /**
         * @param share of the line after which it enters this block; 0 for the one it begins in
         * @return whether to go on
         */
        boolean enter(int x, int y, int z, double share);
    }

    private VoxelWalk() {}

    public static void walk(Vec3 from, Vec3 to, Visitor visitor) {
        int x = (int) Math.floor(from.x);
        int y = (int) Math.floor(from.y);
        int z = (int) Math.floor(from.z);
        double dx = to.x - from.x;
        double dy = to.y - from.y;
        double dz = to.z - from.z;
        double nextX = first(from.x, x, dx);
        double nextY = first(from.y, y, dy);
        double nextZ = first(from.z, z, dz);
        double share = 0.0;
        while (visitor.enter(x, y, z, share)) {
            share = Math.min(nextX, Math.min(nextY, nextZ));
            if (!(share <= 1.0)) {
                return;
            }
            if (share == nextX) {
                x += dx > 0.0 ? 1 : -1;
                nextX = first(from.x, x, dx);
            } else if (share == nextY) {
                y += dy > 0.0 ? 1 : -1;
                nextY = first(from.y, y, dy);
            } else {
                z += dz > 0.0 ? 1 : -1;
                nextZ = first(from.z, z, dz);
            }
        }
    }

    /** The share of the line after which it leaves the slice of blocks it is in, along one axis. */
    private static double first(double from, int block, double way) {
        return way == 0.0 ? Double.POSITIVE_INFINITY : ((way > 0.0 ? block + 1.0 : block) - from) / way;
    }
}
