// What a blow does to a shield, for the shields of all peoples. The same is in ShieldWave.java, for what the processor works out.
// It spreads from the place of the hit as a true circle: what counts is the straight distance in blocks, so in every direction it is
// equally fast. How heavy the blow was, from 0 to 1, says how broad it is and how far it runs; its force, from 0 to 1, how bright.
const float SPEED = 60.0;       // blocks in a second
const float FASTER = 0.35;      // so much more for the heaviest
const float LEAST_REACH = 4.0;  // blocks that the lightest one runs
const float FARTHER = 285.0;    // so many more for the heaviest
const float STEPS = 1.65;       // an arrow, a gun of 100 mm and one of 800 are three clear steps
const float LEAST_WIDE = 1.0;
const float WIDER = 5.0;

float hill(float x) { return exp(-x * x); }
float speed(float blow) { return SPEED * (1.0 + FASTER * blow * blow); }
float reach(float blow) { return LEAST_REACH + FARTHER * pow(blow, STEPS); }
float wide(float blow) { return LEAST_WIDE + WIDER * blow; }

// A hit is told as the place and one number: the seconds since, and above them how heavy and how strong it was, in steps of 63 each. Below 0 there is none.
float blowOf(vec4 hit) { return mod(floor(hit.w / 16.0), 64.0) / 63.0; }
float forceOf(vec4 hit) { return floor(hit.w / 1024.0) / 63.0; }
float ageOf(vec4 hit) { return mod(hit.w, 16.0); }

// The crest of the wave: sharp in front, and behind it a soft trail of light if it leaves one.
float crest(float d, float trail) {
    return d > 0.0 ? hill(d / mix(1.0, 0.7, trail)) : mix(hill(d), 0.55 * exp(d / 1.8) + 0.45 * hill(d), trail);
}

// How much light its front still has, how brightly it flashes where it struck, and how a strong one makes all of the shield glow for a moment.
float leftOf(vec4 hit) {
    float share = min(1.0, speed(blowOf(hit)) * ageOf(hit) / reach(blowOf(hit)));
    return (0.35 + 0.65 * forceOf(hit)) * pow(1.0 - share * share, 1.5);
}
float flashOf(vec4 hit, float away) {
    float blow = blowOf(hit);
    return (0.4 + 0.6 * forceOf(hit)) * hill(away / (1.2 + 6.0 * blow)) * (1.0 - smoothstep(0.0, 0.25 + 0.35 * blow, ageOf(hit)));
}
float wholeOf(vec4 hit) { return hit.w < 0.0 ? 0.0 : 0.13 * smoothstep(0.55, 1.0, forceOf(hit)) * exp(-2.5 * ageOf(hit)); }

// How dense its light is so far from the hit, and how pale.
vec2 wave(vec4 hit, float away, float trail) {
    float blow = blowOf(hit), front = speed(blow) * ageOf(hit), w = wide(blow) * (1.0 + 0.5 * front / reach(blow)), left = leftOf(hit), flash = flashOf(hit, away), behind = 9.0 + 17.0 * blow;
    float first = crest((away - front) / w, trail), second = 0.55 * smoothstep(0.5, 0.9, blow) * smoothstep(behind, 1.6 * behind, front) * crest((away - front + behind) / (0.8 * w), trail);
    return vec2(min(1.0, left * (0.9 * first + 0.9 * second) + 0.85 * flash), left * (hill((away - front) / (0.45 * w)) + 0.4 * second) + flash);
}
