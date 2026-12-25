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

// The same for full sun: only what is nearly white bends, so the drawing on a white deck stays.
vec3 sunlit(vec3 c, vec3 by) {
    return c * by / (1.0 + c * c * c * c * (by - 1.0));
}

// The sun by day, against the brightness the game gives a side from above. White stays white in it: a hair bluer than even, as the eye takes even for cream beside a blue sky.
const vec3 SUN = vec3(1.266, 1.266, 1.280);
// The low sun, on the violet the game paints: white turns a pale gold, grass stays green. Any fuller, and the edges of white plates would read as gold trim.
const vec3 LOW_SUN = vec3(1.82, 1.52, 1.02);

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

// In the evening gold has to be warmer than it is, or it looks olive beside a rose hull. Brass is redder already and needs little.
vec3 goldGlow(float lit, float reached, float top, float brown) {
    vec3 glow = face(lit, reached, mix(vec3(1.20, 1.04, 0.80), vec3(1.08, 1.00, 0.86), brown), mix(vec3(0.94, 0.82, 0.72), vec3(0.84, 0.79, 0.76), brown),
        mix(vec3(1.60, 1.28, 0.78), vec3(1.26, 1.12, 0.82), brown));
    return mix(glow, mix(vec3(1.34, 1.12, 0.82), vec3(1.12, 1.01, 0.85), brown), top * reached * (1.0 - lit * lit));
}

// `square`: how squarely the sun meets a side, 1 fully, 0 only brushing it; `lit` is full long before. Where nobody knows the side, 1.
vec3 inLight(vec3 c, float lit, float reached, float low, float night, float open, float shines, float top, float paint, float square) {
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

    float lowSun = low * (1.0 - night);
    float pale = 1.0 - smoothstep(0.15, 0.35, full);
    float shaded = (1.0 - lit * reached) * (1.0 - top * reached), held = 0.0;   // 0 where the low sun hits or brushes it
    if (lowSun > 0.0) {
        // The game paints dusk violet. Pale things in the shade lose most of it, so that white stays pearl white.
        float grey = dot(seen, vec3(0.3, 0.5, 0.2));
        // What is warm and pale is lit by a lamp, or it is sandstone, and nobody can tell which: in the shade it keeps the colour the game has painted, no more and no less.
        held = smoothstep(0.0, 0.15, -blue) * (1.0 - smoothstep(0.3, 0.45, full)) * shaded * lowSun * outside;
        seen = mix(seen, grey * vec3(1.01, 1.0, 1.01), 0.75 * pale * lowSun * (1.0 - lit * lit * reached * strong) * outside * (1.0 - held));
    }
    seen = mix(seen, c, mix(gold, 1.0, held) * (1.0 - shines));
    if (outside <= 0.0) {
        return seen;   // all that follows is weighed by it
    }

    float brown = smoothstep(0.2, 0.27, redder);
    // Blue crystal would turn green in golden light.
    float crystal = 0.8 * smoothstep(0.35, 0.6, blue) * smoothstep(0.2, 0.4, most);
    vec3 between = mix(vec3(1.0), vec3(1.15, 1.18, 1.15), min(low + night, 1.0));
    // The day is worked out by itself below. What it leaves is shared by the evening, or the night, and the moment between them.
    float noon = night > 0.5 ? 0.0 : (1.0 - low) * strong;
    vec3 rest = seen;
    // Hour and moon are the same for the whole picture, so each point works out only the light there is: at noon neither of these two.
    if (night > 0.5) {
        float bright = smoothstep(0.38, 0.65, most);
        vec3 moon = face(lit, reached, vec3(1.35, 1.50, 1.38), vec3(1.30, 1.46, 1.36), vec3(2.25, 2.50, 2.05));
        // How much it is a white side, whatever the game's light has made of it: bright for how dark the game paints that side, not as red as stone and gold in lamp light, not as blue as crystal.
        // In moonlight a white hull needs far less than dark steel and woods.
        float white = smoothstep(0.19, 0.36, most / paint) * clamp((0.225 - redder) / 0.13, 0.0, 1.0) * clamp((0.6 - blue) / 0.2, 0.0, 1.0);
        moon *= mix(vec3(1.0), vec3(0.71, 0.73, 0.76), white * lit * reached);
        // So much green is there to calm the violet the game paints at night. What is warm has a lamp beside it and gets less of the moon.
        // In the dark one step of colour is a fiftieth of all these shares, so every change here is wide: narrow ones draw contour lines on steel.
        float lamp = smoothstep(0.2, 0.42, most), ruddy = clamp((redder - 0.04) / 0.1, 0.0, 1.0);
        float gilt = clamp((redder - 0.05) / 0.11, 0.0, 1.0) * clamp((-blue - 0.05) / 0.15, 0.0, 1.0);
        vec3 warm = mix(face(lit, reached, vec3(1.25), vec3(1.2), vec3(1.55)), vec3(1.24, 1.13, 1.0), lamp) + 0.36 * ruddy;
        warm = mix(warm * vec3(1.0, 1.0, 1.0 - 0.25 * gilt * (1.0 - lamp)), vec3(1.25, 1.15, 1.0), bright);
        // Lamp light on white is ivory, not salmon, and the dimmer it is the less it is raised: else the squares of the game's light would show.
        vec3 ivory = mix(vec3(1.0), dot(c, vec3(0.3, 0.5, 0.2)) * vec3(1.10, 0.985, 0.88) / max(c, 0.004), 0.8);
        warm = mix(warm, ivory * mix(1.14, 1.0, smoothstep(0.25, 0.65, most)), white);
        // The black crust on lava is lit enough by the game. Red cloth under the moon has more blue in it.
        float crust = clamp((redder - 0.16) / 0.29, 0.0, 1.0) * clamp((yellower + 0.15) / 0.2, 0.0, 1.0);
        moon = mix(mix(warm, vec3(1.0), crust), mix(moon, vec3(1.05), bright), smoothstep(-0.1, 0.25, blue));
        vec3 light = mix(mix(between, moon, strong), vec3(1.0), crystal);
        rest = times(seen, mix(vec3(1.0), night < 1.0 ? mix(light, mix(mix(vec3(1.0), goldGlow(lit, reached, top, brown), strong), light, night), gold) : light, outside));

        // Under the moon grass and leaves lose most of their green to a cool blue, and get shape: tops and slopes towards the moon stand out from those turned away.
        // Dark woods gain most, bright meadows little, so that all of it stays darker than the sky behind. Where nobody knows how a side looks, it is half in the light.
        float green = clamp((c.g - max(c.r, 0.8 * c.b)) / max(most, 0.001) * 4.0, 0.0, 1.0) * (1.0 - lamp);
        float moonlit = mix(max(lit, 0.8 * top) * reached, 0.6, smoothstep(0.9, 1.0, paint) * (1.0 - top));
        float dark = dot(c, vec3(0.3, 0.5, 0.2));
        vec3 meadow = mix(c, dark * vec3(0.62, 0.98, 1.55), 0.6) * mix(0.14, 0.44, moonlit) / (dark + 0.11);
        float moonlight = strong * outside;
        rest = mix(rest, meadow, green * moonlight);
        // Right beside a lamp red is nearly full and green catches up with it: white would turn yellow.
        rest.g = mix(rest.g, min(rest.g, 0.5 * (rest.r + rest.b)), white * moonlight);
        // Earth and tree trunks would stand in it as red lines. Gold is less red, brass yellower, cloth and crust are redder, and what has a lamp beside it is brighter: these stay warm.
        float earth = clamp((redder - 0.16) / 0.16, 0.0, 1.0) * clamp((0.55 - redder) / 0.2, 0.0, 1.0) * clamp((0.23 - yellower) / 0.2, 0.0, 1.0) * (1.0 - lamp);
        rest = mix(rest, dot(rest, vec3(0.3, 0.5, 0.2)) * vec3(0.80, 1.0, 1.30), earth * moonlight);
    } else if (low + night > 0.0) {
        float share = low * strong / max(1.0 - noon * outside, 0.001);
        // In the evening the shade has only the sky. The game has painted that blue already, so here it only gets darker, a breath cool. What looks up is brushed by the low sun: grass turns golden, white and rock take on more of it.
        vec3 evening = face(lit, reached, mix(vec3(0.95, 0.975, 0.998), vec3(0.89, 0.95, 1.15), top * reached), vec3(0.76, 0.785, 0.81), vec3(1.25, 1.12, 0.92));
        vec3 brushed = mix(vec3(1.18, 1.10, 0.91), vec3(1.52, 1.35, 1.14), pale * smoothstep(0.1, 0.35, most));
        evening = mix(evening, mix(vec3(0.84, 0.865, 0.89), brushed, reached), top * (1.0 - lit * lit));
        vec3 light = mix(mix(between, evening, share), vec3(1.0), crystal);
        vec3 metal = mix(mix(vec3(1.0), goldGlow(lit, reached, top, brown), share), light, night);
        // A wall in lamp light runs from white to nearly gold. The glow of gold comes only beyond that, and slowly, or it would stand on the wall as a stripe.
        float glows = gold * mix(1.0, smoothstep(0.30, 0.56, -blue), shaded * share);
        rest = times(seen, mix(vec3(1.0), mix(light, metal, glows), outside));

        // What the low sun hits squarely is painted dark by the game, east and west above all, and there it wipes most of that out. Gold has its own glow, and brown earth would turn orange.
        float hit = lit * lit * reached * share * outside * (1.0 - gold) * (1.0 - crystal);
        if (hit > 0.0) {   // not on what is turned away or in shadow
            vec3 glowing = seen / max(mix(1.0, paint, 0.8 - 0.6 * brown), most) * mix(LOW_SUN, vec3(1.27, 1.29, 1.17), brown);
            // White that the game has painted less violet than a hull, as in a room by the window, would turn green in it: all white takes the pale gold of the hull.
            glowing = mix(glowing, dot(glowing, vec3(0.3, 0.5, 0.2)) * vec3(1.20, 0.96, 0.80), 0.75 * pale);
            vec3 eighth = glowing * glowing;
            eighth *= eighth;
            glowing *= pow(1.0 + eighth * eighth, vec3(-0.125));   // bends just below white, so that nothing burns out
            // That holds red back more than green, and white with too much green looks yellow.
            glowing.g = mix(glowing.g, min(glowing.g, 0.5 * (glowing.r + glowing.b)), pale);
            rest = mix(rest, glowing, hit);
        }
    }

    if (noon > 0.0) {
        // By day the sun wipes out the darkness the game has painted on a side, and shade keeps it. Brighter than its paint is only what has none: petals and lamps.
        float bare = smoothstep(0.1, 0.25, most - paint);
        vec3 sun = sunlit(seen / max(paint, most), SUN);
        // Sides the sun meets at a slant keep a little less of it than the top and what it meets squarely, else a stepped hull of one white has no form. Gone before the evening, and only where it is known how a side looks.
        // It runs over the whole range of angles, or a ring of many sides would not read as round.
        float slant = (1.0 - square * square * square) * (1.0 - top) * (1.0 - smoothstep(0.9, 1.0, paint));
        sun *= 1.0 - 0.19 * slant * max(1.0 - 2.0 * low, 0.0);
        float dim = mix(0.54 + 0.5 * (1.0 - paint), 0.9, (1.0 - lit) * max(bare, smoothstep(0.9, 1.0, paint)));
        vec3 shade = seen * dim * mix(vec3(0.985, 1.0, 1.05), vec3(1.0, 0.98, 0.98), gold);
        // Dark wood would sink into black; what is warm in it shows the blue of the sky.
        shade = mix(shade, seen * vec3(0.66, 0.74, 1.05), brown * (1.0 - smoothstep(0.35, 0.5, most)) * lit);
        rest = mix(rest, mix(mix(shade, sun, lit * reached), seen, crystal), noon * outside);
    }

    // Sky and land throw a little light back, and the game knows nothing of it: under a hull it is black. What looks down gets it, and somewhat less what is dark and has no sun.
    // Cool from the sky, with a breath of warmth from the evening. What is dark stays the darkest there, as it throws back least. Only a side that looks down is painted darker than 0.6.
    float under = 1.0 - smoothstep(0.52, 0.58, paint);
    float dull = 0.7 * (1.0 - top) * (1.0 - lit * reached * min(4.0 * strong, 1.0)) * (1.0 - smoothstep(0.9, 1.0, paint));
    float back = max(under, dull) * (1.0 - smoothstep(0.08, 0.40, most)) * mix(1.0, 0.3, night) * outside;
    vec3 thrown = mix(c, dot(c, vec3(0.3, 0.5, 0.2)) * mix(vec3(0.97, 1.0, 1.07), vec3(1.10, 0.98, 1.05), low * (1.0 - night)), 0.7);
    rest += back * 0.12 * thrown / (most + 0.03);

    // What hangs in the open sky is lit by the land below it, and that is far more: a white belly is half as bright as a side in the sun. It only fills up what is missing, so what has light of its own stays as it is.
    // The game leaves no more than eleven steps of white there and two of steel. The curve is steepest just below the white, so that no single step of it shows as a band, and rises on to the rim, so that the form stays.
    float fill = 0.51 * most / (most + 0.031) * most * most / (most * most + 0.00014);
    // Bright steel at the rim has the colour of dark white, but bluer. The evening makes white blue as well, and the night still more.
    fill *= 1.0 - 0.6 * smoothstep(0.06, 0.17, blue - 0.11 * low - 0.35 * night) * smoothstep(0.008, 0.025, most);
    fill *= 1.0 - 0.45 * smoothstep(0.55, 0.85, full);   // red cloth stays deep
    // Sides get it where the hull above keeps the sky from them, but no land that stands in the light, and nothing green.
    float shady = (1.0 - top) * (1.0 - lit * reached * min(4.0 * strong, 1.0)) * (1.0 - smoothstep(0.9, 1.0, paint)) * (1.0 - smoothstep(0.07 - 0.015 * night, 0.2 - 0.04 * low - 0.09 * night, most));
    float leafy = clamp((c.g - max(c.r, c.b)) / max(most, 0.001) * 6.0 - 0.3, 0.0, 1.0);
    float below = max(under, shady) * (1.0 - leafy) * outside * mix(mix(1.0, 0.72, low), 0.24, night);
    // By day a breath cool, as all shade. In the evening rose on the side of the sun and cool on the other.
    vec3 land = mix(vec3(0.975, 0.995, 1.055), mix(vec3(0.94, 0.98, 1.16), vec3(1.20, 0.96, 0.94), clamp(0.45 + lit, 0.0, 1.0)), low * (1.0 - night));
    land = mix(land, vec3(0.86, 0.98, 1.36), night);
    vec3 filled = mix(c, dot(c, vec3(0.3, 0.5, 0.2)) * land, 0.75 - 0.6 * smoothstep(0.22, 0.42, full)) / max(most, 0.004) * fill;
    return rest + max(filled - rest, 0.0) * below;
}
