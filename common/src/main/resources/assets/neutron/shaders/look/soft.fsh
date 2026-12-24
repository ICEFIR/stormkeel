// A soft blur along one direction. Before it stands `const bool even`: whether both pictures are of one size in that direction.
uniform sampler2D picture;
uniform vec2 way;   // one pixel of the picture that is written

in vec2 at;
out vec4 colour;

float weight(float off) {
    return exp(-off * off / 14.0);
}

void main() {
    vec3 sum = texture(picture, at).rgb;
    float all = 1.0;
    if (even) {
        // Between two pixels the card mixes both in the right shares by itself, so one look does for two.
        for (float i = 1.0; i < 6.0; i += 2.0) {
            float two = weight(i) + weight(i + 1.0);
            vec2 off = way * (i + weight(i + 1.0) / two);
            sum += (texture(picture, at + off).rgb + texture(picture, at - off).rgb) * two;
            all += 2.0 * two;
        }
    } else {
        for (float i = 1.0; i < 7.0; i++) {
            sum += (texture(picture, at + way * i).rgb + texture(picture, at - way * i).rgb) * weight(i);
            all += 2.0 * weight(i);
        }
    }
    colour = vec4(sum / all, 1.0);
}
