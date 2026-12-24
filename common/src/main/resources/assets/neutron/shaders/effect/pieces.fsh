// A piece is there or not, pixel by pixel, and never half clear. So pieces need no order, and near ones hide the others.
uniform sampler2D shapes;           // red: the light of each pixel, 0 outside; green: when it goes, 0 first
uniform sampler2D depths;           // of the world behind
uniform vec2 lens;                  // turns a depth into blocks
uniform bool soft;                  // it loses pixels where it touches a wall
uniform vec4 fog;                   // colour, and where it ends
uniform float fogBegins;
in vec2 at;
in vec3 colour;
in float away;
flat in float gone;
flat in float thick;
flat in float shines;
out vec4 painted;

float blocks(float depth) { return lens.y / (depth * 2.0 - 1.0 + lens.x); }

void main() {
    vec2 pixel = texture(shapes, at).rg;
    if (pixel.r == 0.0) discard;
    float left = 1.0 - gone;
    if (soft) left = min(left, 0.1 + 1.5 * (blocks(texelFetch(depths, ivec2(gl_FragCoord.xy), 0).r) - blocks(gl_FragCoord.z)) / thick);
    if (pixel.g < 1.0 - left) discard;
    vec3 seen = mix(colour * pixel.r, colour, 0.15 * shines);
    // The alpha is for our own shader, which does not read it yet: this is an effect, and the lower it is, the more it shines.
    painted = vec4(mix(seen, fog.rgb, smoothstep(fogBegins, fog.a, away)), 200.0 / 255.0 * (1.0 - shines));
}
