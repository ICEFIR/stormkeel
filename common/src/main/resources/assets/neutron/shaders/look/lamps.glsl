// The light of lamps, from a map of it round the watcher (LampMap): what the game has painted can never be brighter than a thing's own colour, and beside a lamp it has to be.
uniform sampler3D lamps;      // in each block, from 0 to 1. Red: light of lamps. Green: of the sky. Blue: what the block itself gives. It repeats in all directions
uniform mat4 toLamps;         // from the camera's space into the blocks of the map, which may be those of a ship
uniform float lampsThere;     // 0 as long as it is being read
uniform float lampsReach;     // so much of the way to its end is known, from 0 to 1
uniform float daylight;       // how much the light of the sky is worth at this hour
uniform bool onLand;          // whether its blocks are those of the land

const vec3 LAMPS = vec3(96.0, 64.0, 96.0);
const vec3 AMBER = vec3(1.0, 0.84, 0.62);     // beside a lamp
const vec3 CORNER = vec3(1.04, 0.80, 0.74);   // against the game's light where little arrives: red-brown, and in the very last of it none
const float KEEP = 0.70, TOP = 0.945;

// From KEEP on it bends towards TOP and never reaches it, all three colours together: so amber does not turn yellow, and white keeps its drawing. More light never makes darker than `before`.
vec3 bent(vec3 c, float before) {
    float most = max(max(c.r, max(c.g, c.b)), 0.0001);
    float now = most > KEEP ? KEEP + (TOP - KEEP) * (1.0 - exp((KEEP - most) / (TOP - KEEP) / 1.35)) : most;
    now = max(now, min(before, most));
    return mix(c * now / most, vec3(now), clamp((most - 1.0) * 0.4, 0.0, 1.0) * 0.5);
}

// The light in the middle of the air before a face, so that what is behind a wall does not count, and as the last number how much of the map is to be seen there. It ends 38 blocks away, 22 upwards and downwards: two more are left for the points round a place that are asked too.
vec4 lightAt(vec3 here, vec3 looks) {
    mat3 turn = mat3(toLamps);
    vec3 off = abs(turn * here) / max(lampsReach, 0.01);
    float there = lampsThere * (1.0 - smoothstep(32.0, 38.0, max(off.x, off.z))) * (1.0 - smoothstep(17.0, 22.0, off.y));
    return there <= 0.0 ? vec4(0.0, 1.0, 0.0, 0.0) : vec4(textureLod(lamps, ((toLamps * vec4(here, 1.0)).xyz + 0.5 * turn * looks) / LAMPS, 0.0).rgb, there);
}

// How much of the sky a place on land sees: in houses and caves the game has made it as dark as it is to be. Under a ship that is not known, and her belly has light from below.
float openAt(vec4 light) {
    return onLand ? mix(1.0, smoothstep(0.25, 0.75, light.g), light.a) : 1.0;
}

// `c` as the game has painted it, `seen` with the light of the hour. `looks`: where the face looks, in the camera's space; `paint`: how bright the game paints such a side.
vec3 inLamps(vec3 c, vec3 seen, vec4 light, vec3 here, vec3 looks, float paint, bool turns) {
    mat3 turn = mat3(toLamps);
    vec3 at_ = (toLamps * vec4(here, 1.0)).xyz, n = turn * looks;
    float l = light.r, most = max(c.r, max(c.g, c.b));
    float there = light.a * smoothstep(0.02, 0.15, l) * (1.0 - 0.9 * light.g * light.g * daylight);
    if (there <= 0.0) {
        return seen;
    }
    float pool = l * l * l;
    pool *= pool * pool;
    // How pale a thing is itself, whatever light it has now. White stays white and is bright as it is; grey stone and iron take half of the lamp's colour, and beside it nearly all.
    // Wood, brass and cloth take all of it, gold half. What is blue shines cool: crystals would turn grey.
    float pale = smoothstep(0.45, 0.95, most / max(paint * smoothstep(-0.1, 0.9, l), 0.2));
    float wears = mix(mix(mix(0.55, 0.95, smoothstep(0.6, 0.85, l)), 0.2, pale), 1.0, smoothstep(0.18, 0.5, fullness(c))) * (1.0 - 0.5 * golden(c));
    wears *= 1.0 - smoothstep(0.25, 0.5, (c.b - c.r) / max(most, 0.001));
    float white = pale * (1.0 - wears);
    float faces = 0.0;
    if (turns) {
        // Where it gets brighter there is the lamp.
        vec2 e = vec2(1.0, -1.0) * 0.7;
        vec3 p = at_ + 0.5 * n;
        vec3 to = e.xyy * textureLod(lamps, (p + e.xyy) / LAMPS, 0.0).r + e.yyx * textureLod(lamps, (p + e.yyx) / LAMPS, 0.0).r
            + e.yxy * textureLod(lamps, (p + e.yxy) / LAMPS, 0.0).r + e.xxx * textureLod(lamps, (p + e.xxx) / LAMPS, 0.0).r;
        faces = dot(to, n) / max(length(to), 0.0001) * min(length(to) * 2.1, 1.0);
    }
    float even = pow(paint, -0.8 * smoothstep(0.6, 0.95, l) * (1.0 - 0.4 * white));   // beside a lamp a wall is no darker than a floor
    vec3 by = mix(mix(vec3(1.0), CORNER, wears * smoothstep(0.05, 0.4, l)), vec3(1.0), smoothstep(0.55, 0.95, l)) * even * (1.0 + 3.6 * (1.0 - 0.55 * white) * pool * (1.0 + 0.35 * (1.0 - 0.6 * white) * faces) * mix(vec3(1.0), AMBER, wears));
    // The game's table of light has made everything warm already, as wood and brass want it. White gives back half of that, so that it stays white in the last corner.
    float missing = 0.52 * (1.0 - min(l / (4.0 - 3.0 * l) * 1.5, 1.0)) * (1.0 - wears) * pale;
    by *= vec3(1.0, 1.0 + 0.23 * missing, 1.0 + 0.45 * missing);
    by *= 1.0 - 0.22 * pale * (1.0 - smoothstep(0.2, 0.75, l));   // on white the light falls off over the room, or it looks flat
    vec3 lit = bent(seen * by, max(seen.r, max(seen.g, seen.b)));
    // Flames and lamp glass, in a block that gives light itself: from orange to a warm yellow, brighter than any paint.
    vec3 own = c / paint;
    float burns = smoothstep(0.55, 0.8, most / paint) * smoothstep(0.35, 0.6, fullness(c));
    if (burns > 0.0) {
        burns *= smoothstep(0.12, 0.35, textureLod(lamps, (at_ - 0.3 * n) / LAMPS, 0.0).b);
        lit = mix(lit, pow(min(own, 1.0), vec3(0.45, 0.6, 1.0)), burns);
    }
    return mix(seen, lit, there);
}
