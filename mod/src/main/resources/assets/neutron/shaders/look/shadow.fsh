// Whether the sun, at night the moon, reaches a surface, or a block of one ship stands in its way. Drawn once for each ship; what it does not shade stays.
uniform sampler2D depths;
uniform usampler3D cells;    // 2 x 4 x 4 half blocks in each number
uniform usampler3D coarse;   // whether 8 x 8 x 8 half blocks hold anything
uniform vec2 pixel;          // of the game's picture
uniform vec4 lens;
uniform mat4 toCells;        // from the camera's space into the half blocks of the ship
uniform vec3 sunWay;         // seen from the camera
uniform vec3 size;           // of the ship's map, in half blocks

in vec2 at;
out vec4 colour;

const int STEPS = 64;

vec3 place(vec2 there) {
    float far = lens.w / (textureLod(depths, there, 0.0).r * 2.0 - 1.0 + lens.z);
    return vec3((there * 2.0 - 1.0) * lens.xy, -1.0) * far;
}

// Half the size of the picture: a point lies on the corner between four of its pixels, and rounding must not choose anew for each row.
vec2 mid() {
    return (floor(at / pixel + 0.25) + 0.5) * pixel;
}

vec3 along(vec3 here, vec2 by) {
    vec3 on = place(mid() + by) - here, back = here - place(mid() - by);
    return dot(on, on) < dot(back, back) ? on : back;
}

// The one ray for the sun, windows and lamps: whether nothing solid stands between `o` and `reach` half blocks along `d`, which is one long.
bool reaches(vec3 o, vec3 d, float reach) {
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
            } else if ((bits >> uint((c.x & 1) + 2 * (c.y & 3) + 8 * (c.z & 3)) & 1u) != 0u) {
                return false;
            }
        }
        vec3 to = ((floor(p / box) + ahead) * box - o) * inv;
        t = max(min(to.x, min(to.y, to.z)), t + 0.001);
    }
    return true;
}

void main() {
    if (textureLod(depths, mid(), 0.0).r == 1.0) {
        discard;
    }
    vec3 here = place(mid()), d = normalize(mat3(toCells) * sunWay), o = (toCells * vec4(here, 1.0)).xyz;
    // Most of the picture has nothing to do with this ship: whoever does not even see her box towards the light is done.
    vec3 slow = 1.0 / mix(d, vec3(1e-4), lessThan(abs(d), vec3(1e-4))), a = (-2.0 - o) * slow, b = (size + 2.0 - o) * slow, near = min(a, b), far = max(a, b);
    if (min(far.x, min(far.y, far.z)) < max(max(near.x, max(near.y, near.z)), 0.0)) {
        discard;
    }
    vec2 by = (1.0 + smoothstep(60.0, 250.0, -here.z)) * pixel;
    vec3 face = cross(along(here, vec2(by.x, 0.0)), along(here, vec2(0.0, by.y)));
    // Aboard, most faces lie along the ship's own axes. Taken exactly so, the coarse depths make no waves on them.
    vec3 out_ = normalize(mat3(toCells) * face), square = step(0.96, abs(out_));
    bool straight = square.x + square.y + square.z > 0.5;
    if (straight) {
        out_ = square * sign(out_);
    }
    float turned = dot(out_, d);
    // Light that only brushes a face makes no shadow to see. Where the face is known exactly, a low sun may still draw long ones.
    vec2 brushes = straight ? vec2(0.05, 0.13) : vec2(0.087, 0.3);
    if (turned <= brushes.x) {
        discard;
    }
    if (straight) {
        vec3 plane = floor(o * 4.0 + 0.5) / 4.0;
        o = mix(o, plane, square * step(abs(o - plane), vec3(0.08)));
    }
    // Blocks end on the borders of half blocks. A drawn part may end anywhere in one that counts as solid as a whole, and must not shade itself.
    bool drawn = !straight || any(greaterThan(square * abs(fract(o + 0.5) - 0.5), vec3(0.02)));
    o += out_ * (drawn ? 1.2 : mix(1.0, 0.2, smoothstep(0.1, 0.4, turned)));   // the lower the sun, the farther off the face it starts
    if (reaches(o, d, 1e6)) {
        discard;
    }
    colour = vec4(vec3(1.0 - smoothstep(brushes.x, brushes.y, turned)), 1.0);
}
