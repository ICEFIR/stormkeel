// Where a piece is and how it looks, worked out from its handful, its number and its age. Nothing is remembered from frame to frame.
// With FINISHED it draws nothing: it writes corners in the game's own format for particles, for a shader pack to draw.
const int ROW = 5, LIGHTS = 8;
uniform samplerBuffer handfuls;     // 4 each: place, birth | way, strength | seed, kind, light of sky + 16 x lamps (0 to 15 each), swirl of its cloud (0 to 1) | way of one tick of a trail, how far it has flown
uniform samplerBuffer shown;        // which handful, how many of its pieces, how much larger these are, since when it is clear, if it is old steam
uniform int each, first;            // so many pieces has every handful drawn now, and where these begin in the list
uniform samplerBuffer kinds;        // 5 each, as Recipe.Piece.numbers() lists them
uniform vec4 glows[LIGHTS];         // where a flash is, and how far it reaches
uniform vec2 glowing[LIGHTS];       // how bright it is just now, and its birth
uniform mat4 toScreen;
uniform vec3 eye, right, up, sunWay, sunColour, skyColour, groundColour;
uniform float now;
uint mixed(uint x) { x ^= x >> 16; x *= 0x7feb352dU; x ^= x >> 15; x *= 0x846ca68bU; x ^= x >> 16; return x; }
uint number;
float dice(uint n) { return float(mixed(number + n * 0x9E3779B9U) >> 8) / 16777216.0; }
float some(float cell) { return float(mixed(uint(int(cell))) >> 8) / 16777216.0; }     // for one length of a band, whoever asks
float bell(uint n) { return (dice(n) + dice(n + 1U) + dice(n + 2U) - 1.5) * 2.0; }     // about as wide as 1

#ifdef FINISHED
out vec3 cornerPlace;
out vec2 cornerUv;
flat out uint cornerColour;
flat out uint cornerLight;
#else
out vec2 at;
out vec3 colour;
out float away;
flat out float gone;                // how far it has fallen apart, 0 to 1
flat out float thick;               // in blocks, to be soft at walls
flat out float shines;
flat out float even;
flat out float dense;
out vec3 splinter;
#endif

void nothing() {
#ifdef FINISHED
    cornerPlace = vec3(0.0); cornerUv = vec2(0.0); cornerColour = 0U; cornerLight = 0U;
#else
    at = vec2(0.0); colour = vec3(0.0); away = 0.0; gone = 0.0; thick = 1.0; shines = 0.0; even = 0.0; dense = 1.0; splinter = vec3(0.0);
#endif
    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
}

#ifdef FINISHED
// After which share of its life a quarter of one tick of a band breaks: for the band itself and for the splinters that lie in it.
float breaksAt(float quarter, vec4 step) { return 0.25 + 0.65 * some(floor((step.w - (0.875 - 0.25 * quarter) * length(step.xyz)) * 2.5)); }

// All light, in the last row of the pack's picture; `texel` counts there: a splinter from 0, 0 and beside it plain light, above them a core of a band, each 32 wide.
void finish(vec3 from, vec2 texel, vec3 light) {
    cornerPlace = from; cornerUv = vec2(texel.x / 64.0, (7.0 + texel.y / 64.0) / 8.0);
    uvec3 bytes = uvec3(clamp(light, 0.0, 1.0) * 255.0);
    cornerColour = bytes.r | bytes.g << 8U | bytes.b << 16U | 0xFF000000U; cornerLight = 240U | 240U << 16U;
    gl_Position = vec4(0.0);
}
#endif

void main() {
    int piece = gl_VertexID / 6, inHand = piece % each;
    vec4 show = texelFetch(shown, first + piece / each);
    float keep = clamp(show.y - float(inHand), 0.0, 1.0);
    int h = int(show.x) * 4;
    vec4 h0 = texelFetch(handfuls, h), h1 = texelFetch(handfuls, h + 1), h2 = texelFetch(handfuls, h + 2), h3 = texelFetch(handfuls, h + 3);
    int row = int(h2.y) * ROW;
    vec4 k0 = texelFetch(kinds, row), k1 = texelFetch(kinds, row + 1), k2 = texelFetch(kinds, row + 2), k3 = texelFetch(kinds, row + 3), k4 = texelFetch(kinds, row + 4);
    number = mixed(uint(h2.x) * 16U + uint(inHand));
    float lamps = floor(h2.z / 16.0) / 15.0, open = mod(h2.z, 16.0) / 15.0;
    float s = h1.w, t = now - h0.w, life = (k2.w + k3.x * dice(1U)) * (k2.w > 20.0 ? min(1.0, 0.3 + 0.7 * s) : 1.0);
    bool shard = k3.w > 4.5, torn = k4.x < 0.0 && !shard;                                // what falls was torn off: the fire is whole for a moment, then its rim flies in squares
    if (torn) { t -= 3.0; life = max(1.0, life - 3.0); }
    if (k3.w > 6.5) {      // dust: grains of light round a trail, each goes out at once and at a time of its own, most of them soon
        float on = dice(1U), age = now - h0.w - on, lives = dice(2U), flown = h3.w - (1.0 - on) * length(h3.xyz), dist, size;
        if (age < 0.0 || age > k2.w + k3.x * lives * lives * lives || keep < 1.0) { nothing(); return; }
        vec3 off = vec3(bell(3U), bell(6U), bell(9U)), air = vec3(sin(flown * 0.31 + off.x * 2.0), 0.6 * sin(flown * 0.23 + 1.7 + off.z * 2.0), sin(flown * 0.27 + 2.3 + off.y * 2.0));
        vec3 there = h0.xyz - (1.0 - on) * h3.xyz + off * (k1.x + k1.y * (1.0 - exp(-age / 9.0))) + age * k4.y * air;
        dist = distance(eye, there); size = max(mix(k2.y, k2.y + k2.z, dice(12U)), 0.0011 * dist);
        vec2 corner = vec2[6](vec2(-1, -1), vec2(1, -1), vec2(1, 1), vec2(-1, -1), vec2(1, 1), vec2(-1, 1))[gl_VertexID % 6];
        float hue = dice(13U);
        vec3 light = hue < 0.55 ? mix(vec3(0.20, 0.50, 1.0), vec3(0.36, 0.76, 1.0), hue / 0.55) : hue < 0.93 ? vec3(0.62, 0.92, 1.0) : vec3(1.0, 0.99, 0.95);
        there += (right * corner.x + up * corner.y) * size;
#ifdef FINISHED
        finish(there - eye, vec2(48.0, 16.0) + 8.0 * corner, light);
#else
        at = vec2(0.0); colour = light; away = dist; gone = 0.0; thick = 1.0; shines = 1.0; even = 1.0; dense = 1.0; splinter = vec3(0.0, 0.0, -2.0);
        gl_Position = toScreen * vec4(there, 1.0);
#endif
        return;
    }
    if (k3.w > 5.5) {
        float quarter = float(inHand), since = now - h0.w, from = quarter / 4.0, to = min((quarter + 1.0) / 4.0, since);
        if (quarter > 3.5 || to <= from) { nothing(); return; }
        vec2 corner = vec2[6](vec2(-1, 0), vec2(1, 0), vec2(1, 1), vec2(-1, 0), vec2(1, 1), vec2(-1, 1))[gl_VertexID % 6];
        float on = mix(from, to, corner.y), age = since - on, flown = h3.w - (1.0 - on) * length(h3.xyz), old = clamp(age / (k2.w + k3.x), 0.0, 1.0);
        vec3 there = h0.xyz - (1.0 - on) * h3.xyz, air = vec3(sin(flown * 0.31), 0.6 * sin(flown * 0.23 + 1.7), sin(flown * 0.27 + 2.3));
        there += (age - 20.0 * (1.0 - exp(-age / 20.0))) * k4.y * air;
        vec3 across = normalize(cross(h3.xyz, eye - there));
        float dist = distance(eye, there), size = max((k2.y + (k2.x - k2.y) * exp(-old * 5.0)) * (1.0 + 0.16 * sin(flown * 0.9) * smoothstep(0.0, 0.3, old)), 0.0009 * dist);
#ifdef FINISHED
        // Only its core. A pack knows no single cells, so here each piece is a length that breaks as a whole, all its corners at once.
        float whole = (since - from - 0.125) / (k2.w + k3.x), left = breaksAt(quarter, h3) - whole;
        if ((k1.z > 0.5 ? left : 1.0 - whole) <= 0.0) { nothing(); return; }
        there += across * corner.x * size * (0.22 + 0.2 * exp(-old * 9.0) + 0.2 * (1.0 - smoothstep(0.0, 0.07, left)));
        finish(there - eye, vec2(16.0 + 16.0 * corner.x, 32.0 + 4.0 * floor(5.0 * dice(1U)) + 16.0 * corner.y), mix(vec3(0.42, 0.90, 1.0), vec3(1.0, 0.99, 0.95), clamp(exp(-old * 9.0) + 1.0 - smoothstep(0.0, 0.07, left), 0.0, 1.0)));
        return;
#else
        there += across * corner.x * size;
        at = vec2(corner.x, flown); colour = vec3(1.0); away = dist; gone = 0.0; thick = 1.0; shines = 1.0; even = 0.0; dense = 0.9;
        splinter = vec3(old, k4.w > 0.5 ? 2.0 : k1.z, -1.0);
        gl_Position = old >= 1.0 ? vec4(2.0, 2.0, 2.0, 1.0) : toScreen * vec4(there, 1.0);
        return;
#endif
    }
    // A trail: each piece is left behind somewhere on the way of one tick, at the moment when whatever flies is drawn there.
    float onWay = length(h3.xyz) > 0.0 ? dice(25U) : 0.0;
    if (length(h3.xyz) > 0.0) t -= 1.0 - onWay;
    float waits = 0.0;                                      // a splinter of a band comes loose where and when that breaks
    if (shard && k4.z > 0.0) {
#ifdef FINISHED
        waits = k4.z * breaksAt(min(3.0, floor(4.0 * (1.0 - onWay))), h3);
#else
        waits = k4.z * (0.25 + 0.65 * some(floor((h3.w - onWay * length(h3.xyz)) * 2.5)));
#endif
        if (t < waits) { nothing(); return; }
    }
    float share = (t - waits) / life;
    if (t < 0.0 || share >= 1.0 || keep <= 0.0) { nothing(); return; }

    // Where: braked by the air, then carried by it.
    vec3 way = h1.xyz, side = vec3(bell(2U), bell(5U), bell(8U));
    side -= way * dot(side, way);
    float wide = length(side);
    vec3 aside = side / max(wide, 0.001);
    // No single puff flies off by itself, and none pile up at one distance. Every cloud bulges in ways of its own.
    float cloud = 6.2832 * h2.w, bulge = sin(2.1 * aside.x + cloud) + sin(2.6 * aside.y + 1.9 * cloud) + sin(2.3 * aside.z + 3.1 * cloud);
    wide = 1.7 * (1.0 - exp(-wide / 1.2)) * (1.0 + 0.27 * bulge);
    side = aside * wide;
    float out_ = dice(12U), slows = -log(k1.w), moves = t - waits, far = min(moves, (1.0 - exp(-slows * moves)) / slows);     // never farther than unbraked, however it is rounded
    float fast = dice(13U), thin = 1.0 - 0.4 * fast * clamp(k0.w - 1.0, 0.0, 1.0);     // what is thrown far out makes a point
    vec3 speed = way * (k0.z + k0.w * fast) + (k1.z > 0.5 ? aside : side * thin) * (k1.x + k1.y * dice(11U));
    vec3 place = way * (k0.x + k0.y * out_) + speed * far;
    float carried = moves - 20.0 * (1.0 - exp(-moves / 20.0));     // it takes the air a second to get hold of it
    float air = cloud;                                      // the same for a whole cloud, and another for the next one
    float flown = h3.w - onWay * length(h3.xyz);            // so that the next tick goes on where this one ends
    vec3 at_ = length(h3.xyz) > 0.0 ? vec3(flown) : place;
    vec3 swirl = vec3(sin(at_.y * 0.31 + at_.z * 0.17 + air), 0.6 * sin(at_.x * 0.23 - at_.z * 0.29 + air * 1.7), sin(at_.y * 0.27 - at_.x * 0.19 + air * 2.3));
    place += carried * (vec3(0.0, k4.x * (0.6 + 0.8 * dice(21U)), 0.0) + k4.y * swirl);
    float turn = 6.2832 * dice(14U) + t * 0.11;
    place += (shard ? 0.0 : 0.27) * (1.0 - exp(-t / 20.0)) * vec3(cos(turn), sin(turn), sin(turn * 0.7));
    bool crystal = k3.w > 3.5 && !shard, steam = k3.w > 2.5 && k3.w < 3.5;
    vec3 middle = h0.xyz - onWay * h3.xyz + s * place;
    float dist = distance(eye, middle);
    float size = s * thin * (k0.y > 0.0 ? 1.0 - 0.4 * out_ : 1.0) * mix(k2.x, k2.y + k2.z * dice(15U), 1.0 - exp(-share / 0.18));
    size = min(size * show.z, 0.12 * dist) * keep * smoothstep(0.5, 1.5, dist);     // no piece ever fills the picture
    float glint = 0.0;
    if (shard) {      // it catches the light once; what is left in the end is a point that glitters
        float when = 0.12 + 0.45 * dice(26U), since = share - when;
        glint = exp(-since * since * 900.0);
        float last = smoothstep(0.55, 0.75, share), blinks = step(0.55, dice(30U + uint(t / 3.0)));
        size *= (1.0 - 0.6 * share) * mix(1.0, 0.4 * blinks, last) * (1.0 + 0.5 * glint) * (1.0 - smoothstep(0.93, 1.0, share));
        float breaks = waits > 0.0 ? exp(-moves / 1.5) : 0.0;     // light that turns into crystal
        size *= 1.0 + 0.5 * breaks;
        size = max(size, 0.0013 * dist * step(0.001, size));
        glint = max(max(glint, last), breaks);
    }
#ifndef FINISHED
    float clear = max(0.0, now - show.w);
    if (steam) size *= 1.0 + 0.7 * smoothstep(0.1, 1.0, share);     // it spreads as it gets thinner
#endif
    vec2 corner = vec2[6](vec2(-1, -1), vec2(1, -1), vec2(1, 1), vec2(-1, -1), vec2(1, 1), vec2(-1, 1))[gl_VertexID % 6];
    vec3 where = middle + (right * corner.x + up * corner.y) * size;

    // Its own colour: fire that goes out, or cools to warm grey smoke, which glows longest in the middle of the cloud and here and there outside.
    // The rim and the back of the cloud are out of the fire first, so dark smoke breaks through there, and in many places.
    float cools = min((k3.y + k3.z * dice(22U)) * (1.3 - 0.6 * min(1.0, wide)) * (0.65 + 0.5 * fast), life), cooled = min(1.0, t / max(cools, 0.01));
    vec3 smoke = (0.85 + 0.3 * dice(16U)) * mix(0.42, 0.86, min(1.0, t / 70.0)) * vec3(1.0, 0.92, 0.80), fire;
    float hot;
    if (steam) smoke = (0.9 + 0.15 * dice(16U)) * vec3(0.90, 0.94, 0.98);
    if (k3.w > 0.5 && !steam) {
        float late = torn ? 0.35 + 0.65 * share : share * (k3.w > 1.5 && !crystal ? 0.35 : 1.0);
        fire = late < 0.5 ? mix(vec3(1.0, 0.97, 0.82), vec3(1.0, 0.66, 0.2), late * 2.0) : mix(vec3(1.0, 0.66, 0.2), vec3(0.9, 0.3, 0.06), late * 2.0 - 1.0);
        if (crystal) fire = late < 0.5 ? mix(vec3(1.0, 1.0, 0.94), vec3(0.62, 0.93, 1.0), late * 2.0) : mix(vec3(0.62, 0.93, 1.0), vec3(0.35, 0.60, 1.0), late * 2.0 - 1.0);
        hot = 1.0;
    } else {
        float heart = k4.z > 0.0 ? exp(-t / k4.z) * smoothstep(0.35, 1.0, 1.3 * dice(23U) + 0.5 * (1.0 - wide)) : 0.0;
        fire = mix(vec3(0.95, 0.3, 0.05), vec3(1.0, 0.85, 0.5), 1.0 - cooled);
        hot = max(1.0 - smoothstep(0.4, 1.0, cooled), steam ? 0.0 : 0.85 * heart);
    }
    if (shard) {      // it tumbles, and catches the light when it lies flat
        float which = dice(29U);      // most are pale cyan, some ivory, and a breath of rose and gold
        fire = which < 0.90 ? vec3(0.38, 0.86, 1.0) : which < 0.97 ? vec3(1.0, 0.97, 0.88) : which < 0.985 ? vec3(1.0, 0.80, 0.84) : vec3(1.0, 0.87, 0.58);
        bool bursts = k2.w + k3.x < 12.0;      // light that shoots out of an opening: long, slim, white at once
        if (bursts) glint = 1.0 - 0.6 * share;
        smoke = fire; fire = mix(fire, vec3(1.0, 1.0, 0.97), glint); hot = mix(0.9, 1.0, glint);
    }
    float lit = steam && k4.z > 0.0 ? exp(-t / k4.z) : 0.0;     // by the core that has just gone through it
    float flash = 0.0;
    for (int i = 0; i < LIGHTS; i++)
        if (glowing[i].x > 0.0 && h0.w < glowing[i].y) flash = max(flash, glowing[i].x * clamp(1.6 * (1.0 - distance(glows[i].xyz, middle) / glows[i].w), 0.0, 1.0));     // not on what the same shot has thrown out
    float whole = torn ? 0.15 : 0.65, thins = steam ? 0.12 : 0.55;     // steam gets gaps early, and more of them until it is gone
    float apart = k3.w > 0.5 && !steam ? clamp((share - whole) / (1.0 - whole), 0.0, 1.0) : clamp((share - thins) / (1.0 - thins), 0.0, 1.0) * (1.0 - hot);     // fire that goes out breaks into squares as well

    vec2 on = corner * 0.5 + 0.5;
    if (dice(17U) < 0.5) on.x = 1.0 - on.x;
    on = (floor(vec2(dice(18U), dice(24U)) * 2.0) + on) / 2.0;     // one of four shapes
    float turned = 0.0, slim = 0.0;
    if (shard) {     // it lies along its way at first, and turns slowly from there
        vec3 lies = length(h3.xyz) > 0.0 ? h3.xyz : speed;
        bool bursts = k2.w + k3.x < 12.0;
        turned = -atan(dot(lies, right), dot(lies, up)) + (dice(28U) - 0.5) * (bursts ? 0.0 : 0.22) * moves;
        slim = bursts ? 0.16 : 0.15 + 0.11 * abs(cos(6.2832 * dice(27U) + 0.12 * moves));
    }
#ifdef FINISHED
    if (shard) {
        float c = cos(turned), d = sin(turned);
        where = middle + size * (corner.x * slim * (c * right + d * up) + corner.y * (c * up - d * right));
        finish(where - eye, 16.0 + 16.0 * corner, mix(0.8 * smoke, fire, hot));
        return;
    }
    cornerPlace = where - eye;
    cornerUv = vec2(on.x, (floor(apart * 6.99) + on.y) / 8.0);
    smoke = mix(smoke, vec3(0.78, 0.96, 1.0), lit);
    uvec3 bytes = uvec3(clamp(mix(mix(smoke, fire, sqrt(hot)), vec3(0.95, 0.55, 0.22), 0.7 * flash * (1.0 - hot)), 0.0, 1.0) * 255.0);
    cornerColour = bytes.r | bytes.g << 8U | bytes.b << 16U | 0xFF000000U;
    cornerLight = uint(max(max(hot, max(lit, 0.7 * flash)), max(lamps, k4.w * (1.0 - share) * open)) * 240.0) | uint(open * 240.0) << 16U;
    gl_Position = vec4(0.0);
#else
    at = on;
    splinter = vec3(0.0);
    dense = clear > 0.0 ? min(0.99, floor(8.0 * mix(1.0, 0.6 * (1.0 - share), min(1.0, clear / 12.0)) + 0.99) / 8.0) : 1.0;
    if (shard) { at = corner; apart = 0.0; splinter = vec3(cos(turned), sin(turned), slim); }
    if (steam) apart = clear > 0.0 ? 0.0 : clamp((share - 0.75) / 0.25, 0.0, 1.0);
    // A puff is round, and it lies on the side of a round cloud: both tell where its light comes from.
    vec3 normal = normalize(0.45 * normalize(eye - middle) + 0.6 * (right * corner.x + up * corner.y) + 0.8 * aside * min(1.0, wide));
    vec3 light = open * (mix(groundColour, skyColour, normal.y * 0.5 + 0.5) + sunColour * max(0.0, dot(normal, sunWay) * 0.75 + 0.25)) + lamps * vec3(0.5, 0.4, 0.28);
    if (steam) {
        // Light goes through it. Fresh it is white by all the light there is; later it has the colours of the sky, and of the sun on the side of the sun.
        vec3 later = open * (0.8 * skyColour + sunColour * (0.3 + 1.1 * max(0.0, dot(normal, sunWay)))) + lamps * vec3(0.5, 0.4, 0.28);
        light = max(vec3(0.95, 1.12, 1.2) * lit, mix(later, vec3(1.35 * max(later.r, max(later.g, later.b))), k4.w * (1.0 - share) * (1.0 - share)));
    }
    light = mix(light, vec3(1.45, 0.95, 0.45), flash);
    colour = mix(smoke * light, fire, hot);
    away = dist; gone = apart; thick = max(0.3, size); shines = hot; even = steam ? 0.6 : 0.0;
    gl_Position = toScreen * vec4(where, 1.0);
#endif
}
