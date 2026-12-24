// How much something looks like a light, from 0 to 1: bright, and full of colour. Gold and brass never do; amber is told from them by its fuller colour.
float shines(vec3 c) {
    float most = max(max(c.r, max(c.g, c.b)), 0.001), least = min(c.r, min(c.g, c.b));
    float redder = (c.r - c.g) / most, full = (most - least) / most;
    float metal = c.b < c.g ? smoothstep(-0.1, 0.0, redder) * (1.0 - smoothstep(0.25, 0.45, redder + 1.2 * (full - 0.82))) : 0.0;
    return smoothstep(0.6, 0.9, most) * smoothstep(0.35, 0.65, full) * (1.0 - metal);
}
