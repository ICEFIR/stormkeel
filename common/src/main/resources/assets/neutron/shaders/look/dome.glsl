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
    vec3 near_ = mix(skyTowards, skyHigh, smoothstep(0.0, skyReaches, up));
    vec3 far = mix(skyOpposite, skyHigh, smoothstep(0.0, 0.545, up));
    // A breath of rose, widest at the horizon: from a ship the land ends far below it, and there the belt must not float as a stripe.
    far = mix(far, ROSE, 0.43 * skyBelt * smoothstep(-0.2, 0.0, way.y) * (1.0 - smoothstep(0.0, 0.27, way.y)));
    vec3 fair = mix(far, near_, smoothstep(-0.5, 0.75, side));
    return mix(fair, mix(around, above, smoothstep(0.0, 0.4, up)), rain);
}
