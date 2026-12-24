package dev.projectneutron.neutron.client.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.projectneutron.neutron.module.Machine;
import dev.projectneutron.neutron.module.MachineFootEntity;
import dev.projectneutron.neutron.module.MachineMoves;
import dev.projectneutron.neutron.module.MachinePose;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.InactiveProfiler;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class MachineFacesTest {
    private static String text(String name) throws IOException {
        try (var in = MachineFacesTest.class.getResourceAsStream("/machine/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static MachineFaces read(String id, String json, String obj, String mtl) {
        return MachineFaces.of(Machine.read(id, JsonParser.parseString(json).getAsJsonObject()), null, obj, mtl);
    }

    private static MachineFaces engine() throws IOException {
        return MachineFaces.of(engine(text("engine.json")), null, text("engine.obj"), text("engine.mtl"));
    }

    private static double area(MachineFaces faces, String part) {
        double sum = 0;
        for (MachineFaces.Face f : faces.of(faces.machine().part(part))) {
            Vector3f[] c = new Vector3f[4];
            for (int i = 0; i < 4; i++) {
                c[i] = new Vector3f(f.at()[3 * i], f.at()[3 * i + 1], f.at()[3 * i + 2]);
            }
            sum += new Vector3f(c[2]).sub(c[0]).cross(new Vector3f(c[3]).sub(c[1])).dot(f.normal()) / 2;
        }
        return sum;
    }

    /** Twice each pair of sides of the boxes in `machine_fixture.py`; a face turned inside out would count as less. */
    @Test
    void everyPartHasItsWholeSkinLookingOutward() throws IOException {
        MachineFaces faces = engine();
        assertEquals(2 * (6 * 6 + 6 + 6), area(faces, "wheel"), 1e-2);
        assertEquals(6 * 4, area(faces, "head"), 1e-2);
        assertEquals(2 * 0.16 + 4 * 0.4 * 9, area(faces, "rod"), 1e-2);
    }

    @Test
    void lampsShineAndGlassIsClear() throws IOException {
        MachineFaces faces = engine();
        assertTrue(faces.of(faces.machine().part("needle")).stream().allMatch(f -> f.light() == 15 && !f.clear()));
        assertTrue(faces.of(faces.machine().part("tap")).stream().allMatch(MachineFaces.Face::clear));
        assertTrue(faces.of(0).stream().noneMatch(f -> f.clear() || f.light() > 0));
    }

    /** Still models have no list of clear materials beside their mesh, so the material says it. */
    @Test
    void aMaterialCanSayThatOneSeesThroughIt() {
        var skins = MachineFaces.skins("newmtl a\nd 0\nKa 0 0 0\nmap_Kd x:y\nnewmtl b\nKa 1 1 1\nmap_Kd x:y\n", java.util.List.of());
        assertTrue(skins.get("a").clear() && !skins.get("b").clear());
        assertTrue(skins.get("b").light() == 15);
    }

    /** Turned in any way, all faces of a side are equally bright, so one number is enough for them. */
    @Test
    void theSidesOfAPartAreAllItsSolidFacesByTheWayTheyLook() throws IOException {
        MachineFaces faces = engine();
        for (Machine.Part part : faces.machine().parts()) {
            MachineFaces.Shape shape = faces.shape(faces.machine().part(part.name()));
            assertEquals(shape.solid().size(), shape.sides().stream().mapToInt(side -> side.faces().size()).sum());
            for (MachineFaces.Side side : shape.sides()) {
                assertTrue(side.faces().stream().allMatch(f -> f.normal().distance(side.normal()) < 0.03f && f.light() == side.light()));
            }
        }
        assertEquals(6, faces.shape(faces.machine().part("wheel")).sides().size());
    }

    private static final String PAINTED = "o box\nusemtl iron\nv 0 0 0 1 0.5 0\nv 1 0 0 0 0 1\nv 1 1 0 0.25 1 1\nvt 0 0\nvt 1 0\nvt 1 1\nf 1/1 2/2 3/3\n";

    /** Soft shadow and glow lie in the corners of a still model; a triangle repeats its last corner, and that one's paint too. */
    @Test
    void cornersKeepTheirPaint() {
        var skins = MachineFaces.skins(IRON, List.of());
        MachineFaces.Face plain = MachineFaces.meshes(CUBE, skins).get("box").getFirst(), painted = MachineFaces.meshes(PAINTED, skins).get("box").getFirst();
        assertTrue(plain.painted() == null && plain.paint(3, 2) == 1);
        float[] all = {1, 0.5f, 0, 0, 0, 1, 0.25f, 1, 1, 0.25f, 1, 1};
        for (int i = 0; i < 12; i++) {
            assertEquals(all[i], painted.paint(i / 3, i % 3));
        }
    }

    @Test
    void paintIsWholeAndBetweenNoneAndFull() {
        var skins = MachineFaces.skins(IRON, List.of());
        for (String wrong : List.of(PAINTED.replace("1 0.5 0\nv 1", "1 0.5 1.5\nv 1"), PAINTED.replace("1 0.5 0\nv 1", "1 -0.5 0\nv 1"), PAINTED.replace(" 0 0 1\nv 1 1", "\nv 1 1"), PAINTED.replace("0 0 0 1 0.5 0", "0 0 0 1"))) {
            assertTrue(!wrong.equals(PAINTED));
            assertThrows(IllegalArgumentException.class, () -> MachineFaces.meshes(wrong, skins));
        }
    }

    private static final String CUBE = "o box\nusemtl iron\nv 0 0 0\nv 1 0 0\nv 1 1 0\nvt 0 0\nvt 1 0\nvt 1 1\nf 1/1 2/2 3/3\n", IRON = "newmtl iron\nmap_Kd made:block/iron\n";

    private static void everythingStaysInTheBox(MachineFaces faces, List<Map<Integer, Double>> poses) {
        Machine machine = faces.machine();
        for (Direction ahead : Direction.Plane.HORIZONTAL) {
            Matrix4f frame = MachineFootEntity.frame(ahead, new Vector3f(3, 40, -25), machine.foot());
            BlockPos foot = new BlockPos(1000, 60, -2000);
            AABB box = faces.box(foot, frame).inflate(1e-3);
            for (Map<Integer, Double> pose : poses) {
                Matrix4f[] places = MachinePose.of(machine, pose);
                for (int part = 0; part < places.length; part++) {
                    for (MachineFaces.Face f : faces.of(part)) {
                        for (int i = 0; i < 12; i += 3) {
                            Vector3f at = frame.transformPosition(places[part].transformPosition(new Vector3f(f.at()[i], f.at()[i + 1], f.at()[i + 2])));
                            assertTrue(box.contains(foot.getX() + (double) at.x, foot.getY() + (double) at.y, foot.getZ() + (double) at.z), machine.parts().get(part).name() + " at " + pose + " looking " + ahead);
                        }
                    }
                }
            }
        }
    }

    @Test
    void nothingEverLeavesTheBoxThatIsLookedFor() throws IOException {
        MachineFaces engine = engine();
        int wheel = engine.machine().part("wheel");
        everythingStaysInTheBox(engine, IntStream.range(0, 24).mapToObj(k -> Map.of(wheel, 15.0 * k)).toList());
        assertTrue(engine.reach() < 40);
        MachineFaces crane = read("crane", """
            {"foot": [0, -7, 0], "parts": [
             {"name": "sledge", "parent": null, "mesh": "box", "hinge": [0, 0, 0], "axis": [1, 0, 0], "slide": [-2, 10]},
             {"name": "arm", "parent": "sledge", "mesh": "box", "hinge": [10, 0, 0], "axis": [0, 1, 0], "turn": [-180, 180]},
             {"name": "hook", "parent": "arm", "mesh": "box", "hinge": [15, 0, 0], "axis": [0, 1, 0], "slide": [-6, 0]}]}""", CUBE, IRON);
        everythingStaysInTheBox(crane, List.of(Map.of(), Map.of(0, 10.0), Map.of(0, -2.0, 1, 180.0), Map.of(0, 10.0, 1, 90.0, 2, -6.0)));
        assertTrue(crane.reach() > 25);
    }

    private static void refused(String why, String obj, String mtl) throws IOException {
        String json = text("engine.json"), said = assertThrows(JsonParseException.class, () -> read("engine", json, obj, mtl)).getMessage();
        assertTrue(said.startsWith("engine: ") && said.contains(why), said);
    }

    @Test
    void damagedMeshesAreRefusedByName() throws IOException {
        String obj = text("engine.obj"), mtl = text("engine.mtl");
        String corner = obj.substring(obj.indexOf("\nv ") + 3).lines().findFirst().orElseThrow().split(" ")[0], tile = obj.substring(obj.indexOf("\nvt ") + 4).lines().findFirst().orElseThrow().split(" ")[0];
        for (String bad : List.of("NaN", "Infinity", "-1e99")) {
            refused("is no number", obj.replaceFirst("\nv " + Pattern.quote(corner), "\nv " + bad), mtl);
            refused("is no number", obj.replaceFirst("\nvt " + Pattern.quote(tile), "\nvt " + bad), mtl);
            refused("is no number", obj, mtl.replace("Ka 1 1 1", "Ka " + bad + " 1 1"));
        }
        for (String bad : List.of("1.2", "1.01", "-0.01", "-1")) {
            refused("not between 0 and 1", obj, mtl.replace("Ka 1 1 1", "Ka " + bad + " 1 1"));
        }
        refused("has no area", obj + "o more\nusemtl iron\nf 1/1 1/1 1/1\n", mtl);
        refused("no material wood", obj + "o more\nusemtl wood\nf 1/1 2/2 3/3\n", mtl);
        refused("Made:block/glass", obj, mtl.replace("made:block/glass", "Made:block/glass"));
    }

    @Test
    void aMaterialThatSaysNothingOfLightDoesNotShine() {
        String json = "{\"foot\": [0, 0, 0], \"parts\": [{\"name\": \"a\", \"parent\": null, \"mesh\": \"box\", \"hinge\": [0, 0, 0]}]}";
        assertEquals(0, read("a", json, CUBE, "newmtl lamp\nKa 1 1 1\nmap_Kd made:block/lamp\n" + IRON).of(0).getFirst().light());
    }

    /** One damaged machine is left out; the others are there. */
    @Test
    void aDamagedMachineDoesNotKeepTheOthersAway() throws IOException {
        Map<ResourceLocation, String> files = new HashMap<>();
        for (String name : List.of("good", "bad_texture", "no_mesh")) {
            for (String end : List.of("obj", "mtl")) {
                files.put(ResourceLocation.fromNamespaceAndPath("made", "machines/" + name + "." + end), text("engine." + end));
            }
        }
        files.computeIfPresent(ResourceLocation.parse("made:machines/bad_texture.mtl"), (k, t) -> t.replace("made:block/glass", "Made:block/glass"));
        files.remove(ResourceLocation.parse("made:machines/no_mesh.obj"));
        ResourceManager packs = new ResourceManager() {
            @Override
            public Set<String> getNamespaces() {
                return Set.of("made");
            }

            @Override
            public Optional<Resource> getResource(ResourceLocation at) {
                return Optional.ofNullable(files.get(at)).map(t -> new Resource(null, () -> new ByteArrayInputStream(t.getBytes(StandardCharsets.UTF_8))));
            }

            @Override
            public List<Resource> getResourceStack(ResourceLocation at) {
                return getResource(at).stream().toList();
            }

            @Override
            public Map<ResourceLocation, Resource> listResources(String path, Predicate<ResourceLocation> wanted) {
                return files.keySet().stream().filter(wanted).collect(Collectors.toMap(at -> at, at -> getResource(at).orElseThrow()));
            }

            @Override
            public Map<ResourceLocation, List<Resource>> listResourceStacks(String path, Predicate<ResourceLocation> wanted) {
                return Map.of();
            }

            @Override
            public Stream<PackResources> listPacks() {
                return Stream.empty();
            }
        };
        Map<ResourceLocation, Machine> machines = new HashMap<>();
        for (String name : List.of("good", "bad_texture", "no_mesh")) {
            machines.put(ResourceLocation.fromNamespaceAndPath("made", name), engine(text("engine.json")));
        }
        assertEquals(Set.of(ResourceLocation.parse("made:good")), MachineModels.join(machines, Map.of(), new MachineModels().prepare(packs, InactiveProfiler.INSTANCE)).keySet());
    }

    @Test
    void aMissingMeshIsNamed() throws IOException {
        String json = text("engine.json").replace("\"mesh\": \"rod\"", "\"mesh\": \"stick\""), obj = text("engine.obj"), mtl = text("engine.mtl");
        assertTrue(assertThrows(JsonParseException.class, () -> MachineFaces.of(engine(json), null, obj, mtl)).getMessage().contains("no mesh stick for rod"));
        assertThrows(JsonParseException.class, () -> MachineFaces.of(engine(text("engine.json")), null, obj.replace("f 1/", "f 99999/"), mtl));
    }

    private static Machine engine(String json) {
        return Machine.read("engine", JsonParser.parseString(json).getAsJsonObject());
    }

    /** The server's half and the resource pack's half come at different times and need not fit: then nothing is drawn, and nothing breaks. */
    @Test
    void onlyHalvesThatFitAreDrawn() throws IOException {
        ResourceLocation id = ResourceLocation.parse("neutron:engine");
        var machines = Map.of(id, engine(text("engine.json")));
        var look = new MachineModels.Files(text("engine.obj"), text("engine.mtl"));
        assertTrue(MachineModels.join(Map.of(), Map.of(), Map.of(id, look)).isEmpty() && MachineModels.join(machines, Map.of(), Map.of()).isEmpty(), "one half is not enough");
        MachineFaces first = MachineModels.join(machines, Map.of(), Map.of(id, look)).get(id), again = MachineModels.join(machines, Map.of(), Map.of(id, look)).get(id);
        assertTrue(first != null && first.shape(0) != again.shape(0), "faces made anew are others, so that nobody keeps the old ones");
        for (String bad : new String[] {look.obj().replace("o rod", "o stick"), look.obj().replace("f 1/", "f 99999/"), "f 1/1 2/2 3/3", ""}) {
            assertTrue(MachineModels.join(machines, Map.of(), Map.of(id, new MachineModels.Files(bad, look.mtl()))).isEmpty(), "an older pack");
        }
        assertTrue(MachineModels.join(machines, Map.of(), Map.of(id, new MachineModels.Files(look.obj(), ""))).isEmpty(), "without its materials");
        assertTrue(MachineModels.join(machines, Map.of(), Map.of(id, new MachineModels.Files(look.obj(), look.mtl().replace("map_Kd ", "map_Kd No Name:")))).isEmpty(), "a texture name that is none");
    }

    /** The box in which a machine is drawn must hold what it carries too, or a shell far out would vanish at the edge of the view. */
    @Test
    void whatAPartCarriesIsInReach() throws IOException {
        Machine machine = engine(text("engine.json").replace("\"at\": [-0.625, 3.0, -7.25]", "\"at\": [-0.625, 300.0, -7.25]"));
        MachineMoves moves = MachineMoves.read(machine, JsonParser.parseString(text("engine.moves.json")).getAsJsonObject());
        assertTrue(MachineFaces.of(machine, null, text("engine.obj"), text("engine.mtl")).reach() < 50);
        assertTrue(MachineFaces.of(machine, moves, text("engine.obj"), text("engine.mtl")).reach() > 300);
        String without = text("engine.obj").replace("o egg", "o nest");
        assertTrue(assertThrows(JsonParseException.class, () -> MachineFaces.of(machine, null, without, text("engine.mtl"))).getMessage().contains("no mesh egg for egg"));
    }
}
