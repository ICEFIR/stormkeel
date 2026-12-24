// Our sky over that of the game, before it draws sun, moon and stars; and once more after them, but only below the horizon: what has set is not to be seen, however high a ship flies.
uniform vec4 lens;       // half the width and height one block away
uniform mat3 toWorld;    // from the camera's directions
uniform bool below;

in vec2 at;
out vec4 colour;

void main() {
    vec3 way = normalize(toWorld * vec3((at * 2.0 - 1.0) * lens.xy, -1.0));
    // The second time covers all that is lower than this, and there the first need not work anything out. Higher up the second does nothing.
    if (below ? way.y >= 0.02 : way.y < -0.07) {
        colour = vec4(skyOpposite, below ? 0.0 : 1.0);
        return;
    }
    colour = vec4(skyNow(way), below ? 1.0 - smoothstep(-0.07, 0.02, way.y) : 1.0);
}
