package dev.projectneutron.neutron.life;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.MapMaker;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The look at the end, with a plain object in the place of a world. */
class LeftoversTest {
    private record World(String name) {}

    private record Shot(Map<String, List<World>> flownThrough) {}

    /** What different builders could write. Each field holds on to the world in another way, or not. */
    private static final class Holds {
        static World bare;
        static final Map<String, Shot> SHOTS = new HashMap<>();
        static Supplier<String> later;
        static final Object[] ROW = new Object[2];
        static final WeakReference<?>[] WEAK = new WeakReference<?>[1];
        static final Map<Object, Object> WEAK_KEYS = new WeakHashMap<>();
        static final Map<Object, Object> GUAVAS_WEAK_KEYS = new MapMaker().weakKeys().makeMap();
        static final Map<Object, Object> GUAVAS = new MapMaker().weakValues().makeMap();
        static World another;
        static final List<Object> ITSELF = new ArrayList<>();
        static int number = 3;
        static final AtomicReference<Object> BOX = new AtomicReference<>();
        static final CompletableFuture<Object> LATER = new CompletableFuture<>();
        static final Map<Object, Object> WRAPPED_WEAK_KEYS = Collections.synchronizedMap(new WeakHashMap<>());
        static final Map<Object, Object> WRAPPED = Collections.unmodifiableMap(WRAPPED_WEAK_KEYS);
        static final Map<Object, Object> WEAK_VALUES = new MapMaker().weakValues().makeMap();
        static final Cache<Object, Object> CACHE = CacheBuilder.newBuilder().build();
        static final Cache<Object, Object> WEAK_CACHE = CacheBuilder.newBuilder().weakKeys().weakValues().build();
        static List<Object> part;
        static Set<?> keys;
        static List<Object> turned;
        static final Map<Object, Object> WEAK_SUBCLASS = new WeakHashMap<>() {};
        static final List<Object> SHARED = new ArrayList<>();
        static final List<Object> SHARED_TOO = SHARED;
        static final Comparator<Object> REVERSED = Comparator.comparing(Object::hashCode).reversed();
    }

    @Test
    void everyWayToTheWorldIsFoundAndNothingElse() {
        World ended = new World("ended");
        List<Class<?>> classes = List.of(Holds.class);
        Holds.another = new World("another");
        Holds.ITSELF.add(Holds.ITSELF);
        Holds.WEAK[0] = new WeakReference<>(ended);
        Holds.WEAK_KEYS.put(ended, 1);
        Holds.GUAVAS_WEAK_KEYS.put(ended, 1);
        assertEquals(List.of(), Leftovers.from(classes, what -> what == ended));

        Holds.WEAK_KEYS.put(ended, List.of(ended)); // so the key can never go
        Holds.GUAVAS_WEAK_KEYS.put(ended, List.of(ended));
        Holds.GUAVAS.put(ended, 1);
        assertEquals(Set.of("Holds.WEAK_KEYS[][] -> World", "Holds.GUAVAS_WEAK_KEYS[][] -> World", "Holds.GUAVAS[] -> World"), Set.copyOf(Leftovers.from(classes, what -> what == ended)));
        Holds.WEAK_KEYS.clear();
        Holds.GUAVAS_WEAK_KEYS.clear();
        Holds.GUAVAS.clear();

        Holds.bare = ended;
        Holds.SHOTS.put("a", new Shot(Map.of("b", List.of(ended))));
        Holds.later = ended::name;
        Holds.ROW[1] = ended;
        assertEquals(Set.of("Holds.bare -> World", "Holds.SHOTS[].flownThrough[][] -> World", "Holds.ROW[] -> World", "Holds.later.arg$1 -> World"),
            Set.copyOf(Leftovers.from(classes, what -> what == ended)));
    }

    private static Set<String> found(World ended) {
        return Set.copyOf(Leftovers.from(List.of(Holds.class), what -> what == ended));
    }

    @Test
    void whatJavaWrapsRoundAWorldHoldsIt() {
        World ended = new World("ended");
        Holds.BOX.set(ended);
        Holds.LATER.complete(ended);
        Holds.CACHE.put(1, ended);
        assertEquals(Set.of("Holds.BOX.value -> World", "Holds.LATER.result -> World", "Holds.CACHE[] -> World"), found(ended));
        Holds.BOX.set(null);
        Holds.LATER.obtrudeValue(null);
        Holds.CACHE.invalidateAll();
        assertEquals(Set.of(), found(ended));
    }

    @Test
    void whatIsHeldWeaklyIsNotBlamed() {
        World ended = new World("ended");
        Holds.WRAPPED_WEAK_KEYS.put(ended, Set.of());
        Holds.WEAK_VALUES.put(1, ended);
        Holds.WEAK_CACHE.put(ended, ended);
        assertEquals(Set.of(), found(ended));
        Holds.WRAPPED_WEAK_KEYS.put(ended, List.of(ended));
        assertEquals(Set.of("Holds.WRAPPED_WEAK_KEYS.m[][] -> World", "Holds.WRAPPED.m.m[][] -> World"), found(ended));
        Holds.WRAPPED_WEAK_KEYS.clear();
    }

    /** What a part of a list or the keys of a map do not show, they hold all the same. */
    @Test
    void aPartHoldsTheWhole() {
        World ended = new World("ended");
        List<Object> list = new ArrayList<>(List.of(ended, 1));
        Holds.part = list.subList(1, 2);
        Holds.keys = new HashMap<>(Map.of(1, ended)).keySet();
        Holds.turned = list.subList(1, 2).reversed();
        try {
            assertEquals(List.of("Holds.keys", "Holds.part", "Holds.turned"), found(ended).stream().map(way -> way.replaceFirst("^(Holds\\.\\w+).*", "$1")).sorted().toList());
        } finally {
            Holds.part = null;
            Holds.keys = null;
            Holds.turned = null;
        }
        Holds.WEAK_SUBCLASS.put(ended, 1);
        assertEquals(Set.of(), found(ended));
    }

    @Test
    void eachFieldThatLeadsThereIsNamed() {
        World ended = new World("ended");
        Holds.SHARED.add(ended);
        assertEquals(Set.of("Holds.SHARED[] -> World", "Holds.SHARED_TOO[] -> World"), found(ended));
        Holds.SHARED.clear();
    }

    @Test
    void onlyTestsInTheGameAreLeftOut() {
        assertEquals(List.of(true, true, true, false, false), Stream.of("neutron/gametest/Awake", "neutron/module/WingGameTests", "neutron/ShipGameTest$One", "neutron/GameTestSettings", "neutron/sim/FlightSystem").map(Leftovers::isTest).toList());
        assertEquals(List.of(true, true, false), Stream.of("neutron/client/mixin/LocalPlayerMixin", "neutron/mixin/ProjectileAccessor", "neutron/sim/Mixture").map(Leftovers::isMixin).toList());
    }
}
