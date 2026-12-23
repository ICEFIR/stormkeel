layout(location = 0) in vec4 piece; // which sore place, which ray, how many steps out, 0 along or 1 across
layout(location = 1) in float corner;

void main() {
    gl_Position = NOWHERE;
    color = vec4(0.0);
    read(gl_InstanceID);
    vec3 spot = sore(int(piece.x)).xyz;
    if (spot == vec3(0.0)) return;
    int own = floatBitsToInt(spot.x) * 31 + floatBitsToInt(spot.y), ray = int(piece.y), steps = int(piece.z);
    float reach = (0.18 + 0.75 * weakness) * (0.45 + 0.75 * chance(own, 30 + ray));
    float way = 2.0 * PI * (float(ray) + 0.6 * chance(own, 40 + ray)) / float(RAYS);
    float start = 0.03, on = 0.03, beside = 0.0, shift = 0.0;
    for (int i = 0; i <= steps; i++) {
        start = on;
        beside = shift;
        if (start >= reach) return;
        on = start + 0.05 + 0.07 * chance(own, 100 + 16 * ray + i);
        shift = beside + (chance(own, 300 + 16 * ray + i) < 0.5 ? -1.0 : 1.0) * (0.03 + 0.05 * chance(own, 500 + 16 * ray + i));
    }
    float light = (phase == FADING ? 1.0 - age / style.fades : 1.0) * unrest(0.0);
    float alpha = light * (0.35 + 0.4 * weakness) * (1.0 - 0.7 * start / reach);
    if (alpha <= NOTHING) return;
    int i = int(corner);
    bool first = i == 0 || i == 3, low = i < 2;
    float along = piece.w == 0.0 ? (first ? start + LINE : on - LINE) : on + (first ? -LINE : LINE);
    float across = piece.w == 0.0 ? beside + (low ? -LINE : LINE) : low ? min(beside, shift) - LINE : max(beside, shift) + LINE;
    vec3 side = normalize(cross(spot, abs(spot.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0))), up = cross(spot, side);
    float c = cos(way), s = sin(way);
    gl_Position = place(normalize(spot + side * (along * c - across * s) + up * (along * s + across * c)));
    color = vec4(painted(1, 0.75), alpha);
}
