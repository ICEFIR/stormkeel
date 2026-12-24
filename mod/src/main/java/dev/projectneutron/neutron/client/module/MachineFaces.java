package dev.projectneutron.neutron.client.module;

import com.google.gson.JsonParseException;
import dev.projectneutron.neutron.module.Machine;
import dev.projectneutron.neutron.module.MachineMoves;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** A machine with the faces of its parts, as the server and the resource packs give them. */
record MachineFaces(Machine machine, Map<String, List<Face>> meshes, Map<String, Shape> shapes, float reach) {
    /** Sides of one mesh at most; `MachineRenderer` numbers what it keeps of a part by them. */
    static final int SIDES = 4095;

    /**
     * Four corners against the clock, in blocks from the hinge of the part; a triangle has its last corner twice, because the game draws quads.
     * `painted`: red, green and blue of each corner, 0 to 1, by which its texture is darkened or tinted; null where it stays as it is.
     */
    record Face(ResourceLocation texture, int light, boolean clear, float[] at, float[] uv, Vector3f normal, float @Nullable [] painted) {
        Face(ResourceLocation texture, int light, boolean clear, float[] at, float[] uv, Vector3f normal) {
            this(texture, light, clear, at, uv, normal, null);
        }

        float paint(int corner, int colour) {
            return painted == null ? 1 : painted[3 * corner + colour];
        }
    }

    record Skin(ResourceLocation texture, int light, boolean clear) {}

    private static final Pattern GAP = Pattern.compile("\\s+");

    List<Face> of(int part) {
        return meshes.get(machine.parts().get(part).mesh());
    }

    static MachineFaces of(Machine machine, @Nullable MachineMoves moves, String obj, String mtl) {
        String id = machine.id();
        try {
            Map<String, List<Face>> meshes = meshes(obj, skins(mtl, machine.clear()));
            for (Machine.Part part : machine.parts()) {
                if (!meshes.containsKey(part.mesh())) {
                    throw new JsonParseException(id + ": there is no mesh " + part.mesh() + " for " + part.name());
                }
            }
            for (Machine.Thing thing : machine.things()) {
                if (!meshes.containsKey(thing.mesh())) {
                    throw new JsonParseException(id + ": there is no mesh " + thing.mesh() + " for " + thing.name());
                }
            }
            Map<String, Shape> shapes = meshes.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> Shape.of(e.getValue())));
            shapes.forEach((mesh, shape) -> check(shape.sides.size() <= SIDES, "looks " + shape.sides.size() + " ways with its mesh " + mesh + ", more than " + SIDES));
            return new MachineFaces(machine, meshes, shapes, reach(machine, moves, meshes));
        } catch (IllegalArgumentException | IndexOutOfBoundsException | NullPointerException e) {
            throw new JsonParseException(id + ": the mesh cannot be read, " + e.getMessage(), e);
        }
    }

    private static void check(boolean right, String wrong) {
        if (!right) {
            throw new IllegalArgumentException(wrong);
        }
    }

    private static float number(String word) {
        float v = Float.parseFloat(word);
        check(Float.isFinite(v), word + " is no number");
        return v;
    }

    static Map<String, Skin> skins(String mtl, Collection<String> clear) {
        Map<String, Skin> skins = new HashMap<>();
        String name = "";
        int light = 0;
        boolean seeThrough = false;
        for (String line : mtl.split("\n")) {
            String[] w = GAP.split(line.strip());
            switch (w[0]) {
                case "newmtl" -> {
                    name = w[1];
                    light = 0;
                    seeThrough = clear.contains(name);
                }
                case "d" -> seeThrough |= number(w[1]) < 1;
                case "Ka" -> {
                    float shine = number(w[1]);
                    light = Math.round(shine * 15);
                    check(shine >= 0 && shine <= 1, name + " shines with " + w[1] + ", which is not between 0 and 1");
                }
                case "map_Kd" -> {
                    ResourceLocation texture = ResourceLocation.tryParse(w[1]);
                    check(texture != null, name + " has a texture that cannot be named so: " + w[1]);
                    skins.put(name, new Skin(texture, light, seeThrough));
                }
                default -> { }
            }
        }
        return skins;
    }

    static Map<String, List<Face>> meshes(String obj, Map<String, Skin> skins) {
        Map<String, List<Face>> meshes = new HashMap<>();
        List<float[]> v = new ArrayList<>(), vt = new ArrayList<>();
        List<Face> mesh = null;
        Skin skin = null;
        for (String line : obj.split("\n")) {
            String[] w = GAP.split(line.strip());
            switch (w[0]) {
                case "o" -> meshes.put(w[1], mesh = new ArrayList<>());
                case "usemtl" -> {
                    skin = skins.get(w[1]);
                    check(skin != null, "there is no material " + w[1] + " with a texture");
                }
                case "v", "vt" -> {
                    float[] row = new float[w.length - 1];
                    for (int i = 0; i < row.length; i++) {
                        row[i] = number(w[i + 1]);
                    }
                    check(w[0].equals("vt") || row.length == 3 || row.length == 6, "a corner has " + row.length + " numbers: three for its place, and three more if it is painted");
                    for (int i = 3; i < row.length; i++) {
                        check(row[i] >= 0 && row[i] <= 1, "a corner is painted with " + row[i] + ", which is not between 0 and 1");
                    }
                    (w[0].equals("v") ? v : vt).add(row);
                }
                case "f" -> face(w, v, vt, skin, mesh);
                default -> { }
            }
        }
        return meshes;
    }

    /** A face of more than four corners becomes several. */
    private static void face(String[] w, List<float[]> v, List<float[]> vt, Skin skin, List<Face> mesh) {
        int count = w.length - 1;
        float[][] at = new float[count][], uv = new float[count][];
        for (int i = 0; i < count; i++) {
            String[] c = w[i + 1].split("/");
            at[i] = v.get(Integer.parseInt(c[0]) - 1);
            uv[i] = vt.get(Integer.parseInt(c[1]) - 1);
        }
        Vector3f normal = new Vector3f(), a = new Vector3f(at[0]);
        for (int i = 1; i + 1 < count; i++) {
            normal.add(new Vector3f(at[i]).sub(a).cross(new Vector3f(at[i + 1]).sub(a)));
        }
        boolean painted = Arrays.stream(at).anyMatch(corner -> corner.length == 6);
        check(!painted || Arrays.stream(at).allMatch(corner -> corner.length == 6), "only some corners of a face are painted");
        check(normal.length() > 1e-9f, "a face at " + a.x + " " + a.y + " " + a.z + " has no area");
        normal.normalize();
        for (int first = 1; first + 1 < count; first += 2) {
            int[] four = {0, first, first + 1, Math.min(first + 2, count - 1)};
            float[] corners = new float[12], tiles = new float[8], paint = painted ? new float[12] : null;
            for (int i = 0; i < 4; i++) {
                System.arraycopy(at[four[i]], 0, corners, 3 * i, 3);
                if (painted) {
                    System.arraycopy(at[four[i]], 3, paint, 3 * i, 3);
                }
                tiles[2 * i] = Math.clamp(uv[four[i]][0], 0.004f, 0.996f);   // at the very edge specks of the next texture show
                tiles[2 * i + 1] = Math.clamp(uv[four[i]][1], 0.004f, 0.996f);
            }
            mesh.add(new Face(skin.texture, skin.light, skin.clear, corners, tiles, normal, paint));
        }
    }

    /** The solid faces of a mesh that look the same way and shine alike: however the part turns, one brightness goes for all of them. */
    record Side(Vector3f normal, int light, List<Face> faces) {}

    /** A mesh made ready to be drawn: its sides, its clear faces, and the middle of the box round it with half that box's size. */
    record Shape(List<Face> solid, List<Side> sides, List<Face> clear, Vector3f middle, Vector3f half) {
        /** Of those that keep a mesh; the clear ones are written anew for each picture. */
        int faces() {
            return solid.size();
        }

        private static Shape of(List<Face> faces) {
            Map<List<Integer>, Side> sides = new LinkedHashMap<>();
            Vector3f low = new Vector3f(Float.MAX_VALUE), high = new Vector3f(-Float.MAX_VALUE);
            for (Face f : faces) {
                for (int i = 0; i < 12; i += 3) {
                    Vector3f corner = new Vector3f(f.at[i], f.at[i + 1], f.at[i + 2]);
                    low.min(corner);
                    high.max(corner);
                }
                if (!f.clear) {
                    sides.computeIfAbsent(List.of(Math.round(64 * f.normal.x), Math.round(64 * f.normal.y), Math.round(64 * f.normal.z), f.light), k -> new Side(f.normal, f.light, new ArrayList<>())).faces.add(f);
                }
            }
            return new Shape(faces.stream().filter(f -> !f.clear).toList(), List.copyOf(sides.values()), faces.stream().filter(Face::clear).toList(), new Vector3f(low).add(high).mul(0.5f), high.sub(low).mul(0.5f));
        }
    }

    Shape shape(int part) {
        return shapes.get(machine.parts().get(part).mesh());
    }

    Shape shapeOfThing(int thing) {
        return shapes.get(machine.things().get(thing).mesh());
    }

    /**
     * How far anything of the machine can come from its origin. A part's hinge goes no further than the one that carries it, the way between the
     * two, and what it slides; turning leaves it where it is. What a part carries lies as far from its hinge as when it took it.
     */
    private static float reach(Machine machine, @Nullable MachineMoves moves, Map<String, List<Face>> meshes) {
        List<Machine.Part> parts = machine.parts();
        float[] hinge = new float[parts.size()];
        float far = 0;
        for (int i = 0; i < hinge.length; i++) {
            Machine.Part part = parts.get(i);
            hinge[i] = (part.parent() < 0 ? part.hinge().length() : hinge[part.parent()] + part.hinge().distance(parts.get(part.parent()).hinge()))
                + (part.slides() ? Math.max(Math.abs(part.least()), Math.abs(part.most())) : 0);
            far = Math.max(far, hinge[i] + reach(meshes.get(part.mesh()), new Matrix4f()));
        }
        for (List<MachineMoves.Load> loads : moves == null ? List.<List<MachineMoves.Load>>of() : moves.loads().values()) {
            for (MachineMoves.Load load : loads) {
                for (MachineMoves.Hold hold : load.holds()) {
                    far = hold.by() < 0 ? far : Math.max(far, hinge[hold.by()] + reach(meshes.get(machine.things().get(load.thing()).mesh()), hold.way()));
                }
            }
        }
        return far;
    }

    /** How far the farthest corner lies from the hinge of a part to which `way` leads. */
    private static float reach(List<Face> mesh, Matrix4f way) {
        float far = 0;
        for (Face face : mesh) {
            for (int k = 0; k < 12; k += 3) {
                far = Math.max(far, way.transformPosition(new Vector3f(face.at[k], face.at[k + 1], face.at[k + 2])).length());
            }
        }
        return far;
    }

    /** The box round everything, wherever its parts turn or slide to. `frame`: the way from the machine's origin to the corner of its foot. */
    AABB box(BlockPos foot, Matrix4f frame) {
        Vector3f origin = frame.getTranslation(new Vector3f());
        return AABB.ofSize(new Vec3(foot.getX() + (double) origin.x, foot.getY() + (double) origin.y, foot.getZ() + (double) origin.z), 2 * reach, 2 * reach, 2 * reach);
    }
}
