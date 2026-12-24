package dev.projectneutron.ships.client;

import org.joml.Vector2f;
import org.joml.Vector4f;

/** Where a sign for a place belongs in the picture. */
final class OnScreen {
    private OnScreen() {}

    /**
     * From -1 to 1, right and up. A place outside the picture is put on its edge, on the side to which one has to turn.
     *
     * @param clip the place after the projection; behind the camera its last number is negative, while right stays right
     */
    static Vector2f of(Vector4f clip) {
        Vector2f at = new Vector2f(clip.x, clip.y).div(Math.max(Math.abs(clip.w), 1.0E-4f));
        float over = Math.max(Math.abs(at.x), Math.abs(at.y));
        if (clip.w > 0 && over <= 1) {
            return at;
        }
        return over < 1.0E-3f ? new Vector2f(0, -1) : at.div(over); // Right behind: down, for either way round is as short.
    }
}
