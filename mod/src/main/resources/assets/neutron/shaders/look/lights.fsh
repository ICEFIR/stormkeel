// Keeps only what looks like a light: bright and full of colour, and not the sky.
uniform sampler2D picture;
uniform sampler2D depths;
uniform vec2 pixel;   // of the smaller picture this is for

in vec2 at;
out vec4 colour;

void main() {
    vec3 sum = vec3(0.0);
    for (int x = -1; x <= 1; x++) {
        for (int y = -1; y <= 1; y++) {
            vec2 here = at + vec2(x, y) / 3.0 * pixel;
            vec3 c = texture(picture, here).rgb;
            sum += textureLod(depths, here, 0.0).r < 1.0 ? c * shines(c) : vec3(0.0);
        }
    }
    colour = vec4(sum / 9.0, 1.0);
}
