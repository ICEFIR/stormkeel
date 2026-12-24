package dev.projectneutron.neutron.client.look;

import dev.projectneutron.neutron.life.Lifetime;
import dev.projectneutron.neutron.life.Scope;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** All that our shader holds for the world it draws, and the only place where that comes and goes: pictures of the size of the game's, and the maps of ships. */
final class LookStore {
    /** Where the pictures lie: the graphics card, and in tests a stand-in for it. What it cannot do it throws, and then nothing is left behind. */
    interface PictureCard {
        Picture make(int wide, int high);

        void drop(Picture picture);
    }

    /** A picture that can be drawn into and read. */
    static final class Picture {
        final int wide;
        final int high;
        final int texture;
        final int frame;

        Picture(int wide, int high, int texture, int frame) {
            this.wide = wide;
            this.high = high;
            this.texture = texture;
            this.frame = frame;
        }
    }

    /** All pictures of our own for one size of the game's. */
    static final class Pictures {
        private final PictureCard card;
        private final List<Picture> made = new ArrayList<>();
        final Picture whole;
        /** What shines, at a third and at a twelfth of the size, each with a second one to blur by. */
        final Picture near;
        final Picture nearToo;
        final Picture wide;
        final Picture wideToo;
        /** Where the light of sun or moon arrives, at half the size, and the same with soft edges. */
        final Picture reached;
        final Picture reachedSoft;

        private Pictures(PictureCard card, int wideGame, int highGame) {
            this.card = card;
            try {
                whole = make(wideGame, highGame);
                near = make(wideGame / 3, highGame / 3);
                nearToo = make(wideGame / 3, highGame / 3);
                wide = make(wideGame / 12, highGame / 12);
                wideToo = make(wideGame / 12, highGame / 12);
                reached = make(wideGame / 2, highGame / 2);
                reachedSoft = make(wideGame / 2, highGame / 2);
            } catch (RuntimeException e) {
                delete();
                throw e;
            }
        }

        private Picture make(int wide, int high) {
            Picture picture = card.make(Math.max(1, wide), Math.max(1, high));
            made.add(picture);
            return picture;
        }

        private void delete() {
            made.forEach(card::drop);
            made.clear();
        }
    }

    private final PictureCard card;
    @Nullable Pictures pictures;
    /** Made by whoever casts the first shadow. */
    @Nullable ShipMaps ships;

    /** Made by whoever needs the light of lamps first. */
    @Nullable LampMap lamps;
    final LampBlocks lampBlocks;
    /** Ends with the world that is drawn. The game may leave one without another frame and without a word to the player's connection. */
    private @Nullable Lifetime world;

    LookStore(PictureCard card) {
        this(card, new LampBlocks());
    }

    LookStore(PictureCard card, LampBlocks lampBlocks) {
        this.card = card;
        this.lampBlocks = lampBlocks;
    }

    /**
     * To be told first in each frame.
     *
     * @param level null if no shadow is wanted at all
     * @param casts whether there are shadows in this frame; under water there are none
     */
    void begin(@Nullable Object level, boolean casts) {
        if (world == null || world.isClosed()) {
            world = Scope.CLIENT_WORLD.get().within("what our shader holds of the world", 1);
            world.keep(this, LookStore::leaveWorld);
        }
        if (ships != null) {
            ships.at(level);
            if (!casts) {
                ships.pause();
            }
        }
    }

    boolean fits(int wide, int high) {
        return pictures != null && pictures.whole.wide == wide && pictures.whole.high == high;
    }

    void renew(int wide, int high) {
        forget();
        pictures = new Pictures(card, wide, high);
    }

    private void forget() {
        if (pictures != null) {
            pictures.delete();
            pictures = null;
        }
    }

    /** Gives everything back. What comes next begins anew. */
    void release() {
        forget();
        Lifetime ends = world;
        world = null;
        if (ends != null) {
            ends.close();
        }
        leaveWorld();
    }

    /** Lets go of every map, level, ship and chunk. The pictures belong to the window and stay. */
    private void leaveWorld() {
        if (ships != null) {
            ships.release();
        }
        if (lamps != null) {
            lamps.release();
        }
        lampBlocks.release();
    }

    void endLamps() {
        if (lamps != null) {
            lamps.release();
            lamps = null;
        }
        lampBlocks.release();
    }

    void endShips() {
        if (ships != null) {
            ships.release();
            ships = null;
        }
    }
}
