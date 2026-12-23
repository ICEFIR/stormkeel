#version 330 core
in vec2 at;
flat in int wall;
flat in float back, faces;
flat in vec3 s, colour, pale, l;
uniform float day;
out vec4 painted;

const float CUT = 7.0;
const int RUNE[10] = int[10](65, 99, 54, 28, 20, 20, 28, 54, 99, 65); // seven places each, the same from both sides

float hill(float x) { return exp(-x * x); }

// A fine soft line at the edge that melts inwards, a clear middle with a rune, and light that flows in when it is hit.
void main() {
    if (!gl_FrontFacing) discard;
    float lit = l.x, near = l.y, bright = mix(0.85, 1.0, day), dense, glow;
    vec2 p = vec2(at.x * back, at.y), q = abs(at);
    if (wall == 1) {
        dense = (0.40 + 0.4 * lit) * bright;
        glow = 0.35;
    } else {
        float inn = min(min(s.x - q.x, s.y - q.y), (s.x + s.y - CUT * s.z - q.x - q.y) * 0.70710678);
        float wide = max(0.85 * s.z, 0.7 * fwidth(inn)), line = hill((inn - 0.9 * s.z) / wide) * 0.85 * s.z / wide;
        float melt = exp(-max(inn, 0.0) / (6.0 * s.z)), flow = exp(-pow(dot(p, p) / (576.0 * s.z * s.z), 2.0));
        ivec2 i = ivec2(floor(vec2(p.x, -p.y) / (2.3 * s.z) + vec2(3.5, 5.0)));
        float rune = i.x >= 0 && i.x < 7 && i.y >= 0 && i.y < 10 && (RUNE[i.y] >> i.x & 1) == 1 ? 1.0 : 0.0;
        dense = (0.24 * line + 0.17 * melt + 0.060 + mix(0.26, 0.36, day) * rune) * bright
            + line * (0.50 * lit + 0.22 * near) + lit * (0.20 * melt + 0.24 * flow + 0.06) + 0.05 * near * melt + rune * (0.62 * lit + 0.10 * near);
        glow = clamp(line * (0.35 + 0.55 * lit) + rune * (0.15 + 0.75 * lit), 0.0, 1.0);
    }
    // Those beyond the ship show their backs and stand back.
    float shown = mix(0.17, 0.74 + 0.26 * min(1.0, 2.0 * near), smoothstep(-0.05, 0.05, faces));
    painted = vec4(mix(colour, pale, glow), clamp(dense * mix(shown, 1.0, lit) * l.z, 0.0, 1.0));
}
