//! What pushes a ship, and how a wanted push and turn is shared out among it.
//!
//! Every force has a place: each thruster pushes at its cell, and only as hard, as quickly and in such directions as its
//! make allows. Thrusters of one make that stand side by side and point the same way act as one group, so the work
//! depends on the number of groups and not on that of thrusters.
//!
//! All pushes and turns here are on hull axes, turns about the centre of mass. Nothing takes memory after
//! [`Thrusters::new`], and nothing depends on time or on the order in which thrusters were named.

use glam::{DMat3, DQuat, DVec3};

use crate::body::{Body, ShipMut};
use crate::hull::Hull;
use crate::world::TICK;

pub(crate) const G: f64 = 9.81;
/// Thrusters this close to each other along every axis are side by side.
const NEAR: i32 = 3;
/// A group is at most this part of the length between all thrusters, or three blocks. A row of lift cores along the
/// keel has to stay several groups, or it could not raise the bow.
const PARTS: i32 = 8;
/// Most that a thruster pushes next to its strongest, however hard it is forced back.
const HARDEST: f64 = 3.0;
/// Share of her lift that a ship uses at most to carry herself.
const SPARE: f64 = 0.8;
/// Steps that Newton's method gets to find out who does how much. Mostly it needs two or three. Then the surer way has so
/// many more, and mostly needs about ten.
const QUICK: usize = 8;
const SURE: usize = 30;
/// Most of both together. Whoever needs them all has not found the answer.
pub const STEPS: usize = QUICK + SURE;
/// How hard the bounds push back at its beginning. From too little it takes long to find much.
const BEGINS: f64 = 30.0;
/// How much closer to the bounds each step of the surer way aims.
const TIGHTER: f64 = 0.05;
/// Share of the weight by which the answer may be off.
const CLOSE: f64 = 1e-7;
/// Farthest cell along an axis, far beyond any hull.
const FARTHEST: i32 = 1 << 24;
/// How dear it is to use anything at all, next to missing the speed that is wanted. It spreads the load.
const EFFORT: f64 = 1e-4;

/// Where a thruster pushes.
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Aim {
    /// Along its own way, swung to the sides as far as it can.
    Nozzle,
    /// Straight up in the world, however the ship lies.
    Lift,
    /// A rudder: a fin that also turns, and then pushes along its way or against it with the square of the speed.
    Vane,
    /// A fin holds against air that comes from the side, the harder the faster the ship goes. So the ship follows her
    /// bow, and does not spin.
    Fin,
}

/// What one thruster of a make can do.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Make {
    pub aim: Aim,
    /// Newtons at full power. For a vane or fin those at 1 m/s, straight against it.
    pub strongest: f64,
    /// Share of that with which it can push the other way.
    pub back: f64,
    /// Tangent of the angle by which it can swing to each side.
    pub swing: f64,
    /// Seconds from the middle to a full swing.
    pub swing_time: f64,
    /// Seconds from nothing to full power.
    pub spool: f64,
    /// Metres per second along its way at which it can push no more. Against that it pushes the harder, so a lift core that
    /// is forced down brakes the fall by itself. A vane has none.
    pub top: f64,
    /// Share of the strongest push that the helm uses by itself. Only a hand on the lever gets the rest.
    pub cruise: f64,
    /// How dear its power is next to that of others. The dear ones only do what the cheap ones cannot, or not yet.
    pub cost: f64,
    /// Watts for each newton it gives.
    pub draws: f64,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Thruster {
    /// Host cell. If its block is gone, so is the thruster.
    pub at: [i32; 3],
    /// Which way the ship is pushed, of length 1.
    pub way: DVec3,
    /// Its make, by its place in the list.
    pub make: usize,
    /// How much of its power it gets, from 0 to 1.
    pub power: f64,
}

/// What a hand on the helm says. Each lever stays where it is left, and is about all thrusters of its kind.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Levers {
    /// The telegraph for the main thrusters to port and to starboard, from -1, full astern, to 1.
    pub engines: [f64; 2],
    /// Rudder, swing of the nozzles and steering jets, from -1 to 1, to starboard.
    pub wheel: f64,
    /// Share of all lift there is, from 0 to 1. Without a number the lever is amidships and she lifts what she weighs.
    pub lift: Option<f64>,
    /// Bow up and to starboard down, each from -1 to 1, against a list.
    pub trim: [f64; 2],
}

/// What is asked of the thrusters in one tick.
#[derive(Clone, Copy, Debug)]
pub struct Order {
    pub want: Wrench,
    /// How much each number of it matters: along, up, across, and the turns about these axes.
    pub weights: [f64; 6],
    /// The level way, as shares ahead and to starboard, that the first of the weights is about. The third is about the way
    /// across it.
    pub along: [f64; 2],
    /// What the thrusters do besides, if a hand is on the levers.
    pub levers: Option<Levers>,
    /// How quickly the thrusters may follow, next to how quickly they can. Below 1 while one hands over to another.
    pub ease: f64,
    /// The turn that a heavy wheel aboard gives by itself.
    pub wheel: DVec3,
}

impl Make {
    /// Whether it can be computed with.
    fn is_sound(&self) -> bool {
        let some = |v: f64| (1e-9..=1e15).contains(&v);
        let share = |v: f64| (0.0..=1.0).contains(&v);
        let time = |v: f64| (0.0..=1e6).contains(&v);
        some(self.strongest)
            && some(self.top)
            && some(self.cost)
            && share(self.back)
            && share(self.cruise)
            && (0.0..=10.0).contains(&self.swing)
            && time(self.swing_time)
            && time(self.spool)
            && time(self.draws)
    }

    /// Share that is left of the push along a way and against it, in air that streams by like this.
    fn left(&self, wind: DVec3, way: DVec3) -> (f64, f64) {
        let share = wind.dot(way) / self.top;
        (
            (1.0 - share).clamp(0.0, HARDEST),
            (1.0 + share).clamp(0.0, HARDEST),
        )
    }
}

/// The number, or `other` if it is none, between bounds.
pub(crate) fn tame(v: f64, lo: f64, hi: f64, other: f64) -> f64 {
    if v.is_nan() { other } else { v.clamp(lo, hi) }
}

impl Levers {
    /// The same with every lever where one can be.
    pub fn tamed(self) -> Self {
        let lever = |v| tame(v, -1.0, 1.0, 0.0);
        Self {
            engines: self.engines.map(lever),
            wheel: lever(self.wheel),
            lift: self.lift.filter(|v| !v.is_nan()).map(|v| v.clamp(0.0, 1.0)),
            trim: self.trim.map(lever),
        }
    }
}

impl Order {
    /// The same with numbers that can be computed with. Whatever is not finite asks for nothing.
    fn tamed(&self) -> Self {
        let finite = |v: DVec3| if v.is_finite() { v } else { DVec3::ZERO };
        let sound = self.want.push.is_finite() && self.want.turn.is_finite();
        Self {
            want: if sound { self.want } else { Wrench::default() },
            weights: self.weights.map(|w| tame(w, 1e-12, 1e12, 1e-12)),
            along: match DVec3::new(self.along[0], 0.0, self.along[1]).try_normalize() {
                Some(way) => [way.x, way.z],
                None => [1.0, 0.0],
            },
            levers: self.levers.map(Levers::tamed),
            ease: tame(self.ease, 0.0, 1.0, 1.0),
            wheel: finite(self.wheel),
        }
    }
}

/// What a helm knows of a ship, on axes on which her bow is along x and up along y.
#[derive(Clone, Copy, Debug)]
pub struct Seen {
    pub rot: DQuat,
    /// Of the centre of mass, like the velocity.
    pub pos: DVec3,
    pub vel: DVec3,
    pub spin: DVec3,
    pub mass: f64,
    /// In host coordinates, but on these axes.
    pub centre: DVec3,
    pub radius: f64,
    /// In the world, and the other way round.
    pub inertia: DMat3,
    pub inv_inertia: DMat3,
}

impl Seen {
    /// With the bow turned from the ship's own x by so many quarters about her y.
    pub fn of(ship: &Body, bow: Quarter) -> Self {
        Self {
            rot: ship.rot * bow.turn(),
            pos: ship.pos,
            vel: ship.vel,
            spin: ship.spin,
            mass: ship.mass(),
            centre: bow.to_bow(ship.centre()),
            radius: ship.radius(),
            inertia: ship.world_inertia(),
            inv_inertia: ship.inv_world_inertia(),
        }
    }
}

impl From<&Body> for Seen {
    fn from(ship: &Body) -> Self {
        Self::of(ship, Quarter::default())
    }
}

/// Which way a ship was built: her bow is along x, -z, -x or z of her own coordinates.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Quarter(pub u8);

impl Quarter {
    fn turn(self) -> DQuat {
        // Exact, so that a ship flies the same whichever way she was built.
        let half = std::f64::consts::FRAC_1_SQRT_2;
        let (y, w) = [(0.0, 1.0), (half, half), (1.0, 0.0), (half, -half)][self.0 as usize % 4];
        DQuat::from_xyzw(0.0, y, 0.0, w)
    }

    /// From the ship's own axes to those of the bow, and back.
    pub fn to_bow(self, v: DVec3) -> DVec3 {
        let DVec3 { x, y, z } = v;
        [
            v,
            DVec3::new(-z, y, x),
            DVec3::new(-x, y, -z),
            DVec3::new(z, y, -x),
        ][self.0 as usize % 4]
    }

    pub fn to_own(self, v: DVec3) -> DVec3 {
        Self((4 - self.0 % 4) % 4).to_bow(v)
    }

    /// The same for cells: that in which the middle of this one comes to lie.
    fn cell_to_bow(self, at: [i32; 3]) -> [i32; 3] {
        let middle = DVec3::from_array(at.map(|v| f64::from(v) + 0.5));
        self.to_bow(middle).to_array().map(|v| v.floor() as i32)
    }

    fn cell_to_own(self, at: [i32; 3]) -> [i32; 3] {
        Self((4 - self.0 % 4) % 4).cell_to_bow(at)
    }
}

/// A push in newtons and a turn in newton metres.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Wrench {
    pub push: DVec3,
    pub turn: DVec3,
}

impl Wrench {
    fn row(&self) -> [f64; 6] {
        let (p, t) = (self.push, self.turn);
        [p.x, p.y, p.z, t.x, t.y, t.z]
    }
}

#[derive(Clone, Copy, Debug, Default)]
struct Sum {
    /// Its middle in host coordinates, by strength.
    at: DVec3,
    /// Of all in it that get power, next to one at full power.
    count: f64,
}

#[derive(Clone, Debug)]
struct Group {
    make: usize,
    way: DVec3,
    /// Two more axes for the swing, if it swings.
    sides: [DVec3; 2],
    real: Sum,
    /// Shares of the full push along its way and to both sides.
    now: [f64; 3],
    /// The same before the last [`Thrusters::share_out`].
    was: [f64; 3],
}

/// One number to be found: how much of a push that somebody can give is used.
#[derive(Clone, Copy, Default)]
struct Row {
    /// The whole push and turn, in units of the ship.
    whole: [f64; 6],
    cost: f64,
    lo: f64,
    hi: f64,
    /// What it does if nothing else is needed.
    set: f64,
    share: f64,
    /// Scratch of [`find`]: the share without bounds, and how it changes along the way it looks.
    pull: f64,
    along: f64,
    /// Scratch of [`find_inside`]: how far it is from its bounds. Kept by themselves, because the share beside a bound is
    /// rounded onto it.
    gaps: [f64; 2],
}

#[derive(Clone, Debug)]
pub struct Thrusters {
    makes: Vec<Make>,
    /// Everything else here is on the axes of the bow.
    pub bow: Quarter,
    /// By place.
    all: Vec<Thruster>,
    /// Which group each belongs to.
    of: Vec<usize>,
    /// Where each one that was named is in these.
    named: Vec<usize>,
    groups: Vec<Group>,
    rows: Vec<Row>,
    /// What the last tick found, to begin with: the first time it asked, and the second, see [`Thrusters::take_back`].
    /// What matters is so different in these that one is a bad beginning for the other.
    last: [[f64; 6]; 2],
    again: usize,
    given: Wrench,
    /// Newtons of all lift when the ship was built.
    built: f64,
    /// The steps that took, the most of all in a tick.
    pub steps: usize,
}

// By hand only because of `rows`, which are scratch.
impl std::fmt::Debug for Row {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{}", self.share)
    }
}

impl Thrusters {
    /// For a ship whose bow is along her own x.
    pub fn new(makes: &[Make], thrusters: &[Thruster]) -> Result<Self, usize> {
        Self::turned(makes, thrusters, Quarter::default())
    }

    /// Finds the groups. The thrusters are named on the ship's own axes, and all else afterwards is on those of the bow. If a
    /// thruster cannot be, it says which: its make does not exist or has numbers that make no sense,
    /// its way is not of length 1, its power no share, its cell beyond any hull, or another one is in that.
    pub fn turned(makes: &[Make], thrusters: &[Thruster], bow: Quarter) -> Result<Self, usize> {
        let bad = |t: &Thruster| {
            let way = (t.way.length_squared() - 1.0).abs() < 1e-6;
            let make = makes.get(t.make).is_some_and(Make::is_sound);
            let near = t.at.iter().all(|v| (-FARTHEST..=FARTHEST).contains(v));
            !(make && way && near && (0.0..=1.0).contains(&t.power))
        };
        if let Some(bad) = thrusters.iter().position(bad) {
            return Err(bad);
        }
        let on_bow = |t: &Thruster| Thruster {
            at: bow.cell_to_bow(t.at),
            way: bow.to_bow(t.way),
            ..*t
        };
        let mut by_place: Vec<usize> = (0..thrusters.len()).collect();
        by_place.sort_by_key(|&i| on_bow(&thrusters[i]).at);
        let all: Vec<Thruster> = by_place.iter().map(|&i| on_bow(&thrusters[i])).collect();
        // Of two in one cell the later one is at fault.
        if let Some(two) = all.windows(2).position(|w| w[0].at == w[1].at) {
            return Err(by_place[two + 1]);
        }
        let mut named = vec![0; all.len()];
        by_place
            .iter()
            .enumerate()
            .for_each(|(place, &i)| named[i] = place);
        let mut of = vec![usize::MAX; all.len()];
        let mut groups = Vec::new();
        let mut open = Vec::new();
        let span = |a: usize| {
            let along = all.iter().map(|t| t.at[a]);
            along.clone().max().unwrap_or(0) - along.min().unwrap_or(0)
        };
        let reach = (span(0).max(span(1)).max(span(2)) / PARTS).max(2);
        for first in 0..all.len() {
            if of[first] != usize::MAX {
                continue;
            }
            of[first] = groups.len();
            open.push(first);
            let (mut lo, mut hi) = (all[first].at, all[first].at);
            while let Some(i) = open.pop() {
                let a = all[i];
                // They lie by x, then y, then z, so those near it are in short rows.
                let rows = (-NEAR..=NEAR).flat_map(|x| (-NEAR..=NEAR).map(move |y| (x, y)));
                let near = rows.flat_map(|(x, y)| {
                    let row = |z: i32| [a.at[0] + x, a.at[1] + y, a.at[2] + z];
                    all.partition_point(|t| t.at < row(-NEAR))
                        ..all.partition_point(|t| t.at <= row(NEAR))
                });
                for j in near {
                    let b = all[j];
                    let fits = (0..3).all(|k| hi[k].max(b.at[k]) - lo[k].min(b.at[k]) <= reach);
                    if of[j] == usize::MAX && fits && a.make == b.make && a.way == b.way {
                        (0..3).for_each(|k| {
                            (lo[k], hi[k]) = (lo[k].min(b.at[k]), hi[k].max(b.at[k]))
                        });
                        of[j] = groups.len();
                        open.push(j);
                    }
                }
            }
            let way = all[first].way;
            let across = if way.y.abs() < 0.7 {
                DVec3::Y
            } else {
                DVec3::X
            };
            let side = way.cross(across).normalize();
            groups.push(Group {
                make: all[first].make,
                way,
                sides: [side, way.cross(side)],
                real: Sum::default(),
                now: [0.0; 3],
                was: [0.0; 3],
            });
        }
        let mut found = Self {
            makes: makes.to_vec(),
            bow,
            rows: Vec::with_capacity(3 * groups.len()),
            all,
            of,
            named,
            groups,
            last: [[0.0; 6]; 2],
            again: 0,
            given: Wrench::default(),
            built: 0.0,
            steps: 0,
        };
        found.add_up();
        // Whether they have power yet or not.
        let lifts = found.all.iter().map(|t| &found.makes[t.make]);
        let lifts = lifts.filter(|m| m.aim == Aim::Lift);
        found.built = lifts.map(|m| m.strongest).sum::<f64>().max(1e-9);
        Ok(found)
    }

    /// Lets each group begin with what thrusters of its kind did in the cell of one of its own, also if the bow is another.
    pub fn take_over(&mut self, before: &Self) {
        let (old, new) = (before.bow, self.bow);
        for (t, &g) in self.all.iter().zip(&self.of) {
            let at = old.cell_to_bow(new.cell_to_own(t.at));
            if let Ok(i) = before.all.binary_search_by_key(&at, |b| b.at) {
                let (was, now) = (&before.groups[before.of[i]], &mut self.groups[g]);
                let turned = |v: DVec3| new.to_bow(old.to_own(v));
                if was.make == now.make && turned(was.way) == now.way {
                    let aside = turned(was.sides[0] * was.now[1] + was.sides[1] * was.now[2]);
                    now.now = [was.now[0], aside.dot(now.sides[0]), aside.dot(now.sides[1])];
                }
            }
        }
    }

    /// Sums the groups. One that lost all is empty and does nothing.
    fn add_up(&mut self) {
        for g in &mut self.groups {
            g.real = Sum::default();
        }
        for (t, &g) in self.all.iter().zip(&self.of) {
            let g = &mut self.groups[g].real;
            g.at += DVec3::from_array(t.at.map(|v| v as f64 + 0.5)) * t.power;
            g.count += t.power;
        }
        for g in self.groups.iter_mut().filter(|g| g.real.count > 0.0) {
            g.real.at /= g.real.count;
        }
    }

    /// Lets go of thrusters whose block is gone. Returns whether there were any: then what the ship can do has changed.
    pub fn check(&mut self, hull: &Hull) -> bool {
        let mut lost = false;
        for t in self.all.iter_mut().filter(|t| t.power > 0.0) {
            if !hull.has_block(self.bow.cell_to_own(t.at)) {
                t.power = 0.0;
                lost = true;
            }
        }
        if lost {
            self.add_up();
        }
        lost
    }

    /// Gives some more or less power, each by its place in the list that was named. Returns whether that changed
    /// anything. One whose block is gone loses it again at the next [`Thrusters::check`].
    pub fn set_power(&mut self, powers: impl Iterator<Item = (usize, f64)>) -> bool {
        let mut changed = false;
        for (thruster, power) in powers {
            let has = &mut self.all[self.named[thruster]].power;
            changed |= std::mem::replace(has, power) != power;
        }
        if changed {
            self.add_up();
        }
        changed
    }

    /// The group of each that was named, by the number it has in [`Thrusters::pushes`].
    pub fn group_of(&self) -> impl Iterator<Item = usize> {
        self.named.iter().map(|&i| self.of[i])
    }

    /// Groups there ever were, also those that lost all.
    pub fn most_groups(&self) -> usize {
        self.groups.len()
    }

    /// Watts that they take for what they give now.
    pub fn power(&self) -> f64 {
        let each = |g: &Group| {
            let make = &self.makes[g.make];
            make.draws * make.strongest * g.real.count * g.now[0].abs()
        };
        self.groups.iter().map(each).sum()
    }

    pub fn groups(&self) -> usize {
        self.groups.iter().filter(|g| g.real.count > 0.0).count()
    }

    /// What each group that is left does now, for whoever carries it out or draws it: its number, where it pushes in host coordinates, with how
    /// many newtons, and what share of its full push that is.
    pub fn pushes(
        &self,
        ship: impl Into<Seen>,
    ) -> impl Iterator<Item = (usize, DVec3, DVec3, f64)> {
        let ship: Seen = ship.into();
        let (up, vel, spin) = local(&ship);
        let (calm, turns) = self.calmed(&ship);
        let centre = ship.centre;
        self.groups
            .iter()
            .enumerate()
            .filter(|(_, g)| g.real.count > 0.0)
            .map(move |(i, g)| {
                let at = self.place(g, g.real, centre);
                let arm = at - centre;
                let wind = vel + spin.cross(arm);
                let full = self.full(g, g.real, wind);
                let way = if self.makes[g.make].aim == Aim::Lift {
                    up
                } else {
                    g.way
                };
                let push = way * g.now[0] + g.sides[0] * g.now[1] + g.sides[1] * g.now[2];
                let held = self.hold(g, wind) * (calm + turns.cross(arm)).dot(g.way);
                (i, at, push * full - g.way * held, g.now[0])
            })
    }

    /// Newtons of the whole group in air that streams by like this.
    fn full(&self, g: &Group, sum: Sum, wind: DVec3) -> f64 {
        let make = &self.makes[g.make];
        let speed = match make.aim {
            Aim::Vane => wind.reject_from_normalized(g.way).length_squared(),
            // Its push is not up to anybody.
            Aim::Fin => 0.0,
            _ => 1.0,
        };
        make.strongest * sum.count * speed
    }

    /// Where the push of a group counts. Fins and rudders steer her but never lean her over, wherever they are built:
    /// they push at the height of the centre of mass.
    fn place(&self, g: &Group, sum: Sum, centre: DVec3) -> DVec3 {
        match self.makes[g.make].aim {
            Aim::Vane | Aim::Fin => sum.at.with_y(centre.y),
            _ => sum.at,
        }
    }

    /// What a fin or rudder holds against a wind of 1 m/s from the side while the air streams by like this.
    fn hold(&self, g: &Group, wind: DVec3) -> f64 {
        let make = &self.makes[g.make];
        match make.aim {
            Aim::Vane | Aim::Fin => make.strongest * g.real.count * wind.length(),
            _ => 0.0,
        }
    }

    /// Velocity and spin on hull axes as the fins alone would leave them after a tick. All of them hold against the wind
    /// that is left when all have done so. That way they only ever slow a ship, however many there are and however fast
    /// she is.
    fn calmed(&self, ship: &Seen) -> (DVec3, DVec3) {
        let (_, vel, spin) = local(ship);
        let centre = ship.centre;
        let own = DMat3::from_quat(ship.rot.conjugate());
        let inertia = own * ship.inertia * own.transpose();
        let mut all = [[0.0; 6]; 6];
        for a in 0..3 {
            all[a][a] = ship.mass;
            (0..3).for_each(|b| all[3 + a][3 + b] = inertia.col(b)[a]);
        }
        let mut any = false;
        for g in &self.groups {
            let arm = self.place(g, g.real, centre) - centre;
            let hold = self.hold(g, vel + spin.cross(arm)) * TICK;
            if hold > 0.0 {
                any = true;
                let way = Wrench {
                    push: g.way,
                    turn: arm.cross(g.way),
                };
                let way = way.row();
                for a in 0..6 {
                    (0..=a).for_each(|b| all[a][b] += hold * way[a] * way[b]);
                }
            }
        }
        if !any {
            return (vel, spin);
        }
        let had = Wrench {
            push: vel * ship.mass,
            turn: inertia * spin,
        };
        let [x, y, z, a, b, c] = solve(all, had.row());
        (DVec3::new(x, y, z), DVec3::new(a, b, c))
    }

    /// What the fins give together.
    fn fins(&self, ship: &Seen) -> Wrench {
        let (_, vel, spin) = local(ship);
        let (calm, turns) = self.calmed(ship);
        let centre = ship.centre;
        let mut all = Wrench::default();
        for g in &self.groups {
            let arm = self.place(g, g.real, centre) - centre;
            let hold = self.hold(g, vel + spin.cross(arm));
            let push = -g.way * (hold * (calm + turns.cross(arm)).dot(g.way));
            all.push += push;
            all.turn += arm.cross(push);
        }
        all
    }

    /// Fills the rows: with what they can do in one tick with that much ease, or otherwise with all they can do in time.
    fn look(&mut self, ship: &Seen, ease: Option<f64>, hand: Option<Levers>) {
        // In the long run she lies level, and how fast she goes at this moment says nothing.
        let (up, vel, spin) = match ease {
            Some(_) => local(ship),
            None => (DVec3::Y, DVec3::ZERO, DVec3::ZERO),
        };
        let centre = ship.centre;
        let unit = units(ship);
        // Amidships the lever stands where all that were built in would carry her. It does not know of any that are lost.
        let lift = hand.map_or(0.0, |l| l.lift.unwrap_or(ship.mass * G / self.built));
        let mut rows = std::mem::take(&mut self.rows);
        rows.clear();
        for g in &self.groups {
            let make = &self.makes[g.make];
            let sum = g.real;
            let arm = self.place(g, sum, centre) - centre;
            let full = self.full(g, sum, vel + spin.cross(arm));
            let flow = vel + spin.cross(arm);
            let left = |way: DVec3| make.left(flow, way);
            // The wheel means that side to which they turn her.
            let wheel = |way: DVec3| {
                let sign = arm.cross(way).y.signum();
                hand.map_or(0.0, |l| {
                    if way.y.abs() < 0.5 {
                        -l.wheel * sign
                    } else {
                        0.0
                    }
                })
            };
            let mut row = |way: DVec3, now: f64, lo: f64, hi: f64, time: f64, set: f64| {
                let push = way * full;
                let whole = Wrench {
                    push,
                    turn: arm.cross(push),
                };
                let mut whole = whole.row();
                whole.iter_mut().zip(unit).for_each(|(v, u)| *v /= u);
                // Something may have changed so that it is out of reach. Then it goes back as fast as it can.
                let (lo, hi) = if let Some(ease) = ease {
                    let step = ease * TICK / time.max(TICK);
                    (lo.max(now - step).min(hi), hi.min(now + step).max(lo))
                } else {
                    (lo, hi)
                };
                rows.push(Row {
                    whole,
                    // By strength, so that equal pushes are equally dear, whoever gives them.
                    cost: EFFORT * make.cost * (full / unit[0]).max(1e-9),
                    lo,
                    hi,
                    set,
                    ..Row::default()
                });
            };
            match make.aim {
                Aim::Lift => {
                    let most = left(up).0;
                    row(up, g.now[0], 0.0, most, make.spool, lift * most);
                }
                Aim::Fin => row(g.way, 0.0, 0.0, 0.0, 1.0, 0.0),
                Aim::Vane => row(g.way, g.now[0], -1.0, 1.0, make.swing_time, wheel(g.way)),
                Aim::Nozzle => {
                    let set = match hand {
                        Some(l) if g.way.x.abs() > 0.7 => {
                            l.engines[(arm.z > 0.0) as usize] * g.way.x.signum()
                        }
                        _ => wheel(g.way),
                    };
                    let most = if hand.is_some() { 1.0 } else { make.cruise };
                    let (along, against) = left(g.way);
                    let (hi, lo) = (most * along, -make.back * most * against);
                    row(
                        g.way,
                        g.now[0],
                        lo,
                        hi,
                        make.spool,
                        if set > 0.0 {
                            set * along
                        } else {
                            set * against
                        },
                    );
                    if make.swing > 0.0 {
                        // Only what comes out can be swung aside. In the long run nobody can count on it.
                        let far = make.swing * ease.map_or(0.0, |_| g.now[0].max(0.0));
                        let time = make.swing_time / make.swing;
                        for i in 0..2 {
                            row(
                                g.sides[i],
                                g.now[1 + i],
                                -far,
                                far,
                                time,
                                far * wheel(g.sides[i]),
                            );
                        }
                    }
                }
            }
        }
        self.rows = rows;
    }

    /// Newtons of all lift.
    fn lift(&self) -> f64 {
        let lifts = |g: &&Group| self.makes[g.make].aim == Aim::Lift;
        let each = |g: &Group| self.makes[g.make].strongest * g.real.count;
        self.groups
            .iter()
            .filter(lifts)
            .map(each)
            .sum::<f64>()
            .max(1e-9)
    }

    /// How fast the lift alone could take her up, and the main thrusters ahead.
    fn rises(&self) -> f64 {
        self.top(|g| self.makes[g.make].aim == Aim::Lift)
    }

    fn fastest(&self) -> f64 {
        self.top(|g| self.makes[g.make].aim == Aim::Nozzle && g.way.x > 0.7)
    }

    /// Speed at which these can push no more, by the strength of each.
    fn top(&self, these: impl Fn(&Group) -> bool) -> f64 {
        let (mut all, mut slow) = (0.0, 0.0);
        for g in self.groups.iter().filter(|g| these(g)) {
            let make = &self.makes[g.make];
            let strong = make.strongest * g.real.count;
            all += strong;
            slow += strong / make.top;
        }
        if slow > 0.0 { all / slow } else { 1.0 }
    }

    /// What she can do at this moment: more than in the long run, because engines that push can be swung aside, and because
    /// rudders have wind. A ship without jets steers by nothing else.
    pub fn now_can(&self, ship: impl Into<Seen>, mut can: Envelope) -> Envelope {
        let ship = &ship.into();
        let (_, vel, spin) = local(ship);
        for g in &self.groups {
            let make = &self.makes[g.make];
            let arm = self.place(g, g.real, ship.centre) - ship.centre;
            let full = self.full(g, g.real, vel + spin.cross(arm));
            let (turns, time) = match make.aim {
                Aim::Vane => (arm.cross(g.way).y.abs(), make.swing_time),
                Aim::Nozzle => {
                    let far = make.swing * g.now[0].max(0.0);
                    let most = g.sides.map(|way| arm.cross(way).y.abs());
                    (far * (most[0] + most[1]), make.swing_time)
                }
                _ => continue,
            };
            if turns * full > 1e-3 * can.turn.y {
                can.turn.y += turns * full;
                can.turn_lag.y = can.turn_lag.y.max(time);
            }
        }
        can
    }

    /// Undoes the last [`Thrusters::share_out`], to ask for something else in the same tick.
    pub fn take_back(&mut self) {
        self.groups.iter_mut().for_each(|g| g.now = g.was);
        self.again = 1;
    }

    /// Shares out what is wanted for the next tick, as well as they can within it. Returns what comes of it.
    pub fn share_out(&mut self, ship: impl Into<Seen>, order: &Order) -> Wrench {
        let ship = &ship.into();
        let order = &order.tamed();
        self.look(ship, Some(order.ease), order.levers);
        let unit = units(ship);
        let fins = self.fins(ship);
        let mut want = std::array::from_fn(|k| (order.want.row()[k] - fins.row()[k]) / unit[k]);
        // Everything is looked at along that way and across it, and `last` is kept on hull axes.
        let [x, z] = order.along;
        let turned = |v: &mut [f64; 6]| (v[0], v[2]) = (x * v[0] + z * v[2], x * v[2] - z * v[0]);
        turned(&mut want);
        let last = &mut self.last[self.again];
        turned(last);
        self.rows.iter_mut().for_each(|r| turned(&mut r.whole));
        let steps = find(&mut self.rows, want, &order.weights, last);
        self.steps = if self.again > 0 {
            self.steps.max(steps)
        } else {
            steps
        };
        self.again = 0;
        (last[0], last[2]) = (x * last[0] - z * last[2], x * last[2] + z * last[0]);
        let (centre, mut given, mut i) = (ship.centre, Wrench::default(), 0);
        for g in &mut self.groups {
            let make = &self.makes[g.make];
            g.was = g.now;
            g.now[0] = self.rows[i].share;
            i += 1;
            if make.aim == Aim::Nozzle && make.swing > 0.0 {
                let far = make.swing * g.now[0].max(0.0);
                for side in &mut g.now[1..] {
                    *side = self.rows[i].share.clamp(-far, far);
                    i += 1;
                }
            }
        }
        for (_, at, push, _) in self.pushes(*ship) {
            given.push += push;
            given.turn += (at - centre).cross(push);
        }
        given.turn += order.wheel;
        self.given = given;
        given
    }

    /// Where the levers would stand for what the thrusters do now. They move along with a control, so that nothing jerks
    /// when a hand takes over from it.
    pub fn levers(&self, ship: impl Into<Seen>) -> Levers {
        let ship = &ship.into();
        let centre = ship.centre;
        let (up, vel, spin) = local(ship);
        let mut sums = [(0.0, 0.0); 3];
        for g in self.groups.iter().filter(|g| g.real.count > 0.0) {
            // One that points astern does the other way what the lever says.
            let (which, way, sign) = match self.makes[g.make].aim {
                Aim::Lift => (2, up, 1.0),
                Aim::Nozzle if g.way.x.abs() > 0.7 => {
                    let starboard = g.real.at.z > centre.z;
                    (starboard as usize, g.way, g.way.x.signum())
                }
                _ => continue,
            };
            let wind = vel + spin.cross(g.real.at - centre);
            // A lever says how much of what is left at this speed.
            let (along, against) = self.makes[g.make].left(wind, way);
            let left = if g.now[0] > 0.0 { along } else { against };
            let strong = self.makes[g.make].strongest * g.real.count;
            sums[which].0 += sign * strong * tame(g.now[0] / left, -1.0, 1.0, 0.0);
            sums[which].1 += strong;
        }
        let [port, starboard, lift] =
            sums.map(|(does, can)| if can > 0.0 { does / can } else { 0.0 });
        Levers {
            engines: [port, starboard],
            wheel: 0.0,
            lift: Some(lift),
            trim: [0.0; 2],
        }
    }

    /// What came of the last [`Thrusters::share_out`].
    pub fn given(&self) -> Wrench {
        self.given
    }

    /// What they can do together at most, each way without turning or pushing the ship any other way and while they
    /// carry her, lying level and at rest. It takes some tens of microseconds, and is needed only when a thruster comes or goes.
    pub fn envelope(&mut self, ship: impl Into<Seen>) -> Envelope {
        let ship = &ship.into();
        let unit = units(ship);
        self.look(ship, None, None);
        // Whatever else she does, she carries herself. If she cannot, she keeps some of what is left to stay level.
        let mut carries = 1.0;
        let mut ask = |axis: usize, sign: f64| {
            let mut want = [0.0, carries, 0.0, 0.0, 0.0, 0.0];
            let mut weights = [1000.0; 6];
            // More than any ship can, so that they give all they have.
            want[axis] = 100.0 * sign;
            weights[axis] = 0.01;
            find(&mut self.rows, want, &weights, &mut [0.0; 6]);
            let (mut most, mut slow, mut sum) = (0.0, 0.0, 1e-12);
            let mut i = 0;
            for g in &self.groups {
                let make = &self.makes[g.make];
                let swings = make.aim == Aim::Nozzle && make.swing > 0.0;
                for part in 0..if swings { 3 } else { 1 } {
                    let row = &self.rows[i];
                    let does = row.whole[axis] * row.share;
                    let time = if part > 0 {
                        make.swing_time
                    } else {
                        make.spool
                    };
                    most += does;
                    slow += does.abs() * time;
                    sum += does.abs();
                    i += 1;
                }
            }
            if axis == 1 {
                carries = (SPARE * most).clamp(0.0, 1.0);
            }
            ((most * sign).max(0.0) * unit[axis], slow / sum)
        };
        let both = |a: (f64, f64), b: (f64, f64)| (a.0.min(b.0), a.1.max(b.1));
        let (up, ahead, astern) = (ask(1, 1.0), ask(0, 1.0), ask(0, -1.0));
        let side = both(ask(2, 1.0), ask(2, -1.0));
        let turn = [3, 4, 5].map(|axis| both(ask(axis, 1.0), ask(axis, -1.0)));
        Envelope {
            ahead: ahead.0,
            astern: astern.0,
            side: side.0,
            up: up.0,
            lift: self.lift(),
            built: self.built,
            rises: self.rises(),
            fastest: self.fastest(),
            turn: DVec3::from_array(turn.map(|t| t.0)),
            push_lag: DVec3::new(ahead.1.max(astern.1), up.1, side.1),
            turn_lag: DVec3::from_array(turn.map(|t| t.1)),
        }
    }
}

/// What the ship's thrusters can do together, in newtons and newton metres. The bow is along x.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Envelope {
    pub ahead: f64,
    pub astern: f64,
    pub side: f64,
    /// What of it she can use without tipping over. What the weight leaves is for climbing.
    pub up: f64,
    /// All lift there is, and what there was when the ship was built.
    pub lift: f64,
    pub built: f64,
    pub turn: DVec3,
    /// Metres per second at which a ship can rise no more, see [`Make::top`].
    pub rises: f64,
    /// The same for the main thrusters ahead.
    pub fastest: f64,
    /// Seconds that they take to it.
    pub push_lag: DVec3,
    pub turn_lag: DVec3,
}

impl Envelope {
    /// What is left of the lift while she rises, or how much more it is while she is forced down.
    pub(crate) fn lifts(&self, ship: &Seen) -> f64 {
        (1.0 - ship.vel.y / self.rises).clamp(0.0, HARDEST)
    }

    /// For ships that nobody aboard flies: moves what is given towards what is wanted, as far as the thrusters could that
    /// were counted into this. No thruster is looked at.
    pub fn follow(&self, ship: impl Into<Seen>, given: &mut Wrench, order: &Order) {
        let ship = &ship.into();
        let want = order.tamed().want;
        let lo = DVec3::new(-self.astern, 0.0, -self.side);
        let hi = DVec3::new(self.ahead, self.up * self.lifts(ship), self.side);
        let step = |lag: DVec3| DVec3::splat(TICK) / lag.max(DVec3::splat(TICK));
        // What gave it may be gone.
        given.push = given.push.clamp(lo, hi);
        given.turn = given.turn.clamp(-self.turn, self.turn);
        let far = hi.max(-lo) * step(self.push_lag);
        let push = want.push.clamp(lo, hi);
        given.push += (push - given.push).clamp(-far, far);
        let far = self.turn * step(self.turn_lag);
        let turn = want.turn.clamp(-self.turn, self.turn);
        given.turn += (turn - given.turn).clamp(-far, far);
    }
}

/// Pushes and turns the ship in the next tick.
pub fn carry_out(ship: &mut ShipMut, given: Wrench) {
    let (rot, w) = (ship.rot, given);
    ship.force += rot * w.push;
    ship.torque += rot * w.turn;
}

/// Up, velocity and spin on hull axes.
fn local(ship: &Seen) -> (DVec3, DVec3, DVec3) {
    let back = ship.rot.conjugate();
    (back * DVec3::Y, back * ship.vel, back * ship.spin)
}

/// The weight, and that at the end of the ship. In these units all numbers are about 1.
fn units(ship: &Seen) -> [f64; 6] {
    let weight = ship.mass * G;
    let turn = weight * ship.radius;
    [weight, weight, weight, turn, turn, turn]
}

/// Finds the shares, each between its bounds, for which the weighted squares of what is missing and the squares of how
/// far the shares are from where they are set, by their cost, add up to the least. Six numbers `y` say it all: what is missing, times its weight. Each
/// share follows from them alone. Newton's method finds them, usually in a few steps, each as long as is best. `y` is
/// where it begins and what it finds. Returns the steps it took.
///
/// Where many thrusters are at their bounds and the ship is still asked for more, that way has a bend at every bound, and
/// takes too long. Then [`find_inside`] does it.
fn find(rows: &mut [Row], want: [f64; 6], weights: &[f64; 6], y: &mut [f64; 6]) -> usize {
    for step in 0..QUICK {
        let mut slope: [f64; 6] = std::array::from_fn(|k| y[k] / weights[k] - want[k]);
        let mut bend = [[0.0; 6]; 6];
        (0..6).for_each(|k| bend[k][k] = 1.0 / weights[k]);
        for row in rows.iter_mut() {
            row.pull = row.set + (0..6).map(|k| row.whole[k] * y[k]).sum::<f64>() / row.cost;
            row.share = row.pull.clamp(row.lo, row.hi);
            (0..6).for_each(|k| slope[k] += row.whole[k] * row.share);
            if row.share == row.pull {
                for a in 0..6 {
                    let w = row.whole[a] / row.cost;
                    (0..=a).for_each(|b| bend[a][b] += w * row.whole[b]);
                }
            }
        }
        if slope.iter().all(|s| s.abs() < CLOSE) {
            return step;
        }
        let way = solve(bend, slope.map(|s| -s));
        // How steep it is further along this way. It only gets less steep, so the lowest place is easy to find.
        let level: f64 = (0..6).map(|k| way[k] * (y[k] / weights[k] - want[k])).sum();
        let rise: f64 = (0..6).map(|k| way[k] * way[k] / weights[k]).sum();
        for row in rows.iter_mut() {
            row.along = (0..6).map(|k| row.whole[k] * way[k]).sum::<f64>() / row.cost;
        }
        let steep = |far: f64| {
            let each = |r: &Row| r.along * r.cost * (r.pull + far * r.along).clamp(r.lo, r.hi);
            level + far * rise + rows.iter().map(each).sum::<f64>()
        };
        let (mut near, mut far) = (0.0, 1.0);
        while steep(far) < 0.0 && far < 1e6 {
            (near, far) = (far, far * 4.0);
        }
        // Between two bends it is a straight line, which gives the place at once; halves lead to the right piece.
        let (mut low, mut high) = (steep(near), steep(far));
        for i in 0..24 {
            if high <= 0.0 || high - low < 1e-300 {
                break;
            }
            let part = if i % 2 == 0 { -low / (high - low) } else { 0.5 };
            let middle = near + (far - near) * part;
            let there = steep(middle);
            if there.abs() <= 1e-12 * -level_of(&slope, &way) {
                far = middle;
                break;
            }
            if there < 0.0 {
                (near, low) = (middle, there);
            } else {
                (far, high) = (middle, there);
            }
        }
        (0..6).for_each(|k| y[k] += far * way[k]);
    }
    QUICK + find_inside(rows, want, weights, y)
}

/// The same from the inside: every share keeps away from its bounds, by less from step to step, so there are no bends. How
/// many steps it takes hardly depends on how many are at their bounds in the end.
fn find_inside(rows: &mut [Row], want: [f64; 6], weights: &[f64; 6], y: &mut [f64; 6]) -> usize {
    // Those that have no choice only count with what they do.
    let moves = |r: &Row| r.hi - r.lo > 1e-9;
    let mut free = 0.0f64;
    for row in rows.iter_mut() {
        row.share = 0.5 * (row.lo + row.hi);
        (row.pull, row.along) = (BEGINS, BEGINS);
        row.gaps = [0.5 * (row.hi - row.lo); 2];
        free += if moves(row) { 2.0 } else { 0.0 };
    }
    *y = [0.0; 6];
    for step in 0..SURE {
        // `pull` and `along` hold how hard the lower and the upper bound push back.
        let near: f64 = rows
            .iter()
            .filter(|r| moves(r))
            .map(|r| r.pull * r.gaps[0] + r.along * r.gaps[1])
            .sum();
        let near = near / free.max(1.0);
        let mut miss: [f64; 6] = std::array::from_fn(|k| y[k] / weights[k] - want[k]);
        let mut off = 0.0f64;
        for row in rows.iter() {
            (0..6).for_each(|k| miss[k] += row.whole[k] * row.share);
            if moves(row) {
                off = off.max(lean(row, y).abs());
            }
        }
        if near < 1e-4 * CLOSE && off < CLOSE && miss.iter().all(|m| m.abs() < CLOSE) {
            return step;
        }
        let aim = TIGHTER * near;
        // What each wants to change by itself, and how stiff it is.
        let own = |r: &Row, y: &[f64; 6]| {
            let [a, b] = r.gaps;
            let stiff = r.cost + r.pull / a + r.along / b;
            let push = -lean(r, y) + (aim / a - r.pull) - (aim / b - r.along);
            (push, stiff)
        };
        let mut bend = [[0.0; 6]; 6];
        (0..6).for_each(|k| bend[k][k] = 1.0 / weights[k]);
        let mut slope = miss.map(|m| -m);
        for row in rows.iter().filter(|r| moves(r)) {
            let (push, stiff) = own(row, y);
            for a in 0..6 {
                let w = row.whole[a] / stiff;
                slope[a] -= w * push;
                (0..=a).for_each(|b| bend[a][b] += w * row.whole[b]);
            }
        }
        let way = solve(bend, slope);
        if !way.iter().all(|v| v.is_finite()) {
            // The numbers are at their end. What was found so far is possible and close.
            break;
        }
        // All go as far as the first one gets close to a bound.
        let change = |r: &Row| {
            let (push, stiff) = own(r, y);
            let by = (push + (0..6).map(|k| r.whole[k] * way[k]).sum::<f64>()) / stiff;
            let [a, b] = r.gaps;
            let low = (aim - r.pull * (a + by)) / a;
            let high = (aim - r.along * (b - by)) / b;
            (by, low, high)
        };
        let mut far = 1.0f64;
        for row in rows.iter().filter(|r| moves(r)) {
            let ((by, low, high), [a, b]) = (change(row), row.gaps);
            for (has, gets) in [(a, by), (b, -by), (row.pull, low), (row.along, high)] {
                if gets < 0.0 {
                    far = far.min(-0.995 * has / gets);
                }
            }
        }
        for i in 0..rows.len() {
            if moves(&rows[i]) {
                let (by, low, high) = change(&rows[i]);
                let row = &mut rows[i];
                // Nothing gets nearer to 0 than a two hundredth of what it was, so all of these stay above it.
                row.gaps = [row.gaps[0] + far * by, row.gaps[1] - far * by];
                let [a, b] = row.gaps;
                let share = if a < b { row.lo + a } else { row.hi - b };
                row.share = share.clamp(row.lo, row.hi);
                row.pull += far * low;
                row.along += far * high;
            }
        }
        (0..6).for_each(|k| y[k] += far * way[k]);
    }
    SURE
}

/// How far a share is from where effort, bounds and what is missing are even.
fn lean(r: &Row, y: &[f64; 6]) -> f64 {
    let pull: f64 = (0..6).map(|k| r.whole[k] * y[k]).sum();
    r.cost * (r.share - r.set) - pull - r.pull + r.along
}

fn level_of(slope: &[f64; 6], way: &[f64; 6]) -> f64 {
    (0..6).map(|k| slope[k] * way[k]).sum()
}

/// Solves six equations whose matrix is symmetric and positive. Only its lower half is looked at.
fn solve(mut m: [[f64; 6]; 6], mut v: [f64; 6]) -> [f64; 6] {
    for a in 0..6 {
        for b in 0..=a {
            let known: f64 = (0..b).map(|k| m[a][k] * m[b][k]).sum();
            m[a][b] = if a == b {
                (m[a][a] - known).max(1e-30).sqrt()
            } else {
                (m[a][b] - known) / m[b][b]
            };
        }
        let known: f64 = (0..a).map(|k| m[a][k] * v[k]).sum();
        v[a] = (v[a] - known) / m[a][a];
    }
    for a in (0..6).rev() {
        let known: f64 = (a + 1..6).map(|k| m[k][a] * v[k]).sum();
        v[a] = (v[a] - known) / m[a][a];
    }
    v
}

#[cfg(test)]
mod tests {
    use super::*;

    /// One thruster that is asked for far more than it can, or for less, ends at its bound and with numbers one can go on
    /// with; so do many at once, of which some have no choice.
    #[test]
    fn the_surer_way_ends_at_a_bound_with_sound_numbers() {
        let row = |push: f64, hi: f64| Row {
            whole: [push, 0.0, 0.0, 0.0, 0.1 * push, 0.0],
            cost: EFFORT,
            hi,
            ..Row::default()
        };
        for weight in [1.0, 1e6, 1e12] {
            for (asked, at) in [(2.0, 1.0), (-2.0, 0.0), (1e6, 1.0), (1.0, 1.0), (0.0, 0.0)] {
                for count in [1, 40] {
                    let mut rows = vec![row(1.0 / count as f64, 1.0); count];
                    rows.push(row(0.0, 0.0));
                    let (want, weights) = (
                        [asked, 0.0, 0.0, 0.0, 0.0, 0.0],
                        [weight, 1.0, 1.0, 1.0, 1e-9, 1.0],
                    );
                    let mut y = [0.0; 6];
                    find_inside(&mut rows, want, &weights, &mut y);
                    assert!(y.iter().all(|v| v.is_finite()), "{asked} {weight}: {y:?}");
                    for r in &rows[..count] {
                        assert!((0.0..=1.0).contains(&r.share), "{}", r.share);
                        assert!((r.share - at).abs() < 5e-3, "{asked} {weight}: {}", r.share);
                    }
                    assert_eq!(rows[count].share, 0.0);
                }
            }
        }
    }
}
