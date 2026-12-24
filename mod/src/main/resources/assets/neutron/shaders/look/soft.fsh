// A soft blur along one direction.
uniform sampler2D picture;
uniform vec2 way;   // one pixel of the picture that is written

in vec2 at;
out vec4 colour;

void main() {
    vec3 sum = vec3(0.0);
    float all = 0.0;
    for (int i = -6; i <= 6; i++) {
        float weight = exp(-float(i * i) / 14.0);
        sum += texture(picture, at + way * float(i)).rgb * weight;
        all += weight;
    }
    colour = vec4(sum / all, 1.0);
}
