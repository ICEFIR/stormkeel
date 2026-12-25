// Keeps only what looks like a light: bright and full of colour, and not the sky.
uniform sampler2D picture;
uniform sampler2D depths;
uniform vec2 pixel;   // of the smaller picture this is for
uniform vec4 lens;    // as in last.fsh

in vec2 at;
out vec4 colour;

vec3 light(vec3 c, float depth) {
    return depth < 1.0 ? c * shines(c) : vec3(0.0);
}

void main() {
    vec3 sum = vec3(0.0);
    ivec2 size = textureSize(depths, 0);
    for (int i = 0; i < 9; i++) {
        vec2 here = at + vec2(i / 3 - 1, i % 3 - 1) / 3.0 * pixel;
        if (gone == 0.0) {
            sum += light(texture(picture, here).rgb, textureLod(depths, here, 0.0).r);
            continue;
        }
        // What has faded into the sky throws no light either. Single points here: a colour mixed from two would have the depth of one.
        ivec2 one = clamp(ivec2(here * vec2(size)), ivec2(0), size - 1);
        float depth = texelFetch(depths, one, 0).r;
        vec3 shone = light(texelFetch(picture, one, 0).rgb, depth);
        if (shone != vec3(0.0)) {
            vec2 middle = (vec2(one) + 0.5) / vec2(size);
            sum += shone * (1.0 - farGone(vec3((middle * 2.0 - 1.0) * lens.xy, -1.0) * lens.w / (depth * 2.0 - 1.0 + lens.z)));
        }
    }
    colour = vec4(sum / 9.0, 1.0);
}
