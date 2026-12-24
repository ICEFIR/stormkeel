#version 330 core
layout(location = 0) in vec3 corner;   // of an oval of size 1
layout(location = 1) in vec3 middle;   // from the camera
layout(location = 2) in vec3 axisX;    // how the axes of its ship lie in the world
layout(location = 3) in vec3 axisY;
layout(location = 4) in vec3 axisZ;
layout(location = 5) in vec3 halves;
layout(location = 6) in vec3 eyes;     // the camera, along the axes of the ship from the middle of the shield
layout(location = 7) in vec3 colours;
layout(location = 8) in vec3 pales;
layout(location = 9) in vec3 colds;
layout(location = 10) in vec4 looks;
layout(location = 11) in vec4 lives;
layout(location = 12) in vec4 hitA;
layout(location = 13) in vec4 hitB;
layout(location = 14) in vec4 hitC;
layout(location = 15) in vec4 hitD;
uniform mat4 toScreen;
uniform float day;
out vec3 at;
flat out int inside;
flat out vec3 h, eye, colour, light, cold;
flat out vec4 look, l, a, b, c, d;
out float hazed;                       // on a fae shield: the light of its hits

const float RUNS_ON = 0.75;   // the same as in ShieldWave.java, as all that follows
const float BLOSSOM = 0.22;   // and in ShieldByHand.java
const vec2 NET = vec2(16.0, 32.0);
const float PI = 3.14159265;

// A hit on a fae shield, worked out only for the corners of a coarse net. Between them the light is blended, and that makes a soft haze of what
// would be a clear flower. This is the look that is wanted (D-105): a finer net would draw the petals and lose it.
float haze(vec4 hit, vec2 field) {
    if (hit.w < 0.0) return 0.0;
    float far = max(halves.x, max(halves.y, halves.z)), tilt = PI * field.x / NET.x, turned = 2.0 * PI * field.y / NET.y;
    vec3 place = vec3(sin(tilt) * sin(turned), cos(tilt), sin(tilt) * cos(turned)) * halves, way = place - hit.xyz;
    vec3 n = normalize(hit.xyz / (halves * halves)), side = normalize(cross(abs(n.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0), n));
    vec2 angle = vec2(dot(way, side), dot(way, cross(n, side)));
    if (dot(angle, angle) < 1e-6) angle = vec2(0.0, 1.0); // right where it struck, and on the far side, there is none
    float blow = blowOf(hit), front = speed(blow) * ageOf(hit), away = length(way), least = BLOSSOM * far, notch = 0.28 + 0.12 * blow;
    float turn = 0.5 * -looks.w * (atan(angle.x, angle.y) + dot(hit.xyz, vec3(0.37, 0.61, 0.83))), petal = 1.0 - notch + notch * pow(abs(cos(turn)), 0.55);
    float share = min(1.0, front / (reach(blow) * (1.0 - 0.6 * smoothstep(0.34, 0.95, blow)))), full = away / petal / max(front, least), open = min(1.0, front / least);
    float flower = (0.35 + 0.65 * forceOf(hit)) * pow(1.0 - share * share, 1.2) * 0.72 * (1.0 - open + open * pow(smoothstep(0.05, 0.82, full), 1.4)) * (1.0 - smoothstep(0.94, 1.02, full));
    return flower + RUNS_ON * smoothstep(0.5, 0.9, blow) * smoothstep(0.4, 0.85, share) * leftOf(hit) * hill((away - front) / max(0.07 * far, 0.45 * wide(blow)));
}
// As it breaks, all but the blow that broke it go with it. No corner is brighter than full light on both sides together, or many hits would shine
// too far into the fields beside it. By day it is twice as strong, as a shader pack lifts a light by day as much by itself; that too comes before the limit.
float hazes(vec2 field) {
    float glow = max(max(wholeOf(hitA), wholeOf(hitB)), max(wholeOf(hitC), wholeOf(hitD))), whole = lives.w < 0.0 ? 1.0 : 1.0 - lives.w;
    return min(2.0, (1.0 + day) * (haze(hitA, field) + whole * (haze(hitB, field) + haze(hitC, field) + haze(hitD, field) + glow)));
}

// Of what is drawn every second corner lies on the net, the others halfway between two of its own.
float onTheNet() {
    vec2 field = vec2(acos(clamp(corner.y, -1.0, 1.0)) / PI, abs(corner.y) > 0.9999 ? 0.0 : atan(corner.x, corner.z) / (2.0 * PI)) * NET;
    vec2 low = floor(field + 0.25), high = floor(field + 0.75);
    return low == high ? hazes(low) : 0.5 * (hazes(low) + hazes(high));
}

// So many blocks a heavy blow presses it in where it hits. It springs back.
float dent(vec4 hit, float least) {
    if (hit.w < 0.0) return 0.0;
    float blow = blowOf(hit), age = ageOf(hit);
    return min(4.0, 0.12 * least) * smoothstep(0.4, 1.0, blow) * hill(distance(at, hit.xyz) / (8.0 + 16.0 * blow)) * exp(-4.0 * age) * cos(11.0 * age) * min(1.0, 25.0 * age);
}

void main() {
    at = corner * halves;
    h = halves; eye = eyes; colour = colours; light = pales; cold = colds; look = looks; l = lives; a = hitA; b = hitB; c = hitC; d = hitD;
    hazed = looks.w < 0.0 ? onTheNet() : 0.0;
    inside = length(eyes / halves) < 1.0 ? 1 : 0;
    float least = min(h.x, min(h.y, h.z));
    vec3 p = at - normalize(corner / h) * (dent(a, least) + dent(b, least) + dent(c, least) + dent(d, least)); // only its picture gives way
    gl_Position = toScreen * vec4(middle + p.x * axisX + p.y * axisY + p.z * axisZ, 1.0);
}
