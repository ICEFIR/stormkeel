package dev.projectneutron.neutron.client.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    /** All that counts: pictures, textures of maps, sections of drawn parts, and bytes on the card. */
    private record Held(int pictures, int textures, int layers, long bytes) {
        static final Held NOTHING = new Held(0, 0, 0, 0);
    }

    private final Pictures pictures = new Pictures();
    private final FakeMapCard card = new FakeMapCard();
    private Fuse shadows = new Fuse("a test: the shadows");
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
        return new LookSwitch<>(() -> option, () -> pack, () -> store = new LookStore(pictures), LookStore::release, gone -> {
            gone.release();
            gone.endShips();
        });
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

    private void frames(int many) {
        for (int i = 0; i < many; i++) {
            frame();
        }
    }

    private Held held() {
        long bytes = pictures.held.stream().mapToLong(one -> 4L * one.wide * one.high).sum() + card.held.values().stream().mapToLong(one -> 4L * one.numbers().length).sum();
        int layers = store == null || store.ships == null ? 0 : MapRoom.PARTS - store.ships.layersLeft();
        return new Held(pictures.held.size(), card.held.size(), layers, bytes);
    }

    private void holdsNoWorld(String when) {
        assertTrue(store.ships == null || store.ships.isEmpty(), when);
    }

    @Test
    void afterEveryWayOutAsMuchIsHeldAsBefore() {
        frames(4);
        Held full = held();
        assertTrue(full.pictures == 6 && full.textures == 4 && full.layers > 0, full.toString());
        option = LookOption.LIGHT;
        frame();
        Held light = held();
        assertTrue(light.pictures == 6 && light.textures == 0 && light.layers == 0 && light.bytes < full.bytes, light.toString());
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
            assertEquals(6, held().pictures, "another size, " + when);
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
        for (int at = 1; at <= 6; at++) {   // each of the pictures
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
            assertEquals(6, held().pictures, "the rest of the light stays");
            assertEquals(0, held().textures);
            assertEquals(null, store.ships);
            frame();
            look.rest();
            assertEquals(Held.NOTHING, held(), "round " + round);
        }
    }
}
