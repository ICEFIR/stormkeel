// How much haze lies before something. The only place where this is said: far land, near land and ships fade alike.
// `thick`: its distance over that of the haze, which may be more than 1. `edge`: its distance over the reach, where all has
// gone; only the last part before it closes the view. `FarLand.haze` in Java is the same.
float haze(float thick, float edge) {
    return mix(1.0 - exp(-1.8225 * thick * thick), 1.0, smoothstep(0.85, 1.0, edge));
}
