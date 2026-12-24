package dev.projectneutron.neutron.client.look;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Something aboard that is drawn without being made of blocks: a machine, a wing, still models. */
public interface DrawnThing {
    /** Faces that never move against each other. */
    interface Mesh {
        /** What it is made of: another object means other faces. */
        Object self();

        int faces();

        /** The four corners of a face, x, y, z each, and where it looks. */
        void face(int index, float[] corners, Vector3f normal);
    }

    /** @param place from the mesh to the corner of {@link #home} */
    record Piece(Mesh mesh, Matrix4f place) {}

    /** The same object as long as it is the same thing. */
    Object self();

    BlockPos home();

    /** All it can ever reach, where the ship is stored. */
    AABB box();

    /** All one cannot see through, as it stands now. */
    List<Piece> pieces();
}
