// A piece is there or not, pixel by pixel. Only old steam is clear, each puff evenly, and it is drawn last, the farthest first.
uniform sampler2D shapes;           // red: the light of each pixel, 0 outside; green: when it goes, 0 first
uniform sampler2D depths;           // of the world behind
uniform vec2 lens;                  // turns a depth into blocks
uniform bool soft;                  // it loses pixels where it touches a wall
uniform vec4 fog;                   // colour, and where it ends
uniform float fogBegins;
in vec2 at;
in vec3 colour;
in float away;
flat in float gone;
flat in float thick;
flat in float shines;
flat in float even;                // how little one sees of the light and dark in it
in vec3 splinter;                  // a splinter: which way it points, and how wide it looks just now, above 0. A band: how old it is here, whether it breaks, and -1. 0 for all else
flat in float dense;               // 1 where nothing shows through
out vec4 painted;

float blocks(float depth) { return lens.y / (depth * 2.0 - 1.0 + lens.x); }

uint mixed(uint x) { x ^= x >> 16; x *= 0x7feb352dU; x ^= x >> 15; x *= 0x846ca68bU; x ^= x >> 16; return x; }
float some(float cell) { return float(mixed(uint(int(cell))) >> 8) / 16777216.0; }     // as in pieces.vsh

// A band of light, in cells of whole pixels: five rows on each side of the middle, eight to a block along the way. It is brightest where it is new.
// Later it goes cell by cell, or breaks: then a whole length of it flares up and is gone, and a splinter flies on from there.
void band() {
    float row = floor(abs(at.x) * 5.0), cell = floor(at.y * 8.0), old = splinter.x;
    bool breaks = splinter.y > 0.5;
    float left = breaks ? 0.25 + 0.65 * some(floor(at.y * 2.5)) - old : 0.55 + 0.45 * some(cell) - old;
    float flares = breaks ? 1.0 - smoothstep(0.0, 0.07, left) : 0.0, fresh = exp(-old * 9.0);
    float wide = 4.2 + 0.8 * fresh - 1.6 * some(cell + 7.0) + 1.5 * flares;
    if (row >= max(1.0, wide) || left < 0.0) discard;
    bool core = row < 1.0 + fresh + flares, rim = row + 1.0 >= wide && !core;
    vec3 light = core ? vec3(1.0, 0.99, 0.95) : rim ? vec3(0.24, 0.64, 0.86) : vec3(0.50, 0.90, 1.0);
    // Pearl is for what is new or breaks: our own shader takes older pale light for a wall and makes it grey, but leaves cyan alone and gives it a halo.
    float pearl = max(fresh, flares);
    float clear = core ? 0.88 + 0.12 * pearl : (rim ? 0.55 : 0.62 - 0.09 * row) * (0.75 + 0.25 * max(fresh, flares));
    if (splinter.y > 1.5) {            // its edge is dust, so only the core is drawn here, and that has gaps too
        if (some(cell * 5.0 + row * 1009.0) < (core ? 0.10 + 0.35 * old : 0.45) || row > 1.0 + 1.5 * fresh + 2.0 * flares) discard;
        light = core ? mix(vec3(0.42, 0.90, 1.0), vec3(1.0, 0.99, 0.95), smoothstep(0.1, 0.5, pearl)) : vec3(0.40, 0.84, 1.0);
    }
    painted = vec4(mix(light, fog.rgb, smoothstep(fogBegins, fog.a, away)), floor(clear * 12.0 + 0.5) / 12.0);
}

void main() {
    if (splinter.z < -1.5) { painted = vec4(mix(colour, fog.rgb, smoothstep(fogBegins, fog.a, away)), 0.0); return; }     // a grain of dust is all light
    if (splinter.z < 0.0) { band(); return; }
    vec2 pixel = texture(shapes, at).rg;
    if (splinter.z > 0.0) {            // a long shard with an edge down the middle, in whole pixels
        vec2 on = (floor(at * 8.0) + 0.5) / 8.0;
        on = vec2(on.x * splinter.x + on.y * splinter.y, on.y * splinter.x - on.x * splinter.y);
        pixel = abs(on.x) / splinter.z + abs(on.y) > 1.0 ? vec2(0.0) : vec2(on.x > 0.0 ? 1.0 : 0.7, 1.0);
    }
    if (pixel.r == 0.0) discard;
    float left = 1.0 - gone;
    if (soft) left = min(left, 0.1 + 1.5 * (blocks(texelFetch(depths, ivec2(gl_FragCoord.xy), 0).r) - blocks(gl_FragCoord.z)) / thick);
    if (pixel.g < 1.0 - left) discard;
    vec3 seen = colour * mix(pixel.r, 1.0, max(even, 0.15 * shines));
    // The alpha is for our own shader, which does not read it yet: this is an effect, and the lower it is, the more it shines.
    painted = vec4(mix(seen, fog.rgb, smoothstep(fogBegins, fog.a, away)), dense < 1.0 ? dense : 200.0 / 255.0 * (1.0 - shines));
}
