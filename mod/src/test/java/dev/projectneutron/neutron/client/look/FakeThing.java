package dev.projectneutron.neutron.client.look;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** A drawn thing whose faces and place a test can change. */
final class FakeThing implements DrawnThing {
    record Flat(Object self, List<float[]> all, Vector3f normal) implements Mesh {
        @Override
        public int faces() {
            return all.size();
        }

        @Override
        public void face(int index, float[] corners, Vector3f to) {
            System.arraycopy(all.get(index), 0, corners, 0, 12);
            to.set(normal);
        }
    }

    private final BlockPos home;
    AABB box;
    List<Piece> now = new ArrayList<>();

    FakeThing(BlockPos home) {
        this.home = home;
        box = new AABB(home);
    }

    /** One level face that looks up, from x0, z0 to x1, z1 at the height y. */
    static Mesh plate(float x0, float z0, float x1, float z1, float y) {
        return new Flat(new Object(), List.of(new float[] {x0, y, z0, x0, y, z1, x1, y, z1, x1, y, z0}), new Vector3f(0, 1, 0));
    }

    FakeThing with(Mesh mesh, Matrix4f place) {
        now = List.of(new Piece(mesh, place));
        return this;
    }

    @Override
    public Object self() {
        return this;
    }

    @Override
    public BlockPos home() {
        return home;
    }

    @Override
    public AABB box() {
        return box;
    }

    @Override
    public List<Piece> pieces() {
        return now;
    }
}
