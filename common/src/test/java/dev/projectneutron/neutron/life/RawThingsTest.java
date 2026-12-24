package dev.projectneutron.neutron.life;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL33C;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The check itself, on classes with faults made on purpose. None of them is ever run. */
@SuppressWarnings("unused")
class RawThingsTest {
    static final class Bare {
        final int buffer = GL33C.glGenBuffers();
        final IntSupplier hidden = GL33C::glGenTextures;

        ByteBufferBuilder memory() {
            ByteBufferBuilder made = new ByteBufferBuilder(8);
            return made;
        }

        void work() {
            new Thread(() -> ByteBuffer.allocateDirect(8)).start();
        }
    }

    static final class Owned {
        final int buffer;
        final ByteBufferBuilder memory;
        final Lifetime life;

        Owned(Lifetime life, int size) {
            this.life = life;
            buffer = life.keep(GL33C.glGenBuffers(), GL33C::glDeleteBuffers);
            memory = life.keep(new ByteBufferBuilder(size), ByteBufferBuilder::close);
        }
    }

    /** Asked for the owner, but not given to it. */
    static final class Beside {
        Beside(Lifetime life) {
            int made = GL33C.glGenBuffers();
            GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, made);
            life.keep(made, GL33C::glDeleteBuffers);
        }
    }

    static final class Lasting {
        static final Map<String, Integer> TABLE = Map.of("one", 1);
        static final Map<String, Integer> FILLED = new HashMap<>();
        static final Map<String, Integer> GROWS = new HashMap<>();
        static final Keeper<Holder> KEEPER = new Keeper<>(Scope.SERVER, "holders", 8, Holder::new);
        static @Nullable Level world;
        static int number;

        static {
            FILLED.put("two", 2);
        }

        static int read(String key) {
            return FILLED.get(key) + TABLE.get(key);
        }

        static void write(String key) {
            GROWS.put(key, 1);
        }
    }

    /** It lives as long as a server, as a keeper leads to it. What a method makes for itself does not. */
    static final class Holder {
        final List<String> bare = new ArrayList<>();
        final LimitedList<String> limited;
        final List<String> given;

        Holder(Lifetime life) {
            limited = new LimitedList<>(life, 8, Full.dropOldest());
            given = List.copyOf(bare);
        }

        int own() {
            Deque<String> mine = new ArrayDeque<>(bare);
            return mine.size();
        }
    }

    /** Nothing that lasts leads to this one. */
    static final class Short {
        final List<String> all = new ArrayList<>();
    }

    private static Set<String> faults(Class<?>... classes) {
        return RawThings.in(Arrays.stream(classes).map(type -> {
            try (InputStream file = type.getResourceAsStream(type.getName().replaceFirst(".*\\.", "") + ".class")) {
                return file.readAllBytes();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }).toArray(byte[][]::new));
    }

    @Test
    void whatNobodyOwnsIsFound() {
        assertEquals(Set.of(
            "RawThingsTest$Bare.new -> GL33C.glGenBuffers", "RawThingsTest$Bare.new -> GL11C::glGenTextures", "RawThingsTest$Bare.memory -> ByteBufferBuilder.new",
            "RawThingsTest$Bare.work -> Thread.new", "RawThingsTest$Bare.work -> Thread.start", "RawThingsTest$Bare.work -> ByteBuffer.allocateDirect"
        ), faults(Bare.class));
        assertEquals(Set.of("RawThingsTest$Beside.new -> GL33C.glGenBuffers"), faults(Beside.class), "it could fail before it is kept");
    }

    @Test
    void whatIsKeptRightAwayIsNot() {
        assertEquals(Set.of(), faults(Owned.class));
    }

    @Test
    void whatOutlivesAWorldMayNotGrow() {
        assertEquals(Set.of(
            "RawThingsTest$Lasting.GROWS -> static Map", "RawThingsTest$Lasting.world -> static Level", "RawThingsTest$Holder.bare -> growing List"
        ), faults(Lasting.class, Holder.class, Short.class));
    }
}
