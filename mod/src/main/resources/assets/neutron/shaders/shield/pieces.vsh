// Each shield twice: first the pieces that show their back, then those before them.
layout(location = 0) in vec4 corner;  // w: number of the piece
layout(location = 1) in vec4 centre;  // w: kind
layout(location = 2) in vec4 upright; // w: which way its plate turns
layout(location = 3) in vec3 axis;    // zero: it stands still
layout(location = 4) in vec3 plate;   // the middle of its plate

vec4 turned;

vec3 turn(vec3 p) { return p + 2.0 * cross(turned.xyz, cross(turned.xyz, p) + turned.w * p); }

float wave(float away, float age) {
    if (age < 0.0 || age >= 1.0) return 0.0;
    float front = style.waveSpeed * style.hit * (age - 0.5 * age * age);
    float band = max(0.0, 1.0 - abs(away - front) / style.waveWidth);
    float struck = max(0.0, 1.0 - away / style.struckWidth) * max(0.0, 1.0 - 1.6 * age);
    return max(struck, style.waveLight * band * (1.0 - age) * (1.0 - age));
}

void main() {
    gl_Position = NOWHERE;
    color = vec4(0.0);
    read(gl_InstanceID / 2);
    float angle = PI * fract(style.turns * now) * upright.w;
    turned = axis == vec3(0.0) ? vec4(0.0, 0.0, 0.0, 1.0) : vec4(axis * sin(angle), cos(angle));
    vec3 middle = turn(centre.xyz), out_ = turn(upright.xyz), flat_ = normalize(middle);
    vec3 view = eye - middle;
    float seen = dot(view, out_) / max(1.0e-4, length(view));
    if (seen > 0.0 != (gl_InstanceID % 2 == 1)) return;

    int number = int(corner.w), kind = int(centre.w);
    bool tile = kind == 0;
    float chance = chance(number, 0), size = 1.0, drop = 0.0, extra = 0.0, left = 1.0;
    if (phase == RISING) {
        float own = age / style.rises * 1.45 - 0.36 * (flat_.y + 1.0) - (tile ? 0.12 * chance : 0.0);
        if (own <= 0.0) return;
        size = tile ? min(1.0, own * 5.0) : 1.0;
        extra = 0.55 * max(0.0, 1.0 - own * 2.6);
    } else if (phase == FADING) {
        left = clamp(2.0 - 2.0 * age / style.fades + 0.5 * (flat_.y - 1.0), 0.0, 1.0);
    } else if (phase == FAILING) {
        float own = (age - (style.fails - style.pieceFails) * (0.85 * away(failsFrom, flat_) / PI + 0.15 * chance)) / style.pieceFails;
        if (own >= 1.0) return;
        float gone = max(0.0, own);
        extra = 0.5 * max(0.0, 1.0 + 2.5 * min(0.0, own)) * (0.6 + 0.4 * chance);
        left = 1.0 - gone;
        size = 1.0 - 0.35 * gone;
        drop = 0.12 * gone * gone;
    }
    float light = 0.0, glow = 0.0, dim = dot(eye, eye) < 1.0 ? 0.45 : 1.0; // a hit must not blind the crew
    vec3 plateNow = turn(plate);
    for (int i = 0; i < hits; i++) {
        vec4 struck = hit(i);
        light = max(light, style.plate * max(0.0, 1.0 - away(struck.xyz, plateNow) / style.plateWidth) * max(0.0, 1.0 - struck.w / style.hit));
        if (dot(struck.xyz, flat_) <= 0.0) continue;
        float far = away(struck.xyz, flat_);
        light = max(light, wave(far, struck.w / style.hit) * (0.75 + 0.25 * chance));
        glow = max(glow, max(0.0, 1.0 - far / style.glowWidth) * (1.0 - struck.w / style.glow));
    }
    float rim = (1.0 - abs(seen)) * (1.0 - abs(seen));
    float calm = kind == 0 ? rest * (style.tile + style.rim * rim * rim) * (0.6 + 0.8 * chance)
        : kind == 1 ? rest * style.edge * (0.5 + rim) + 0.4 * glow : rest * style.rune + 0.5 * glow;
    float alpha = left * (calm * unrest(chance) + extra * (tile ? 0.35 + 0.65 * rim : 0.8) + 0.95 * light * dim);
    if (alpha <= NOTHING) return;
    vec3 p = mix(middle, turn(corner.xyz), size);
    p.y -= drop;
    gl_Position = place(p);
    color = vec4(painted(kind, min(1.0, (tile ? 1.15 * light : light * light) + 0.4 * extra)), min(0.9, alpha));
}
