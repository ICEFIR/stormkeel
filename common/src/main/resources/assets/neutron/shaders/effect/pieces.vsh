// Where a piece is and how it looks, worked out from its handful, its number and its age. Nothing is remembered from frame to frame.
// With FINISHED it draws nothing: it writes corners in the game's own format for particles, for a shader pack to draw.
const int EACH = 32, ROW = 5, LIGHTS = 8;
uniform samplerBuffer handfuls;     // 4 each: place, birth | way, strength | seed, kind, light of sky + 16 x lamps (0 to 15 each), swirl of its cloud (0 to 1) | way of one tick of a trail, how far it has flown
uniform samplerBuffer shown;        // which handful, how many of its pieces, how much larger these are
uniform samplerBuffer kinds;        // 5 each, as Recipe.Piece.numbers() lists them
uniform vec4 glows[LIGHTS];         // where a flash is, and how far it reaches
uniform vec2 glowing[LIGHTS];       // how bright it is just now, and its birth
uniform mat4 toScreen;
uniform vec3 eye, right, up, sunWay, sunColour, skyColour, groundColour;
uniform float now;
uint mixed(uint x) { x ^= x >> 16; x *= 0x7feb352dU; x ^= x >> 15; x *= 0x846ca68bU; x ^= x >> 16; return x; }
uint number;
float dice(uint n) { return float(mixed(number + n * 0x9E3779B9U) >> 8) / 16777216.0; }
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
#endif

void nothing() {
#ifdef FINISHED
    cornerPlace = vec3(0.0); cornerUv = vec2(0.0); cornerColour = 0U; cornerLight = 0U;
#else
    at = vec2(0.0); colour = vec3(0.0); away = 0.0; gone = 0.0; thick = 1.0; shines = 0.0;
#endif
    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
}

void main() {
    int piece = gl_VertexID / 6, inHand = piece % EACH;
    vec4 show = texelFetch(shown, piece / EACH);
    float keep = clamp(show.y - float(inHand), 0.0, 1.0);
    int h = int(show.x) * 4;
    vec4 h0 = texelFetch(handfuls, h), h1 = texelFetch(handfuls, h + 1), h2 = texelFetch(handfuls, h + 2), h3 = texelFetch(handfuls, h + 3);
    int row = int(h2.y) * ROW;
    vec4 k0 = texelFetch(kinds, row), k1 = texelFetch(kinds, row + 1), k2 = texelFetch(kinds, row + 2), k3 = texelFetch(kinds, row + 3), k4 = texelFetch(kinds, row + 4);
    number = mixed(uint(h2.x) * 32U + uint(inHand));
    float lamps = floor(h2.z / 16.0) / 15.0, open = mod(h2.z, 16.0) / 15.0;
    float s = h1.w, t = now - h0.w, life = (k2.w + k3.x * dice(1U)) * (k2.w > 20.0 ? min(1.0, 0.3 + 0.7 * s) : 1.0);
    bool torn = k4.x < 0.0;                                // what falls was torn off: the fire is whole for a moment, then its rim flies in squares
    if (torn) { t -= 3.0; life = max(1.0, life - 3.0); }
    // A trail: each piece is left behind somewhere on the way of one tick, at the moment when whatever flies is drawn there.
    float onWay = length(h3.xyz) > 0.0 ? dice(25U) : 0.0;
    if (length(h3.xyz) > 0.0) t -= 1.0 - onWay;
    float share = t / life;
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
    float out_ = dice(12U), slows = -log(k1.w), far = min(t, (1.0 - exp(-slows * t)) / slows);     // never farther than unbraked, however it is rounded
    float fast = dice(13U), thin = 1.0 - 0.4 * fast * clamp(k0.w - 1.0, 0.0, 1.0);     // what is thrown far out makes a point
    vec3 speed = way * (k0.z + k0.w * fast) + (k1.z > 0.5 ? aside : side * thin) * (k1.x + k1.y * dice(11U));
    vec3 place = way * (k0.x + k0.y * out_) + speed * far;
    float carried = t - 20.0 * (1.0 - exp(-t / 20.0));     // it takes the air a second to get hold of it
    float air = cloud;                                      // the same for a whole cloud, and another for the next one
    float flown = h3.w - onWay * length(h3.xyz);            // so that the next tick goes on where this one ends
    vec3 at_ = length(h3.xyz) > 0.0 ? vec3(flown) : place;
    vec3 swirl = vec3(sin(at_.y * 0.31 + at_.z * 0.17 + air), 0.6 * sin(at_.x * 0.23 - at_.z * 0.29 + air * 1.7), sin(at_.y * 0.27 - at_.x * 0.19 + air * 2.3));
    place += carried * (vec3(0.0, k4.x * (0.6 + 0.8 * dice(21U)), 0.0) + k4.y * swirl);
    float turn = 6.2832 * dice(14U) + t * 0.11;
    place += 0.27 * (1.0 - exp(-t / 20.0)) * vec3(cos(turn), sin(turn), sin(turn * 0.7));
    vec3 middle = h0.xyz - onWay * h3.xyz + s * place;
    float dist = distance(eye, middle);
    float size = s * thin * (k0.y > 0.0 ? 1.0 - 0.4 * out_ : 1.0) * mix(k2.x, k2.y + k2.z * dice(15U), 1.0 - exp(-share / 0.18));
    size = min(size * show.z, 0.12 * dist) * keep * smoothstep(0.5, 1.5, dist);     // no piece ever fills the picture
    vec2 corner = vec2[6](vec2(-1, -1), vec2(1, -1), vec2(1, 1), vec2(-1, -1), vec2(1, 1), vec2(-1, 1))[gl_VertexID % 6];
    vec3 where = middle + (right * corner.x + up * corner.y) * size;

    // Its own colour: fire that goes out, or cools to warm grey smoke, which glows longest in the middle of the cloud and here and there outside.
    // The rim and the back of the cloud are out of the fire first, so dark smoke breaks through there, and in many places.
    float cools = min((k3.y + k3.z * dice(22U)) * (1.3 - 0.6 * min(1.0, wide)) * (0.65 + 0.5 * fast), life), cooled = min(1.0, t / max(cools, 0.01));
    vec3 smoke = (0.85 + 0.3 * dice(16U)) * mix(0.42, 0.86, min(1.0, t / 70.0)) * vec3(1.0, 0.92, 0.80), fire;
    float hot;
    bool crystal = k3.w > 3.5, steam = k3.w > 2.5 && !crystal;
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
    float lit = steam && k4.z > 0.0 ? exp(-t / k4.z) : 0.0;     // by the core that has just gone through it
    float flash = 0.0;
    for (int i = 0; i < LIGHTS; i++)
        if (glowing[i].x > 0.0 && h0.w < glowing[i].y) flash = max(flash, glowing[i].x * clamp(1.6 * (1.0 - distance(glows[i].xyz, middle) / glows[i].w), 0.0, 1.0));     // not on what the same shot has thrown out
    float whole = torn ? 0.15 : 0.65, thins = steam ? 0.12 : 0.55;     // steam gets gaps early, and more of them until it is gone
    float apart = k3.w > 0.5 && !steam ? clamp((share - whole) / (1.0 - whole), 0.0, 1.0) : clamp((share - thins) / (1.0 - thins), 0.0, 1.0) * (1.0 - hot);     // fire that goes out breaks into squares as well

    vec2 on = corner * 0.5 + 0.5;
    if (dice(17U) < 0.5) on.x = 1.0 - on.x;
    on = (floor(vec2(dice(18U), dice(24U)) * 2.0) + on) / 2.0;     // one of four shapes
#ifdef FINISHED
    cornerPlace = where - eye;
    cornerUv = vec2(on.x, (floor(apart * 6.99) + on.y) / 7.0);
    smoke = mix(smoke, vec3(0.78, 0.96, 1.0), lit);
    uvec3 bytes = uvec3(clamp(mix(mix(smoke, fire, sqrt(hot)), vec3(0.95, 0.55, 0.22), 0.7 * flash * (1.0 - hot)), 0.0, 1.0) * 255.0);
    cornerColour = bytes.r | bytes.g << 8U | bytes.b << 16U | 0xFF000000U;
    cornerLight = uint(max(max(hot, max(lit, 0.7 * flash)), max(lamps, k4.w * (1.0 - share) * open)) * 240.0) | uint(open * 240.0) << 16U;
    gl_Position = vec4(0.0);
#else
    at = on;
    // A puff is round, and it lies on the side of a round cloud: both tell where its light comes from.
    vec3 normal = normalize(0.45 * normalize(eye - middle) + 0.6 * (right * corner.x + up * corner.y) + 0.8 * aside * min(1.0, wide));
    vec3 light = open * (mix(groundColour, skyColour, normal.y * 0.5 + 0.5) + sunColour * max(0.0, dot(normal, sunWay) * 0.75 + 0.25)) + lamps * vec3(0.5, 0.4, 0.28);
    if (steam) light = max(vec3(0.95, 1.12, 1.2) * lit, mix(light, open * (0.75 * skyColour + 0.6 * sunColour) + lamps * vec3(0.5, 0.4, 0.28), 0.55));     // light goes through it
    light = mix(light, vec3(1.45, 0.95, 0.45), flash);
    colour = mix(smoke * light, fire, hot);
    away = dist; gone = apart; thick = max(0.3, size); shines = hot;
    gl_Position = toScreen * vec4(where, 1.0);
#endif
}
