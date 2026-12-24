#version 330 core
in vec2 at;
flat in int wall;
flat in float back, faces;
flat in vec3 s, colour, pale, l;
flat in vec4 a, b, c;
uniform float day;
out vec4 painted;

const int RUNE[11] = int[11](511, 511, 16, 124, 68, 84, 68, 124, 16, 511, 511); // a square between two hammer heads, nine places each, the same from all sides

float hill(float x) { return exp(-x * x); }

// How far inside its outline.
float inside() {
    vec2 corners[6] = vec2[6](a.xy, a.zw, b.xy, b.zw, c.xy, c.zw);
    float least = 1e9;
    for (int i = 0; i < 6; i++) {
        vec2 from = corners[i], way = corners[(i + 1) % 6] - from;
        float size = length(way);
        if (size > 1e-4) least = min(least, (way.x * (at.y - from.y) - way.y * (at.x - from.x)) / size);
    }
    return least;
}

// A fine soft line at the edge that melts inwards, a clear middle, and light that flows in and a rune that stands in it when it is hit.
void main() {
    if (!gl_FrontFacing) discard;
    float lit = l.x, near = l.y, bright = mix(0.85, 1.0, day), dense, glow;
    if (wall == 1) {
        dense = (0.40 + 0.4 * lit) * bright;
        glow = 0.35;
    } else {
        vec2 p = vec2(at.x * back, at.y);
        float inn = inside(), wide = max(0.85 * s.x, 0.7 * fwidth(inn)), line = hill((inn - 0.9 * s.x) / wide) * 0.85 * s.x / wide;
        float melt = exp(-max(inn, 0.0) / (6.0 * s.x)), flow = exp(-pow(dot(p, p) / (576.0 * s.y * s.y), 2.0));
        ivec2 i = ivec2(floor(vec2(p.x, -p.y) / (2.1 * s.y) + vec2(4.5, 5.5)));
        float rune = i.x >= 0 && i.x < 9 && i.y >= 0 && i.y < 11 && (RUNE[i.y] >> i.x & 1) == 1 ? 1.0 : 0.0;
        dense = (0.29 * line + 0.17 * melt + 0.060) * bright
            + line * (0.50 * lit + 0.22 * near) + lit * (0.20 * melt + 0.24 * flow + 0.06) + 0.05 * near * melt + rune * 0.88 * lit;
        glow = clamp(line * (0.42 + 0.48 * lit) + rune * 0.90 * lit, 0.0, 1.0);
    }
    // Those beyond the ship show their backs and stand back.
    float shown = mix(0.17, 0.74 + 0.26 * min(1.0, 2.0 * near), smoothstep(-0.05, 0.05, faces));
    painted = vec4(mix(colour, pale, glow), clamp(dense * mix(shown, 1.0, lit) * l.z, 0.0, 1.0));
}
