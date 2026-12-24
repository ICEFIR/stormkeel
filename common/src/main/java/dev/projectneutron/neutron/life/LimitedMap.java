package dev.projectneutron.neutron.life;

import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** A map that never holds more than so many and is empty when its lifetime ends. Its values stay in the order in which their keys came. */
public final class LimitedMap<K, V> {
    private final int most;
    private final Full<V> full;
    private final Consumer<? super V> gone;
    private final Map<K, V> all = new LinkedHashMap<>();

    /** @param gone told of each value that leaves it, however that comes about, so that it can end what belongs to it */
    public LimitedMap(Lifetime life, int most, Full<V> full, Consumer<? super V> gone) {
        if (most < 1) {
            throw new IllegalArgumentException("a map for " + most);
        }
        this.most = most;
        this.full = full;
        this.gone = gone;
        life.keep(this, LimitedMap::clear);
    }

    public LimitedMap(Lifetime life, int most, Full<V> full) {
        this(life, most, full, value -> {});
    }

    /** Whether it is in it now. If not, {@code gone} was told of it at once. */
    public boolean put(K key, V value) {
        if (all.containsKey(key)) {
            V before = all.put(key, value);
            if (before != value) {
                gone.accept(before);
            }
            return true;
        }
        if (all.size() >= most) {
            V goes = full.goes(Collections.unmodifiableCollection(all.values()), value);
            if (goes == value) {
                gone.accept(value);
                return false;
            }
            K out = all.entrySet().stream().filter(one -> one.getValue() == goes).map(Map.Entry::getKey).findFirst().orElseThrow();
            remove(out);
        }
        all.put(key, value);
        return true;
    }

    public @Nullable V get(Object key) {
        return all.get(key);
    }

    public boolean remove(Object key) {
        V value = all.remove(key);
        if (value != null) {
            gone.accept(value);
        }
        return value != null;
    }

    public void removeIf(Predicate<? super V> test) {
        all.values().removeIf(value -> {
            boolean goes = test.test(value);
            if (goes) {
                gone.accept(value);
            }
            return goes;
        });
    }

    /** To look at only. */
    public Map<K, V> view() {
        return Collections.unmodifiableMap(all);
    }

    public int size() {
        return all.size();
    }

    public void clear() {
        while (!all.isEmpty()) {
            remove(all.keySet().iterator().next());
        }
    }
}
