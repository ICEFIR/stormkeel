package dev.projectneutron.neutron.client;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The models that go into the jar are models, and not pointers that Git LFS has not replaced yet. */
public class PackedModelsTest {
    @Test
    void everyMeshHasFaces() throws Exception {
        URI models = Objects.requireNonNull(PackedModelsTest.class.getResource("/assets/neutron/models/block")).toURI();
        try (var files = Files.walk(Path.of(models))) {
            List<Path> meshes = files.filter(file -> file.toString().endsWith(".obj")).toList();
            assertFalse(meshes.isEmpty());
            for (Path mesh : meshes) {
                assertTrue(
                    Files.readAllLines(mesh).stream().anyMatch(line -> line.startsWith("f ")),
                    mesh + " has no faces; run `git lfs pull --include \"common/src/main/resources/**\"`"
                );
            }
        }
    }
}
