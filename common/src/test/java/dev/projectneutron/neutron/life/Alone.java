package dev.projectneutron.neutron.life;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** For tests of what lives in a lifetime but knows nothing else of it. */
public final class Alone {
    private Alone() {}

    /** A lifetime inside nothing. It ends if the test ends it. */
    public static Lifetime life() {
        return new Lifetime("a test", 1 << 20, null);
    }

    /** The place itself where a class holds something of the player's world: it must be empty after each world, whatever the game forgets to tell. */
    @SuppressWarnings("unchecked")
    public static void endsWithTheWorld(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        Held<Object> held = (Held<Object>) field.get(null);
        for (int world = 0; world < 32; world++) {
            Object ofIt = new Object();
            held.set(ofIt);
            assertSame(ofIt, held.get());
            Scope.CLIENT_WORLD.end();
            assertNull(held.get(), type.getSimpleName() + "." + name + " outlives the world");
        }
    }
}
