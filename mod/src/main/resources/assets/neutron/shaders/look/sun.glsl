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

// Times `by`, but what would get brighter than white bends towards it. Good up to twice as bright, for dark colours up to three times.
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

// What the light makes of a face: turned away from it, turned to it but in the shadow of blocks, or shone on.
vec3 face(float lit, float reached, vec3 away, vec3 shadow, vec3 shone) {
    return mix(away, mix(shadow, shone, reached), lit);
}

vec3 inLight(vec3 c, float lit, float reached, float low, float night, float open, float shines, float top) {
    float most = max(c.r, max(c.g, c.b));
    float full = fullness(c);
    float gold = golden(c);
    float blue = (c.b - c.r) / max(most, 0.001);
    float redder = (c.r - c.g) / max(most, 0.001), yellower = (c.g - c.b) / max(most, 0.001);
    float outside = open * (1.0 - shines);                 // lamps and rooms have their own light
    float strong = abs(1.0 - 2.0 * night);                 // sun and moon change places at night 0.5, where neither shines

    // White has next to no colour and must not get one, what is strong already needs little, and the night is quiet.
    float more = 0.65 * smoothstep(0.08, 0.3, full) * (1.0 - full) * (1.0 - 0.8 * night) * (1.0 - 0.8 * gold);
    vec3 seen = times(fuller(c, more), vec3(1.0 + 0.4 * more));

    // The game paints dusk violet. Pale things in the shade lose most of it, so that white stays pearl white.
    float pale = 1.0 - smoothstep(0.15, 0.35, full);
    float grey = dot(seen, vec3(0.3, 0.5, 0.2));
    seen = mix(seen, grey * vec3(1.01, 1.0, 1.01), 0.75 * pale * low * (1.0 - night) * (1.0 - lit * lit * reached * strong) * outside);

    // The shade is lit by the sky alone: blue by day; in the evening rose, and blue where blocks keep the sun off as well.
    // The low sun only brushes a deck, and there it colours little.
    // The game has already darkened a hull's side; what is still bright there is a petal or a pot, and has to stay white.
    vec3 away = mix(vec3(0.77, 0.84, 0.96), vec3(0.92, 0.94, 0.97), smoothstep(0.62, 0.82, most));
    // Dark things have less to lose: their shadow is lighter, and what is warm there shows the blue of the sky.
    float brown = smoothstep(0.2, 0.27, redder);
    vec3 dim = vec3(0.71, 0.80, mix(0.88, 1.18, smoothstep(0.1, 0.5, -blue)));
    vec3 day = face(lit, reached, away, mix(vec3(0.58, 0.65, 0.78), dim, 1.0 - smoothstep(0.35, 0.60, most)), vec3(1.16, 1.09, 0.99));
    vec3 evening = face(lit, reached, vec3(1.09, 1.03, 1.06), vec3(0.72, 0.75, 0.83), mix(vec3(1.25, 1.10, 1.00), vec3(1.95, 1.28, 0.64), lit * lit));
    // White takes on more of the evening than anything else: what looks up lies under the rose sky, what faces the sun turns a pale peach.
    // Any stronger, and the edges of the plates would read as gold trim.
    float bright = smoothstep(0.38, 0.65, most);
    vec3 peach = mix(vec3(2.60, 1.92, 1.42), vec3(1.95, 1.55, 1.24), bright);
    vec3 pearl = face(lit, reached, vec3(1.09, 1.03, 1.06), vec3(0.72, 0.75, 0.83), mix(vec3(1.25, 1.10, 1.00), peach, lit * lit));
    pearl = mix(pearl, mix(vec3(0.86, 0.88, 0.97), vec3(1.65, 1.22, 1.19), reached), top * (1.0 - lit * lit));
    float takes = max(smoothstep(0.2, 0.42, most), smoothstep(0.12, 0.30, most) * lit * lit * reached * (1.0 - top));
    evening = mix(evening, pearl, pale * mix(0.3, 1.0, takes));
    vec3 moon = face(lit, reached, vec3(1.35, 1.50, 1.38), vec3(1.30, 1.46, 1.36), vec3(2.25, 2.50, 2.05));
    // That much green is there to calm the violet the game paints at night; on grey and brass it would show as green.
    moon *= mix(vec3(1.0, 0.9, 1.05), vec3(1.0), smoothstep(0.0, 0.25, blue));
    // What is bright at night has light of its own already. If it is warm as well, a lamp stands beside it, and it stays warm.
    float warm = smoothstep(0.22, 0.42, most) * (1.0 - smoothstep(0.0, 0.25, blue));
    moon = mix(mix(moon, vec3(1.05), bright), mix(vec3(1.75, 1.54, 1.30), vec3(1.25, 1.15, 1.0), bright), warm);

    // The game's night leaves little yellow in dim gold, so the moon gives some back.
    float dimGold = smoothstep(0.11, 0.13, redder) * (1.0 - smoothstep(0.16, 0.18, redder)) * smoothstep(0.135, 0.16, -blue) * (1.0 - smoothstep(0.23, 0.27, -blue)) * (1.0 - smoothstep(0.25, 0.35, most));
    moon *= mix(vec3(1.0), vec3(1.04, 0.96, 0.64), dimGold);
    // Stone beside lava is yellower or greyer than a hull beside a lamp, its dark joints are warmer than any dim hull, and crust is redder.
    // The game has lit all of them enough.
    float plain = (1.0 - smoothstep(0.07, 0.09, redder)) * smoothstep(0.02, 0.05, -blue);
    float joint = smoothstep(0.11, 0.135, -blue) * (1.0 - smoothstep(0.26, 0.30, most)) * (1.0 - smoothstep(0.115, 0.13, redder));
    float brick = smoothstep(0.03, 0.05, yellower) * smoothstep(0.24, 0.30, most);
    float stone = max(max(brick, plain), joint) * smoothstep(0.10, 0.15, most) * smoothstep(-0.02, 0.02, redder) * (1.0 - dimGold);
    float crust = smoothstep(0.0, 0.05, yellower) * smoothstep(0.3, 0.45, redder);
    moon = mix(mix(moon, vec3(1.05, 1.0, 0.96), stone), vec3(1.0), crust);

    vec3 between = mix(vec3(1.0), vec3(1.15, 1.18, 1.15), min(low + night, 1.0));
    vec3 light = mix(between, night > 0.5 ? moon : mix(day, evening, low), strong);
    // Blue crystal would turn green in golden light.
    light = mix(light, vec3(1.0), 0.8 * smoothstep(0.35, 0.6, blue) * smoothstep(0.2, 0.4, most));

    // By day gold keeps the colour the game gives it, and shadow darkens it; dark wood is as yellow, but takes the shadow of dark things.
    vec3 metal = face(lit, reached, vec3(1.0), mix(vec3(0.66, 0.70, 0.80), dim, brown * (1.0 - smoothstep(0.36, 0.46, most))), vec3(1.0));
    // In the evening it has to be warmer than it is, or it looks olive beside a rose hull. Brass is redder already and needs little.
    vec3 glow = face(lit, reached, mix(vec3(1.20, 1.04, 0.80), vec3(1.08, 1.00, 0.86), brown), mix(vec3(0.94, 0.82, 0.72), vec3(0.84, 0.79, 0.76), brown),
        mix(vec3(1.60, 1.28, 0.78), vec3(1.26, 1.12, 0.82), brown));
    glow = mix(glow, mix(vec3(1.34, 1.12, 0.82), vec3(1.12, 1.01, 0.85), brown), top * reached * (1.0 - lit * lit));
    metal = mix(metal, glow, low);
    metal = mix(mix(vec3(1.0), metal, strong), light, night);
    seen = mix(seen, c, gold * (1.0 - shines));
    return times(seen, mix(vec3(1.0), mix(light, metal, gold), outside));
}

// `up`: how high the place is, from 1 overhead through 0 at the horizon to -1.
vec3 skyOf(vec3 c, float low, float night, float up) {
    // In the evening it runs from blue through rose to gold. The game's own colours say where the sun's side is, but they
    // change within a narrow band. So the blue pales towards the horizon on every side, with a breath of rose, and meets that band halfway.
    float down = c.r - c.b;
    vec3 blue = mix(vec3(0.98, 0.99, 1.07), vec3(0.84, 0.96, 1.10), smoothstep(-0.05, 0.5, up));
    vec3 evening = mix(blue, vec3(1.34, 1.01, 1.04), smoothstep(-0.21, 0.14, down));
    evening = mix(evening, vec3(1.46, 1.06, 0.90), smoothstep(-0.03, 0.18, down));
    vec3 seen = times(c, mix(vec3(1.0), evening, low));
    float pale = 1.0 - fullness(seen);
    float more = mix(1.5, 0.3, max(low * 0.9, night)) * pale * pale;
    // By day a calmer blue, and the pale band at the horizon stays paler than the sky above it.
    return fuller(seen, mix(more, 0.55 * pale, (1.0 - low) * (1.0 - night)));
}
