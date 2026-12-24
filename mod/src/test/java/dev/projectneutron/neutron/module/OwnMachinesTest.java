package dev.projectneutron.neutron.module;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/** The game would only log a file of ours that it cannot use, and the machine would stand still. */
class OwnMachinesTest {
    private static JsonObject json(Path file) throws IOException {
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }

    private static List<Path> in(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (var files = Files.list(folder)) {
            return files.toList();
        }
    }

    @Test
    void allFilesOfOurMachinesCanBeUsed() throws IOException, URISyntaxException {
        Path machines = Path.of(Objects.requireNonNull(OwnMachinesTest.class.getResource("/data/neutron/machines")).toURI()), data = machines.getParent();
        for (String cogs : List.of("cog_pair.json", "cog_pair_mirrored.json")) {      // so that nothing is missing without a word
            for (String folder : List.of("machines", "machine_moves", "machine_drives")) {
                assertTrue(Files.exists(data.resolve(folder).resolve(cogs)), "there is no " + folder + "/" + cogs);
            }
        }
        for (Path file : in(machines)) {
            Path name = file.getFileName(), own = data.resolve("machine_moves").resolve(name);
            Machine machine = Machine.read(name.toString(), json(file));
            MachineMoves moves = Files.exists(own) ? MachineMoves.read(machine, json(own)) : null;
            if (Files.exists(data.resolve("machine_cranes").resolve(name))) {
                MachineCrane.read(machine, moves, json(data.resolve("machine_cranes").resolve(name)));
            }
            for (var form : List.of(MachineGuns.FILES, MachineDrive.FILES)) {
                if (Files.exists(data.resolve(form.folder()).resolve(name))) {
                    form.read(machine, moves, json(data.resolve(form.folder()).resolve(name)));
                }
            }
        }
        for (String folder : List.of("machine_moves", "machine_guns", "machine_drives", "machine_cranes")) {
            for (Path file : in(data.resolve(folder))) {
                assertTrue(Files.exists(machines.resolve(file.getFileName())), folder + "/" + file.getFileName() + " belongs to no machine");
            }
        }
    }
}
