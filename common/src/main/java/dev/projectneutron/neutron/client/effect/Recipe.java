package dev.projectneutron.neutron.client.effect;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * One effect as written in {@code assets/neutron/effects}: which pieces it throws out and what light it gives. All numbers are for strength 1.
 * Lengths, speeds and sizes go with the strength, so no file can make one weapon larger than its strength says.
 *
 * @param weight where not all find room, whatever weighs more goes first, however strong the others are: 1 for guns, less for what only follows a missile
 */
record Recipe(List<Piece> pieces, Glow glow, float weight) {
    /** What {@link #COLOURS} says: smoke that is born as fire, fire that goes out as fire, the white heart of it, white steam, and the light of a crystal. */
    static final List<String> COLOURS = List.of("smoke", "fire", "core", "steam", "crystal");
    /** So many numbers of each kind of piece, for {@code pieces.vsh}. */
    static final int FLOATS = 20;
    /** So much smaller is what is born or thrown farthest out; as in {@code pieces.vsh}. */
    static final double TAPERS = 0.4;
    /** Longer than this, in ticks, only smoke lives, and that of a weaker effect is gone sooner; as in {@code pieces.vsh}. */
    static final double SMOKE = 20.0;

    /** What falls begins three ticks later and is there for at least one; as in {@code pieces.vsh}. */
    private static final double TORN = 4.0;

    /** The largest values in {@code pieces.vsh}: how far to the side a piece may lie, the swirl of the air, the roll, and how much larger those are that stand for others. */
    private static final double WIDEST = 1.7 * 1.81, SWIRL = Math.sqrt(1.0 + 0.36 + 1.0), ROLL = 0.27 * Math.sqrt(3.0), GROWS = 1.5;
    /** So little must the air brake at least, or the card could not tell it from nothing; and no other number may be larger than this. */
    private static final float FREEST = 0.999f, LARGEST = 1200.0f;

    /** At least so much, and up to so much more by chance. */
    record Range(float least, float more) {
        float most() {
            return least + more;
        }
    }

    /** Its light on smoke that hangs there already: so far ahead its middle is, so far it reaches, in blocks, and so many ticks it lasts. */
    record Glow(float ahead, float reach, int ticks) {}

    /**
     * @param count  so many of them
     * @param ahead  blocks along the way where it is born
     * @param along  blocks a tick along the way
     * @param aside  blocks a tick to the side: around 0, or for a ring at least that
     * @param brake  the share of its speed that the air leaves it each tick
     * @param rise   blocks a tick that it rises in the end; below 0 it falls, and was torn off: it starts three ticks later and flies in squares
     * @param drift  blocks a tick that the slow swirl of the air moves it in the end
     * @param born   size at birth, from the middle to the edge, and {@code grown}: at the end
     * @param life   ticks
     * @param cools  ticks until fire has become smoke
     * @param colour see {@link #COLOURS}
     * @param heart  how long, in ticks, smoke in the middle of the cloud still glows from within, and steam is lit by what has made it
     * @param shine  under a shader pack: so much light of its own when it is fresh, 0 to 1, and none when it is gone: some evenings would make white steam brown at once
     */
    record Piece(String name, int count, Range ahead, Range along, Range aside, boolean ring, float brake, float rise, float drift, float born, Range grown, Range life, Range cools, int colour, float heart, float shine) {
        /** So far the air lets it come in so many ticks. */
        double way(double speed, double ticks) {
            double slows = -Math.log(brake);
            return speed * (1.0 - Math.exp(-slows * ticks)) / slows;
        }

        /** So many blocks ahead the farthest one ends. */
        double reach() {
            double thin = (ahead.more > 0.0f ? 1.0 - TAPERS : 1.0) * (1.0 - TAPERS * Math.clamp(along.more - 1.0, 0.0, 1.0));
            return ahead.most() + way(along.most(), life.most()) + grown.most() * thin;
        }

        /** So many blocks wide all of them are in the end. */
        double breadth() {
            return 2.0 * (way(aside.least + aside.more / 2.0, life.least + life.more / 2.0) + grown.least + grown.more / 2.0);
        }

        /** No piece gets farther than this from where the effect began, corners included, at strength 1: the largest way in {@code pieces.vsh}, and a tenth and a block more. A cloud drawn too often costs little, one that is missing is seen. */
        double bound() {
            double braked = Math.min(life.most(), way(1.0, life.most()));
            double side = ring ? size(aside) : WIDEST * size(aside);
            double carried = life.most() * (1.4 * Math.abs(rise) + SWIRL * Math.abs(drift));
            return 1.0 + 1.1 * (size(ahead) + braked * (size(along) + side) + carried + ROLL + Math.sqrt(2.0) * GROWS * Math.max(born, grown.most()));
        }

        private static double size(Range range) {
            return Math.max(Math.abs(range.least), Math.abs(range.most()));
        }

        /** The last tick of the longest one, at this strength. */
        int lasts(float strength) {
            double most = life.most() * (life.least > SMOKE ? slow(strength) : 1.0);
            return (int) Math.ceil(rise < 0.0f ? Math.max(TORN, most) : most);
        }

        /** At this strength there are so many. */
        int count(float strength) {
            return Math.max(1, Math.round(count * Math.min(1.0f, 0.25f + 0.75f * strength)));
        }

        float[] numbers() {
            return new float[] {
                ahead.least, ahead.more, along.least, along.more, aside.least, aside.more, ring ? 1.0f : 0.0f, brake, born, grown.least, grown.more, life.least,
                life.more, cools.least, cools.more, colour, rise, drift, heart, shine
            };
        }
    }

    static double slow(float strength) {
        return Math.min(1.0, 0.3 + 0.7 * strength);
    }

    private static final Set<String> KNOWN = Set.of("name", "count", "ahead", "along", "aside", "ring", "brake", "rise", "drift", "born", "grown", "life", "cools", "colour", "heart", "shine");

    /** @throws JsonParseException with the reason, if the file is wrong */
    static Recipe read(JsonObject file) {
        List<Piece> pieces = new ArrayList<>();
        for (JsonElement each : file.getAsJsonArray("pieces")) {
            JsonObject piece = each.getAsJsonObject();
            String name = piece.get("name").getAsString();
            for (String key : piece.keySet()) {
                check(KNOWN.contains(key), name, "does not know '" + key + "'");
            }
            boolean ring = piece.has("ring");
            int colour = COLOURS.indexOf(piece.get("colour").getAsString());
            Piece read = new Piece(name, piece.get("count").getAsInt(), range(piece, "ahead"), range(piece, "along"), range(piece, ring ? "ring" : "aside"), ring,
                number(piece, "brake", 0.87f), number(piece, "rise", 0.0f), number(piece, "drift", 0.0f), number(piece, "born", 0.0f), range(piece, "grown"), range(piece, "life"), range(piece, "cools"), colour,
                number(piece, "heart", 0.0f), number(piece, "shine", 0.0f));
            check(colour >= 0, name, "needs one of the colours " + COLOURS);
            check(!(ring && piece.has("aside")), name, "has 'ring' and 'aside'");
            check(read.count > 0 && read.count <= 4096, name, "needs a count from 1 to 4096");
            check(read.brake >= 0.001f && read.brake <= FREEST, name, "needs a brake from 0.001 to " + FREEST);
            check(read.life.least >= 1.0f && read.life.most() <= 1200.0f, name, "needs a life from 1 to 1200 ticks");
            check(read.born > 0.0f && read.grown.least > 0.0f, name, "needs a size");
            pieces.add(read);
        }
        check(!pieces.isEmpty() && pieces.size() <= 16, "the effect", "needs 1 to 16 kinds of pieces");
        JsonObject glow = file.getAsJsonObject("glow");
        return new Recipe(List.copyOf(pieces), glow == null ? new Glow(0.0f, 0.0f, 0) : new Glow(number(glow, "ahead", 0.0f), number(glow, "reach", 0.0f), glow.get("ticks").getAsInt()), file.has("weight") ? number(file, "weight", 1.0f) : 1.0f);
    }

    private static void check(boolean good, String name, String wrong) {
        if (!good) {
            throw new JsonParseException(name + " " + wrong);
        }
    }

    private static float number(JsonObject in, String key, float otherwise) {
        return in.has(key) ? sound(in.get(key), key) : otherwise;
    }

    private static float sound(JsonElement value, String key) {
        float number = value.getAsFloat();
        check(Math.abs(number) <= LARGEST, key, "may not be larger than " + LARGEST);
        return number;
    }

    /** One number, or the least and the most. */
    private static Range range(JsonObject in, String key) {
        JsonElement value = in.get(key);
        if (value == null) {
            return new Range(0.0f, 0.0f);
        }
        if (value instanceof JsonArray two) {
            check(two.size() == 2 && sound(two.get(0), key) <= sound(two.get(1), key), key, "needs the least and the most");
            return new Range(two.get(0).getAsFloat(), two.get(1).getAsFloat() - two.get(0).getAsFloat());
        }
        return new Range(sound(value, key), 0.0f);
    }
}
