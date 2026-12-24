package dev.projectneutron.neutron.client.module;

import dev.projectneutron.neutron.client.look.DrawnThing;
import dev.projectneutron.neutron.module.MachineFootEntity;
import dev.projectneutron.neutron.module.ModuleFootEntity;
import dev.projectneutron.neutron.module.StillModelEntity;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

/** Machines, wings and still models for whoever has to know what is solid without drawing it. Only the client's own thread asks. */
public final class DrawnSolids {
    private DrawnSolids() {}

    private record Thing(BlockEntity self, Supplier<List<DrawnThing.Piece>> now) implements DrawnThing {
        @Override
        public BlockPos home() {
            return self.getBlockPos();
        }

        @Override
        public AABB box() {
            var renderer = Minecraft.getInstance().getBlockEntityRenderDispatcher().getRenderer(self);
            return renderer == null ? new AABB(home()) : renderer.getRenderBoundingBox(self);
        }

        @Override
        public List<Piece> pieces() {
            return now.get();
        }
    }

    private record Faces(List<MachineFaces.Face> self) implements DrawnThing.Mesh {
        @Override
        public int faces() {
            return self.size();
        }

        @Override
        public void face(int index, float[] corners, Vector3f normal) {
            System.arraycopy(self.get(index).at(), 0, corners, 0, 12);
            normal.set(self.get(index).normal());
        }
    }

    private record Wing(WingMesh self) implements DrawnThing.Mesh {
        @Override
        public int faces() {
            return self.faces.size();
        }

        @Override
        public void face(int index, float[] corners, Vector3f normal) {
            WingMesh.Face face = self.faces.get(index);
            for (int i = 0; i < 4; i++) {
                System.arraycopy(face.corners(), 5 * i, corners, 3 * i, 3);
            }
            normal.set(face.normal());
        }
    }

    /** Null for a block that shows no such thing. */
    public static @Nullable DrawnThing of(BlockEntity block) {
        if (block.isRemoved()) {
            return null;
        }
        return switch (block) {
            case MachineFootEntity foot -> new Thing(foot, () -> machine(foot));
            case ModuleFootEntity foot -> new Thing(foot, () -> wing(foot));
            case StillModelEntity keeper -> new Thing(keeper, () -> still(keeper));
            default -> null;
        };
    }

    private static List<DrawnThing.Piece> machine(MachineFootEntity foot) {
        MachineFaces faces = foot.machine() == null ? null : MachineModels.get(foot.machine());
        if (faces == null) {
            return List.of();
        }
        long tick = foot.getLevel().getGameTime();
        Matrix4f[] parts = foot.placesAt(faces.machine(), tick);
        List<DrawnThing.Piece> pieces = standing(parts, i -> foot.shows(faces.machine(), i), i -> new Faces(faces.shape(i).solid()));
        new TreeMap<>(foot.thingsAt(parts, tick)).forEach((thing, place) -> pieces.add(new DrawnThing.Piece(new Faces(faces.shapeOfThing(thing).solid()), place)));
        return pieces;
    }

    /** The parts of a machine that are there to be drawn. One that is hidden keeps its place, for things may hang on it. */
    public static List<DrawnThing.Piece> standing(Matrix4f[] parts, IntPredicate shows, IntFunction<DrawnThing.Mesh> mesh) {
        List<DrawnThing.Piece> pieces = new ArrayList<>();
        for (int i = 0; i < parts.length; i++) {
            if (shows.test(i)) {
                pieces.add(new DrawnThing.Piece(mesh.apply(i), parts[i]));
            }
        }
        return pieces;
    }

    private static List<DrawnThing.Piece> wing(ModuleFootEntity foot) {
        List<DrawnThing.Piece> pieces = new ArrayList<>(3);
        for (WingRenderer.Stiff piece : WingRenderer.stiff(foot, foot.wing().opened(0))) {
            pieces.add(new DrawnThing.Piece(new Wing(piece.mesh()), new Matrix4f().translation((float) piece.at().x, (float) piece.at().y, (float) piece.at().z).rotate(piece.turn())));
        }
        return pieces;
    }

    private static List<DrawnThing.Piece> still(StillModelEntity keeper) {
        StillModels.Lie lie = StillModels.of(keeper);
        return lie == null ? List.of() : List.of(new DrawnThing.Piece(new Faces(lie.solid), new Matrix4f()));
    }
}
