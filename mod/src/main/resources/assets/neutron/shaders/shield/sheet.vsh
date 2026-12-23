#version 330 core
layout(location = 0) in vec3 corner;   // see SheetLight.corners
layout(location = 1) in vec3 middle;   // from the camera
layout(location = 2) in vec3 right;
layout(location = 3) in vec3 up;
layout(location = 4) in vec3 outward;
layout(location = 5) in vec3 size;     // half its width and height, and how large it is beside the first one that was drawn
layout(location = 6) in vec3 colours;
layout(location = 7) in vec3 pales;
layout(location = 8) in vec3 lives;    // glow of its own hit, of one beside it, brightness
uniform mat4 toScreen;
out vec2 at;
flat out int wall;
flat out float back;                   // -1 where one looks at its back
flat out float faces;                  // how much it looks at the camera, from -1 to 1
flat out vec3 s, colour, pale, l;

const float THICK = 0.8, CUT = 7.0;

void main() {
    float kind = abs(corner.z), depth = sign(corner.z);
    wall = kind > 2.5 ? 1 : 0;
    if (wall == 1) kind -= 2.0;
    vec2 cut = kind < 1.5 ? vec2(CUT * size.z, 0.0) : vec2(0.0, CUT * size.z);
    vec2 p = corner.xy * (size.xy - cut);
    at = p; back = depth; s = size; colour = colours; pale = pales; l = lives;
    faces = -dot(normalize(middle), outward);
    gl_Position = toScreen * vec4(middle + p.x * right + p.y * up + depth * 0.5 * THICK * min(1.0, size.z * 2.0) * outward, 1.0);
}
