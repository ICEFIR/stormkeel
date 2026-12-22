//! What the program accepts. Everything else is refused by name, never guessed at: a real ship stays far inside.
//!
//! | | Limit | Largest ship so far |
//! |---|---|---|
//! | Any part, pivot or link from the origin, at any time | `WIDE`, 4,096 blocks | 300 |
//! | A joint that turns, either way from 0 | `MOST_TURN`, 10,000 degrees | 895 |
//! | Joints between two parts | `DEEPEST`, 64 | about 10 |
//! | Target of an aimed link from the axis it turns about | `NEAREST`, 0.01 blocks at least | 5.8 |
//! | Aims that wait for one another | `NESTED`, 4 | 1 |
//! | Any frame, either way from 0 | `LATEST`, 1,000,000 | 294 |
//! | Cuts of the time, times pairs of parts | `MOST_LOOKS`, 20 million | 0.75 million |
//! | A solid or box at its thinnest | `THIN`, 0.001 blocks at least | 0.0019 |
//!
//! Also: nodes are mirrored but never stretched, links aim about x or y with `aim_axis` 1 or -1, keys of a track rise
//! without jumps, there is at least one stretch, and every part that is compared has solids.
//!
//! Rounding. A number near 4,096 is stored to within 5e-13. A joint adds about six such errors and the error of its
//! angle: 175 radians known to 1e-13, times an arm of at most 8,192 blocks, 8e-10. After 64 joints that is less than
//! 6e-8 blocks. `ROUND` allows 1e-6, 16 times as much, and a test measures it. The direction of an aimed link is
//! uncertain by `ROUND` over the distance of its target; that angle is part of the reach of the link, so a long link
//! with a close target ends as contact and not as clear.

pub const WIDE: f64 = 4096.0;
pub const MOST_TURN: f64 = 10_000.0;
pub const DEEPEST: usize = 64;
pub const NEAREST: f64 = 0.01;
/// A link waits for the aim of whatever carries it or its target. Each level multiplies the work.
pub const NESTED: usize = 4;
pub const THIN: f64 = 1e-3;
pub const LATEST: f64 = 1e6;
pub const MOST_LOOKS: usize = 20_000_000;

/// Depth that two solids may share and still only touch. Every proof keeps it above all rounding.
pub const TOUCH: f64 = 1e-4;
/// Gap up to which two parts that must touch do so, about: up to 0.0003 blocks more cannot be told apart.
pub const NEAR: f64 = 0.01;
/// The most a computed place may be off.
pub const ROUND: f64 = 1e-6;
