package dev.projectneutron.neutron.client.module;

import dev.projectneutron.neutron.module.MachineFootEntity;
import dev.projectneutron.neutron.module.ModuleFootEntity;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** What machines and wings are made of just now, for whoever has to know what is solid without drawing it. Only the client's own thread asks. */
public final class MovingSolids {
    private MovingSolids() {}

    public static boolean moves(BlockEntity foot) {
        return foot instanceof MachineFootEntity || foot instanceof ModuleFootEntity;
    }

    /** The box it is drawn in, wherever its pieces go. */
    public static AABB box(BlockEntity foot) {
        var renderer = Minecraft.getInstance().getBlockEntityRenderDispatcher().getRenderer(foot);
        return renderer == null ? new AABB(foot.getBlockPos()) : renderer.getRenderBoundingBox(foot);
    }

    /** Where every stiff piece of it stands, counted from the corner of its foot; none while its shape is not known. */
    public static List<Matrix4f> places(BlockEntity foot) {
        if (foot instanceof ModuleFootEntity wing) {
            return WingRenderer.solids(wing).stream().map(WingRenderer.Solid::place).toList();
        }
        MachineFaces faces = facesOf(foot);
        if (faces == null) {
            return List.of();
        }
        List<Matrix4f> places = new ArrayList<>();
        Matrix4f[] parts = parts(foot, faces);
        places.addAll(List.of(parts));
        places.addAll(things(foot, parts).values());
        return places;
    }

    /** Every face one cannot see through. The array and the vector are used again for the next one. */
    public static void faces(BlockEntity foot, StillModels.Solids visit) {
        float[] at = new float[12];
        Vector3f normal = new Vector3f(), corner = new Vector3f();
        if (foot instanceof ModuleFootEntity wing) {
            for (WingRenderer.Solid piece : WingRenderer.solids(wing)) {
                Matrix3f turn = piece.place().normal(new Matrix3f());
                for (WingMesh.Face face : piece.mesh().faces) {
                    for (int i = 0; i < 4; i++) {
                        put(piece.place(), face.corners(), 5 * i, corner, at, 3 * i);
                    }
                    visit.face(at, turn.transform(face.normal(), normal));
                }
            }
            return;
        }
        MachineFaces faces = facesOf(foot);
        if (faces == null) {
            return;
        }
        Matrix4f[] parts = parts(foot, faces);
        for (int part = 0; part < parts.length; part++) {
            solid(faces.shape(part), parts[part], at, normal, corner, visit);
        }
        things(foot, parts).forEach((thing, place) -> solid(faces.shapeOfThing(thing), place, at, normal, corner, visit));
    }

    private static MachineFaces facesOf(BlockEntity foot) {
        return foot instanceof MachineFootEntity machine && machine.machine() != null ? MachineModels.get(machine.machine()) : null;
    }

    private static Matrix4f[] parts(BlockEntity foot, MachineFaces faces) {
        return ((MachineFootEntity) foot).placesAt(faces.machine(), foot.getLevel().getGameTime());
    }

    private static Map<Integer, Matrix4f> things(BlockEntity foot, Matrix4f[] parts) {
        return new TreeMap<>(((MachineFootEntity) foot).thingsAt(parts, foot.getLevel().getGameTime()));
    }

    private static void put(Matrix4f place, float[] from, int i, Vector3f corner, float[] to, int k) {
        place.transformPosition(corner.set(from[i], from[i + 1], from[i + 2]));
        to[k] = corner.x;
        to[k + 1] = corner.y;
        to[k + 2] = corner.z;
    }

    private static void solid(MachineFaces.Shape shape, Matrix4f place, float[] at, Vector3f normal, Vector3f corner, StillModels.Solids visit) {
        Matrix3f turn = place.normal(new Matrix3f());
        for (MachineFaces.Face face : shape.solid()) {
            for (int i = 0; i < 12; i += 3) {
                put(place, face.at(), i, corner, at, i);
            }
            visit.face(at, turn.transform(face.normal(), normal));
        }
    }
}
