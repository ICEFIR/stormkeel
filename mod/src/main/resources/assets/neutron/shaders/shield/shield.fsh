in vec3 at;
flat in int face, inside;
flat in vec3 h, eye, colour, light, cold;
flat in vec4 look;      // how dense it is inside, and its edge by day; 1 if a hit shows a sign; its edge by night
flat in vec4 l;         // waking 0 to 1, strength, brightness, breaking 0 to 1 (below 0: whole)
flat in vec4 a, b;      // the last two hits: where (a sign: x is the face), and age 0 to 1
uniform float day;
uniform int faces;      // 0: an oval
uniform vec4 planes[MOST_FACES];
uniform vec4 signs[3 * MOST_FACES]; // for each face: middle and size, right and which, up and when it wakes
out vec4 painted;

float dense, pale;
vec3 tint;

float hill(float x) { return exp(-x * x); }

// One soft ring that runs out from the hit.
void ring(vec4 hit, vec3 p, float far) {
    if (hit.w >= 1.0) return;
    float q = distance(p, hit.xyz), r = far * (0.05 + 0.30 * pow(hit.w, 0.8)), wide = far * (0.018 + 0.028 * hit.w), k = pow(1.0 - hit.w, 1.3);
    dense += (1.0 - dense) * k * (0.72 * hill((q - r) / wide) + 0.26 * hill(q / (0.9 * r)) * smoothstep(1.05 * r, 0.6 * r, q));
    pale += k * 1.1 * hill((q - r - 0.15 * wide) / (0.75 * wide));
}

float stroke(int which, vec2 q) {
    float d = 9.0;
    for (int i = FROM[which]; i < FROM[which + 1]; i++) {
        vec2 from = STROKE[i].xy, w = STROKE[i].zw - from;
        d = min(d, length(q - from - clamp(dot(q - from, w) / dot(w, w), 0.0, 1.0) * w));
    }
    return d;
}

// One face glows, and one large sign stands in it and sinks.
void rune(vec4 hit, vec3 p) {
    if (hit.w >= 1.0 || int(hit.x + 0.5) != face) return;
    float t = hit.w;
    vec4 o = signs[3 * face], u = signs[3 * face + 1];
    vec2 q = vec2(dot(p - o.xyz, u.xyz), dot(p - o.xyz, signs[3 * face + 2].xyz)) / max(o.w, 0.01) + vec2(0.0, 0.25 * smoothstep(0.4, 1.0, t));
    float glow = min(1.0, 7.0 * t + 0.25) * pow(1.0 - t, 1.1), shown = clamp((t - 0.03) * 7.0, 0.0, 1.0) * (1.0 - smoothstep(0.45, 1.0, t));
    float d = max(0.0, stroke(int(u.w + 0.5), q) - 0.062), ink = hill(d / 0.05);
    dense += (1.0 - dense) * clamp(0.24 * glow + shown * (0.80 * ink + 0.18 * exp(-d / 0.16)), 0.0, 1.0);
    pale += 0.55 * shown * ink;
}

void hits(vec3 p, float far, bool alsoLast) {
    if (faces > 0 && look.z > 0.5) {
        rune(b, p);
        rune(a, p);
    } else {
        ring(b, p, far);
        if (alsoLast) ring(a, p, far);
    }
}

// Light gathers at its edge. It wakes from end to end, and as it breaks it is gone first where it was hit.
void oval() {
    float far = max(h.x, max(h.y, h.z));
    vec3 n = normalize(at / h), p = n * h;
    float m = abs(dot(normalize(n / h), normalize(p - eye))), rim = smoothstep(0.0, 0.10, m) * hill(m / 0.30);
    dense = (look.x + mix(look.w, look.y, day) * rim) * mix(0.5, 1.0, l.y) * l.z;
    pale = mix(0.25, 0.55, day) * rim;
    if (l.x < 1.0) {
        float along = 0.5 + 0.5 * (h.z > h.x ? n.z : n.x), front = 1.2 * l.x;
        dense = dense * smoothstep(front + 0.02, front - 0.10, along) + 0.20 * hill((along - front) / 0.055) * (0.55 + 0.65 * rim) * (1.0 - l.x * l.x);
    }
    hits(p, far, l.w < 0.0);
    if (l.w >= 0.0) {
        float q = distance(p, a.xyz), r = far * 2.3 * pow(l.w, 0.8);
        dense = dense * smoothstep(r - 0.25 * far, r + 0.12 * far, q) + 0.16 * hill((q - r) / (0.07 * far)) * pow(1.0 - l.w, 1.3);
        tint = mix(colour, cold, min(1.0, 0.25 + l.w));
    }
}

// A breath of light at its corners that is gone before the middle of each edge. It wakes and sinks face by face, slowly.
void stone() {
    float far = max(h.x, max(h.y, h.z)), edge = 1.0e9, next = 1.0e9; // to the nearest edge of this face, and to the one after it
    vec3 n = planes[face].xyz;
    for (int i = 0; i < faces; i++) {
        if (i == face) continue;
        float c = dot(planes[i].xyz, n), e = max(0.0, (planes[i].w - dot(planes[i].xyz, at)) / sqrt(max(1.0e-6, 1.0 - c * c)));
        if (e < edge) { next = edge; edge = e; } else next = min(next, e);
    }
    float line = (hill(edge / 0.75) + 0.28 * exp(-edge / 4.5)) * (0.08 + 0.92 * exp(-next / (0.11 * far)));
    float turn = 0.65 * signs[3 * face + 2].w;
    dense = (look.x + mix(look.w, look.y, day) * line) * mix(0.5, 1.0, l.y) * l.z;
    pale = 0.34 * hill(edge / 0.55) * line;
    if (l.x < 1.0) {
        float own = clamp((l.x - turn) / 0.35, 0.0, 1.0);
        dense = dense * smoothstep(0.2, 1.0, own) + 0.24 * sin(3.1416 * own) * (0.5 + 0.5 * exp(-edge / 6.0));
    }
    if (l.w >= 0.0) {
        float own = clamp((l.w - 0.65 + turn) / 0.35, 0.0, 1.0);
        dense = dense * (1.0 - own) + 0.20 * sin(3.1416 * sqrt(own)) * (0.5 + 0.5 * exp(-edge / 6.0));
        tint = mix(colour, cold, own);
        pale *= 1.0 - own;
    }
    hits(at, far, true);
}

void main() {
    if (gl_FrontFacing == (inside == 1)) discard; // each place of it is seen once: the near side from outside, the far one from inside
    tint = colour;
    if (faces > 0) stone(); else oval();
    painted = vec4(mix(tint, light, 0.85 * clamp(pale, 0.0, 1.0)), clamp(dense, 0.0, 1.0));
}
