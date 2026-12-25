package dev.projectneutron.neutron.client.look;

import net.minecraft.util.Mth;
import org.joml.Vector3f;

/**
 * The light of lamps, and the daylight that finds its way into a room, where the game mixes them. The game's lamps turn yellow-brown as
 * they fade, so a white wall looks olive, and in the finished picture nobody can tell it from a sand-coloured one.
 */
public final class LampLight {
    /** How much blue is missing at most, where the light is low. Beside the lamp it is white, so that white stays white. */
    private static final float AMBER = 0.52f;
    /** Green lacks this share of what blue lacks, at every brightness: that is the hue between amber and rose. With less it turns olive. */
    private static final float HUE = 0.62f;
    /** Of the very last light one sees no colour any more: with this strength half of it is left. Else the squares of the game's light stand red on a white wall. */
    private static final float FAINT = 0.055f;
    /** More light around a lamp and hardly any in the corners, so that a room has depth. No more than 1, or more light would be darker. */
    private static final float REACH = 1.0f;
    /** So much brighter, as a share of what is missing, dim daylight is in a room: the eye has got used to it. */
    private static final float ROOM = 0.45f;

    private LampLight() {}

    /** @param strength of the lamp's light as the game has it: 1 and, as it flickers, above right beside it */
    public static Vector3f lamp(Vector3f into, float strength) {
        float share = Mth.clamp(strength, 0.0f, 1.0f), missing = AMBER * (1.0f - share) * share * share / (share * share + FAINT * FAINT);
        float bright = strength + REACH * share * Mth.sqrt(share) * (1.0f - share);
        return into.set(bright, bright * (1.0f - HUE * missing), bright * (1.0f - missing));
    }

    /**
     * @param sky     how much of the sky's light arrives, from 0 to 1
     * @param indoors whether the watcher stands in a room, from 0 to 1
     */
    public static float daylight(float sky, float indoors) {
        return sky <= 0.0f || sky >= 1.0f ? sky : sky * (1.0f + ROOM * indoors * (1.0f - sky));
    }
}
