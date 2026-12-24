// Whether the sun, at night the moon, reaches a surface, or a block of one ship stands in its way. Drawn once for each ship; what it does not shade stays.
// Red: 1 if it does. Green: how far off that block is, the root of its share of FAR. Blue: 0 where a roof is overhead and the watcher is indoors.
uniform sampler2D depths;
uniform usampler3D cells;    // 2 x 4 x 4 half blocks in each number
uniform usampler3D coarse;   // whether 8 x 8 x 8 half blocks hold anything
uniform vec2 pixel;          // of the game's picture
uniform vec4 lens;
uniform mat4 toCells;        // from the camera's space into the half blocks of the ship
uniform vec3 sunWay;         // seen from the camera
uniform vec3 upWay;
uniform float indoors;       // whether the watcher stands in a room of this ship, from 0 to 1
uniform vec3 size;           // of the ship's map, in half blocks

in vec2 at;
out vec4 colour;

const int STEPS = 64;
const float FAR = 64.0;        // blocks; as in edges.fsh
// On a block, what is nearer than NEAR half blocks and has nothing solid a block behind its front is a plate beside its like. A map of half blocks draws teeth there, so its shadow fades, and the contact lines do the work.
const float NEAR = 5.0;
const float NONE = 3.4;

vec3 place(vec2 there) {
    float far = lens.w / (textureLod(depths, there, 0.0).r * 2.0 - 1.0 + lens.z);
    return vec3((there * 2.0 - 1.0) * lens.xy, -1.0) * far;
}

// Half the size of the picture: a point lies on the corner between four of its pixels, and rounding must not choose anew for each row.
vec2 mid() {
    return (floor(at / pixel + 0.25) + 0.5) * pixel;
}

// As in last.fsh: the side whose depths go on evenly is the one that belongs to this face.
vec3 along(vec3 here, vec2 by) {
    vec2 at_ = mid();
    float z = textureLod(depths, at_, 0.0).r;
    float ahead = abs(2.0 * textureLod(depths, at_ + by, 0.0).r - textureLod(depths, at_ + 2.0 * by, 0.0).r - z);
    float behind = abs(2.0 * textureLod(depths, at_ - by, 0.0).r - textureLod(depths, at_ - 2.0 * by, 0.0).r - z);
    vec3 on = place(at_ + by) - here, back = here - place(at_ - by), even = (on + back) * 0.5, bend = on - back;
    return dot(bend, bend) < 0.01 * dot(even, even) || max(ahead, behind) < 2e-7 ? even : ahead < behind ? on : back;
}

// The one ray for the sun, windows and lamps: whether nothing solid stands between `o` and `reach` half blocks along `d`, which is one long.
// What is met within `own` half blocks counts as the surface it starts from; `met` is how far it got.
bool reaches(vec3 o, vec3 d, float own, float reach, out float met) {
    d = mix(d, vec3(1e-4), lessThan(abs(d), vec3(1e-4)));   // never quite along an axis
    vec3 inv = 1.0 / d;
    vec3 a = -o * inv, b = (size - o) * inv, low = min(a, b), high = max(a, b);
    float t = max(max(low.x, max(low.y, low.z)), 0.0), end = min(reach, min(high.x, min(high.y, high.z)));
    vec3 ahead = step(0.0, d);
    for (int i = 0; i < STEPS && t < end; i++) {
        vec3 p = o + d * min(t + 0.001, end);
        ivec3 c = clamp(ivec3(floor(p)), ivec3(0), ivec3(size) - 1);   // rounding may put it on the border, and nothing may be read beyond
        vec3 box = vec3(1.0);
        if (texelFetch(coarse, c >> 3, 0).r == 0u) {
            box = vec3(8.0);
        } else {
            uint bits = texelFetch(cells, ivec3(c.x >> 1, c.y >> 2, c.z >> 2), 0).r;
            if (bits == 0u) {
                box = vec3(2.0, 4.0, 4.0);
            } else if ((bits >> uint((c.x & 1) + 2 * (c.y & 3) + 8 * (c.z & 3)) & 1u) != 0u && t >= own) {
                met = t;
                return false;
            }
        }
        vec3 to = ((floor(p / box) + ahead) * box - o) * inv;
        t = max(min(to.x, min(to.y, to.z)), t + 0.001);
    }
    met = 1e6;
    return true;
}

void main() {
    if (textureLod(depths, mid(), 0.0).r == 1.0) {
        discard;
    }
    vec3 here = place(mid()), d = normalize(mat3(toCells) * sunWay), o = (toCells * vec4(here, 1.0)).xyz;
    float met, roofed = 1.0;
    if (indoors > 0.0 && all(greaterThan(o, vec3(0.0))) && all(lessThan(o, size)) && !reaches(o, normalize(mat3(toCells) * upWay), 2.0, 1e6, met)) {
        roofed = 1.0 - indoors;
    }
    colour = vec4(1.0, 1.0, roofed, 1.0);
    // Most of the picture has nothing to do with this ship: whoever does not even see her box towards the light is done.
    vec3 slow = 1.0 / mix(d, vec3(1e-4), lessThan(abs(d), vec3(1e-4))), a = (-2.0 - o) * slow, b = (size + 2.0 - o) * slow, near = min(a, b), far = max(a, b);
    if (min(far.x, min(far.y, far.z)) < max(max(near.x, max(near.y, near.z)), 0.0)) {
        return;
    }
    vec2 by = clamp(ceil(here.z * 4e-7 / (pixel.y * lens.y * lens.w)), 1.0, 4.0) * pixel;   // as in last.fsh
    vec3 face = cross(along(here, vec2(by.x, 0.0)), along(here, vec2(0.0, by.y)));
    // Aboard, most faces lie along the ship's own axes. Taken exactly so, the coarse depths make no waves on them.
    vec3 out_ = normalize(mat3(toCells) * face), square = step(0.96, abs(out_));
    bool straight = square.x + square.y + square.z > 0.5;
    if (straight) {
        out_ = square * sign(out_);
        vec3 plane = floor(o * 4.0 + 0.5) / 4.0;
        o = mix(o, plane, square * step(abs(o - plane), vec3(0.08)));
    }
    // Blocks end on the borders of half blocks. A drawn part may end anywhere in one that counts as solid as a whole, and must not shade itself.
    bool drawn = !straight || any(greaterThan(square * abs(fract(o + 0.5) - 0.5), vec3(0.02)));
    float turned = dot(out_, d);
    // Light that only brushes a face makes no shadow to see. Where the face is known exactly, a low sun may still draw long ones.
    vec2 brushes = straight ? vec2(0.05, 0.13) : vec2(0.087, 0.3);
    if (turned <= brushes.x) {
        return;
    }
    o += out_ * (drawn ? 1.2 : mix(1.0, 0.2, smoothstep(0.1, 0.4, turned)));   // the lower the sun, the farther off the face it starts
    if (reaches(o, d, drawn ? 4.0 : 2.0 * (1.0 - smoothstep(0.4, 0.6, turned)), 1e6, met)) {
        colour.b = 1.0;   // light that falls in through a window is that of the sun
        return;
    }
    float behind, counts = smoothstep(brushes.x, brushes.y, turned);
    if (!drawn && met < NEAR && reaches(o, d, met + 2.0, 1e6, behind)) {
        counts *= smoothstep(NONE, NEAR, met);
    }
    colour.rg = vec2(1.0 - counts, sqrt(min(met / length(toCells[0].xyz) / FAR, 1.0)));
}
