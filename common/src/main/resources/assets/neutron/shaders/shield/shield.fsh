#version 330 core
in vec3 at;
flat in int inside;
flat in vec3 h, eye, colour, light, cold;
flat in vec4 look;      // how dense it is inside, its edge by day, and by night; how much light a wave leaves behind it
flat in vec4 l;         // waking 0 to 1, strength, brightness, breaking 0 to 1 (below 0: whole)
flat in vec4 a, b, c, d; // hits, the newest first: where, and how heavy and old, see wave.glsl
uniform float day;
out vec4 painted;

float dense, pale;
vec3 tint;

// A hit runs over it as a wave. `left` is how much of its light is seen.
void struck(vec4 hit, vec3 p, float left) {
    if (hit.w < 0.0) return;
    vec2 seen = left * wave(hit, distance(p, hit.xyz), look.w);
    dense += (1.0 - dense) * seen.x;
    pale += seen.y;
}

// Light gathers at its edge. It wakes from end to end, and as it breaks it is gone first where it was hit.
void oval() {
    float far = max(h.x, max(h.y, h.z));
    vec3 n = normalize(at / h), p = n * h;
    float m = abs(dot(normalize(n / h), normalize(p - eye))), rim = smoothstep(0.0, 0.10, m) * hill(m / 0.30);
    dense = (look.x + mix(look.z, look.y, day) * rim) * mix(0.5, 1.0, l.y) * l.z;
    pale = mix(0.25, 0.55, day) * rim;
    if (l.x < 1.0) {
        float along = 0.5 + 0.5 * (h.z > h.x ? n.z : n.x), front = 1.2 * l.x;
        dense = dense * (1.0 - smoothstep(front - 0.10, front + 0.02, along)) + 0.20 * hill((along - front) / 0.055) * (0.55 + 0.65 * rim) * (1.0 - l.x * l.x);
    }
    struck(d, p, 1.0); struck(c, p, 1.0); struck(b, p, 1.0);
    if (l.w < 0.0) {
        struck(a, p, 1.0);
    } else {
        float q = distance(p, a.xyz), r = far * 2.3 * pow(l.w, 0.8);
        dense = dense * smoothstep(r - 0.25 * far, r + 0.12 * far, q) + 0.16 * hill((q - r) / (0.07 * far)) * pow(1.0 - l.w, 1.3);
        tint = mix(colour, cold, min(1.0, 0.25 + l.w));
        struck(a, p, 1.0 - smoothstep(0.7, 1.0, l.w)); // the blow that broke it still runs on, as heavy as it was
    }
}

void main() {
    if (gl_FrontFacing == (inside == 1)) discard; // each place of it is seen once: the near side from outside, the far one from inside
    tint = colour;
    oval();
    painted = vec4(mix(tint, light, 0.85 * clamp(pale, 0.0, 1.0)), clamp(dense, 0.0, 1.0));
}
