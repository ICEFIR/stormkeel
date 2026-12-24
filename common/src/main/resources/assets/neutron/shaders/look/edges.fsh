// Softens the edges of the shadows: the farther off what throws them, the wider. Where there is no edge nearby it costs next to nothing.
uniform sampler2D picture;   // from shadow.fsh
uniform sampler2D depths;
uniform vec2 pixel;          // of `picture`
uniform vec4 lens;

in vec2 at;
out vec4 colour;

const float FAR = 64.0;      // blocks; as in shadow.fsh
const float SUN = 0.03;      // so much wider for each block; our sun is larger than the real one
const float LEAST = 0.22;    // blocks: the map knows half blocks, and their steps must not be seen in the edge
const float WIDEST = 12.0;   // points
const int MANY = 20;

float away(vec2 there) {
    return lens.w / (textureLod(depths, there, 0.0).r * 2.0 - 1.0 + lens.z);
}

void main() {
    vec4 here = texture(picture, at);
    colour = here;
    float z = away(at), points = 0.5 / (pixel.y * lens.y * z);   // how many points a block is wide there
    float most = min(FAR * SUN * points, WIDEST), least = here.r, highest = here.r, near = here.g;
    for (int i = 0; i < 8; i++) {
        float turn = float(i) * 0.785398;
        vec4 other = texture(picture, at + vec2(cos(turn), sin(turn)) * pixel * most * ((i & 1) == 0 ? 1.0 : 0.45));
        least = min(least, other.r);
        highest = max(highest, other.r);
        near = min(near, other.g);
    }
    if (highest - least < 0.02) {
        return;
    }
    float wide = clamp(max(near * near * FAR * SUN, LEAST) * points, 0.8, most), sum = here.r, weight = 1.0;
    for (int i = 0; i < MANY; i++) {
        float far = sqrt((float(i) + 0.5) / float(MANY)) * wide, turn = float(i) * 2.399963;
        vec2 there = at + vec2(cos(turn), sin(turn)) * pixel * far;
        float same = step(abs(away(there) - z), 0.4 + 2.5 * far / points);   // another surface has its own light
        sum += texture(picture, there).r * same;
        weight += same;
    }
    colour.r = sum / weight;
}
