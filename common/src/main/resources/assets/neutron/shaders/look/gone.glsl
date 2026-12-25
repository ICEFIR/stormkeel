// How much of a thing is gone because it is far off: land at the view distance, where there is no more of it, and a ship only by the air. Needs haze.glsl.
uniform vec3 upWay;         // straight up in the world, seen from the camera
uniform float gone;         // from here on, in blocks, land has faded into the sky; 0 where there is none
uniform int ships;          // so many reach beyond the land one sees, each with the way from the camera's space into her box
uniform mat4 shipBoxes[8];

const float AIR = 3000.0;    // blocks of air until a sixth of a thing's own colour is left

// How far a place is where the game fades its land: as in a standing cylinder, so that from high up the land below is still near.
float fades(vec3 here) {
    float high = dot(here, upWay);
    return max(length(here - high * upWay), abs(high));
}

// How much of the land at a place is gone: all of it at the view distance, where there is no more. The game's own fog is off meanwhile.
float landGone(float far) {
    float edge = clamp(gone * 0.1, 4.0, 64.0);
    return 1.0 - (1.0 - smoothstep(0.85, 1.0, far / gone)) * (1.0 - clamp((far - gone + edge) / edge, 0.0, 1.0));
}

bool ofShip(vec3 here) {
    for (int i = 0; i < ships; i++) {
        vec3 p = (shipBoxes[i] * vec4(here, 1.0)).xyz;
        if (p == clamp(p, 0.0, 1.0)) {
            return true;
        }
    }
    return false;
}

// 0 to 1, for a place that is not the sky.
float farGone(vec3 here) {
    float far = fades(here), faded = landGone(far);
    return faded > 0.0 && ofShip(here) ? haze(max(far - 0.85 * gone, 0.0) / AIR, 0.0) : faded;   // without a step where the land begins to go
}
