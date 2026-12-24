package dev.projectneutron.neutron.life;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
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
        Lifetime server = Scope.SERVER.get();
        Scope.SERVER.end();
        assertTrue(server.isClosed());
        assertEquals(List.of(), server.left());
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
    void oneTooManyIsRefusedAndFreed() {
        Lifetime small = world.within("a small one", 2);
        keep(small, "a");
        keep(small, "b");
        assertThrows(IllegalStateException.class, () -> keep(small, "c"));
        assertEquals(List.of("c"), freed);
        assertEquals(2, small.left().size());
    }

    @Test
    void whatIsFreedCannotBeginANewServer() {
        Lifetime server = Scope.SERVER.get();
        keep(server, "older");
        server.keep("asks", thing -> {
            Scope.SERVER.end(); // it is ending already
            assertEquals(List.of(), freed, "what is older may still be needed here");
            Scope.SERVER.get().keep("late", freed::add);
        });
        assertThrows(IllegalStateException.class, Scope.SERVER::end);
        assertEquals(List.of("late", "older"), freed);
        assertNotSame(server, Scope.SERVER.get());
    }

    @Test
    void anotherThreadMayNeitherKeepNorEnd() throws InterruptedException {
        keep(world, "a");
        LimitedList<String> list = new LimitedList<>(world, 1, Full.refuseNew(), freed::add);
        LimitedMap<String, String> map = new LimitedMap<>(world, 1, Full.refuseNew(), freed::add);
        List<Class<?>> thrown = new ArrayList<>();
        Thread other = new Thread(() -> {
            thrown.add(assertThrows(IllegalStateException.class, world::close).getClass());
            thrown.add(assertThrows(IllegalStateException.class, () -> keep(world, "b")).getClass());
            thrown.add(assertThrows(IllegalStateException.class, () -> list.add("c")).getClass());
            thrown.add(assertThrows(IllegalStateException.class, () -> world.within("e", 1)).getClass());
            thrown.add(assertThrows(IllegalStateException.class, () -> map.put("d", "d")).getClass());
        });
        other.start();
        other.join();
        assertEquals(5, thrown.size());
        assertEquals(0, list.size() + map.size());
        assertEquals(List.of("b", "c", "d"), freed, "whoever made them frees them at once");
        assertFalse(world.isClosed());
        world.close();
        assertEquals(List.of("b", "c", "d", "a"), freed);
    }

    @Test
    void aFailureLeavesNothingInAListOrAMap() {
        List<Integer> told = new ArrayList<>();
        LimitedList<Integer> list = new LimitedList<>(world, 9, Full.refuseNew(), i -> {
            told.add(i);
            if (i % 2 == 0) {
                throw new IllegalStateException("cannot free " + i);
            }
        });
        LimitedMap<Integer, Integer> map = new LimitedMap<>(world, 9, Full.refuseNew(), list::add);
        IntStream.range(0, 6).forEach(list::add);
        assertThrows(IllegalStateException.class, () -> list.removeIf(i -> i < 3));
        assertEquals(List.of(0, 1, 2), told);
        assertEquals(List.of(3, 4, 5), list.view());
        map.put(1, 7);
        assertThrows(IllegalStateException.class, world::close);
        assertEquals(List.of(0, 1, 2, 7, 5, 4, 3), told, "each once, the last first");
        assertEquals(0, list.size() + map.size());
    }

    @Test
    void aQuestionThatFailsTakesNothingOut() {
        LimitedList<Integer> list = new LimitedList<>(world, 9, Full.refuseNew(), freed::add);
        LimitedMap<Integer, Integer> map = new LimitedMap<>(world, 9, Full.refuseNew(), freed::add);
        for (int i = 0; i < 3; i++) {
            list.add(i);
            map.put(i, i);
        }
        Predicate<Integer> fails = i -> {
            if (i == 2) {
                throw new IllegalStateException("cannot say");
            }
            return true;
        };
        assertThrows(IllegalStateException.class, () -> list.removeIf(fails));
        assertThrows(IllegalStateException.class, () -> map.removeIf(fails));
        assertEquals(6, list.size() + map.size());
        assertEquals(List.of(), freed);
    }

    @Test
    void aServerThatWasClosedByHandIsFollowedByANewOne() {
        Lifetime server = Scope.SERVER.get();
        server.close();
        assertNotSame(server, Scope.SERVER.get());
        assertFalse(Scope.SERVER.get().isClosed());
    }

    @Test
    void aServerThatOpenedNothingEndsQuietly() throws InterruptedException {
        List<Throwable> thrown = new ArrayList<>();
        Scope.SERVER.get();
        Scope.SERVER.end();
        Thread next = new Thread(Scope.SERVER::end);
        next.setUncaughtExceptionHandler((thread, e) -> thrown.add(e));
        next.start();
        next.join();
        assertEquals(List.of(), thrown);
    }

    @Test
    void aKeeperGivesNothingWhileItEnds() {
        List<Keeper<Object>> itself = new ArrayList<>();
        Keeper<Object> keeper = new Keeper<>(Scope.SERVER, "a card", 3, life -> {
            life.keep("older", older -> {
                assertNull(itself.getFirst().ifMade());
                assertThrows(IllegalStateException.class, itself.getFirst()::get);
                freed.add(older);
            });
            return keep(life, "card");
        });
        itself.add(keeper);
        keeper.get();
        Scope.SERVER.end();
        assertEquals(List.of("card", "older"), freed);
    }

    @Test
    void anAnswerThatFailsLeavesNoStray() {
        Full<Object> fails = (all, fresh) -> {
            throw new IllegalStateException("cannot say");
        };
        LimitedList<Object> list = new LimitedList<>(world, 1, fails, freed::add);
        LimitedMap<String, Object> map = new LimitedMap<>(world, 1, fails, freed::add);
        list.add("a");
        map.put("b", "b");
        assertThrows(IllegalStateException.class, () -> list.add("c"));
        assertThrows(IllegalStateException.class, () -> map.put("d", "d"));
        assertEquals(List.of("c", "d"), freed);
        assertEquals(2, list.size() + map.size());
    }

    @Test
    void onlyTheThreadThatEndsAScopeMayAskForIt() throws InterruptedException {
        Scope.RESOURCES.belongsHere();
        try {
            List<Class<?>> thrown = new ArrayList<>();
            Thread loader = new Thread(() -> thrown.add(assertThrows(IllegalStateException.class, () -> keep(Scope.RESOURCES.get(), "a picture")).getClass()));
            loader.start();
            loader.join();
            assertEquals(1, thrown.size());
            assertEquals(List.of(), Scope.RESOURCES.get().left());
        } finally {
            Scope.RESOURCES.end();
            Scope.RESOURCES.belongsToNobody();
        }
    }

    /** Each server of a player who plays alone has a thread of its own, and reads its settings before it says that it starts. */
    @Test
    void theNextServerMayAskOnItsOwnThread() throws InterruptedException {
        List<Throwable> thrown = new ArrayList<>();
        for (int server = 0; server < 32; server++) {
            Thread thread = new Thread(() -> {
                keep(Scope.SERVER.get(), "settings");
                Scope.SERVER.belongsHere();
                Scope.SERVER.end();
                Scope.SERVER.belongsToNobody();
            });
            thread.setUncaughtExceptionHandler((of, e) -> thrown.add(e));
            thread.start();
            thread.join();
        }
        assertEquals(List.of(), thrown);
        assertEquals(32, freed.size());
    }

    @Test
    void whoeverIsToldMayAddSomethingItself() {
        List<LimitedList<Integer>> itself = new ArrayList<>();
        LimitedList<Integer> list = new LimitedList<>(world, 1, Full.dropOldest(), i -> {
            freed.add(i);
            if (i == 1) {
                itself.getFirst().add(3);
            }
        });
        itself.add(list);
        list.add(1);
        list.add(2);
        assertEquals(List.of(3), list.view(), "never more than one");
        assertEquals(List.of(1, 2), freed);
        world.close();
        assertFalse(list.add(4));
        assertEquals(0, list.size());
        assertEquals(List.of(1, 2, 3, 4), freed);
    }

    @Test
    void aKeeperGivesNothingThatHasEnded() {
        Keeper<Object> keeper = new Keeper<>(Scope.SERVER, "a card", 3, life -> {
            Object made = keep(life, "a");
            life.close();
            return made;
        });
        assertThrows(IllegalStateException.class, keeper::get);
        assertNull(keeper.ifMade());
        List<Keeper<Object>> itself = new ArrayList<>();
        itself.add(new Keeper<>(Scope.SERVER, "a snake", 3, life -> itself.getFirst().get()));
        assertThrows(IllegalStateException.class, itself.getFirst()::get);
        assertNull(itself.getFirst().ifMade());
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
    void aKeeperCountsForItselfWhatItMakes() {
        Lifetime[] its = new Lifetime[1];
        Keeper<String> keeper = new Keeper<>(Scope.SERVER, "a card", life -> {
            its[0] = life;
            for (int i = 0; i < 20; i++) {
                try (Lifetime onlyNow = life.within("while it is made", 1)) {
                    keep(onlyNow, "for a moment");
                }
                keep(life, "thing " + i);
            }
            return "made";
        });
        for (int world = 0; world < 3; world++) {
            freed.clear();
            assertEquals("made", keeper.get());
            assertThrows(IllegalStateException.class, () -> keep(its[0], "later"), "whatever comes later would be a leak");
            Scope.SERVER.end();
            assertEquals(20 + 20 + 1, freed.size());
        }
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

    @Test
    void whatIsHeldIsLetGoWithTheLifetime() {
        Lifetime[] world = {new Lifetime("world", 8, null)};
        Held<Object> held = new Held<>(() -> world[0], "held");
        held.set("first");
        held.set("second");
        assertEquals("second", held.get());
        assertEquals(1, world[0].left().size(), "it is one thing, however often it changes");
        world[0].close();
        assertNull(held.get());
        world[0] = new Lifetime("next world", 8, null);
        held.set("third");
        held.clear();
        assertNull(held.get());
        assertEquals(List.of(), world[0].left());
    }
}
