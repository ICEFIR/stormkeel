// ShieldLook for the graphics card: it works out one piece at a time, the same way and from the same table (`style`, see
// ShieldStyle). Change both together. What each shield is told: ShieldLook.tell().
uniform mat4 toScreen;
uniform samplerBuffer shields;
uniform int first; // of the shields in this draw
uniform vec3 paint[3];
uniform bool ownPaint; // else the colour of the crystal

flat out vec4 color;

const int RISING = 1, FADING = 2, FAILING = 3; // ShieldLook.Phase
const float PI = 3.14159265;
const vec4 NOWHERE = vec4(2.0, 2.0, 2.0, 1.0); // off the screen, all four corners at one place

int at, phase, seed, hits;
float rest, age, weakness, now;
vec3 eye, crystal, failsFrom;

vec4 told(int i) { return texelFetch(shields, at + i); }

void read(int shield) {
    at = (first + shield) * (3 + TOLD / 4);
    vec4 a = told(3), b = told(4), c = told(5), d = told(6);
    eye = a.xyz; rest = a.w;
    phase = int(b.x); age = b.y; weakness = b.z; seed = int(b.w);
    crystal = c.rgb; hits = int(c.w);
    failsFrom = d.xyz; now = d.w;
}

vec4 sore(int i) { return told(7 + i); }

vec4 hit(int i) { return told(7 + SORE_PLACES + i); }

vec4 place(vec3 p) {
    vec4 x = told(0), y = told(1), z = told(2);
    return toScreen * vec4(x.xyz * p.x + y.xyz * p.y + z.xyz * p.z + vec3(x.w, y.w, z.w), 1.0);
}

float chance(int piece, int what) {
    uint h = uint(seed) * 0x9E3779B9u + uint(piece) * 0x85EBCA6Bu + uint(what) * 0xC2B2AE35u;
    h = (h ^ h >> 15u) * 0x2C1B3C6Du;
    h = (h ^ h >> 12u) * 0x297A2D39u;
    return float((h ^ h >> 15u) & 0xFFFFu) / 65536.0;
}

float away(vec3 one, vec3 other) { return acos(clamp(dot(one, other), -1.0, 1.0)); }

float unrest(float chance) { return 1.0 - style.flicker * weakness * (0.5 + 0.5 * sin(now * style.flickerSpeed + 6.3 * chance)); }

vec3 painted(int kind, float white) { return mix(ownPaint ? paint[kind] : crystal, vec3(1.0), white); }
