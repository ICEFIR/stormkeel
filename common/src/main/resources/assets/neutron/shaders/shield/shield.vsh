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
out vec3 at;
flat out int inside;
flat out vec3 h, eye, colour, light, cold;
flat out vec4 look, l, a, b, c, d;

// So many blocks a heavy blow presses it in where it hits. It springs back.
float dent(vec4 hit, float least) {
    if (hit.w < 0.0) return 0.0;
    float blow = blowOf(hit), age = ageOf(hit);
    return min(4.0, 0.12 * least) * smoothstep(0.4, 1.0, blow) * hill(distance(at, hit.xyz) / (8.0 + 16.0 * blow)) * exp(-4.0 * age) * cos(11.0 * age) * min(1.0, 25.0 * age);
}

void main() {
    at = corner * halves;
    h = halves; eye = eyes; colour = colours; light = pales; cold = colds; look = looks; l = lives; a = hitA; b = hitB; c = hitC; d = hitD;
    inside = length(eyes / halves) < 1.0 ? 1 : 0;
    float least = min(h.x, min(h.y, h.z));
    vec3 p = at - normalize(corner / h) * (dent(a, least) + dent(b, least) + dent(c, least) + dent(d, least)); // only its picture gives way
    gl_Position = toScreen * vec4(middle + p.x * axisX + p.y * axisY + p.z * axisZ, 1.0);
}
