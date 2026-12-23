package dev.projectneutron.neutron.client.module;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.projectneutron.neutron.module.Machine;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3f;

/** A machine with the faces of its parts, as its three files give them. */
record MachineFaces(Machine machine, Map<String, List<Face>> meshes, Map<String, Shape> shapes) {
    /** Four corners against the clock, in blocks from the hinge of the part; a triangle has its last corner twice, because the game draws quads. */
    record Face(ResourceLocation texture, int light, boolean clear, float[] at, float[] uv, Vector3f normal) {}

    private record Skin(ResourceLocation texture, int light, boolean clear) {}

    private static final Pattern GAP = Pattern.compile("\\s+");

    List<Face> of(int part) {
        return meshes.get(machine.parts().get(part).mesh());
    }

    static MachineFaces read(String id, String json, String obj, String mtl) {
        Machine machine = Machine.read(id, JsonParser.parseString(json).getAsJsonObject());
        try {
            Map<String, List<Face>> meshes = meshes(obj, skins(mtl, machine));
            for (Machine.Part part : machine.parts()) {
                if (!meshes.containsKey(part.mesh())) {
                    throw new JsonParseException(id + ": there is no mesh " + part.mesh() + " for " + part.name());
                }
            }
            return new MachineFaces(machine, meshes, meshes.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> Shape.of(e.getValue()))));
        } catch (IllegalArgumentException | IndexOutOfBoundsException | NullPointerException e) {
            throw new JsonParseException(id + ": the mesh cannot be read, " + e.getMessage(), e);
        }
    }

    private static Map<String, Skin> skins(String mtl, Machine machine) {
        Map<String, Skin> skins = new HashMap<>();
        String name = "";
        int light = 0;
        for (String line : mtl.split("\n")) {
            String[] w = GAP.split(line.strip());
            switch (w[0]) {
                case "newmtl" -> name = w[1];
                case "Ka" -> light = Math.round(Float.parseFloat(w[1]) * 15);
                case "map_Kd" -> skins.put(name, new Skin(ResourceLocation.parse(w[1]), light, machine.clear().contains(name)));
                default -> { }
            }
        }
        return skins;
    }

    private static Map<String, List<Face>> meshes(String obj, Map<String, Skin> skins) {
        Map<String, List<Face>> meshes = new HashMap<>();
        List<float[]> v = new ArrayList<>(), vt = new ArrayList<>();
        List<Face> mesh = null;
        Skin skin = null;
        for (String line : obj.split("\n")) {
            String[] w = GAP.split(line.strip());
            switch (w[0]) {
                case "o" -> meshes.put(w[1], mesh = new ArrayList<>());
                case "usemtl" -> skin = skins.get(w[1]);
                case "v", "vt" -> {
                    float[] row = new float[w.length - 1];
                    for (int i = 0; i < row.length; i++) {
                        row[i] = Float.parseFloat(w[i + 1]);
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
        normal.normalize();
        for (int first = 1; first + 1 < count; first += 2) {
            int[] four = {0, first, first + 1, Math.min(first + 2, count - 1)};
            float[] corners = new float[12], tiles = new float[8];
            for (int i = 0; i < 4; i++) {
                System.arraycopy(at[four[i]], 0, corners, 3 * i, 3);
                tiles[2 * i] = Math.clamp(uv[four[i]][0], 0.004f, 0.996f);   // at the very edge specks of the next texture show
                tiles[2 * i + 1] = Math.clamp(uv[four[i]][1], 0.004f, 0.996f);
            }
            mesh.add(new Face(skin.texture, skin.light, skin.clear, corners, tiles, normal));
        }
    }

    /** The solid faces of a mesh that look the same way and shine alike: however the part turns, one brightness goes for all of them. */
    record Side(Vector3f normal, int light, List<Face> faces) {}

    /** A mesh made ready to be drawn: its sides, its clear faces, and the middle of the box round it with half that box's size. */
    record Shape(List<Face> solid, List<Side> sides, List<Face> clear, Vector3f middle, Vector3f half) {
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

    /** The box round everything, however far its parts may turn or slide. */
    float reach() {
        float far = 0;
        for (Machine.Part part : machine.parts()) {
            float at = part.hinge().length() + (part.slides() ? Math.max(Math.abs(part.least()), Math.abs(part.most())) : 0);
            for (Face face : meshes.get(part.mesh())) {
                for (int i = 0; i < 12; i += 3) {
                    far = Math.max(far, at + new Vector3f(Arrays.copyOfRange(face.at, i, i + 3)).length());
                }
            }
        }
        return far;
    }
}
