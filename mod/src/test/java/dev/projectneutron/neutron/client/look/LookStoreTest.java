package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.projectneutron.neutron.compat.SubLevelAdapter;
import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.Scope;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

/** Goes through every way in which our shader has to let go, many times over, and counts what is left each time. */
class LookStoreTest {
    private static final int ROUNDS = 25;
    private static final int PICTURES = 7;

    /** Counts pictures, and fails at one of them if it is told to. */
    private static final class Pictures implements LookStore.PictureCard {
        final Set<LookStore.Picture> held = new HashSet<>();
        int failsAt;
        private int asked;

        @Override
        public LookStore.Picture make(int wide, int high) {
            if (++asked == failsAt) {
                throw new IllegalStateException("a test: no room for a picture");
            }
            LookStore.Picture picture = new LookStore.Picture(wide, high, asked, asked);
            held.add(picture);
            return picture;
        }

        @Override
        public void drop(LookStore.Picture picture) {
            assertTrue(held.remove(picture), "dropped twice");
        }
    }

    /** Counts the maps of the light of lamps, and fails if it is told to: when it makes one, or later when it fills it. */
    private static final class Lamps implements LampMap.Card {
        final Set<Integer> held = new HashSet<>();
        boolean noRoom;
        boolean faulty;
        private int made;

        @Override
        public int make(Lifetime life) {
            if (noRoom) {
                throw new IllegalStateException("a test: no room for the lamps");
            }
            held.add(++made);
            return life.keep(made, (int gone) -> assertTrue(held.remove(gone), "dropped twice"));
        }

        @Override
        public void part(int texture, int x, int y, int z, byte[] cells) {
            assertTrue(held.contains(texture), "a part for a map that has gone");
        }

        /** Here the graphics card tells what has gone wrong. */
        @Override
        public void ends() {
            if (faulty) {
                throw new IllegalStateException("a test: the lamps");
            }
        }
    }

    /** All that counts: pictures, textures of maps, sections of drawn parts, bytes on the card, and maps of the light of lamps. */
    private record Held(int pictures, int textures, int layers, long bytes, int lamps) {
        static final Held NOTHING = new Held(0, 0, 0, 0, 0);
    }

    private final Pictures pictures = new Pictures();
    private final FakeMapCard card = new FakeMapCard();
    private Fuse shadows = new Fuse("a test: the shadows");
    private final Lamps lamps = new Lamps();
    private Fuse lampLight = new Fuse("a test: the lamps");
    private LookOption option = LookOption.FULL;
    private boolean pack;
    private boolean submerged;
    private Object level = "overworld";
    private int wide = 1920;
    private long now;
    private List<ShipMaps.Ship> ships = List.of(ship(), ship());
    /** The one that draws, as long as there is one. */
    private LookStore store;
    private LookSwitch<LookStore> look = make();

    private LookSwitch<LookStore> make() {
        return new LookSwitch<>(() -> option, () -> pack, () -> store = new LookStore(pictures, new LampBlocks(level -> List.of(boat()))), LookStore::release, gone -> {
            gone.release();
            gone.endShips();
            gone.endLamps();
        });
    }

    private static SubLevelAdapter.DrawnShip boat() {
        return new SubLevelAdapter.DrawnShip(UUID.randomUUID(), new Object(), BlockPos.ZERO, BlockPos.ZERO, List.of(), place -> place);
    }

    private static ShipMaps.Ship ship() {
        FakeThing plate = new FakeThing(new BlockPos(0, 64, 0)).with(FakeThing.plate(0, 0, 40, 40, 5), new Matrix4f());
        plate.box = new AABB(0, 64, 0, 47, 79, 47);
        return new ShipMaps.Ship(UUID.randomUUID(), new Object(), new BlockPos(0, 64, 0), new BlockPos(47, 79, 47), Map.of(), () -> List.of(plate), place -> place);
    }

    /** A frame in the order of {@link LookCard}, with the card left out. */
    private void frame() {
        now += ShipMaps.AGAIN;
        if (!look.isOn()) {
            return;
        }
        look.draw(store -> {
            boolean full = option == LookOption.FULL, casts = full && !submerged && !shadows.isBlown();
            store.begin(full ? level : null, casts);
            if (casts && store.ships != null) {
                store.ships.asks();
            }
            if (!store.fits(wide, 1080)) {
                store.renew(wide, 1080);
            }
            if (casts) {
                shadows.run(() -> cast(store), store::endShips);
            }
            if (!lampLight.isBlown()) {
                lampLight.run(() -> light(store), store::endLamps);
            }
            store.lampBlocks.ships(null, now); // the last step asks for them too, also when the lamps have failed
        });
    }

    private void cast(LookStore store) {
        if (store.ships == null) {
            store.ships = new ShipMaps(card, 2048, () -> now);
            store.ships.at(level);
            store.ships.asks();
        }
        store.ships.look(() -> ships, Vec3.ZERO, new Matrix4f());
    }

    private void light(LookStore store) {
        if (store.lamps == null) {
            store.lamps = new LampMap(lamps, Scope.CLIENT_WORLD, () -> now);
        }
        store.lampBlocks.home(null, Vec3.ZERO, now);
        assertFalse(store.lampBlocks.isEmpty());
        store.lamps.look(level, (x, y, z, cells) -> { }, 0, 64, 0);
    }

    private void frames(int many) {
        for (int i = 0; i < many; i++) {
            frame();
        }
    }

    private Held held() {
        long bytes = pictures.held.stream().mapToLong(one -> 4L * one.wide * one.high).sum() + card.held.values().stream().mapToLong(one -> 4L * one.numbers().length).sum();
        int layers = store == null || store.ships == null ? 0 : MapRoom.PARTS - store.ships.layersLeft();
        return new Held(pictures.held.size(), card.held.size(), layers, bytes, lamps.held.size());
    }

    private void holdsNoWorld(String when) {
        assertTrue(store.ships == null || store.ships.isEmpty(), when);
    }

    @Test
    void afterEveryWayOutAsMuchIsHeldAsBefore() {
        frames(4);
        Held full = held();
        assertTrue(full.pictures == PICTURES && full.textures == 4 && full.layers > 0 && full.lamps == 1, full.toString());
        option = LookOption.LIGHT;
        frame();
        Held light = held();
        assertTrue(light.pictures == PICTURES && light.textures == 0 && light.layers == 0 && light.bytes < full.bytes && light.lamps == 1, light.toString());
        List<ShipMaps.Ship> both = ships;
        for (int round = 0; round < ROUNDS; round++) {
            String when = "round " + round;
            option = LookOption.FULL;
            frames(4);
            assertEquals(full, held(), when);
            option = LookOption.LIGHT;
            frame();
            assertEquals(light, held(), when);
            holdsNoWorld(when);
            option = LookOption.OFF;
            frame();
            assertEquals(Held.NOTHING, held(), when);

            option = LookOption.FULL;
            frames(4);
            pack = true;
            frame();
            assertEquals(Held.NOTHING, held(), "a pack, " + when);
            holdsNoWorld(when);
            pack = false;
            frames(4);
            assertEquals(full, held(), "after the pack, " + when);

            level = "nether " + round;
            ships = List.of();
            frame();
            assertEquals(light, held(), "another level without ships, " + when);
            level = "overworld " + round;
            ships = both;
            frames(1 + round % 4);   // some are still at work
            look.rest();
            assertEquals(Held.NOTHING, held(), "files read anew, " + when);
            holdsNoWorld(when);
            frames(4);
            assertEquals(full, held(), "after them, " + when);

            ships = both.subList(0, 1);
            frame();
            assertEquals(2, held().textures, "one ship has gone, " + when);
            assertTrue(held().layers > 0 && held().layers < full.layers, when);
            ships = both;
            frames(4);
            assertEquals(full, held(), "and is back, " + when);

            submerged = true;
            frame();
            assertEquals(full, held(), "only just under water, " + when);
            ships = List.of();
            frames((int) (ShipMaps.WAITS / ShipMaps.AGAIN));
            assertEquals(light, held(), "the ships went while nobody could see them, " + when);
            submerged = false;
            ships = both;
            frames(4);

            wide = 1280;
            frame();
            assertEquals(PICTURES, held().pictures, "another size, " + when);
            wide = 1920;
            frame();
            assertEquals(full, held(), when);
            look.rest();   // the player leaves the world
            assertEquals(Held.NOTHING, held(), "left, " + when);
            holdsNoWorld(when);
        }
    }

    @Test
    void whatFailsHalfwayLeavesNothing() {
        for (int at = 1; at <= PICTURES; at++) {   // each of the pictures
            pictures.asked = 0;
            pictures.failsAt = at;
            look = make();
            frame();
            assertEquals(Held.NOTHING, held(), "picture " + at);
            assertFalse(look.isOn());
        }
        pictures.failsAt = 0;
        for (int round = 0; round < ROUNDS; round++) {
            shadows = new Fuse("a test: the shadows");
            look = make();
            frames(1 + round % 3);
            card.faulty = true;
            frame();
            card.faulty = false;
            assertTrue(shadows.isBlown());
            assertEquals(PICTURES, held().pictures, "the rest of the light stays");
            assertEquals(0, held().textures);
            assertEquals(null, store.ships);
            frame();
            look.rest();
            assertEquals(Held.NOTHING, held(), "round " + round);
        }
    }

    @Test
    void whenTheLampsFailTheRestStays() {
        for (int round = 0; round < ROUNDS; round++) {
            lampLight = new Fuse("a test: the lamps");
            look = make();
            lamps.noRoom = round % 2 == 0;
            frame();
            lamps.faulty = true;
            level = "level " + round; // so that there is something to fill
            frame();
            lamps.noRoom = lamps.faulty = false;
            assertTrue(lampLight.isBlown());
            frames(4);
            assertEquals(PICTURES, held().pictures, "the rest of the light stays");
            assertTrue(held().textures > 0, "and so do the shadows");
            assertFalse(store.lampBlocks.isEmpty());
            assertEquals(0, held().lamps);
            assertEquals(null, store.lamps);
            look.rest();
            assertTrue(store.lampBlocks.isEmpty());
            assertEquals(Held.NOTHING, held(), "round " + round);
        }
    }

    @Test
    void allOfTheWorldGoesWithItEvenIfNobodyLetsGo() {
        for (int round = 0; round < ROUNDS; round++) {
            frames(4);
            assertEquals(1, held().lamps, "round " + round);
            Scope.CLIENT_WORLD.end(); // no frame comes after it, and nobody has logged out
            Held left = held();
            assertEquals(new Held(PICTURES, 0, 0, left.bytes, 0), left, "round " + round);
            assertTrue(store.lamps.isEmpty() && store.lampBlocks.isEmpty() && store.ships.isEmpty(), "round " + round);
        }
    }
}
