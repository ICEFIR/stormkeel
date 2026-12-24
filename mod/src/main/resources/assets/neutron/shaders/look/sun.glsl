// The light of the hour: what the sun, the moon and the sky make of the colours of the plain game.

// How far a colour is from grey, from 0 to 1.
float fullness(vec3 c) {
    float most = max(c.r, max(c.g, c.b)), least = min(c.r, min(c.g, c.b));
    return (most - least) / max(most, 0.001);
}

// Moves a colour away from grey. Its brightest part stays, so nothing can run over 1.
vec3 fuller(vec3 c, float by) {
    float most = max(c.r, max(c.g, c.b));
    return max(most - (most - c) * (1.0 + by), 0.0);
}

// Times `by`, but what would get brighter than white bends towards it. Good up to twice as bright.
vec3 times(vec3 c, vec3 by) {
    return c * by / (1.0 + c * c * max(by - 1.0, 0.0));
}

// How much a colour looks like gold, brass or amber, from 0 to 1: yellow, a little redder than green. Grass is greener, lava redder.
float golden(vec3 c) {
    float most = max(c.r, max(c.g, c.b)) + 0.001;
    float redder = (c.r - c.g) / most;
    return smoothstep(0.07, 0.19, (min(c.r, c.g) - c.b) / most) * smoothstep(0.0, 0.08, redder) * (1.0 - smoothstep(0.25, 0.45, redder));
}

// How much a surface seems to be in the light when only its colour is known: the bright ones are.
float guessLit(vec3 c) {
    return smoothstep(0.25, 0.9, dot(c, vec3(0.3, 0.5, 0.2)));
}

vec3 inLight(vec3 c, float lit, float low, float night, float open, float shines) {
    float full = fullness(c);
    float gold = golden(c);
    float reached = open * (1.0 - shines);                 // lamps and rooms have their own light
    // What the low sun only brushes stays in the shade. Sun and moon change places at night 0.5, where neither shines.
    float turned = mix(lit, lit * lit, low) * abs(1.0 - 2.0 * night);

    // White has next to no colour and must not get one, what is strong already needs little, and the night is quiet.
    float more = 0.65 * smoothstep(0.08, 0.3, full) * (1.0 - full) * (1.0 - 0.8 * night) * (1.0 - 0.8 * gold);
    vec3 seen = times(fuller(c, more), vec3(1.0 + 0.4 * more));

    // The game paints dusk violet. Pale things in the shade lose most of it, so that white stays pearl white.
    float pale = 1.0 - smoothstep(0.15, 0.35, full);
    float grey = dot(seen, vec3(0.3, 0.5, 0.2));
    seen = mix(seen, grey * vec3(1.01, 1.0, 1.01), 0.65 * pale * low * (1.0 - night) * (1.0 - turned) * reached);

    vec3 shade = mix(mix(vec3(0.95, 0.98, 1.03), vec3(1.1), low), vec3(1.08, 1.12, 1.08), night);
    vec3 sun = night > 0.5 ? vec3(1.16, 1.24, 1.24) : mix(vec3(1.16, 1.1, 1.0), vec3(1.7, 1.18, 0.6), low);
    seen = times(seen, mix(vec3(1.0), shade * mix(vec3(1.0), sun, turned), reached));

    // Gold keeps the colour the game gives it; the evening sun only warms it a little, without making it brighter.
    vec3 metal = c * mix(vec3(1.0), vec3(1.0, 0.96, 0.88), turned * low * (1.0 - night) * reached);
    return mix(seen, metal, gold * (1.0 - shines));
}

vec3 skyOf(vec3 c, float low, float night) {
    // In the evening the blue half gets bluer and the warm half glows; the game's own colours say which is which.
    vec3 evening = mix(vec3(0.8, 0.95, 1.2), vec3(1.65, 1.06, 0.86), smoothstep(-0.16, 0.2, c.r - c.b));
    vec3 seen = times(c, mix(vec3(1.0), evening, low));
    float pale = 1.0 - fullness(seen);
    float more = mix(1.5, 0.3, max(low * 0.6, night)) * pale * pale;
    // By day a calmer blue, and the pale band at the horizon stays paler than the sky above it.
    return fuller(seen, mix(more, 0.55 * pale, (1.0 - low) * (1.0 - night)));
}
