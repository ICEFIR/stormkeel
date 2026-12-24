package dev.projectneutron.neutron.life;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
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
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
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
            Thread.startVirtualThread(() -> {});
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

    /** It has to be closed, so whoever makes one has to own it, by its constructor or by its factory. */
    static final class Handle implements AutoCloseable {
        static Handle open() {
            return new Handle();
        }

        @Override
        public void close() {}
    }

    static final class Batch {
        static void close() {}
    }

    static final class Hum extends AbstractSoundInstance {
        Hum(SoundEvent sound) {
            super(sound, SoundSource.BLOCKS, SoundInstance.createUnseededRandom());
            looping = true;
        }
    }

    static final class Forgetful {
        Object made = new Handle();
        Object opened = Handle.open();

        void one() {
            Handle ended = new Handle();
            Handle left = new Handle();
            ended.close();
        }

        void besides() {
            Handle current = Handle.open();
            Batch.close();
        }

        void asKey(LimitedMap<Handle, String> names) {
            names.put(new Handle(), "a name");
        }

        SoundInstance hum(SoundEvent sound) {
            return new Hum(sound);
        }
    }

    static final class Careful {
        Careful(Lifetime life, LimitedList<Handle> handles, LimitedMap<String, Handle> named, SoundEvent sound) {
            named.put("one", Handle.open());
            life.keep(Handle.open(), Handle::close);
            handles.add(new Handle());
            life.keep(new Hum(sound), hum -> {});
            life.keep(new Thread(() -> {}), Thread::interrupt).start();
            try (Handle brief = new Handle()) {
                brief.hashCode();
            }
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
        private static final List<String> GIVEN = new ArrayList<>();
        private static final List<String> DRAINED = new ArrayList<>();
        private static final List<String> FILLS = new ArrayList<>();
        private static final IntArrayFIFOQueue QUEUE = new IntArrayFIFOQueue();
        private static final List<String> READ = new ArrayList<>(List.of("a"));
        static @Nullable Level world;
        static int number;

        static {
            FILLED.put("two", 2);
        }

        static int read(String key) {
            return FILLED.get(key) + TABLE.get(key);
        }

        static List<String> given() {
            List<String> same = GIVEN;
            return same;
        }

        static List<String> onlyToRead() {
            return READ.isEmpty() ? List.of() : Collections.unmodifiableList(READ);
        }

        static void all(String... names) {
            Collections.addAll(FILLS, names);
        }

        static void drain(BlockingQueue<String> incoming) {
            incoming.drainTo(DRAINED);
        }

        static void queue(int next) {
            QUEUE.enqueue(next);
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
            "RawThingsTest$Bare.work -> Thread.new", "RawThingsTest$Bare.work -> Thread.startVirtualThread", "RawThingsTest$Bare.work -> ByteBuffer.allocateDirect"
        ), faults(Bare.class));
        assertEquals(Set.of("RawThingsTest$Beside.new -> GL33C.glGenBuffers"), faults(Beside.class), "it could fail before it is kept");
    }

    @Test
    void whatHasToBeClosedOrLoopsIsFoundToo() {
        assertEquals(Set.of("RawThingsTest$Forgetful.new -> RawThingsTest$Handle.new", "RawThingsTest$Forgetful.new -> RawThingsTest$Handle.open", "RawThingsTest$Forgetful.hum -> RawThingsTest$Hum.new",
            "RawThingsTest$Forgetful.one -> RawThingsTest$Handle.new", "RawThingsTest$Forgetful.besides -> RawThingsTest$Handle.open", "RawThingsTest$Forgetful.asKey -> RawThingsTest$Handle.new"),
            faults(Forgetful.class, Handle.class, Hum.class));
        assertEquals(Set.of(), faults(Careful.class, Handle.class, Hum.class));
    }

    @Test
    void whatIsKeptRightAwayIsNot() {
        assertEquals(Set.of(), faults(Owned.class));
    }

    @Test
    void whatOutlivesAWorldMayNotGrow() {
        assertEquals(Set.of(
            "RawThingsTest$Lasting.GROWS -> static Map", "RawThingsTest$Lasting.GIVEN -> static List", "RawThingsTest$Lasting.FILLS -> static List", "RawThingsTest$Lasting.DRAINED -> static List", "RawThingsTest$Lasting.QUEUE -> static IntArrayFIFOQueue", "RawThingsTest$Lasting.world -> static Level", "RawThingsTest$Holder.bare -> growing List"
        ), faults(Lasting.class, Holder.class, Short.class));
    }
}
