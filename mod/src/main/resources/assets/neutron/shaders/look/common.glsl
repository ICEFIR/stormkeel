// How much something looks like a light, from 0 to 1: bright, and full of colour.
float shines(vec3 c) {
    float most = max(c.r, max(c.g, c.b)), least = min(c.r, min(c.g, c.b));
    return smoothstep(0.6, 0.9, most) * smoothstep(0.35, 0.65, (most - least) / max(most, 0.001));
}
