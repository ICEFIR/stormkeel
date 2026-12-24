package dev.projectneutron.neutron.life;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LifetimeTest {
    private final List<Object> freed = new ArrayList<>();
    private final Lifetime world = new Lifetime("a world", 100, null);

    @AfterEach
    void end() {
        Scope.SERVER.end();
        assertEquals(List.of(), Scope.SERVER.get().left());
    }

    private Object keep(Lifetime life, Object thing) {
        return life.keep(thing, freed::add);
    }

    @Test
    void theLastMadeIsFreedFirstAlsoFromInside() {
        keep(world, "a");
        Lifetime ship = world.within("a ship", 10);
        keep(ship, "b");
        keep(world, "c");
        keep(ship, "d");
        world.close();
        world.close();
        assertEquals(List.of("c", "d", "b", "a"), freed);
        assertTrue(ship.isClosed());
    }

    @Test
    void aShipThatEndsEarlierLeavesNothingInItsWorld() {
        for (int i = 0; i < 1000; i++) {
            Lifetime ship = world.within("a ship", 10);
            keep(ship, i);
            assertEquals(1, world.left().size());
            ship.close();
        }
        assertEquals(List.of(), world.left());
        assertEquals(IntStream.range(0, 1000).boxed().toList(), freed);
    }

    @Test
    void whatFailsDoesNotKeepTheRest() {
        keep(world, "a");
        world.keep("b", thing -> {
            throw new IllegalStateException("first");
        });
        world.keep("c", thing -> {
            throw new AssertionError("second");
        });
        keep(world, "d");
        AssertionError e = assertThrows(AssertionError.class, world::close);
        assertEquals("first", e.getSuppressed()[0].getMessage());
        assertEquals(List.of("d", "a"), freed);
        assertEquals(List.of(), world.left());
    }

    @Test
    void nothingIsKeptAfterTheEnd() {
        world.close();
        assertThrows(IllegalStateException.class, () -> keep(world, "late"));
        assertEquals(List.of("late"), freed, "and it is freed at once");
        assertThrows(IllegalStateException.class, () -> world.within("a ship", 1));
    }

    @Test
    void tooManyAreAFaultInTests() {
        Lifetime small = world.within("a small one", 2);
        keep(small, "a");
        keep(small, "b");
        assertThrows(IllegalStateException.class, () -> keep(small, "c"));
        assertEquals(List.of("c"), freed);
        assertEquals(2, small.left().size());
    }

    @Test
    void whatIsLeftSaysWhereItWasMade() {
        keep(world.within("a ship", 10), "a");
        String left = world.left().getFirst();
        assertTrue(left.startsWith("a world > a ship: String, made at ") && left.contains("LifetimeTest.java"), left);
    }

    @Test
    void aKeeperMakesOneForEachServer() {
        Keeper<List<String>> keeper = new Keeper<>(Scope.SERVER, "names", 3, life -> life.keep(new ArrayList<>(), freed::add));
        assertNull(keeper.ifMade());
        for (int server = 1; server <= 1000; server++) {
            List<String> names = keeper.get();
            assertSame(names, keeper.get());
            assertTrue(names.isEmpty(), "nothing of the last one");
            names.add("somebody");
            Scope.SERVER.end();
            assertNull(keeper.ifMade());
            assertEquals(server, freed.size());
            assertNotSame(names, keeper.get());
            keeper.end();
            assertNull(keeper.ifMade());
            freed.removeLast();
        }
    }

    @Test
    void whatIsHalfMadeIsFreed() {
        Keeper<String> keeper = new Keeper<>(Scope.SERVER, "a card", 3, life -> {
            keep(life, "a");
            keep(life, "b");
            throw new IllegalStateException("this card cannot do it");
        });
        assertThrows(IllegalStateException.class, () -> keeper.use(card -> {}));
        assertEquals(List.of("b", "a"), freed);
        assertTrue(keeper.hasFailed());
        assertNull(keeper.ifMade());
        assertEquals(List.of(), Scope.SERVER.get().left());
    }

    @Test
    void afterAFailureInUseNothingIsLeft() {
        Keeper<String> keeper = new Keeper<>(Scope.SERVER, "a card", 3, life -> (String) keep(life, "a"));
        keeper.use(card -> assertEquals("a", card));
        assertFalse(keeper.hasFailed());
        assertThrows(IllegalStateException.class, () -> keeper.use(card -> {
            throw new IllegalStateException("the picture is lost");
        }));
        assertTrue(keeper.hasFailed());
        assertEquals(List.of("a"), freed);
    }

    @Test
    void aFullListAnswersAsItWasTold() {
        LimitedList<Integer> refuses = new LimitedList<>(world, 3, Full.refuseNew(), freed::add);
        LimitedList<Integer> oldest = new LimitedList<>(world, 3, Full.dropOldest(), freed::add);
        LimitedList<Integer> weakest = new LimitedList<>(world, 3, Full.dropWeakest(i -> i % 100), freed::add);
        for (int i : new int[] {500, 700, 600, 100, 800, 250}) {
            refuses.add(i);
        }
        assertEquals(List.of(500, 700, 600), refuses.view());
        assertEquals(List.of(100, 800, 250), freed);
        freed.clear();
        IntStream.range(0, 6).forEach(oldest::add);
        assertEquals(List.of(3, 4, 5), oldest.view());
        assertEquals(List.of(0, 1, 2), freed);
        freed.clear();
        for (int i : new int[] {150, 120, 220, 230, 120}) {
            weakest.add(i);
        }
        assertEquals(List.of(150, 220, 230), weakest.view(), "of two worth the same the first one went");
        assertEquals(List.of(120, 120), freed);
        freed.clear();
        world.close();
        assertEquals(9, freed.size(), "with the world each of them is told");
        assertEquals(0, refuses.size() + oldest.size() + weakest.size());
    }

    @Test
    void aFullMapTellsWhatLeavesIt() {
        LimitedMap<String, Integer> map = new LimitedMap<>(world, 2, Full.dropOldest(), freed::add);
        assertTrue(map.put("a", 1) && map.put("b", 2) && map.put("a", 3), "a known key needs no more room");
        assertEquals(List.of(1), freed);
        map.put("c", 4);
        assertEquals(List.of("b", "c"), List.copyOf(map.view().keySet()));
        map.removeIf(value -> value == 2);
        assertTrue(map.remove("c") && !map.remove("c"));
        assertEquals(List.of(1, 3, 2, 4), freed);
        LimitedMap<String, Integer> closed = new LimitedMap<>(world, 1, Full.refuseNew(), freed::add);
        assertTrue(closed.put("a", 5));
        assertFalse(closed.put("b", 6));
        assertNull(closed.get("b"));
        assertEquals(6, freed.getLast());
    }
}
