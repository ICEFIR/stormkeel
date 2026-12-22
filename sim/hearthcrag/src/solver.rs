//! Contact solver for a few bodies of very different mass with many contacts between them.
//!
//! Passing impulses from contact to contact converges slowly when a light body sits between heavy ones.
//! This solver looks for the body velocities instead. They minimise a convex energy: distance from the
//! force-free motion, weighted by mass, plus a stiff one-sided spring per contact. Newton's method finds
//! the minimum in a few steps whatever the mass ratio, because each step solves all bodies together with
//! an exact sparse factorisation. The springs are then re-centred on the impulses found, which takes the
//! remaining give out of them, and friction is limited by the normal impulses of the round before.
//!
//! Final velocities are always computed from the impulses, which act equally and oppositely at one
//! point, so linear and angular momentum are conserved however well or badly the search went. How far
//! contacts still close is measured from those velocities and reported.

use glam::{DMat3, DVec3};

/// Index of a contact side that never moves.
pub const FIXED: usize = usize::MAX;
/// Stiffness of the contact springs in masses of the heaviest body: at first, by how much it grows when
/// a round brings too little, and at most. Soft springs keep Newton's method from flickering between
/// touching and free; accuracy comes from re-centring them, not from stiffness.
const STIFF: f64 = 30.0;
const STIFFER: f64 = 10.0;
const STIFFEST: f64 = 1e5;
/// Rounds of re-centring springs and friction limits.
const ROUNDS: usize = 30;
/// Newton steps per round.
const STEPS: usize = 20;
/// Closing speed that counts as solved, m/s. For ships that move: less than a thousandth of a
/// millimetre per substep. For pushing overlap apart, which adds no speed: a tenth of one.
pub const EXACT: f64 = 5e-5;
pub const ROUGH: f64 = 5e-3;
/// Change of contact speeds between rounds that counts as settled, relative to the fastest contact.
/// Redundant contacts can pass friction among each other for long without moving anything.
const SETTLED: f64 = 3e-4;
/// Rounds after which friction may stay as it is, provided that nothing closes.
const ENOUGH: usize = 5;

#[derive(Clone, Copy)]
pub struct Mover {
    pub vel: DVec3,
    pub spin: DVec3,
    pub mass: f64,
    pub inertia: DMat3,
    pub inv_inertia: DMat3,
}

/// Impulse along the normal and the two tangents.
pub type Impulse = [f64; 3];

#[derive(Clone, Copy)]
pub struct Contact {
    pub a: usize,
    pub b: usize,
    /// The contact point relative to each centre of mass.
    pub ra: DVec3,
    pub rb: DVec3,
    /// Unit normal from `b` to `a`, then two tangents.
    pub axes: DMat3,
    /// Least normal velocity allowed: negative while the gap is open, positive to push overlap apart.
    pub floor: f64,
    /// Most normal impulse the blocks can take before they crush.
    pub limit: f64,
    /// Whether they crush at all. Such blocks may sink in for a moment, because deep enough they break.
    pub soft: bool,
    /// Whether the solution had them bear all they can and give way.
    pub gave: bool,
    pub impulse: Impulse,
    /// Relative velocity before any impulse of this substep.
    start: DVec3,
}

/// Unit vectors that complete `n` to a frame.
fn frame(n: DVec3) -> DMat3 {
    let side = if n.x.abs() < 0.6 { DVec3::X } else { DVec3::Y };
    let t = n.cross(side).normalize();
    DMat3::from_cols(n, t, n.cross(t))
}

fn slip(movers: &[Mover], c: &Contact) -> DVec3 {
    let at = |i: usize, r: DVec3| {
        movers
            .get(i)
            .map_or(DVec3::ZERO, |m| m.vel + m.spin.cross(r))
    };
    at(c.a, c.ra) - at(c.b, c.rb)
}

/// Changes velocities by a world impulse at the contact point: `p` on `a`, `-p` on `b`.
fn push(movers: &mut [Mover], c: &Contact, p: DVec3) {
    if let Some(a) = movers.get_mut(c.a) {
        a.vel += p / a.mass;
        a.spin += a.inv_inertia * c.ra.cross(p);
    }
    if let Some(b) = movers.get_mut(c.b) {
        b.vel -= p / b.mass;
        b.spin -= b.inv_inertia * c.rb.cross(p);
    }
}

impl Contact {
    pub fn new(
        movers: &[Mover],
        (a, b): (usize, usize),
        (ra, rb): (DVec3, DVec3),
        normal: DVec3,
        floor: f64,
        limit: f64,
        impulse: Impulse,
    ) -> Self {
        let mut c = Self {
            a,
            b,
            ra,
            rb,
            axes: frame(normal),
            floor,
            limit,
            soft: limit.is_finite(),
            gave: false,
            impulse,
            start: DVec3::ZERO,
        };
        c.start = slip(movers, &c);
        c
    }

    pub fn world_impulse(&self) -> DVec3 {
        self.axes * DVec3::from_array(self.impulse)
    }

    /// How much faster the contact closes than it may, m/s.
    fn closing(&self, movers: &[Mover]) -> f64 {
        self.floor - slip(movers, self).dot(self.axes.x_axis)
    }

    /// Whether the blocks bear all they can.
    fn is_full(&self) -> bool {
        self.impulse[0] > 0.0 && self.impulse[0] >= self.limit * (1.0 - 1e-6)
    }

    /// Energy the contact took out of the ships this substep, as (normal, friction). An impulse changes
    /// kinetic energy by itself times the mean relative velocity before and after, so summed over all
    /// contacts this is the exact loss.
    pub fn absorbed(&self, movers: &[Mover]) -> (f64, f64) {
        let mean = self.axes.transpose() * ((self.start + slip(movers, self)) * 0.5);
        let [n, t, u] = self.impulse;
        (-n * mean.x, -(t * mean.y + u * mean.z))
    }

    /// Takes the impulse back at the same point in space after the bodies moved.
    pub fn undo(&self, movers: &mut [Mover], moved: &[DVec3]) {
        let travel = |i: usize| moved.get(i).copied().unwrap_or(DVec3::ZERO);
        let shifted = Contact {
            ra: self.ra - travel(self.a),
            rb: self.rb - travel(self.b),
            ..*self
        };
        push(movers, &shifted, -self.world_impulse());
    }
}

/// How well a set of contacts was solved.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Outcome {
    /// Fastest speed at which some contact that should hold still closes, m/s.
    pub residual: f64,
    pub newton_steps: u32,
    /// Islands that could not be solved and stuck together instead.
    pub stuck: u32,
    /// Islands that were only estimated, see [`Solver::estimate`].
    pub rough: u32,
    /// Islands whose solution would have added energy and was drawn towards sticking together.
    pub damped: u32,
    /// Islands whose solution would have thrown some body beyond its speed limit.
    pub yielded: u32,
    /// Work done: contacts times Newton steps or rounds of an estimate.
    pub work: u64,
}

/// What a solution has to respect.
pub struct Rules<'a> {
    pub friction: f64,
    /// The closing speed that counts as solved, [`EXACT`] or [`ROUGH`].
    pub closed: f64,
    /// Islands that still close faster than this are estimated, or stick together, see
    /// [`stick_together`].
    pub tolerance: f64,
    /// Most work to put into exact solutions. The islands that close fastest come first.
    pub allowance: u64,
    /// Rounds of an estimate for islands without a solution.
    pub rounds: u32,
    /// Whether there has to be an answer. Then an island in which blocks that never break still close after
    /// an estimate sticks together. Otherwise it is only counted as stuck, and not to be used.
    pub strict: bool,
    /// How fast a body is at a velocity and spin, as a share of what it may be. Convex in both, and at
    /// most one before contact.
    pub pace: Option<&'a dyn Fn(usize, DVec3, DVec3) -> f64>,
}

type Block = [[f64; 6]; 6];

/// Solves all contacts of a group by splitting them into islands: sets of bodies that really press on
/// each other. Most candidate contacts turn out idle, so they only join when a solution would close them.
#[derive(Default)]
pub struct Solver {
    newton: Newton,
    free: Vec<(DVec3, DVec3)>,
    /// Which contacts take part, and which islands have to be solved again.
    working: Vec<bool>,
    stale: Vec<bool>,
    root: Vec<usize>,
    /// Contacts of all islands, island by island, as (island, contact).
    order: Vec<(usize, usize)>,
    /// Closing speed and place in `order` of each island.
    queue: Vec<(f64, usize, usize)>,
    /// The island at hand: its bodies, their index there, and copies of its movers and contacts.
    bodies: Vec<usize>,
    index: Vec<usize>,
    movers: Vec<Mover>,
    contacts: Vec<Contact>,
    /// Inverse resistance of each contact to an impulse along each axis, for estimates.
    yielding: Vec<DVec3>,
}

/// Times islands may grow because a contact outside them would close.
const PASSES: usize = 12;

fn root(tree: &mut [usize], mut i: usize) -> usize {
    while tree[i] != i {
        tree[i] = tree[tree[i]];
        i = tree[i];
    }
    i
}

impl Solver {
    /// Finds impulses for all contacts and applies them. Contacts bring their last impulses as a guess.
    pub fn solve(
        &mut self,
        contacts: &mut [Contact],
        movers: &mut [Mover],
        positions: &[DVec3],
        rules: &Rules,
    ) -> Outcome {
        let mut outcome = Outcome::default();
        let n = movers.len();
        self.free.clear();
        self.free.extend(movers.iter().map(|m| (m.vel, m.spin)));
        self.stale.clear();
        self.stale.resize(n, false);
        self.working.clear();
        // Contacts that almost close join at once: growing an island later means solving it again.
        let fastest = contacts
            .iter()
            .fold(0.0, |m: f64, c| m.max(c.start.length()));
        let almost = -0.05 * fastest;
        for c in contacts.iter() {
            let works = c.impulse[0] > 0.0 || c.closing(movers) > almost;
            self.working.push(works);
            if works {
                self.mark(c);
            }
        }
        for c in contacts.iter_mut().zip(&self.working).filter(|c| !c.1) {
            c.0.impulse = [0.0; 3];
        }
        for pass in 0..PASSES {
            self.root.clear();
            self.root.extend(0..n);
            for (c, _) in contacts.iter().zip(&self.working).filter(|c| *c.1) {
                if c.a != FIXED && c.b != FIXED {
                    let (a, b) = (root(&mut self.root, c.a), root(&mut self.root, c.b));
                    self.root[a.max(b)] = a.min(b);
                }
            }
            // One stale body makes its whole island stale.
            for i in 0..n {
                let r = root(&mut self.root, i);
                self.stale[r] |= self.stale[i];
            }
            self.order.clear();
            for (i, c) in contacts
                .iter()
                .enumerate()
                .filter(|(i, _)| self.working[*i])
            {
                let island = root(&mut self.root, if c.a == FIXED { c.b } else { c.a });
                if self.stale[island] {
                    self.order.push((island, i));
                }
            }
            self.order.sort_unstable();
            let order = std::mem::take(&mut self.order);
            let mut queue = std::mem::take(&mut self.queue);
            queue.clear();
            let mut from = 0;
            for island in order.chunk_by(|x, y| x.0 == y.0) {
                let closing = |c: &Contact| c.floor - c.start.dot(c.axes.x_axis);
                let closing = island.iter().map(|&(_, i)| closing(&contacts[i]));
                let to = from + island.len();
                queue.push((closing.fold(0.0, f64::max), from, to));
                from = to;
            }
            // What hits hardest is solved first. If something has to be estimated, then ships at rest.
            queue.sort_unstable_by(|x, y| y.0.total_cmp(&x.0).then(x.1.cmp(&y.1)));
            for &(_, from, to) in &queue {
                let island = &order[from..to];
                let rules = Rules {
                    allowance: rules.allowance.saturating_sub(outcome.work),
                    ..*rules
                };
                let one = self.solve_island(island, contacts, movers, positions, &rules);
                outcome.newton_steps += one.newton_steps;
                outcome.residual = outcome.residual.max(one.residual);
                outcome.stuck += one.stuck;
                outcome.rough += one.rough;
                outcome.damped += one.damped;
                outcome.yielded += one.yielded;
                outcome.work += one.work;
            }
            (self.order, self.queue) = (order, queue);
            self.stale.fill(false);

            // Idle contacts that the solution would close have to take part after all.
            let mut grown = false;
            // In the end all take part, so that nothing is left to be added.
            let last = pass + 2 >= PASSES || outcome.work >= rules.allowance;
            for (i, c) in contacts.iter().enumerate() {
                let closing = if self.working[i] {
                    0.0
                } else {
                    c.closing(movers)
                };
                grown |= closing > rules.closed;
                if closing > rules.closed {
                    self.working[i] = true;
                    self.mark(c);
                }
            }
            if !grown {
                break;
            }
            if last {
                for (i, c) in contacts.iter().enumerate() {
                    if !std::mem::replace(&mut self.working[i], true) {
                        self.mark(c);
                    }
                }
            }
        }
        outcome
    }

    fn mark(&mut self, c: &Contact) {
        for i in [c.a, c.b].into_iter().filter(|&i| i != FIXED) {
            self.stale[i] = true;
        }
    }

    fn solve_island(
        &mut self,
        island: &[(usize, usize)],
        contacts: &mut [Contact],
        movers: &mut [Mover],
        positions: &[DVec3],
        rules: &Rules,
    ) -> Outcome {
        self.bodies.clear();
        for &(_, i) in island {
            self.bodies.extend([contacts[i].a, contacts[i].b]);
        }
        self.bodies.retain(|&b| b != FIXED);
        self.bodies.sort_unstable();
        self.bodies.dedup();
        self.index.resize(movers.len().max(self.index.len()), 0);
        self.movers.clear();
        for (at, &b) in self.bodies.iter().enumerate() {
            self.index[b] = at;
            let (vel, spin) = self.free[b];
            self.movers.push(Mover {
                vel,
                spin,
                ..movers[b]
            });
        }
        let local = |b: usize| if b == FIXED { FIXED } else { self.index[b] };
        self.contacts.clear();
        self.contacts.extend(island.iter().map(|&(_, i)| Contact {
            a: local(contacts[i].a),
            b: local(contacts[i].b),
            ..contacts[i]
        }));
        let mut outcome = self
            .newton
            .solve(&mut self.contacts, &mut self.movers, rules);
        let size = self.contacts.len() as u64;
        outcome.work = outcome.newton_steps as u64 * size;
        if outcome.rough > 0 || outcome.residual > rules.tolerance {
            // Blocks that never break get a second chance, with more rounds.
            for rounds in [rules.rounds, 4 * rules.rounds] {
                outcome.residual = self.estimate(rules.friction, rounds);
                outcome.work += rounds as u64 * size;
                if outcome.residual <= rules.tolerance || !rules.strict {
                    break;
                }
            }
            outcome.rough = 1;
        }
        for c in &mut self.contacts {
            c.gave = c.is_full();
        }
        let before = self.movers.iter().zip(&self.bodies);
        let before: f64 = before.map(|(m, &b)| energy(&[self.free(m, b)])).sum();
        let mut drawn = true;
        if outcome.residual > rules.tolerance && !rules.strict {
            (outcome.stuck, drawn) = (1, false);
        } else if outcome.residual > rules.tolerance {
            self.movers = self.stuck_together(positions);
            (outcome.residual, outcome.stuck) = (0.0, 1);
        } else if self.contacts.iter().all(|c| c.floor <= 0.0)
            && energy(&self.movers) > before * (1.0 + 1e-9)
        {
            // Nothing here pushes on its own, so contact can only take energy. Friction that did not
            // settle in the rounds it had may still give some.
            let solved = energy(&self.movers);
            let stuck = self.stuck_together(positions);
            // Both keep momentum and close no gap, and so does every mixture. Energy is convex, so
            // this one has no more than there was before.
            self.draw_towards(&stuck, (solved - before) / (solved - energy(&stuck)));
            outcome.damped = 1;
        } else {
            drawn = false;
        }
        if let Some(pace) = rules.pace {
            let of = |movers: &[Mover]| {
                let each = movers.iter().zip(&self.bodies);
                each.fold(0.0, |top: f64, (m, &b)| top.max(pace(b, m.vel, m.spin)))
            };
            let now = of(&self.movers);
            if now > 1.0 {
                // Cutting down one body alone would take momentum out of the world. All are drawn towards
                // moving on as one piece, which closes no gap either, so nothing passes through anything.
                // A piece that would turn too fast turns slower: without any spin it moves at the mean
                // velocity, and nobody was faster than allowed before.
                let mut goal = self.stuck_together(positions);
                let turning = of(&goal);
                if turning > 1.0 {
                    let mass: f64 = goal.iter().map(|m| m.mass).sum();
                    let mean = goal.iter().map(|m| m.vel * m.mass).sum::<DVec3>() / mass;
                    let straight: Vec<Mover> = goal
                        .iter()
                        .map(|m| Mover {
                            vel: mean,
                            spin: DVec3::ZERO,
                            ..*m
                        })
                        .collect();
                    let share = part_way(turning, of(&straight));
                    self.movers.clone_from(&goal);
                    self.draw_towards(&straight, share);
                    goal.clone_from(&self.movers);
                } else {
                    let share = part_way(now, turning);
                    self.draw_towards(&goal, share);
                    goal.clone_from(&self.movers);
                }
                self.movers = goal;
                drawn = true;
                outcome.yielded = 1;
            }
        }
        if drawn {
            // The blocks felt the blow all the same. What it did to them is worth no more than what the
            // ships lost.
            let lost = before - energy(&self.movers);
            let told: f64 = self
                .contacts
                .iter()
                .map(|c| c.absorbed(&self.movers))
                .map(|(n, f)| n + f)
                .sum();
            let share = if told > lost {
                (lost / told).max(0.0)
            } else {
                1.0
            };
            for c in &mut self.contacts {
                c.impulse = c.impulse.map(|p| p * share);
            }
        }
        for (m, &b) in self.movers.iter().zip(&self.bodies) {
            movers[b] = *m;
        }
        for (c, &(_, i)) in self.contacts.iter().zip(island) {
            (contacts[i].impulse, contacts[i].gave) = (c.impulse, c.gave);
        }
        outcome
    }

    /// Improves the impulses of the island one contact at a time, for a fixed number of rounds. Whatever
    /// comes out keeps momentum and asks no more of a block than it can bear. What still closes sinks in;
    /// that is no way through, because blocks that are pushed in too deep break. Returns how fast blocks
    /// close that never break.
    fn estimate(&mut self, friction: f64, rounds: u32) -> f64 {
        let (contacts, movers) = (&mut self.contacts, &mut self.movers);
        self.yielding.clear();
        self.yielding.extend(contacts.iter().map(|c| {
            let along = |axis: DVec3| {
                let side = |i: usize, r: DVec3| {
                    let part = |m: &Mover| {
                        let arm = r.cross(axis);
                        1.0 / m.mass + arm.dot(m.inv_inertia * arm)
                    };
                    movers.get(i).map_or(0.0, part)
                };
                1.0 / (side(c.a, c.ra) + side(c.b, c.rb))
            };
            DVec3::new(
                along(c.axes.x_axis),
                along(c.axes.y_axis),
                along(c.axes.z_axis),
            )
        }));
        for _ in 0..rounds {
            // Those that never break have the last word.
            for hard in [false, true] {
                for (c, k) in contacts.iter_mut().zip(&self.yielding) {
                    if c.soft == hard {
                        continue;
                    }
                    let old = c.impulse;
                    let v = c.axes.transpose() * slip(movers, c);
                    let n = (old[0] + (c.floor - v.x) * k.x).clamp(0.0, c.limit);
                    let (t, u) = (old[1] - v.y * k.y, old[2] - v.z * k.z);
                    let share = (n * friction / (t * t + u * u).sqrt()).min(1.0);
                    let share = if share.is_nan() { 0.0 } else { share };
                    c.impulse = [n, t * share, u * share];
                    let [n, t, u] = [0, 1, 2].map(|i| c.impulse[i] - old[i]);
                    let change = c.axes * DVec3::new(n, t, u);
                    push(movers, c, change);
                }
            }
        }
        let hard = contacts.iter().filter(|c| !c.soft);
        hard.fold(0.0, |m: f64, c| m.max(c.closing(movers)))
    }

    /// A body of the island as it would move without contact.
    fn free(&self, m: &Mover, body: usize) -> Mover {
        let (vel, spin) = self.free[body];
        Mover { vel, spin, ..*m }
    }

    /// The same bodies if they moved on as one piece.
    fn stuck_together(&self, positions: &[DVec3]) -> Vec<Mover> {
        let bodies = self.movers.iter().zip(&self.bodies);
        let mut stuck: Vec<Mover> = bodies.map(|(m, &b)| self.free(m, b)).collect();
        let centres: Vec<DVec3> = self.bodies.iter().map(|&b| positions[b]).collect();
        stick_together(&self.contacts, &mut stuck, &centres);
        stuck
    }

    fn draw_towards(&mut self, goal: &[Mover], share: f64) {
        let share = share.clamp(0.0, 1.0);
        for (m, g) in self.movers.iter_mut().zip(goal) {
            m.vel = m.vel.lerp(g.vel, share);
            m.spin = m.spin.lerp(g.spin, share);
        }
    }
}

/// The share of the way from `now`, which is above one, to `there`, where a convex measure is down to one.
fn part_way(now: f64, there: f64) -> f64 {
    ((now - 1.0) / (now - there) * (1.0 + 1e-12)).clamp(0.0, 1.0)
}

/// Reusable buffers for solving one island.
#[derive(Default)]
struct Newton {
    /// Velocities without contact, and the current guess.
    free: Vec<[DVec3; 2]>,
    now: Vec<[DVec3; 2]>,
    /// The guess before the round at hand.
    good: Vec<[DVec3; 2]>,
    step: Vec<[DVec3; 2]>,
    /// Impulses the springs are centred on, and the friction limits.
    centre: Vec<Impulse>,
    cone: Vec<f64>,
    /// Slip at the current guess and its change along the Newton step, on the axes of each contact.
    slip: Vec<DVec3>,
    turn: Vec<DVec3>,
    /// Slips at the end of the round before.
    last: Vec<DVec3>,
    matrix: SparseBlocks,
}

impl Newton {
    /// Finds impulses for all contacts and applies them.
    fn solve(&mut self, contacts: &mut [Contact], movers: &mut [Mover], rules: &Rules) -> Outcome {
        let (friction, closed) = (rules.friction, rules.closed);
        let mut outcome = Outcome::default();
        if contacts.is_empty() {
            return outcome;
        }
        let affordable = rules.allowance / contacts.len() as u64;
        self.free.clear();
        self.free.extend(movers.iter().map(|m| [m.vel, m.spin]));
        let heaviest = movers.iter().fold(0.0, |m: f64, b| m.max(b.mass));
        let lightest = movers.iter().fold(f64::INFINITY, |m: f64, b| m.min(b.mass));
        let fastest = contacts
            .iter()
            .fold(0.0, |m: f64, c| m.max(c.start.length()));
        self.matrix.shape(movers.len(), contacts);

        self.centre.clear();
        self.centre.extend(contacts.iter().map(|c| {
            let [n, t, u] = c.impulse;
            [n.min(c.limit), t, u]
        }));
        self.cone.clear();
        self.cone
            .extend(self.centre.iter().map(|p| p[0] * friction));
        for (c, p) in contacts.iter_mut().zip(&self.centre) {
            c.impulse = *p;
            push(movers, c, c.world_impulse());
        }
        // A spring that reaches the crushing limit within a hair's breadth is as good as a jump, and
        // jumps are what Newton's method cannot see coming. So the limit is spread over the speeds at hand.
        let weakest = contacts
            .iter()
            .fold(f64::INFINITY, |m: f64, c| m.min(c.limit));
        // Measured with the remembered impulses in place, because in a steady press they are nearly right.
        let worst = contacts
            .iter()
            .fold(0.0, |m: f64, c| m.max(c.closing(movers)));
        let mut stiff = (heaviest * STIFF).min(weakest / worst.max(closed * 100.0));
        let mut top = heaviest * STIFFEST;
        self.now.clear();
        self.now.extend(movers.iter().map(|m| [m.vel, m.spin]));
        self.last.clear();
        self.last.resize(contacts.len(), DVec3::INFINITY);
        let mut before = f64::INFINITY;
        // Until a round succeeds, the remembered impulses are all there is.
        outcome.residual = worst;
        for round in 0..ROUNDS {
            // Newton may stop when its error in any impulse hardly moves the lightest body, or drowns in
            // rounding. An impulse error e costs e * e / stiff of energy.
            let error = (lightest * closed * 0.1).max(heaviest * fastest * 1e-13);
            let fine = error * error / stiff;
            self.good.clone_from(&self.now);
            let left = affordable - outcome.newton_steps as u64;
            let most = left.min(STEPS as u64) as u32;
            let (steps, found) = self.minimise(contacts, movers, stiff, fine, most);
            outcome.newton_steps += steps;
            if !found && most < STEPS as u32 {
                // Out of work. Remembered impulses may hold everything apart and still be wrong about
                // friction, so whatever there is has to be improved in another way.
                outcome.rough = 1;
                break;
            }
            if !found {
                // Too stiff to find a way from here. Centring springs on an unfinished search would only
                // carry its error on, so go back and try with softer ones.
                std::mem::swap(&mut self.good, &mut self.now);
                top = stiff * 0.5;
                stiff *= 0.1;
                continue;
            }
            // The impulses decide: velocities follow from them exactly.
            for (m, free) in movers.iter_mut().zip(&self.free) {
                [m.vel, m.spin] = *free;
            }
            for (i, c) in contacts.iter_mut().enumerate() {
                let (p, _) = respond(c, self.slip[i], stiff, &self.centre[i], self.cone[i]);
                c.impulse = p;
                self.centre[i] = p;
                // The limit follows the normal impulse, which follows the limit. Meeting halfway keeps the
                // two from chasing each other in circles.
                let share = if round < 2 { 1.0 } else { 0.5 };
                self.cone[i] += (p[0] * friction - self.cone[i]) * share;
                push(movers, c, c.world_impulse());
            }
            outcome.residual = 0.0;
            let (mut change, mut parting) = (0.0f64, 0.0f64);
            for (c, last) in contacts.iter().zip(&mut self.last) {
                let slip = slip(movers, c);
                change = change.max((slip - *last).length_squared());
                *last = slip;
                let closing = c.floor - slip.dot(c.axes.x_axis);
                if !c.is_full() {
                    outcome.residual = outcome.residual.max(closing);
                }
                // A contact that still pushes surfaces apart that part already would do work.
                if c.impulse[0] > 0.0 {
                    parting = parting.max(-closing);
                }
            }
            for (now, m) in self.now.iter_mut().zip(movers.iter()) {
                *now = [m.vel, m.spin];
            }
            let wrong = outcome.residual.max(parting);
            let solved = wrong <= closed.max(fastest * 1e-6);
            let steady = change.sqrt() <= closed.max(fastest * SETTLED);
            // Without friction one good round is enough; with it the limits need a second opinion.
            if solved && (steady || friction == 0.0 || round >= ENOUGH) {
                break;
            }
            if !solved && wrong > before * 0.3 {
                stiff = (stiff * STIFFER).min(top);
            }
            before = wrong;
        }
        outcome
    }

    /// Newton's method with an exact line search on the current springs. Leaves the slips up to date.
    /// Returns the steps taken, at most `most`, and whether they reached the minimum.
    fn minimise(
        &mut self,
        contacts: &[Contact],
        movers: &[Mover],
        stiff: f64,
        fine: f64,
        most: u32,
    ) -> (u32, bool) {
        let at = |v: &[[DVec3; 2]], c: &Contact| {
            let side = |i: usize, r: DVec3| v.get(i).map_or(DVec3::ZERO, |v| v[0] + v[1].cross(r));
            c.axes.transpose() * (side(c.a, c.ra) - side(c.b, c.rb))
        };
        self.slip.clear();
        self.slip.extend(contacts.iter().map(|c| at(&self.now, c)));
        for steps in 1..=most {
            self.matrix.reset(movers);
            for (i, m) in movers.iter().enumerate() {
                let [v, w] = self.now[i];
                let [v0, w0] = self.free[i];
                self.matrix.rhs[i] = join((v0 - v) * m.mass, m.inertia * (w0 - w));
            }
            for (i, c) in contacts.iter().enumerate() {
                let (p, k) = respond(c, self.slip[i], stiff, &self.centre[i], self.cone[i]);
                self.matrix
                    .add_contact(i, c, c.axes * DVec3::from_array(p), &k);
            }
            // Slope of the energy along the step; twice the energy still to gain.
            let gain = self.matrix.solve(&mut self.step);
            self.turn.clear();
            self.turn.extend(contacts.iter().map(|c| at(&self.step, c)));
            let length = self.line_search(contacts, movers, stiff, gain);
            for (now, step) in self.now.iter_mut().zip(&self.step) {
                now[0] += step[0] * length;
                now[1] += step[1] * length;
            }
            for (slip, turn) in self.slip.iter_mut().zip(&self.turn) {
                *slip += *turn * length;
            }
            // The step just taken made this gain; once springs stop switching, one step is exact.
            if gain <= fine {
                return (steps, true);
            }
        }
        (most, false)
    }

    /// The step length where the energy stops falling. Its slope only ever rises along the way.
    fn line_search(&self, contacts: &[Contact], movers: &[Mover], stiff: f64, gain: f64) -> f64 {
        let (mut linear, mut square) = (0.0, 0.0);
        for (i, m) in movers.iter().enumerate() {
            let ([v, w], [v0, w0], [dv, dw]) = (self.now[i], self.free[i], self.step[i]);
            let heavy = m.inertia * dw;
            linear += m.mass * (v - v0).dot(dv) + (w - w0).dot(heavy);
            square += m.mass * dv.length_squared() + dw.dot(heavy);
        }
        let slope = |t: f64| {
            let mut sum = linear + square * t;
            for (i, c) in contacts.iter().enumerate() {
                let slip = self.slip[i] + self.turn[i] * t;
                let (p, _) = respond(c, slip, stiff, &self.centre[i], self.cone[i]);
                sum -= DVec3::from_array(p).dot(self.turn[i]);
            }
            sum
        };
        let (mut lo, mut hi) = (0.0, 1.0);
        let (mut at_lo, mut at_hi) = (-gain, slope(1.0));
        if at_hi <= gain * 0.1 {
            return 1.0;
        }
        // Regula falsi with bisection as a safeguard.
        for round in 0..40 {
            let mut t = lo - at_lo * (hi - lo) / (at_hi - at_lo);
            if round % 2 == 1 {
                t = (lo + hi) * 0.5;
            }
            let s = slope(t);
            if s.abs() <= gain * 0.1 {
                return t;
            }
            if s < 0.0 {
                (lo, at_lo) = (t, s);
            } else {
                (hi, at_hi) = (t, s);
            }
        }
        lo
    }
}

/// How springs and friction answer a slip `v` on the contact axes: the impulse on the same axes, and its stiffness there as
/// (normal, tangent matrix entries tt, uu, tu).
#[inline]
fn respond(c: &Contact, v: DVec3, stiff: f64, centre: &Impulse, cone: f64) -> (Impulse, [f64; 4]) {
    let n = centre[0] + stiff * (c.floor - v.x);
    let (normal, kn) = if n <= 0.0 {
        (0.0, 0.0)
    } else if n >= c.limit {
        (c.limit, 0.0)
    } else {
        (n, stiff)
    };
    if cone <= 0.0 {
        return ([normal, 0.0, 0.0], [kn, 0.0, 0.0, 0.0]);
    }
    let (t, u) = (centre[1] - stiff * v.y, centre[2] - stiff * v.z);
    let size = (t * t + u * u).sqrt();
    if size <= cone {
        return ([normal, t, u], [kn, stiff, stiff, 0.0]);
    }
    let (x, y, k) = (t / size, u / size, stiff * cone / size);
    let k = [kn, k * y * y, k * x * x, -k * x * y];
    ([normal, x * cone, y * cone], k)
}

fn join(a: DVec3, b: DVec3) -> [f64; 6] {
    [a.x, a.y, a.z, b.x, b.y, b.z]
}

fn is_minus_zero(v: f64) -> bool {
    v.to_bits() == (-0.0f64).to_bits()
}

/// `[r]' * axes * k * axes' * [r]` as a plain product of matrices, for the signs of its zeros.
#[cold]
fn plain_corner(c: &Contact, k: &[f64; 4], r: DVec3) -> DMat3 {
    let [n, tt, uu, tu] = *k;
    let on_axes = DMat3::from_cols_array(&[n, 0.0, 0.0, 0.0, tt, tu, 0.0, tu, uu]);
    let cross = DMat3::from_cols_array(&[0.0, r.z, -r.y, -r.z, 0.0, r.x, r.y, -r.x, 0.0]);
    let world = c.axes * on_axes * c.axes.transpose();
    cross * (world * cross * -1.0)
}

/// A symmetric matrix of 6x6 blocks, one row per body, factored in an order that keeps it sparse.
#[derive(Default)]
struct SparseBlocks {
    /// Place of each body in the elimination order, and the inverse.
    place: Vec<usize>,
    order: Vec<usize>,
    /// Blocks below the diagonal by column: (row place, block index), rows ascending.
    columns: Vec<Vec<(usize, usize)>>,
    diagonal: Vec<Block>,
    lower: Vec<Block>,
    /// Block index of each contact, if it joins two bodies, and whether `a` is the lower row.
    joint: Vec<Option<(usize, bool)>>,
    rhs: Vec<[f64; 6]>,
    /// Whether an inertia has an entry of minus zero, whose sign takes care to keep.
    signed: bool,
    links: Vec<Vec<usize>>,
}

impl SparseBlocks {
    /// Plans the elimination: bodies with the fewest neighbours first, which for ships around a few
    /// large ones adds next to no blocks.
    fn shape(&mut self, n: usize, contacts: &[Contact]) {
        self.links.resize_with(n.max(self.links.len()), Vec::new);
        self.columns
            .resize_with(n.max(self.columns.len()), Vec::new);
        self.links.iter_mut().for_each(Vec::clear);
        self.columns.iter_mut().for_each(Vec::clear);
        let joined = |c: &Contact| c.a != FIXED && c.b != FIXED;
        for c in contacts.iter().filter(|c| joined(c)) {
            for (x, y) in [(c.a, c.b), (c.b, c.a)] {
                if let Err(at) = self.links[x].binary_search(&y) {
                    self.links[x].insert(at, y);
                }
            }
        }
        self.place.clear();
        self.place.resize(n, FIXED);
        self.order.clear();
        let mut blocks = 0;
        for k in 0..n {
            let left = (0..n).filter(|&i| self.place[i] == FIXED);
            let next = left.min_by_key(|&i| self.links[i].len()).unwrap();
            self.place[next] = k;
            self.order.push(next);
            let around = std::mem::take(&mut self.links[next]);
            for &x in &around {
                self.links[x].retain(|&y| y != next);
                for &y in &around {
                    if x != y
                        && let Err(at) = self.links[x].binary_search(&y)
                    {
                        self.links[x].insert(at, y);
                    }
                }
                self.columns[k].push((x, blocks));
                blocks += 1;
            }
            self.links[next] = around;
        }
        for column in &mut self.columns[..n] {
            for entry in column.iter_mut() {
                entry.0 = self.place[entry.0];
            }
            column.sort_unstable();
        }
        self.lower.resize(blocks, [[0.0; 6]; 6]);
        self.diagonal.resize(n, [[0.0; 6]; 6]);
        self.rhs.resize(n, [0.0; 6]);
        self.joint.clear();
        for c in contacts {
            let block = joined(c).then(|| {
                let (a, b) = (self.place[c.a], self.place[c.b]);
                let column = &self.columns[a.min(b)];
                let at = column.binary_search_by_key(&a.max(b), |e| e.0).unwrap();
                (column[at].1, a > b)
            });
            self.joint.push(block);
        }
    }

    /// Starts over with the masses alone. Diagonal and right side are indexed by body.
    fn reset(&mut self, movers: &[Mover]) {
        self.lower.fill([[0.0; 6]; 6]);
        self.signed = false;
        for (d, m) in self.diagonal.iter_mut().zip(movers) {
            *d = [[0.0; 6]; 6];
            for i in 0..3 {
                d[i][i] = m.mass;
                for j in 0..3 {
                    d[i + 3][j + 3] = m.inertia.col(j)[i];
                }
                for j in 0..i {
                    self.signed |= is_minus_zero(d[i + 3][j + 3]);
                }
            }
        }
    }

    /// Adds the pull `p` and stiffness of one contact.
    #[inline]
    fn add_contact(&mut self, i: usize, c: &Contact, p: DVec3, k: &[f64; 4]) {
        if self.signed {
            self.add_signed(i, c, p, k);
        } else {
            self.add::<false>(i, c, p, k);
        }
    }

    #[cold]
    fn add_signed(&mut self, i: usize, c: &Contact, p: DVec3, k: &[f64; 4]) {
        self.add::<true>(i, c, p, k);
    }

    #[inline(always)]
    fn add<const SIGNED: bool>(&mut self, i: usize, c: &Contact, p: DVec3, k: &[f64; 4]) {
        for (body, r, sign) in [(c.a, c.ra, 1.0), (c.b, c.rb, -1.0)] {
            if body != FIXED && p != DVec3::ZERO {
                let part = join(p * sign, r.cross(p) * sign);
                (0..6).for_each(|j| self.rhs[body][j] += part[j]);
            }
        }
        if *k == [0.0; 4] {
            return;
        }
        // Stiffness on world axes: axes * k * axes'. Written out, because most entries of `k` are zero.
        let [n, tt, uu, tu] = *k;
        let [x, y, z] = [c.axes.x_axis, c.axes.y_axis, c.axes.z_axis];
        let bent = [x * n, y * tt + z * tu, y * tu + z * uu];
        let world = [0, 1, 2].map(|j| bent[0] * x[j] + bent[1] * y[j] + bent[2] * z[j]);
        // A point at r moves by v + w x r = v - [r]w, so its rows are (1, -[r]). `[r]` times a column is a
        // cross product, and this is `world * -[r]`:
        let turned = |r: DVec3| {
            [
                world[2] * r.y - world[1] * r.z,
                world[0] * r.z - world[2] * r.x,
                world[1] * r.x - world[0] * r.y,
            ]
        };
        for (body, r) in [(c.a, c.ra), (c.b, c.rb)] {
            if body == FIXED {
                continue;
            }
            // Factoring reads no more than the lower half of a block on the diagonal.
            let to = &mut self.diagonal[body];
            let turned = turned(r);
            for j in 0..3 {
                let (lower, corner) = (r.cross(world[j]), r.cross(turned[j]));
                for i in 0..3 {
                    to[i + 3][j] += lower[i];
                }
                for i in j..3 {
                    to[i][j] += world[j][i];
                    let inertia = &mut to[i + 3][j + 3];
                    // Only inertia can start at minus zero, and then a zero may decide the sign.
                    let sign = SIGNED && corner[i] == 0.0 && is_minus_zero(*inertia);
                    *inertia += if sign {
                        plain_corner(c, k, r).col(j)[i]
                    } else {
                        corner[i]
                    };
                }
            }
        }
        if let Some((block, a_is_row)) = self.joint[i] {
            let (row, column) = if a_is_row { (c.ra, c.rb) } else { (c.rb, c.ra) };
            let to = &mut self.lower[block];
            let turned = turned(column);
            for j in 0..3 {
                let (lower, corner) = (row.cross(world[j]), row.cross(turned[j]));
                for i in 0..3 {
                    to[i][j] -= world[j][i];
                    to[i][j + 3] -= turned[j][i];
                    to[i + 3][j] -= lower[i];
                    to[i + 3][j + 3] -= corner[i];
                }
            }
        }
    }

    /// Factors the matrix and solves for the step. Returns right side times step.
    fn solve(&mut self, out: &mut Vec<[DVec3; 2]>) -> f64 {
        let n = self.order.len();
        out.clear();
        out.resize(n, [DVec3::ZERO; 2]);
        for k in 0..n {
            let body = self.order[k];
            factor(&mut self.diagonal[body]);
            let pivot = self.diagonal[body];
            let column = &self.columns[k];
            for &(_, block) in column {
                divide(&mut self.lower[block], &pivot);
            }
            for (i, &(row, x)) in column.iter().enumerate() {
                let x = self.lower[x];
                subtract(&mut self.diagonal[self.order[row]], &x, &x);
                for &(below, y) in &column[i + 1..] {
                    let place = self.columns[row].binary_search_by_key(&below, |e| e.0);
                    let target = self.columns[row][place.unwrap()].1;
                    let y = self.lower[y];
                    subtract(&mut self.lower[target], &y, &x);
                }
            }
        }
        // Forward and back substitution on a copy, because the right side is needed once more.
        for k in 0..n {
            let body = self.order[k];
            let mut x = self.rhs[body];
            // Entries already hold the contributions of earlier columns through `out`.
            let done = join(out[body][0], out[body][1]);
            (0..6).for_each(|i| x[i] -= done[i]);
            let l = &self.diagonal[body];
            for i in 0..6 {
                for j in 0..i {
                    x[i] -= l[i][j] * x[j];
                }
                x[i] /= l[i][i];
            }
            for &(row, block) in &self.columns[k] {
                let mut sum = [0.0; 6];
                for (i, s) in sum.iter_mut().enumerate() {
                    *s = (0..6).map(|j| self.lower[block][i][j] * x[j]).sum();
                }
                let to = &mut out[self.order[row]];
                to[0] += DVec3::new(sum[0], sum[1], sum[2]);
                to[1] += DVec3::new(sum[3], sum[4], sum[5]);
            }
            out[body] = [DVec3::new(x[0], x[1], x[2]), DVec3::new(x[3], x[4], x[5])];
        }
        for k in (0..n).rev() {
            let body = self.order[k];
            let mut x = join(out[body][0], out[body][1]);
            for &(row, block) in &self.columns[k] {
                let y = out[self.order[row]];
                let y = join(y[0], y[1]);
                for (j, x) in x.iter_mut().enumerate() {
                    *x -= (0..6).map(|i| self.lower[block][i][j] * y[i]).sum::<f64>();
                }
            }
            let l = &self.diagonal[body];
            for i in (0..6).rev() {
                for j in i + 1..6 {
                    x[i] -= l[j][i] * x[j];
                }
                x[i] /= l[i][i];
            }
            out[body] = [DVec3::new(x[0], x[1], x[2]), DVec3::new(x[3], x[4], x[5])];
        }
        let work = |(r, x): (&[f64; 6], &[DVec3; 2])| {
            let x = join(x[0], x[1]);
            (0..6).map(|i| r[i] * x[i]).sum::<f64>()
        };
        self.rhs.iter().zip(out.iter()).map(work).sum()
    }
}

/// Replaces a symmetric positive block by its Cholesky factor.
fn factor(a: &mut Block) {
    for i in 0..6 {
        for j in 0..=i {
            let mut sum = a[i][j];
            for k in 0..j {
                sum -= a[i][k] * a[j][k];
            }
            a[i][j] = if i == j {
                // Rounding must not turn a tiny pivot negative.
                sum.max(a[i][i].abs() * 1e-14).sqrt()
            } else {
                sum / a[j][j]
            };
        }
    }
}

/// `x = x * inverse(l')` for a lower factor `l`.
fn divide(x: &mut Block, l: &Block) {
    for row in x {
        for j in 0..6 {
            for k in 0..j {
                row[j] -= row[k] * l[j][k];
            }
            row[j] /= l[j][j];
        }
    }
}

/// `a -= x * y'`.
fn subtract(a: &mut Block, x: &Block, y: &Block) {
    for (a, x) in a.iter_mut().zip(x) {
        for (a, y) in a.iter_mut().zip(y) {
            *a -= (0..6).map(|k| x[k] * y[k]).sum::<f64>();
        }
    }
}

pub fn energy(movers: &[Mover]) -> f64 {
    let one = |m: &Mover| m.mass * m.vel.length_squared() + m.spin.dot(m.inertia * m.spin);
    movers.iter().map(one).sum::<f64>() * 0.5
}

/// Last resort for contacts that could not be solved: every cluster of touching bodies moves on as if it
/// were one rigid piece. Nothing closes, momentum stays, and the lost energy is what sticking costs.
/// Clusters that touch the terrain stop.
pub fn stick_together(contacts: &[Contact], movers: &mut [Mover], positions: &[DVec3]) {
    let mut cluster: Vec<usize> = (0..movers.len()).collect();
    fn root(cluster: &[usize], mut i: usize) -> usize {
        while cluster[i] != i {
            i = cluster[i];
        }
        i
    }
    let mut grounded = vec![false; movers.len()];
    for c in contacts.iter().filter(|c| c.a != FIXED && c.b != FIXED) {
        let (a, b) = (root(&cluster, c.a), root(&cluster, c.b));
        cluster[a.max(b)] = a.min(b);
    }
    for c in contacts.iter() {
        if c.b == FIXED {
            let r = root(&cluster, c.a);
            grounded[r] = true;
        }
    }
    for r in 0..movers.len() {
        let members: Vec<usize> = (0..movers.len())
            .filter(|&i| root(&cluster, i) == r)
            .collect();
        if members.len() < 2 && !members.iter().any(|&i| grounded[i]) {
            continue;
        }
        let mass: f64 = members.iter().map(|&i| movers[i].mass).sum();
        let sum = |f: &dyn Fn(usize) -> DVec3| members.iter().map(|&i| f(i)).sum::<DVec3>();
        let centre = sum(&|i| positions[i] * movers[i].mass) / mass;
        let vel = sum(&|i| movers[i].vel * movers[i].mass) / mass;
        let mut inertia = DMat3::ZERO;
        for &i in &members {
            let r = positions[i] - centre;
            let outer = DMat3::from_cols(r * r.x, r * r.y, r * r.z);
            let point = DMat3::from_diagonal(DVec3::splat(r.length_squared())) - outer;
            inertia += movers[i].inertia + point * movers[i].mass;
        }
        let momentum = sum(&|i| {
            let m = &movers[i];
            m.inertia * m.spin + (positions[i] - centre).cross((m.vel - vel) * m.mass)
        });
        let spin = inertia.inverse() * momentum;
        for &i in &members {
            let still = grounded[r];
            movers[i].spin = if still { DVec3::ZERO } else { spin };
            let moving = vel + spin.cross(positions[i] - centre);
            movers[i].vel = if still { DVec3::ZERO } else { moving };
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A contact found in review: the zero it adds to an inertia of minus zero has to be the old one.
    #[test]
    fn a_contact_keeps_the_sign_of_zero() {
        let mut inertia = DMat3::IDENTITY;
        (inertia.y_axis.z, inertia.z_axis.y) = (-0.0, -0.0);
        let mover = Mover {
            vel: DVec3::ZERO,
            spin: DVec3::ZERO,
            mass: 1.0,
            inertia,
            inv_inertia: DMat3::IDENTITY,
        };
        let arms = (DVec3::new(-1.0, 0.0, 1.0), DVec3::ZERO);
        let contact = Contact::new(&[mover], (0, FIXED), arms, DVec3::X, 0.0, 1.0, [0.0; 3]);
        let mut matrix = SparseBlocks::default();
        matrix.shape(1, &[contact]);
        matrix.reset(&[mover]);
        assert_eq!(matrix.diagonal[0][5][4].to_bits(), (-0.0f64).to_bits());
        matrix.add_contact(0, &contact, DVec3::ZERO, &[30.0, 0.0, 0.0, 0.0]);
        assert_eq!(matrix.diagonal[0][5][4].to_bits(), 0.0f64.to_bits());
    }

    /// What a contact adds is written out by hand. It has to be the plain product of matrices to the last
    /// bit, or worlds would run differently.
    #[test]
    fn contacts_add_the_plain_product_of_matrices() {
        let mut state = 7u64;
        let mut roll = || {
            state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
            let x = (state ^ state >> 30).wrapping_mul(0xbf58_476d_1ce4_e5b9);
            (x ^ x >> 27) as u32 as f64 / u32::MAX as f64 * 2.0 - 1.0
        };
        let movers = [Mover {
            vel: DVec3::ZERO,
            spin: DVec3::ZERO,
            mass: 3e6,
            inertia: DMat3::from_diagonal(DVec3::new(2e8, 5e8, 6e8)),
            inv_inertia: DMat3::IDENTITY,
        }; 2];
        let plain = |to: &mut Block, world: DMat3, [left, right]: [DVec3; 2], sign: f64| {
            let cross = |r: DVec3| {
                DMat3::from_cols(
                    DVec3::new(0.0, r.z, -r.y),
                    DVec3::new(-r.z, 0.0, r.x),
                    DVec3::new(r.y, -r.x, 0.0),
                )
            };
            let turned = world * cross(right) * -1.0;
            let (lower, corner) = (cross(left) * world, cross(left) * turned);
            for i in 0..3 {
                for j in 0..3 {
                    to[i][j] += sign * world.col(j)[i];
                    to[i][j + 3] += sign * turned.col(j)[i];
                    to[i + 3][j] += sign * lower.col(j)[i];
                    to[i + 3][j + 3] += sign * corner.col(j)[i];
                }
            }
        };
        // One contact alone shows the sign of every zero, many show the order of the sums.
        for (n, (a, b)) in (0..4000).flat_map(|n| {
            let pairs = [(0, 1), (1, 0), (0, FIXED), (FIXED, 1)];
            pairs.map(|pair| (if n == 0 { 500 } else { 1 + n % 2 }, pair))
        }) {
            let mut movers = movers;
            for m in &mut movers {
                for (i, j) in [(0, 1), (0, 2), (1, 2)] {
                    let v = [0.0, -0.0, -0.0, 1e7][(roll().abs() * 3.999) as usize];
                    (m.inertia.col_mut(i)[j], m.inertia.col_mut(j)[i]) = (v, v);
                }
            }
            let contacts: Vec<Contact> = (0..n)
                .map(|n| {
                    // Zeros of both signs are common where ships lie straight.
                    let mut one = || {
                        let v = roll();
                        if v.abs() < 0.4 { v.signum() * 0.0 } else { v }
                    };
                    let mut v = || DVec3::new(one(), one(), one());
                    let arms = (v() * 150.0, v() * 150.0);
                    // Most normals of real contacts lie along an axis of a ship.
                    let normal = v();
                    let normal = if n % 3 == 0 || normal == DVec3::ZERO {
                        DVec3::Y
                    } else {
                        normal.normalize()
                    };
                    Contact::new(&movers, (a, b), arms, normal, 0.0, 1.0, [0.0; 3])
                })
                .collect();
            let mut matrix = SparseBlocks::default();
            matrix.shape(2, &contacts);
            matrix.reset(&movers);
            let (mut diagonal, mut lower) = (matrix.diagonal.clone(), matrix.lower.clone());
            for (i, c) in contacts.iter().enumerate() {
                let k = [roll().abs(), roll().abs(), roll().abs(), roll()].map(|v| v * 1e10);
                let k = match i % 4 {
                    0 => [k[0], 0.0, 0.0, 0.0],
                    1 => [0.0, k[1], k[1], 0.0],
                    _ => k,
                };
                matrix.add_contact(i, c, DVec3::ZERO, &k);
                let [n, tt, uu, tu] = k;
                let on_axes = DMat3::from_cols(
                    DVec3::new(n, 0.0, 0.0),
                    DVec3::new(0.0, tt, tu),
                    DVec3::new(0.0, tu, uu),
                );
                let world = c.axes * on_axes * c.axes.transpose();
                if a != FIXED {
                    plain(&mut diagonal[a], world, [c.ra; 2], 1.0);
                }
                if b != FIXED {
                    plain(&mut diagonal[b], world, [c.rb; 2], 1.0);
                }
                if let Some((block, a_is_row)) = matrix.joint[i] {
                    let arms = if a_is_row { [c.ra, c.rb] } else { [c.rb, c.ra] };
                    plain(&mut lower[block], world, arms, -1.0);
                }
            }
            for (new, old) in matrix.diagonal.iter().zip(&diagonal) {
                for i in 0..6 {
                    for j in 0..=i {
                        assert_eq!(new[i][j].to_bits(), old[i][j].to_bits(), "{i} {j}");
                    }
                }
            }
            let bits = |blocks: &[Block]| -> Vec<u64> {
                let all = blocks.as_flattened().as_flattened();
                all.iter().map(|v| v.to_bits()).collect()
            };
            assert_eq!(bits(&matrix.lower), bits(&lower));
        }
    }

    /// The Newton step from the factored matrix must cancel the change of the force it was built from.
    #[test]
    fn newton_matrix_is_the_slope_of_the_forces() {
        let inertia = |x, y, z| DMat3::from_diagonal(DVec3::new(x, y, z));
        let mover = |mass: f64, i: DMat3| Mover {
            vel: DVec3::ZERO,
            spin: DVec3::ZERO,
            mass,
            inertia: i,
            inv_inertia: i.inverse(),
        };
        let mut movers = vec![
            mover(3.0, inertia(2.0, 5.0, 6.0)),
            mover(40.0, inertia(90.0, 70.0, 50.0)),
            mover(7.0, inertia(4.0, 3.0, 5.0)),
        ];
        movers[0].vel = DVec3::new(1.0, -2.0, 0.5);
        movers[2].spin = DVec3::new(0.3, 0.2, -0.7);
        let v = DVec3::new;
        let contacts: Vec<Contact> = [
            (
                (0, 1),
                v(1.0, 0.5, -0.3),
                v(-2.0, 1.0, 0.7),
                v(0.0, 1.0, 0.0),
            ),
            (
                (2, 1),
                v(-0.4, 0.8, 0.9),
                v(1.0, -3.0, 0.2),
                v(0.6, 0.0, 0.8),
            ),
            (
                (0, 2),
                v(0.2, -0.6, 0.4),
                v(0.5, 0.1, -1.0),
                v(1.0, 0.0, 0.0),
            ),
            (
                (1, FIXED),
                v(2.0, -1.0, 1.0),
                v(0.0, 0.0, 0.0),
                v(0.0, 1.0, 0.0),
            ),
        ]
        .into_iter()
        .map(|(ends, ra, rb, n)| {
            Contact::new(
                &movers,
                ends,
                (ra, rb),
                n,
                0.1,
                f64::INFINITY,
                [50.0, 1.0, -2.0],
            )
        })
        .collect();
        let stiff = 30.0;
        let centre = [50.0, 1.0, -2.0];
        let force = |now: &[[DVec3; 2]]| -> Vec<[f64; 6]> {
            let mut out: Vec<[f64; 6]> = (0..3)
                .map(|i| {
                    join(
                        (movers[i].vel - now[i][0]) * movers[i].mass,
                        movers[i].inertia * (movers[i].spin - now[i][1]),
                    )
                })
                .collect();
            for c in &contacts {
                let at =
                    |i: usize, r: DVec3| now.get(i).map_or(DVec3::ZERO, |m| m[0] + m[1].cross(r));
                let slip = c.axes.transpose() * (at(c.a, c.ra) - at(c.b, c.rb));
                let (p, _) = respond(c, slip, stiff, &centre, 1e9);
                let p = c.axes * DVec3::from_array(p);
                for (i, r, sign) in [(c.a, c.ra, 1.0), (c.b, c.rb, -1.0)] {
                    if i != FIXED {
                        let part = join(p * sign, r.cross(p) * sign);
                        (0..6).for_each(|j| out[i][j] += part[j]);
                    }
                }
            }
            out
        };
        let now: Vec<[DVec3; 2]> = movers.iter().map(|m| [m.vel, m.spin]).collect();
        let mut matrix = SparseBlocks::default();
        matrix.shape(3, &contacts);
        matrix.reset(&movers);
        for (i, c) in contacts.iter().enumerate() {
            let at = |i: usize, r: DVec3| now.get(i).map_or(DVec3::ZERO, |m| m[0] + m[1].cross(r));
            let slip = c.axes.transpose() * (at(c.a, c.ra) - at(c.b, c.rb));
            let (p, k) = respond(c, slip, stiff, &centre, 1e9);
            matrix.add_contact(i, c, c.axes * DVec3::from_array(p), &k);
        }
        matrix.rhs[..3].copy_from_slice(&force(&now));
        let mut step = Vec::new();
        matrix.solve(&mut step);
        // All springs stay in contact and stick, so the forces are linear and one step ends at rest.
        let next: Vec<[DVec3; 2]> = now
            .iter()
            .zip(&step)
            .map(|(a, b)| [a[0] + b[0], a[1] + b[1]])
            .collect();
        for (i, f) in force(&next).iter().enumerate() {
            assert!(f.iter().all(|f| f.abs() < 1e-9), "body {i}: {f:?}");
        }
    }

    /// The last resort may lose energy, but neither momentum nor its promise that nothing closes.
    #[test]
    fn sticking_together_stops_all_closing_and_keeps_momentum() {
        let inertia = |x, y, z| DMat3::from_diagonal(DVec3::new(x, y, z));
        let mover = |vel: DVec3, spin: DVec3, mass: f64, inertia: DMat3| Mover {
            vel,
            spin,
            mass,
            inertia,
            inv_inertia: inertia.inverse(),
        };
        let v = DVec3::new;
        let mut movers = [
            mover(
                v(5.0, 1.0, 0.0),
                v(0.1, 0.0, 0.3),
                300.0,
                inertia(200.0, 500.0, 400.0),
            ),
            mover(
                v(-2.0, 0.0, 1.0),
                v(0.0, -0.4, 0.0),
                2.0,
                inertia(1.0, 2.0, 2.0),
            ),
            mover(v(9.0, 9.0, 9.0), DVec3::ZERO, 5.0, inertia(1.0, 1.0, 1.0)),
        ];
        let positions = [DVec3::ZERO, v(6.0, 1.0, -1.0), v(50.0, 0.0, 0.0)];
        let totals = |m: &[Mover]| {
            m.iter()
                .zip(&positions)
                .fold((DVec3::ZERO, DVec3::ZERO), |(p, l), (m, r)| {
                    (
                        p + m.vel * m.mass,
                        l + m.inertia * m.spin + r.cross(m.vel * m.mass),
                    )
                })
        };
        let arms = (v(5.0, 0.5, 0.0), v(-1.0, -0.5, 1.0));
        let ends = (0, 1);
        let contacts = [Contact::new(
            &movers,
            ends,
            arms,
            -DVec3::X,
            0.0,
            1e9,
            [0.0; 3],
        )];
        let before = totals(&movers);
        stick_together(&contacts, &mut movers, &positions);
        let after = totals(&movers);
        assert!(slip(&movers, &contacts[0]).length() < 1e-12);
        assert!((after.0 - before.0).length() < 1e-9 && (after.1 - before.1).length() < 1e-9);
        assert_eq!(
            movers[2].vel,
            v(9.0, 9.0, 9.0),
            "a ship without contact was dragged along"
        );
    }
}
