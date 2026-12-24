#version 330 core
layout(location = 0) in vec3 corner;   // its number, 1 at the front and -1 at the back, 1 on the narrow sides
layout(location = 1) in vec3 middle;   // from the camera
layout(location = 2) in vec3 right;
layout(location = 3) in vec3 up;
layout(location = 4) in vec3 outward;
layout(location = 5) in vec3 fine;     // how fine lines and thickness are, how large the rune is
layout(location = 6) in vec3 colours;
layout(location = 7) in vec3 pales;
layout(location = 8) in vec3 lives;    // glow of its own hit, of one beside it, brightness
layout(location = 9) in vec4 first;    // the six corners of its outline, two in each; one that has five says the last twice
layout(location = 10) in vec4 second;
layout(location = 11) in vec4 third;
uniform mat4 toScreen;
out vec2 at;
flat out int wall;
flat out float back;                   // -1 where one looks at its back
flat out float faces;                  // how much it looks at the camera, from -1 to 1
flat out vec3 s, colour, pale, l;
flat out vec4 a, b, c;

const float THICK = 0.8;

void main() {
    vec2 corners[6] = vec2[6](first.xy, first.zw, second.xy, second.zw, third.xy, third.zw);
    vec2 p = corners[int(corner.x + 0.5)];
    wall = int(corner.z + 0.5);
    at = p; back = corner.y; s = fine; colour = colours; pale = pales; l = lives; a = first; b = second; c = third;
    faces = -dot(normalize(middle), outward);
    gl_Position = toScreen * vec4(middle + p.x * right + p.y * up + corner.y * 0.5 * THICK * fine.x * outward, 1.0);
}
