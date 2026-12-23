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
layout(location = 10) in vec3 looks;
layout(location = 11) in vec4 lives;
layout(location = 12) in vec4 hitA;
layout(location = 13) in vec4 hitB;
uniform mat4 toScreen;
out vec3 at;
flat out int inside;
flat out vec3 h, eye, colour, light, cold, look;
flat out vec4 l, a, b;

void main() {
    at = corner * halves;
    h = halves; eye = eyes; colour = colours; light = pales; cold = colds; look = looks; l = lives; a = hitA; b = hitB;
    inside = length(eyes / halves) < 1.0 ? 1 : 0;
    gl_Position = toScreen * vec4(middle + at.x * axisX + at.y * axisY + at.z * axisZ, 1.0);
}
