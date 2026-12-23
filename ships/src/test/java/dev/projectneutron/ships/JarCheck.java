package dev.projectneutron.ships;

import dev.projectneutron.neutron.ship.EngineWorld;
import java.nio.file.Path;

/** Run by the Gradle task {@code checkJar} on the finished jar: one tick of the engine, with the library that is in there. */
public final class JarCheck {
    private JarCheck() {}

    public static void main(String[] args) throws Exception {
        Path from = Path.of(EngineWorld.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        if (!from.toRealPath().equals(Path.of(args[0]).toRealPath()) || System.getProperty("neutron.native.dir") != null) {
            throw new IllegalStateException("This must run from the finished jar alone, but the engine comes from " + from);
        }
        try (EngineWorld engine = EngineWorld.open(1, 0, 0, false)) {
            engine.tick();
        }
        System.out.println("The ship engine runs from " + from.getFileName());
    }
}
