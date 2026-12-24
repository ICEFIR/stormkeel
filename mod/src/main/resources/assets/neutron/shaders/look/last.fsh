// The last step over the finished world, before hand and menus: light of the hour, and a glow round what shines.
uniform sampler2D picture;
uniform sampler2D depths;
uniform sampler2D near;   // what shines, blurred a little and a lot
uniform sampler2D wide;
uniform sampler2D reached; // 1 where the sun or the moon reaches a surface, 0 in the shadow of blocks
uniform vec2 pixel;
uniform vec4 lens;        // half the width and height one block away, and the two numbers that turn a depth into blocks
uniform vec3 sunWay;      // seen from the camera; at night it is the moon's
uniform vec3 upWay;       // straight up in the world, seen from the camera
uniform float low;        // 1 with the sun at the horizon, 0 high in the sky
uniform float night;
uniform float open;       // how much of the sky the watcher's place sees
uniform float gone;       // from here on, in blocks, land has faded into the sky; 0 where there is none
uniform float glow;
uniform bool full;

in vec2 at;
out vec4 colour;

vec3 place(vec2 there) {
    float far = lens.w / (textureLod(depths, there, 0.0).r * 2.0 - 1.0 + lens.z);
    return vec3((there * 2.0 - 1.0) * lens.xy, -1.0) * far;
}

// The smaller of the steps to both sides, so that an edge does not look like a slope.
vec3 along(vec3 here, vec2 by) {
    vec3 on = place(at + by) - here, back = here - place(at - by);
    return dot(on, on) < dot(back, back) ? on : back;
}

// Which way a surface looks. Far away the depths are too coarse for that: see `sure`.
vec3 side(vec3 here) {
    vec2 by = (1.0 + smoothstep(60.0, 250.0, -here.z)) * pixel;
    return normalize(cross(along(here, vec2(by.x, 0.0)), along(here, vec2(0.0, by.y))));
}

void main() {
    vec3 c = texture(picture, at).rgb;
    bool sky = textureLod(depths, at, 0.0).r == 1.0;
    vec3 here = sky ? vec3(0.0) : place(at);
    float faded = gone == 0.0 ? 0.0 : sky ? 1.0 : smoothstep(0.85, 1.0, length(here) / gone);
    vec3 seen = c;
    if (faded < 1.0) {
        float lit = guessLit(c), top = 0.0;   // turned to the sun or moon, and to the sky, each from 0 to 1
        if (full && !sky && open > 0.0) {
            float sure = 1.0 - smoothstep(250.0, 450.0, -here.z);
            vec3 looks = side(here);
            lit = mix(lit, smoothstep(-0.2, 0.8, dot(looks, sunWay)), sure);
            top = smoothstep(0.2, 0.9, dot(looks, upWay)) * sure;
        }
        seen = inLight(c, lit, texture(reached, at).r, low, night, open, shines(c), top);
    }
    if (faded > 0.0) {
        seen = mix(seen, skyOf(c, low, night, dot(normalize(vec3((at * 2.0 - 1.0) * lens.xy, -1.0)), upWay)), faded);   // land that fades into the sky has to fade into this one
    }
    // Dark things take on little of it, so a black crust beside lava stays black. What shines is bright already and keeps its drawing.
    float takes = mix(0.25, 1.0, smoothstep(0.1, 0.8, max(c.r, max(c.g, c.b)))) * (1.0 - 0.7 * shines(c));
    vec3 light = min((texture(near, at).rgb * 0.7 + texture(wide, at).rgb * 0.6) * glow * takes, 1.0);
    colour = vec4(1.0 - (1.0 - seen) * (1.0 - light), 1.0);
}
