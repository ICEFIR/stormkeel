// The last step over the finished world, before hand and menus: light of the hour, and a glow round what shines.
// Before it stands `const bool full`: there is one program for each setting, or the small one would carry the large one with it.
uniform sampler2D picture;
uniform sampler2D depths;
uniform sampler2D near;   // what shines, blurred a little and a lot
uniform sampler2D wide;
uniform sampler2D reached; // 1 where the sun or the moon reaches a surface, 0 in the shadow of blocks
uniform vec2 pixel;
uniform vec4 lens;        // half the width and height one block away, and the two numbers that turn a depth into blocks
uniform vec3 sunWay;      // seen from the camera; at night it is the moon's
uniform vec3 eastWay;     // the same for east
uniform float low;        // 1 with the sun at the horizon, 0 high in the sky
uniform float night;
uniform float open;       // how much of the sky the watcher's place sees
uniform float glow;
uniform bool ownSky;    // whether our own sky stands behind the land, see dome.glsl

const float REACH = 0.4;     // blocks
const float CORNERS = 0.35;   // so much darker it is at most right where one plate meets the next

in vec2 at;
out vec4 colour;

vec3 place(vec2 there) {
    float far = lens.w / (textureLod(depths, there, 0.0).r * 2.0 - 1.0 + lens.z);
    return vec3((there * 2.0 - 1.0) * lens.xy, -1.0) * far;
}

// Along a face, right or upwards. Depths run evenly over an even face, so the side that goes on evenly is the one that belongs to it, also in the last point before an edge. Where both do, the middle of them calms the coarse depths.
vec3 along(vec3 here, vec2 by) {
    float z = textureLod(depths, at, 0.0).r;
    float ahead = abs(2.0 * textureLod(depths, at + by, 0.0).r - textureLod(depths, at + 2.0 * by, 0.0).r - z);
    float behind = abs(2.0 * textureLod(depths, at - by, 0.0).r - textureLod(depths, at - 2.0 * by, 0.0).r - z);
    vec3 on = place(at + by) - here, back = here - place(at - by), even = (on + back) * 0.5, bend = on - back;
    return dot(bend, bend) < 0.01 * dot(even, even) || max(ahead, behind) < 2e-7 ? even : ahead < behind ? on : back;
}

// Which way a surface looks. Depths get coarser with the square of the distance, so far away points farther apart are compared, always whole pixels: between them place and depth do not belong together.
vec3 side(vec3 here, vec3 c, out float plant) {
    vec2 by = clamp(ceil(here.z * 4e-7 / (pixel.y * lens.y * lens.w)), 1.0, 4.0) * pixel;
    mat3 world = mat3(eastWay, upWay, cross(eastWay, upWay));
    vec3 looks = normalize(cross(along(here, vec2(by.x, 0.0)), along(here, vec2(0.0, by.y)))) * world;
    // Grass and flowers are two upright pictures across the block. No sun is on one and off the other: they are lit like the ground they stand on.
    vec3 lies = abs(looks);
    plant = (1.0 - smoothstep(0.15, 0.3, lies.y)) * (1.0 - smoothstep(0.12, 0.25, abs(lies.x - lies.z)));
    // Hulls have such faces too. By day a plant is only what is green, or brighter than the game ever paints a wall that stands like this: it takes 0.3 off, and nothing off petals.
    float leaf = clamp((c.g - max(c.r, c.b)) / max(c.g, 0.001) * 12.0 - 0.5, 0.0, 1.0), petal = smoothstep(0.8, 0.92, max(c.r, max(c.g, c.b)));
    plant *= 1.0 - max(1.0 - 2.0 * low, 0.0) * (1.0 - night) * (1.0 - leaf) * (1.0 - petal);
    looks = normalize(mix(looks, vec3(0.0, 1.0, 0.0), plant));
    // Far off a face leans towards the nearest axis of the world, as nearly all of them lie there: else a low sun shows the coarse depths as lines.
    return world * normalize(looks * mix(vec3(1.0), looks * looks, smoothstep(80.0, 250.0, -here.z)));
}

// How bright the game has painted a side, whatever the sun does: 1 above, 0.8 north and south, 0.6 east and west, 0.5 below.
float painted(vec3 looks) {
    vec3 n = vec3(dot(looks, eastWay), dot(looks, upWay), dot(looks, cross(eastWay, upWay)));
    return min(n.x * n.x * 0.6 + n.y * n.y * (3.0 + n.y) * 0.25 + n.z * n.z * 0.8, 1.0);
}

// How much stands up right beside a point, from 0 on an even face to 1 deep in a corner.
float corner(vec3 here, vec3 looks) {
    float points = 0.5 / (pixel.y * lens.y * -here.z) * REACH, sum = 0.0;   // so many points of the picture REACH is there
    float seen = smoothstep(1.5, 4.0, points);
    if (seen == 0.0) {
        return 0.0;
    }
    points = min(points, 40.0);
    for (int i = 0; i < 16; i++) {   // each at a distance of its own, and the farther the less: else every edge has a second one beside it
        float turn = float(i) * 2.399963, out_ = sqrt((float(i) + 0.5) / 16.0);
        vec3 way = place(at + vec2(cos(turn), sin(turn)) * pixel * points * out_) - here;
        float far = length(way);
        sum += max(dot(way, looks) / far - 0.12, 0.0) * (1.0 - smoothstep(REACH, 2.0 * REACH, far)) * (1.0 - out_);
    }
    return min(sum * 0.7, 1.0) * seen;
}

void main() {
    vec3 c = texture(picture, at).rgb;
    bool sky = textureLod(depths, at, 0.0).r == 1.0;
    vec3 here = sky ? vec3(0.0) : place(at);
    float faded = gone == 0.0 ? 0.0 : sky ? 1.0 : farGone(here);
    vec3 seen = c;
    vec3 faced = normalize(cross(dFdx(here), dFdy(here)) + vec3(0.0, 0.0, 1e-9));   // asked for here, as every point has to
    if (faded < 1.0) {
        vec3 looks = upWay;
        bool known = false;
        float lit = guessLit(c), square = 1.0, top = 0.0, side_ = 1.0, shut = 0.0;   // turned to the sun or moon, and to the sky, each from 0 to 1
        if (full && !sky && open > 0.0) {
            float sure = 1.0 - smoothstep(600.0, 900.0, -here.z);
            float plant;
            looks = side(here, c, plant);
            known = plant < 0.5;
            square = clamp(dot(looks, sunWay), 0.0, 1.0);
            lit = mix(lit, smoothstep(-0.2, 0.8, dot(looks, sunWay)), sure);
            top = smoothstep(0.2, 0.9, dot(looks, upWay)) * sure;
            side_ = mix(1.0, painted(looks), sure * (1.0 - plant));
            shut = plant > 0.0 ? 0.0 : corner(here, looks);
        }
        vec4 falls = texture(reached, at);
        if (!known) {
            looks = sky ? upWay : faced;
        }
        vec4 light = sky ? vec4(0.0, 1.0, 0.0, 0.0) : lightAt(here, looks);
        float under = open * falls.b * openAt(light);   // under a roof the game has made it as dark as it is to be
        seen = inLight(c, lit, falls.r, low, night, under, shines(c), top, side_, square);
        seen *= 1.0 - CORNERS * shut * open * (1.0 - shines(c));
        if (light.a > 0.0) {
            seen = inLamps(c, seen, light, here, looks, clamp(painted(looks), 0.5, 1.0), full);
        }
    }
    if (faded > 0.0) {
        // The sky is painted already, and land that fades into it has to fade into this one. What sun and stars have added there stays.
        vec3 view = normalize(vec3((at * 2.0 - 1.0) * lens.xy, -1.0)) * mat3(eastWay, upWay, cross(eastWay, upWay));
        seen = mix(seen, sky ? c : ownSky ? skyNow(view) : around, faded);
    }
    // Dark things take on little of it, so a black crust beside lava stays black. What shines is bright already and keeps its drawing.
    float takes = mix(0.25, 1.0, smoothstep(0.1, 0.8, max(c.r, max(c.g, c.b)))) * (1.0 - 0.7 * shines(c));
    vec3 light = min((texture(near, at).rgb * 0.7 + texture(wide, at).rgb * 0.6) * glow * takes, 1.0);
    colour = vec4(1.0 - (1.0 - seen) * (1.0 - light), 1.0);
}
