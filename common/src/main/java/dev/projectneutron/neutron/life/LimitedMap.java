package dev.projectneutron.neutron.life;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** A map that never holds more than so many and is empty when its lifetime ends; after that it takes nothing more. Only the thread of its lifetime changes it. Its values stay in the order in which their keys came. */
public final class LimitedMap<K, V> {
    private final Lifetime life;
    private final int most;
    private final Full<V> full;
    private final Consumer<? super V> gone;
    private final LinkedHashMap<K, V> all = new LinkedHashMap<>();

    /** @param gone told once of each value that leaves it, however that comes about, so that it can end what belongs to it. It is not in the map any more then */
    public LimitedMap(Lifetime life, int most, Full<V> full, Consumer<? super V> gone) {
        if (most < 1) {
            throw new IllegalArgumentException("a map for " + most);
        }
        this.life = life;
        this.most = most;
        this.full = full;
        this.gone = gone;
        life.keep(this, LimitedMap::clear);
    }

    public LimitedMap(Lifetime life, int most, Full<V> full) {
        this(life, most, full, value -> {});
    }

    /** Whether it was taken. If not, {@code gone} was told of it at once. */
    public boolean put(K key, V value) {
        if (!life.isHere()) {
            gone.accept(value); // by the thread that made it, as nobody else will know of it
            life.mustBeHere();
        }
        V goes;
        if (life.isClosed()) {
            goes = value;
        } else if (all.containsKey(key)) {
            V before = all.put(key, value);
            goes = before == value ? null : before;
        } else {
            goes = all.size() >= most ? full.goes(Collections.unmodifiableCollection(all.values()), value, gone) : null;
            if (goes != value) {
                if (goes != null) {
                    V out = goes;
                    all.remove(all.entrySet().stream().filter(one -> one.getValue() == out).map(Map.Entry::getKey).findFirst().orElseThrow());
                }
                all.put(key, value);
            }
        }
        if (goes != null) { // last of all, for whoever is told may put something in itself
            gone.accept(goes);
        }
        return goes != value;
    }

    public @Nullable V get(Object key) {
        return all.get(key);
    }

    public boolean remove(Object key) {
        life.mustBeHere();
        V value = all.remove(key);
        if (value != null) {
            gone.accept(value);
        }
        return value != null;
    }

    public void removeIf(Predicate<? super V> test) {
        life.mustBeHere();
        List<K> keys = all.entrySet().stream().filter(one -> test.test(one.getValue())).map(Map.Entry::getKey).toList(); // all are asked before one goes
        Lifetime.each(keys.stream().map(all::remove).toList(), gone);
    }

    /** To look at only. */
    public Map<K, V> view() {
        return Collections.unmodifiableMap(all);
    }

    public int size() {
        return all.size();
    }

    /** The last one goes first. */
    public void clear() {
        life.mustBeHere();
        List<V> go = new ArrayList<>(all.sequencedValues().reversed());
        all.clear();
        Lifetime.each(go, gone);
    }
}
