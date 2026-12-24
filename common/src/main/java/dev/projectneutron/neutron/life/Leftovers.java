package dev.projectneutron.neutron.life;

import com.google.common.cache.Cache;
import dev.projectneutron.neutron.Neutron;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;
import sun.misc.Unsafe;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.ref.Reference;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.InaccessibleObjectException;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Only in tests: when a world has ended, looks whether anything of ours still leads to it. It starts at every static field of our classes and goes
 * from object to object: through ours, through lists and maps of any library, and through all else of {@code java.util}. Anything else ends the way,
 * unless it is itself a piece of a world. Says so in one line of the log, which the scripts that start the game wait for. If it cannot look, it says
 * that as loudly as if something were left.
 */
public final class Leftovers {
    public static final String NOTHING = "Nothing is left of ";
    public static final String SOMETHING = "STILL THERE of ";
    private static final String OURS = "dev.projectneutron.";
    /** Whatever draws gets a second to notice that the world it knew is gone. */
    private static final int CLIENT_TICKS = 20;
    /** So often it tries again if a server that runs beside the client changes a list meanwhile. */
    private static final int TRIES = 5;

    private record Step(Object at, String way) {}

    /** A world of a client, from when it is first shown. */
    private static final class Shown {
        final WeakReference<Level> level;
        final boolean isWorld; // also when nobody holds it any more
        final List<Throwable> failures = new ArrayList<>();
        int ticks;
        int tries;

        Shown(@Nullable Level level) {
            this.level = new WeakReference<>(level);
            isWorld = level != null;
        }
    }

    /** The thread that draws, if there is one. Only it touches the two below. */
    private static volatile @Nullable Thread drawing;
    private static Shown shown = new Shown(null);
    private static final List<Shown> ENDED = new ArrayList<>();
    /** Of whatever ended on another thread, which is that of a server. */
    private static final List<Throwable> ON_SERVERS = Collections.synchronizedList(new ArrayList<>());

    private Leftovers() {}

    /** Something could not be freed. It is told with what is left of the world that is ending: on a client that is still the one it showed last. */
    static void failed(Throwable e) {
        if (Lifetime.IS_TEST) {
            (Thread.currentThread() == drawing ? shown.failures : ON_SERVERS).add(e);
        }
    }

    /** A server has stopped. */
    static void look(MinecraftServer ended) {
        say("the server", what -> what == ended || of(what) == ended, ON_SERVERS, false);
    }

    /** After each tick of a client. @param now the world it shows, null for none */
    public static void clientTicked(@Nullable Level now) {
        drawing = Thread.currentThread();
        if (shown.level.get() != now || shown.isWorld && now == null) { // also one that is gone from memory already
            if (shown.isWorld) {
                ENDED.add(shown);
            }
            shown = new Shown(now);
        }
        ENDED.removeIf(one -> {
            if (++one.ticks <= CLIENT_TICKS) {
                return false;
            }
            Level ended = one.level.get(); // if nobody at all holds it any more, nothing of ours does
            boolean isSaid = say("the world on the client", what -> ended != null && levelOf(what) == ended, one.failures, ++one.tries < TRIES);
            one.ticks = 0;
            return isSaid;
        });
    }

    private static @Nullable MinecraftServer of(Object what) {
        Level level = levelOf(what);
        return level == null ? null : level.getServer();
    }

    private static @Nullable Level levelOf(Object what) {
        return what instanceof Level level ? level : what instanceof Entity entity ? entity.level() : what instanceof BlockEntity block ? block.getLevel()
            : what instanceof LevelChunk chunk ? chunk.getLevel() : null;
    }

    /** Never throws: whoever ends a world has more to do after this. @return whether it is done, or has to be tried again */
    private static boolean say(String whose, Predicate<Object> isOfIt, List<Throwable> failures, boolean mayTryAgain) {
        List<String> found = new ArrayList<>();
        try {
            found.addAll(from(ours(), isOfIt));
        } catch (ConcurrentModificationException e) {
            if (mayTryAgain) {
                return false;
            }
            found.add("could not look: " + e);
        } catch (RuntimeException | Error e) {
            found.add("could not look: " + e);
        }
        failures.removeIf(why -> found.add("could not be freed: " + why));
        if (found.isEmpty()) {
            Neutron.LOGGER.info("{}{}", NOTHING, whose);
        } else {
            Neutron.LOGGER.error("{}{}: {}", SOMETHING, whose, found);
        }
        return true;
    }

    /** @return each static field that leads there, with the way */
    static List<String> from(Collection<Class<?>> classes, Predicate<Object> isOfIt) {
        List<String> found = new ArrayList<>();
        for (Class<?> type : classes) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) && !field.getType().isPrimitive()) {
                    Object value = read(field, null);
                    if (value != null) {
                        String way = follow(new Step(value, type.getSimpleName() + "." + field.getName()), isOfIt);
                        if (way != null) {
                            found.add(way);
                        }
                    }
                }
            }
        }
        return found;
    }

    private static @Nullable String follow(Step first, Predicate<Object> isOfIt) {
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<Step> next = new ArrayDeque<>(List.of(first));
        while (!next.isEmpty()) {
            Step step = next.poll();
            Object at = step.at;
            if (isOfIt.test(at)) {
                return step.way + " -> " + at.getClass().getSimpleName();
            }
            if (!seen.add(at) || at instanceof Reference || at instanceof Class) {
                continue;
            }
            Class<?> kind = at.getClass();
            switch (at) {
                case Object[] all -> Arrays.stream(all).forEach(each -> add(next, each, step.way + "[]"));
                // A wrapper or a part of a list may hold more than it shows, so there the way goes through its fields.
                case Object any when isView(kind.getName()) -> fields(at, kind, next, step.way);
                case Map<?, ?> map -> List.copyOf(entries(map)).forEach(each -> add(next, each, step.way + "[]"));
                case Cache<?, ?> cache -> List.copyOf(entries(cache.asMap())).forEach(each -> add(next, each, step.way + "[]"));
                case Collection<?> all -> new ArrayList<>(all).forEach(each -> add(next, each, step.way + "[]"));
                default -> {
                    if (kind.getName().startsWith(OURS) || kind.getName().startsWith("java.util.")) {
                        fields(at, kind, next, step.way);
                    }
                }
            }
        }
        return null;
    }

    /** Whether it is one of Java's own that stands before another list or map: a wrapper, a part, its keys, or the same turned round. */
    private static boolean isView(String kind) {
        boolean isWhole = kind.startsWith("java.util.ImmutableCollections$") && !kind.endsWith("$SubList") || kind.equals("java.util.Arrays$ArrayList");
        return kind.startsWith("java.util.") && (kind.contains("$") || kind.startsWith("java.util.ReverseOrder")) && !isWhole;
    }

    private static void fields(Object at, Class<?> kind, Deque<Step> next, String way) {
        for (Class<?> type = kind; type != null && (type.getName().startsWith(OURS) || type.getName().startsWith("java.util.")); type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                // What Java makes itself of a lambda, as in Comparator.reversed, lets nobody look in.
                if (!Modifier.isStatic(field.getModifiers()) && !field.getType().isPrimitive() && !(type.isHidden() && type.getName().startsWith("java."))) {
                    add(next, read(field, at), way + "." + field.getName());
                }
            }
        }
    }

    /** Weak keys and values hold nothing and are left out. What a weak key leads to does hold, also the key itself. */
    private static List<Object> entries(Map<?, ?> map) {
        String kind = kindOf(map);
        List<Object> all = new ArrayList<>();
        if (!kind.contains("WeakValue")) {
            all.addAll(map.values());
        }
        if (!kind.contains("WeakKey")) {
            all.addAll(map.keySet());
        }
        all.removeIf(Objects::isNull);
        return all;
    }

    /** Guava has no other way to say what is weak than how it makes its entries. */
    private static String kindOf(Map<?, ?> map) {
        try {
            return switch (map.getClass().getName()) {
                case "com.google.common.collect.MapMakerInternalMap" -> read(map.getClass().getDeclaredField("entryHelper"), map).getClass().getName();
                case "com.google.common.cache.LocalCache" -> (isStrong(map, "keyStrength") ? "" : "WeakKey") + (isStrong(map, "valueStrength") ? "" : "WeakValue");
                default -> map instanceof WeakHashMap ? "WeakKey" : "";
            };
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException("cannot tell what of a map is weak", e);
        }
    }

    private static boolean isStrong(Map<?, ?> cache, String of) throws NoSuchFieldException {
        return "STRONG".equals(String.valueOf(read(cache.getClass().getDeclaredField(of), cache)));
    }

    private static void add(Deque<Step> next, @Nullable Object at, String way) {
        if (at != null) {
            next.add(new Step(at, way));
        }
    }

    /** Java shows nobody its own fields, so those are read as they lie in memory. */
    @SuppressWarnings({"deprecation", "removal"})
    private static @Nullable Object read(Field field, @Nullable Object of) {
        if (of != null && field.getDeclaringClass().getName().startsWith("java.")) {
            return Memory.UNSAFE.getObjectVolatile(of, Memory.UNSAFE.objectFieldOffset(field));
        }
        try {
            field.setAccessible(true);
            return field.get(of);
        } catch (IllegalAccessException | InaccessibleObjectException e) {
            throw new IllegalStateException("cannot look into " + field, e);
        }
    }

    /** All that have been used, without waking the others: those hold nothing. Tests in the game may hold on to their own world. */
    private static Collection<Class<?>> ours() {
        List<Class<?>> all = new ArrayList<>();
        ModList.get().getModFiles().stream().map(info -> info.getFile().findResource("dev", "projectneutron")).filter(Files::isDirectory).forEach(folder -> {
            try (Stream<Path> files = Files.walk(folder)) {
                files.map(file -> folder.relativize(file).toString().replace('\\', '/')).filter(name -> name.endsWith(".class")).map(name -> name.substring(0, name.length() - ".class".length()))
                    .filter(name -> !isTest(name) && !isMixin(name)).forEach(name -> used(OURS + name.replace('/', '.')).ifPresent(all::add));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        if (!all.contains(Leftovers.class)) {
            throw new IllegalStateException("our own classes were not found, only " + all.size() + " of them");
        }
        return all;
    }

    /** The same ones that the check of the compiled classes leaves out. */
    static boolean isTest(String name) {
        return name.contains("/gametest/") || name.matches(".*(GameTests?|TwoPlayers)(\\$.*)?");
    }

    /** It is never there itself: what stands in it becomes a part of a class of the game, and nobody may load it. A static list has no place in one. */
    static boolean isMixin(String name) {
        return name.contains("/mixin/");
    }

    /** One that cannot be loaded has never been used either: of the other side, or for a mod that is not there. */
    @SuppressWarnings({"deprecation", "removal"})
    private static Optional<Class<?>> used(String name) {
        Class<?> type;
        try {
            type = Class.forName(name, false, Leftovers.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError | RuntimeException e) {
            return Optional.empty();
        }
        return Memory.UNSAFE.shouldBeInitialized(type) ? Optional.empty() : Optional.of(type);
    }

    /** Only made when somebody looks. */
    private static final class Memory {
        static final Unsafe UNSAFE = unsafe();

        private static Unsafe unsafe() {
            try {
                Field field = Unsafe.class.getDeclaredField("theUnsafe");
                field.setAccessible(true);
                return (Unsafe) field.get(null);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
