// The sky of our own: which colour it has in a direction. The same for the sky itself and for all that fades into it. Its colours come from SkyTable, by the height of the sun.
uniform vec3 sun;           // to the sun in the world, one long, y is up; below the horizon at night
uniform vec3 skyHigh;       // overhead
uniform vec3 skyTowards;    // low over the horizon on the side of the sun, and on the other
uniform vec3 skyOpposite;
uniform float skyReaches;   // the height at which the low colour towards the sun has gone over into the high one; like all heights here the sine of the angle
uniform float skyBelt;      // how strong the pale rose belt opposite the sun is
uniform float rain;
uniform vec3 above;         // the game's own colours of sky and fog, for rain and thunder
uniform vec3 around;

const vec3 ROSE = vec3(0.84, 0.665, 0.65);

vec3 skyNow(vec3 way) {
    float up = max(way.y, 0.0), side = dot(normalize(way.xz + 1e-5), normalize(sun.xz + 1e-5));
    vec3 low_ = skyTowards;
    if (skyBelt > 0.0) {
        // While the sun is low its gold is only round it, and turns to rose before it is blue on the other side. Under the horizon, where a ship looks into the deep, the air lies in shade: cooler the farther down, and least below the sun.
        float close = dot(way, normalize(vec3(sun.x, max(sun.y, 0.0) * 0.5, sun.z)));
        vec3 rose = ROSE * vec3(1.0, 0.86, 0.93) * dot(skyTowards, vec3(0.46, 0.76, 0.31));
        low_ = mix(low_, mix(rose, low_, smoothstep(0.45, 0.97, close)), skyBelt);
        low_ = mix(low_, mix(rose, skyOpposite, 0.55) * 0.93, 0.75 * skyBelt * (1.0 - smoothstep(-0.75, 0.02, way.y)) * (1.0 - 0.55 * smoothstep(0.6, 1.0, close)));
    }
    vec3 near_ = mix(low_, skyHigh, smoothstep(0.0, skyReaches, up));
    vec3 far = mix(skyOpposite, skyHigh, smoothstep(0.0, 0.545, up));
    // A breath of rose, widest at the horizon: from a ship the land ends far below it, and there the belt must not float as a stripe.
    far = mix(far, ROSE, 0.43 * skyBelt * smoothstep(-0.2, 0.0, way.y) * (1.0 - smoothstep(0.0, 0.27, way.y)));
    vec3 fair = mix(far, near_, smoothstep(-0.5, 0.75 + 0.12 * skyBelt, side));
    return mix(fair, mix(around, above, smoothstep(0.0, 0.4, up)), rain);
}
