#version 330 core
in vec3 at;
flat in int inside;
flat in vec3 h, eye, colour, light, cold;
flat in vec4 look;      // how dense it is inside, its edge by day, and by night; 1 if a hit runs along the ship in waves
flat in vec4 l;         // waking 0 to 1, strength, brightness, breaking 0 to 1 (below 0: whole)
flat in vec4 a, b;      // the last two hits: where, and age 0 to 1
uniform float day;
out vec4 painted;

float dense, pale;
vec3 tint;

float hill(float x) { return exp(-x * x); }

// One soft ring that runs out from the hit.
void ring(vec4 hit, vec3 p, float far) {
    if (hit.w >= 1.0) return;
    float q = distance(p, hit.xyz), r = far * (0.05 + 0.30 * pow(hit.w, 0.8)), wide = far * (0.018 + 0.028 * hit.w), k = pow(1.0 - hit.w, 1.3);
    dense += (1.0 - dense) * k * (0.72 * hill((q - r) / wide) + 0.26 * hill(q / (0.9 * r)) * (1.0 - smoothstep(0.6 * r, 1.05 * r, q)));
    pale += k * 1.1 * hill((q - r - 0.15 * wide) / (0.75 * wide));
}

// The crest of a wave that comes from the hit: sharp in front, with a long soft trail.
float crest(float q, float wide) {
    float d = q / wide;
    return d > 0.0 ? hill(d / 0.55) : 0.62 * exp(d / 1.5) + 0.38 * hill(d);
}

// Two tall arcs of light that run along the ship from the hit, the second one weaker.
void waves(vec4 hit, vec3 p, float far) {
    if (hit.w >= 1.0) return;
    vec3 way = p - hit.xyz;
    float along = h.z > h.x ? way.z : way.x, aside = h.z > h.x ? length(way.xy) : length(way.yz);
    float q = length(vec2(along, 0.62 * aside)), front = 1.25 * far * (1.04 - pow(1.0 - hit.w, 1.6)), wide = 0.042 * far * (1.0 + 1.1 * hit.w);
    float left = pow(1.0 - hit.w, 0.95), wraps = hill(aside / (1.05 * (h.x + h.y + h.z - far)));
    float first = crest(q - front, wide) * wraps, second = crest(q - front + 0.27 * far, 0.8 * wide) * wraps * smoothstep(0.10, 0.25, hit.w);
    float flash = hill(length(way) / (0.075 * far)) * (1.0 - smoothstep(0.0, 0.35, hit.w));
    dense += (1.0 - dense) * min(1.0, left * (0.86 * first + 0.46 * second) + 0.8 * flash);
    pale += left * (hill((q - front) / (0.42 * wide)) * wraps + 0.25 * second) + flash;
}

void struck(vec4 hit, vec3 p, float far) {
    if (look.w > 0.5) waves(hit, p, far); else ring(hit, p, far);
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
    struck(b, p, far);
    if (l.w < 0.0) {
        struck(a, p, far);
    } else {
        float q = distance(p, a.xyz), r = far * 2.3 * pow(l.w, 0.8);
        dense = dense * smoothstep(r - 0.25 * far, r + 0.12 * far, q) + 0.16 * hill((q - r) / (0.07 * far)) * pow(1.0 - l.w, 1.3);
        tint = mix(colour, cold, min(1.0, 0.25 + l.w));
    }
}

void main() {
    if (gl_FrontFacing == (inside == 1)) discard; // each place of it is seen once: the near side from outside, the far one from inside
    tint = colour;
    oval();
    painted = vec4(mix(tint, light, 0.85 * clamp(pale, 0.0, 1.0)), clamp(dense, 0.0, 1.0));
}
