// How much something looks like a light, from 0 to 1: bright, and full of colour. Yellow never does: gold and brass must not glow by themselves.
float shines(vec3 c) {
    float most = max(max(c.r, max(c.g, c.b)), 0.001), least = min(c.r, min(c.g, c.b));
    float redder = (c.r - c.g) / most;
    float yellow = c.b < c.g ? smoothstep(-0.1, 0.0, redder) * (1.0 - smoothstep(0.25, 0.45, redder)) : 0.0;
    return smoothstep(0.6, 0.9, most) * smoothstep(0.35, 0.65, (most - least) / most) * (1.0 - yellow);
}
