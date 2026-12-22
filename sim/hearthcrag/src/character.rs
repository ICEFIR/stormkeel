//! A walking capsule. On deck its state lives in ship coordinates, so a ship that rolls, turns or
//! climbs cannot shake it loose; in the air it moves in world space with the speed it left with.

use glam::{DQuat, DVec3};
use neutron_sim::handles::SlotHandle;

use crate::body::{Body, Env};
use crate::contact::{Rigid, ball_touches};
use crate::grid::Shape;
use crate::ground::Piece;
use crate::world::{MAX_SPEED, TICK, World};

const RADIUS: f64 = 0.3;
const HEIGHT: f64 = 1.8;
const BALLS: usize = 5;
/// Tallest ledge walked up or down without jumping.
const STEP: f64 = 1.01;
/// Cosine of the steepest footing, about 50 degrees.
const FOOTING: f64 = 0.64;
/// Fastest walk that is taken seriously, m/s.
const MAX_WALK: f64 = 50.0;
/// Jump that clears one and a quarter blocks at normal gravity, m/s.
const JUMP: f64 = 4.95;

#[derive(Clone, Debug)]
pub struct Character {
    /// Ship that carries the character. `None` means terrain or air.
    pub aboard: Option<SlotHandle>,
    pub grounded: bool,
    /// Centre of the lowest ball: host coordinates of the ship when aboard, else world.
    pub pos: DVec3,
    /// World velocity while in the air.
    pub vel: DVec3,
    /// Walking velocity asked for, on the axes of whatever carries the character.
    pub wish: DVec3,
    pub jump: bool,
}

type Poses<'a> = &'a [Option<(DVec3, DQuat)>];

/// Something solid nearby.
#[derive(Clone, Copy)]
pub(crate) struct Obstacle {
    /// The ship, or `None` for the terrain.
    owner: Option<SlotHandle>,
    /// From the obstacle's hull space to the space the character moves in.
    frame: Rigid,
}

/// Memory for looking around, reused from character to character.
#[derive(Default)]
pub(crate) struct Near {
    around: Vec<Obstacle>,
    ships: Vec<SlotHandle>,
    /// The ground around the character.
    ground: Piece,
}

impl Near {
    /// Copies the ground that a character may touch on its way between two places.
    fn look(&mut self, world: &World, from: DVec3, to: DVec3) {
        let room = (to - from).abs() + 4.0;
        self.ground.cut(&world.terrain, from - room, from + room);
    }
}

/// The obstacles around a character and the world they are in.
#[derive(Clone, Copy)]
struct Around<'w> {
    world: &'w World,
    ground: &'w Piece,
    list: &'w [Obstacle],
}

impl<'w> Around<'w> {
    fn iter(self) -> impl Iterator<Item = (usize, &'w Obstacle, &'w Shape)> {
        let shape = |o: &Obstacle| match o.owner {
            Some(h) => &self.world.get(h).unwrap().hull.shape,
            None => &self.ground.shape,
        };
        self.list
            .iter()
            .enumerate()
            .map(move |(i, o)| (i, o, shape(o)))
    }
}

impl Character {
    /// Drops a character into the world with its feet at `feet`.
    pub fn new(feet: DVec3) -> Self {
        Self {
            aboard: None,
            grounded: false,
            pos: feet + DVec3::Y * RADIUS,
            vel: DVec3::ZERO,
            wish: DVec3::ZERO,
            jump: false,
        }
    }

    /// Puts the feet at a host coordinate of a ship.
    pub fn on_deck(ship: SlotHandle, feet: DVec3) -> Self {
        Self {
            aboard: Some(ship),
            grounded: true,
            ..Self::new(feet)
        }
    }

    pub fn world_pos(&self, world: &World) -> DVec3 {
        self.aboard
            .and_then(|h| world.get(h))
            .map_or(self.pos, |b| b.host_to_world(self.pos))
    }

    /// Leaves the ship with the speed of the deck underfoot.
    pub fn step_off(&mut self, ship: &Body) {
        self.pos = ship.host_to_world(self.pos);
        self.vel = ship.velocity_at(self.pos);
        self.aboard = None;
        self.grounded = false;
    }

    /// After a split, stays with whichever part still holds the block underfoot.
    pub(crate) fn follow_split(&mut self, world: &World, old: SlotHandle, severed: &[SlotHandle]) {
        let nothing = Piece::default();
        let holds = |h: &SlotHandle| {
            let hull = &world.get(*h).unwrap().hull;
            let obstacle = Obstacle {
                owner: Some(*h),
                frame: host_frame(hull.origin),
            };
            let (list, ground) = (&[obstacle], &nothing);
            let around = Around {
                world,
                ground,
                list,
            };
            ground_below(around, self.pos, 0.2).is_some()
        };
        self.aboard = std::iter::once(&old)
            .chain(severed)
            .find(|h| holds(h))
            .copied()
            .or(Some(old));
    }

    pub(crate) fn step(&mut self, world: &World, env: &Env, before: Poses, near: &mut Near) {
        if !self.pos.is_finite() {
            // Nowhere is no place to be; the host has to say where.
            return;
        }
        if self.grounded {
            self.walk(world, near);
        } else {
            self.fall(world, env, before, near);
        }
        self.jump = false;
    }

    /// Moves in the axes of the ship or terrain underfoot.
    fn walk(&mut self, world: &World, near: &mut Near) {
        let ship = self.aboard.and_then(|h| world.get(h));
        let deck_up = ship.map_or(1.0, |b| (b.rot * DVec3::Y).y);
        let at = self.world_pos(world);
        near.look(world, at, at + DVec3::splat(MAX_WALK * TICK));
        obstacles(world, ship, at, near);
        let (list, ground) = (&near.around[..], &near.ground);
        let around = Around {
            world,
            ground,
            list,
        };
        let mut p = self.pos;
        let below = ground_below(around, p, 0.1).filter(|_| deck_up >= FOOTING);
        let mut footing = below.is_some();
        let mut support = below.map_or(self.aboard, |(_, i)| list[i].owner);
        let wish = DVec3::new(self.wish.x, 0.0, self.wish.z);
        let wish = if wish.is_finite() {
            wish.clamp_length_max(MAX_WALK)
        } else {
            DVec3::ZERO
        };
        let stride = wish * TICK;
        if footing && !self.jump && stride != DVec3::ZERO {
            let steps = (stride.length() / 0.25).ceil();
            let (d, along) = (stride / steps, stride.normalize());
            for _ in 0..steps as u32 {
                let mut next = push_out(around, p + d);
                let gained = (next - p).dot(along);
                if gained < 0.7 * d.length() {
                    let raised = p + DVec3::Y * STEP;
                    let over = push_out(around, raised + d);
                    if is_free(around, raised) && (over - p).dot(along) > gained + 0.1 * d.length()
                    {
                        next = over;
                    }
                }
                match ground_below(around, next, STEP + 0.05 + (next.y - p.y).max(0.0)) {
                    Some((drop, i)) => {
                        p = next - DVec3::Y * drop;
                        support = list[i].owner;
                    }
                    None => {
                        (p, footing) = (next, false);
                        break;
                    }
                }
            }
        }
        // Only a real push moves a standing character; rounding never does.
        if !is_free(around, p) {
            p = push_out(around, p);
        }
        self.pos = p;
        if footing && !self.jump && support != self.aboard {
            // Another ship holds the feet now, so its motion is what counts from here on.
            let world_pos = ship.map_or(p, |b| b.host_to_world(p));
            let onto = support.and_then(|h| world.get(h));
            self.pos = onto.map_or(world_pos, |b| b.world_to_host(world_pos));
            self.aboard = support;
        } else if !footing || self.jump {
            let (rot, base) = ship.map_or((DQuat::IDENTITY, DVec3::ZERO), |b| {
                (b.rot, b.velocity_at(b.host_to_world(p)))
            });
            self.pos = ship.map_or(p, |b| b.host_to_world(p));
            self.vel = base + rot * wish;
            if self.jump && footing {
                self.vel += rot * DVec3::Y * JUMP;
            }
            (self.aboard, self.grounded) = (None, false);
        }
    }

    /// Flies through world space, following moving hulls between their old and new pose.
    fn fall(&mut self, world: &World, env: &Env, before: Poses, near: &mut Near) {
        if !self.vel.is_finite() {
            self.vel = DVec3::ZERO;
        }
        self.vel = self.vel.clamp_length_max(MAX_SPEED);
        let start_vel = self.vel;
        self.vel.y -= env.gravity * TICK;
        let travel = (start_vel + self.vel) * 0.5 * TICK;
        near.look(world, self.pos, self.pos + travel);
        let Near {
            around,
            ships,
            ground,
        } = near;
        ships.clear();
        let close = world
            .bodies()
            .filter(|(_, b)| is_close(b, self.pos, travel.length()));
        ships.extend(close.map(|(h, _)| h));
        // No point of a ship that could touch the character is faster than its fastest block.
        let speeds = ships.iter().filter_map(|&h| world.get(h));
        let closing = speeds.map(|b| {
            let there = b.velocity_at(self.pos).clamp_length_max(b.top_speed());
            (there * TICK - travel).length()
        });
        let steps = (closing.fold(travel.length(), f64::max) / 0.2)
            .ceil()
            .max(1.0);
        for k in 1..=steps as u32 {
            let s = k as f64 / steps;
            self.pos += travel / steps;
            around.clear();
            around.push(terrain(ground));
            around.extend(ships.iter().map(|&h| {
                let b = world.get(h).unwrap();
                let (pos, rot) = before
                    .get(h.index as usize)
                    .copied()
                    .flatten()
                    .unwrap_or((b.pos, b.rot));
                let frame = b.frame_at(pos.lerp(b.pos, s), rot.lerp(b.rot, s).normalize());
                Obstacle {
                    owner: Some(h),
                    frame,
                }
            }));
            let (list, ground) = (&around[..], &*ground);
            let around = Around {
                world,
                ground,
                list,
            };
            let Some((normal, _, hit)) = deepest(around, self.pos) else {
                continue;
            };
            let owner = list[hit].owner;
            let ship = owner.and_then(|h| world.get(h));
            let surface_vel = ship.map_or(DVec3::ZERO, |b| b.velocity_at(self.pos));
            self.pos = push_out(around, self.pos);
            let into = (self.vel - surface_vel).dot(normal);
            if into < 0.0 {
                self.vel -= normal * into;
            }
            let deck_up = ship.map_or(DVec3::Y, |b| b.rot * DVec3::Y);
            if normal.dot(deck_up) >= FOOTING && deck_up.y >= FOOTING && into <= 0.0 {
                self.pos = ship.map_or(self.pos, |b| {
                    list[hit].frame.invert(self.pos)
                        + DVec3::from_array(b.hull.origin.map(f64::from))
                });
                (self.aboard, self.grounded) = (owner, true);
                return;
            }
        }
    }
}

fn host_frame(origin: [i32; 3]) -> Rigid {
    Rigid {
        rot: glam::DMat3::IDENTITY,
        shift: DVec3::from_array(origin.map(f64::from)),
    }
}

fn terrain(ground: &Piece) -> Obstacle {
    Obstacle {
        owner: None,
        frame: ground.frame(),
    }
}

/// Whether a character at `p` that moves `travel` this tick may meet the ship.
fn is_close(b: &Body, p: DVec3, travel: f64) -> bool {
    let [lo, hi] = b.aabb();
    let margin = 4.0 + travel + b.top_speed() * TICK;
    p.cmpge(lo - margin).all() && p.cmple(hi + margin).all()
}

/// Everything near `at`, in the host coordinates of `ship`, or in world space without one.
fn obstacles(world: &World, ship: Option<&Body>, at: DVec3, near: &mut Near) {
    let list = &mut near.around;
    list.clear();
    list.push(terrain(&near.ground));
    let near = world
        .bodies()
        .filter(|(_, b)| is_close(b, at, MAX_WALK * TICK));
    list.extend(near.map(|(h, b)| Obstacle {
        owner: Some(h),
        frame: b.frame(),
    }));
    if let Some(ship) = ship {
        let (base, host) = (ship.frame(), host_frame(ship.hull.origin));
        for o in &mut *list {
            o.frame = o.frame.relative_to(&base);
            o.frame.shift += host.shift;
        }
        // The ship itself is exactly unrotated here; keep rounding out of it.
        if let Some(own) = list.iter_mut().find(|o| {
            o.owner
                .and_then(|h| world.get(h))
                .is_some_and(|b| std::ptr::eq(b, ship))
        }) {
            own.frame = host;
        }
    }
}

/// Deepest overlap of the capsule standing at `p`: normal, gap and obstacle.
fn deepest(around: Around, p: DVec3) -> Option<(DVec3, f64, usize)> {
    let mut worst: Option<(DVec3, f64, usize)> = None;
    for (i, o, shape) in around.iter() {
        for k in 0..BALLS {
            let ball = p + DVec3::Y * ((HEIGHT - 2.0 * RADIUS) * k as f64 / (BALLS - 1) as f64);
            ball_touches(
                shape,
                o.frame.invert(ball),
                RADIUS,
                0.0,
                |_, normal, gap| {
                    if gap < worst.map_or(-1e-6, |w| w.1) {
                        worst = Some((o.frame.rot * normal, gap, i));
                    }
                },
            );
        }
    }
    worst
}

fn is_free(around: Around, p: DVec3) -> bool {
    deepest(around, p).is_none()
}

fn push_out(around: Around, mut p: DVec3) -> DVec3 {
    for _ in 0..8 {
        let Some((normal, gap, _)) = deepest(around, p) else {
            break;
        };
        p -= normal * gap;
    }
    p
}

/// Distance down to footing within `reach`, and the obstacle that offers it. Of equally high ones the
/// first counts.
fn ground_below(around: Around, p: DVec3, reach: f64) -> Option<(f64, usize)> {
    let mut down = 0.0;
    while down <= reach {
        let (mut best, mut owner) = (f64::INFINITY, 0);
        for (i, o, shape) in around.iter() {
            let ball = o.frame.invert(p - DVec3::Y * down);
            ball_touches(shape, ball, RADIUS, 0.1, |_, normal, gap| {
                let up = (o.frame.rot * normal).y;
                if up >= FOOTING {
                    let drop = gap / up;
                    if drop < best - 1e-9 {
                        (best, owner) = (drop, i);
                    }
                }
            });
        }
        if best <= 0.1 {
            return (down + best <= reach).then_some((down + best, owner));
        }
        down += 0.1;
    }
    None
}
