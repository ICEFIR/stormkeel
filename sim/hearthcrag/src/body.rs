//! Rigid motion of one ship.

use std::ops::{Deref, DerefMut};

use glam::{DMat3, DQuat, DVec3};

use crate::contact::Rigid;
use crate::digest::{Digest, Digested, digested};
use crate::ground::{Piece, Waits};
use crate::hull::{Hull, MAX_SIDES};
use crate::mesh::Section;
use crate::record::{Record, Unsettled};
use crate::world::{FAR, TICK};

/// Largest turn in one step of the rotation, in radians.
const MAX_TURN: f64 = 0.05;
/// Largest force in newtons, or torque, that counts as a load; anything beyond is a host error.
const MAX_LOAD: f64 = 1e18;

/// How far the squared length of an attitude may be from one.
const ROUNDED: f64 = 1e-3;

/// Surroundings shared by every ship.
#[derive(Clone, Copy, Debug)]
pub struct Env {
    /// Downward acceleration, m/s^2.
    pub gravity: f64,
    /// kg/m^3. Zero switches drag off.
    pub air_density: f64,
    pub friction: f64,
    /// Whether contact can crush blocks. Without it ships and terrain are perfectly rigid.
    pub crushing: bool,
}

digested!(Env {
    gravity,
    air_density,
    friction,
    crushing
});

impl Env {
    /// The same surroundings with every value in a range that can be computed with.
    pub(crate) fn tamed(&self) -> Self {
        let within = |v: f64, lo: f64, hi: f64| if v.is_nan() { 0.0 } else { v.clamp(lo, hi) };
        Self {
            gravity: within(self.gravity, -1000.0, 1000.0),
            air_density: within(self.air_density, 0.0, 1e4),
            friction: within(self.friction, 0.0, 100.0),
            crushing: self.crushing,
        }
    }
}

impl Default for Env {
    fn default() -> Self {
        Self {
            gravity: 9.81,
            air_density: 1.2,
            friction: 0.5,
            crushing: true,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Push {
    /// Newtons along hull axes; turns with the ship.
    Thrust(DVec3),
    /// Newtons straight up in the world, whatever the attitude.
    Lift(f64),
}

/// A block that pushes the ship. It belongs to the block: break it and the push is gone, sever it and
/// the push goes with the severed part.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Engine {
    /// Host cell.
    pub at: [i32; 3],
    pub push: Push,
}

digested!(Engine { at, push });

impl Digested for Push {
    fn digest(&self, d: &mut Digest) {
        match self {
            Push::Thrust(f) => (0u8, *f).digest(d),
            Push::Lift(f) => (1u8, *f).digest(d),
        }
    }
}

/// What the host may change about a ship in a world. The rest of a [`Body`] belongs to the world, so a
/// ship cannot be exchanged for another behind its back:
///
/// ```compile_fail
/// # use hearthcrag::{body::Body, world::World};
/// # use neutron_sim::handles::SlotHandle;
/// fn swap(world: &mut World, ship: SlotHandle, other: Body) {
///     *world.get_mut(ship).unwrap() = other;
/// }
/// ```
///
/// Take the old ship out with [`crate::world::World::remove`] and insert the new one instead.
#[derive(Clone, Debug, PartialEq)]
pub struct Motion {
    pub engines: Vec<Engine>,
    /// The cell of the helm, in host coordinates. If the ship breaks, the piece with this block stays the
    /// ship, see [`crate::hull::MIN_HELM_PART`]. It goes with its block, and is not stored.
    pub helm: Option<[i32; 3]>,
    /// World position of the centre of mass.
    pub pos: DVec3,
    pub rot: DQuat,
    pub vel: DVec3,
    /// World angular velocity, rad/s.
    pub spin: DVec3,
    /// World force and torque for the next tick only, e.g. recoil or a helm.
    pub force: DVec3,
    pub torque: DVec3,
}

digested!(Motion {
    engines,
    helm,
    pos,
    rot,
    vel,
    spin,
    force,
    torque
});

/// Where a ship is and how it moves, all of it about one centre of mass.
#[derive(Clone, Copy)]
pub(crate) struct State {
    pub pos: DVec3,
    pub rot: DQuat,
    pub vel: DVec3,
    pub spin: DVec3,
}

digested!(State {
    pos,
    rot,
    vel,
    spin
});

impl State {
    /// The same motion of the same ship, told about a centre of mass that lies `by` further along the
    /// axes of the hull. This is the only place that knows how the centre moves, so position and velocity
    /// always go together. The attitude has to be a rotation.
    pub fn about(self, by: DVec3) -> Self {
        if by == DVec3::ZERO {
            return self;
        }
        let shift = self.rot * by;
        Self {
            pos: self.pos + shift,
            vel: self.vel + self.spin.cross(shift),
            ..self
        }
    }
}

/// Weight that is not a block: fuel in a tank, cargo, a machine in motion, a turret that left the hull.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Load {
    /// The host's name for it.
    pub key: u64,
    /// Where its middle is, in host coordinates.
    pub at: DVec3,
    /// The cell that carries it: after a split the load goes where this cell goes.
    pub on: [i32; 3],
    pub kg: f64,
    /// How hard it is to turn around its own middle: the inertia tensor in kg m² on ship axes as it lies now, by
    /// its entries xx, yy, zz, xy, yz, zx. All 0 for a weight in one point.
    pub own: [f64; 6],
}

digested!(Load {
    key,
    at,
    on,
    kg,
    own
});

impl Load {
    /// Whether some spread of this weight, nowhere farther than [`MAX_SIDES`] from its middle, is as hard to turn
    /// as `own` says. Rounding may be off by [`SLACK`].
    fn is_real(&self) -> bool {
        if self.own == [0.0; 6] {
            return true;
        }
        // How far it is spread along each axis: the sums of kg * x * x, kg * x * y and so on.
        let [xx, yy, zz, xy, yz, zx] = self.own;
        let spread = (xx + yy + zz) / 2.0;
        if !(spread > 0.0 && spread <= self.kg * (MAX_SIDES as f64).powi(2)) {
            return false;
        }
        // Along no line may it be negative. Then elimination meets no pivot below 0.
        let slack = SLACK * spread;
        let [a, b, c] = [xx, yy, zz].map(|v| spread - v + slack);
        let (d, e, f) = (-xy, -yz, -zx);
        let (b, e, c) = (b - d * d / a, e - d * f / a, c - f * f / a);
        a > 0.0 && b > 0.0 && c - e * e / b > 0.0
    }

    /// Its own inertia, a hair larger, so that rounding makes no ship impossible to turn.
    fn inertia(&self) -> DMat3 {
        let [xx, yy, zz, xy, yz, zx] = self.own;
        let more = SLACK * (xx + yy + zz);
        DMat3::from_cols(
            DVec3::new(xx + more, xy, zx),
            DVec3::new(xy, yy + more, yz),
            DVec3::new(zx, yz, zz + more),
        )
    }
}

/// Share by which the inertia of a load may be off, because the host turned it.
const SLACK: f64 = 1e-12;

/// Heaviest single load, kg.
pub const MAX_LOAD_KG: f64 = 1e9;

pub struct Body {
    pub(crate) hull: Hull,
    /// The ground around it.
    pub(crate) ground: Piece,
    /// Whether it has ever moved in a world, or comes from a ship that has, and why it does not move now.
    pub(crate) entered: bool,
    pub(crate) waits: Option<Waits>,
    /// By key.
    pub(crate) loads: Vec<Load>,
    motion: Motion,
    com: DVec3,
    mass: f64,
    inertia: DMat3,
    inv_inertia: DMat3,
    drag: DVec3,
    spin_drag: DVec3,
    radius: f64,
    /// The box around the blocks, seen from the centre of mass, on hull axes.
    extent: [DVec3; 2],
    engine_force: DVec3,
    engine_torque: DVec3,
    lift: f64,
    lift_arm: DVec3,
    /// Names the ship in every ordering decision; the world sets it.
    pub(crate) id: u64,
    /// Whether it may part at the end of this step.
    pub(crate) parts: bool,
    /// For how many ticks it has waited to be rid of loose parts, if it may have some.
    pub(crate) waited: Option<u32>,
    /// Lost blocks by damage since the world last looked whether enough is left.
    pub(crate) worn: bool,
    /// It was damaged, and not all that may fall off for it has. Whatever falls until then is damage too; what an
    /// edit alone cuts loose is not.
    pub(crate) hurt: bool,
    /// Fastest any point of the ship may move this tick, m/s.
    pub(crate) limit: f64,
    /// Substep slices the ship was moved through.
    pub(crate) age: u64,
    /// The last state known to be sound, and the centre of mass in hull space that it is about. A ship that
    /// was never in a world has none.
    sound: Option<(State, DVec3)>,
    /// A state that cannot be was put right, and the world has not counted it yet.
    pub(crate) repaired: bool,
    /// Pose at the end of the last tick. Any other pose means that the host moved the ship.
    seen: (DVec3, DQuat),
}

digested!(Body {
    hull, entered, waited, loads, motion, com, mass, drag, spin_drag, radius, extent, id, worn, hurt, sound, repaired,
    seen,
} skip {
    ground: "belongs to the world, which looks at it itself",
    inertia: "follows from hull",
    inv_inertia: "follows from hull",
    engine_force: "summed again before use",
    engine_torque: "summed again before use",
    lift: "summed again before use",
    lift_arm: "summed again before use",
    limit: "set again before use",
    parts: "set again before use",
    waits: "decided again every tick",
    age: "nothing reads it but the host",
});

impl Body {
    /// Places a hull so that hull space is turned by `rot` and its host origin sits at `origin`.
    pub fn new(mut hull: Hull, origin: DVec3, rot: DQuat) -> Self {
        let rot = unit(rot);
        hull.settle();
        let mut body = Self {
            hull,
            ground: Piece::default(),
            entered: false,
            waits: None,
            loads: Vec::new(),
            motion: Motion {
                engines: Vec::new(),
                helm: None,
                pos: origin,
                rot,
                vel: DVec3::ZERO,
                spin: DVec3::ZERO,
                force: DVec3::ZERO,
                torque: DVec3::ZERO,
            },
            com: DVec3::ZERO,
            mass: 0.0,
            inertia: DMat3::ZERO,
            inv_inertia: DMat3::ZERO,
            drag: DVec3::ZERO,
            spin_drag: DVec3::ZERO,
            radius: 0.0,
            extent: [DVec3::ZERO; 2],
            engine_force: DVec3::ZERO,
            engine_torque: DVec3::ZERO,
            lift: 0.0,
            lift_arm: DVec3::ZERO,
            id: 0,
            parts: false,
            waited: None,
            worn: false,
            hurt: false,
            limit: 0.0,
            age: 0,
            sound: None,
            repaired: false,
            seen: (origin, rot),
        };
        body.place(origin, rot);
        body
    }

    /// Re-reads mass and extent from the hull. The caller keeps `pos` on the centre of mass.
    fn refresh(&mut self) {
        self.hull.tighten();
        let mut props = self.hull.mass.props();
        for load in &self.loads {
            props.add_point(self.host_to_hull(load.at), load.kg);
            props.inertia += load.inertia();
        }
        (self.com, self.mass, self.inertia) = (props.com, props.mass, props.inertia);
        self.inv_inertia = props.inertia.inverse();
        let [lo, hi] = self
            .hull
            .bounds
            .map(|b| DVec3::from_array(b.map(f64::from)));
        self.extent = [lo - self.com, hi - self.com];
        self.radius = self.extent[0].abs().max(self.extent[1].abs()).length();
        // Flat-plate drag of the bounding box: half * Cd * area, with Cd = 1.
        let s = hi - lo;
        self.drag = 0.5 * DVec3::new(s.y * s.z, s.z * s.x, s.x * s.y);
        // The same plates turning about the centre: integral of half * r^3 over each side.
        let turn = |len: f64, width: f64| width * len.powi(4) / 64.0;
        self.spin_drag = DVec3::new(
            turn(s.y, s.x) + turn(s.z, s.x),
            turn(s.z, s.y) + turn(s.x, s.y),
            turn(s.x, s.z) + turn(s.y, s.z),
        );
    }

    /// Follows the hull after blocks were removed. Blocks that stay keep their velocity, so the centre
    /// of mass takes over the velocity of the point it moved to and the spin does not change.
    pub(crate) fn after_damage(&mut self) {
        (self.worn, self.hurt) = (true, true);
        self.follow_hull();
    }

    /// Follows the hull after something fell off, which is damage only if damage came before.
    pub(crate) fn after_fall(&mut self) {
        self.worn |= self.hurt;
        self.follow_hull();
    }

    /// Follows a change of blocks or loads. Every point of the ship keeps its velocity. What the host wrote
    /// has to have come through [`Body::enter`] before.
    pub(crate) fn follow_hull(&mut self) {
        self.ground.forget_inside();
        let old = self.com;
        let untouched = self.is_where_seen();
        self.refresh();
        self.set_state(self.state().about(self.com - old));
        self.seen = if untouched {
            (self.motion.pos, self.motion.rot)
        } else {
            // The same position means another place now, so none counts as the one from before.
            (DVec3::NAN, DQuat::NAN)
        };
        self.motion.engines.retain(|e| self.hull.has_block(e.at));
        self.motion.helm = self.motion.helm.filter(|&at| self.hull.has_block(at));
        self.gather_engines();
    }

    fn host_to_hull(&self, p: DVec3) -> DVec3 {
        p - DVec3::from_array(self.hull.origin.map(f64::from))
    }

    pub fn loads(&self) -> &[Load] {
        &self.loads
    }

    /// Sets a load, replacing the one with the same key; 0 kg takes it away. The ship keeps its motion.
    /// Returns false and changes nothing if the weight is no number from 0 to [`MAX_LOAD_KG`], the cell
    /// that carries it is not in [`Hull::room`], it acts more than [`MAX_SIDES`] blocks from that cell
    /// along some axis, or no body of that weight and up to that size could have its [`Load::own`] inertia.
    /// Whatever becomes of the ship, a load that was taken once passes this again.
    pub fn set_load(&mut self, load: Load) -> bool {
        if !self.takes_load(&load) {
            return false;
        }
        self.enter();
        self.put_load(load);
        self.follow_hull();
        true
    }

    pub(crate) fn takes_load(&self, load: &Load) -> bool {
        let far = (load.at - DVec3::from_array(load.on.map(|v| v as f64 + 0.5))).abs();
        let near = far.is_finite() && far.max_element() <= MAX_SIDES as f64 + 0.5;
        let carried = self.hull.is_inside(self.hull.to_hull(load.on));
        near && carried && load.kg >= 0.0 && load.kg <= MAX_LOAD_KG && load.is_real()
    }

    /// Notes a load that was checked. [`Body::follow_hull`] has to come after.
    pub(crate) fn put_load(&mut self, load: Load) {
        let at = self.loads.partition_point(|l| l.key < load.key);
        if self.loads.get(at).is_some_and(|l| l.key == load.key) {
            self.loads.remove(at);
        }
        if load.kg > 0.0 {
            self.loads.insert(at, load);
        }
    }

    /// The ship as the host stores it. If the host has just set a state that cannot be, this is the last
    /// one that can, as it would be after the next step. A ship that was never in a world is told as it is.
    ///
    /// Refused between a change of its blocks and the next step. Whether they still hang together is only looked
    /// at then, by the cells that were lost, and a record does not hold those.
    pub fn record(&self, tick: u64) -> Result<Record, Unsettled> {
        if self.hull.is_unsettled() {
            return Err(Unsettled);
        }
        let motion = &self.motion;
        let (pos, rot, vel, spin) = match self.fit() {
            Some((pos, rot)) => (pos, rot, motion.vel, motion.spin),
            None => {
                let s = self.last_sound().unwrap_or_else(|| self.state());
                (s.pos, s.rot, s.vel, s.spin)
            }
        };
        Ok(Record {
            id: self.id,
            loads: Record::mark(&self.loads),
            room: self.hull.room(),
            centre: self.centre(),
            pos,
            vel,
            rot,
            spin,
            blocks: self.hull.blocks(),
            fingerprint: self.hull.fingerprint(),
            tick,
            entered: self.entered,
            doubt: self.hull.doubt(),
            waited: self.waited,
            hurt: self.hurt,
        })
    }

    /// The centre of mass in host coordinates.
    pub fn centre(&self) -> DVec3 {
        self.com + DVec3::from_array(self.hull.origin.map(f64::from))
    }

    pub fn hull(&self) -> &Hull {
        &self.hull
    }

    /// Why the ship did not move in the last tick, if it had to wait for the ground.
    pub fn waits(&self) -> Option<Waits> {
        self.waits
    }

    /// Rebuilds the draw sections touched by damage since the last call.
    pub fn take_dirty_sections(&mut self) -> Vec<Section> {
        self.hull.take_dirty_sections()
    }

    /// Puts the hull where its host origin is at `origin`.
    pub(crate) fn place(&mut self, origin: DVec3, rot: DQuat) {
        self.refresh();
        (self.motion.pos, self.motion.rot) = (self.centre_from(origin, rot), rot);
    }

    /// Where the centre of mass is if the host origin is at `origin`.
    fn centre_from(&self, origin: DVec3, rot: DQuat) -> DVec3 {
        let host_zero = DVec3::from_array(self.hull.origin.map(|v| -v as f64));
        origin - rot * (host_zero - self.com)
    }

    /// The body of a part that broke off this one, moving exactly as it did while attached.
    /// Call before [`Body::after_fall`].
    pub(crate) fn severed(&self, hull: Hull) -> Body {
        let mut part = Body::new(hull, self.host_to_world(DVec3::ZERO), self.motion.rot);
        part.vel = self.velocity_at(part.pos);
        part.spin = self.motion.spin;
        part.entered = self.entered;
        // Until the next step it may lose more for the same damage.
        part.hurt = self.hurt;
        part.engines = self
            .engines
            .iter()
            .copied()
            .filter(|e| part.hull.has_block(e.at))
            .collect();
        let on_part = |l: &Load| part.hull.has_block(l.on);
        let loads: Vec<Load> = self.loads.iter().copied().filter(on_part).collect();
        if !loads.is_empty() {
            part.loads = loads;
            part.follow_hull();
        }
        part
    }

    /// The identity the host gave the ship, or that was derived when it broke off.
    pub fn id(&self) -> u64 {
        self.id
    }

    pub fn mass(&self) -> f64 {
        self.mass
    }

    /// Bounding radius about the centre of mass.
    pub fn radius(&self) -> f64 {
        self.radius
    }

    /// Hull space to world.
    pub fn frame(&self) -> Rigid {
        self.frame_at(self.motion.pos, self.motion.rot)
    }

    /// Hull space to world if the ship were at another pose.
    pub fn frame_at(&self, pos: DVec3, rot: DQuat) -> Rigid {
        let rot = DMat3::from_quat(rot);
        Rigid {
            rot,
            shift: pos - rot * self.com,
        }
    }

    pub fn host_to_world(&self, p: DVec3) -> DVec3 {
        self.motion.pos
            + self.motion.rot * (p - DVec3::from_array(self.hull.origin.map(f64::from)) - self.com)
    }

    pub fn world_to_host(&self, p: DVec3) -> DVec3 {
        self.motion.rot.conjugate() * (p - self.motion.pos)
            + self.com
            + DVec3::from_array(self.hull.origin.map(f64::from))
    }

    pub fn velocity_at(&self, world: DVec3) -> DVec3 {
        self.motion.vel + self.motion.spin.cross(world - self.motion.pos)
    }

    pub fn world_inertia(&self) -> DMat3 {
        let r = DMat3::from_quat(self.motion.rot);
        r * self.inertia * r.transpose()
    }

    pub fn inv_world_inertia(&self) -> DMat3 {
        let r = DMat3::from_quat(self.motion.rot);
        r * self.inv_inertia * r.transpose()
    }

    pub fn momentum(&self) -> DVec3 {
        self.motion.vel * self.mass
    }

    /// Angular momentum about the world origin.
    pub fn angular_momentum(&self) -> DVec3 {
        self.world_inertia() * self.motion.spin + self.motion.pos.cross(self.momentum())
    }

    pub fn kinetic_energy(&self) -> f64 {
        0.5 * (self.motion.vel.dot(self.momentum())
            + self
                .motion
                .spin
                .dot(self.world_inertia() * self.motion.spin))
    }

    /// World box around the blocks.
    pub fn aabb(&self) -> [DVec3; 2] {
        let f = self.frame();
        let [lo, hi] = self
            .hull
            .bounds
            .map(|b| DVec3::from_array(b.map(f64::from)));
        let centre = f.apply((lo + hi) * 0.5);
        let h = (hi - lo) * 0.5;
        let half = f.rot.x_axis.abs() * h.x + f.rot.y_axis.abs() * h.y + f.rot.z_axis.abs() * h.z;
        [centre - half, centre + half]
    }

    /// Upper bound on how fast any block moves relative to the centre of mass.
    pub fn rim_speed(&self) -> f64 {
        self.corner_speed(DVec3::ZERO, self.motion.spin)
    }

    /// Speed of the fastest block.
    pub fn top_speed(&self) -> f64 {
        self.block_speed(self.motion.vel, self.motion.spin)
    }

    /// Speed of the fastest corner of the box around the ship, if it moved at `vel` and turned at
    /// `spin`. No block is faster, because the speed of a rigid body grows outwards on every line.
    fn corner_speed(&self, vel: DVec3, spin: DVec3) -> f64 {
        let back = self.motion.rot.conjugate();
        let (v, w) = (back * vel, back * spin);
        let [lo, hi] = self.extent;
        let corner = |i: usize| {
            let side = |a: usize| if i >> a & 1 == 0 { lo[a] } else { hi[a] };
            (v + w.cross(DVec3::new(side(0), side(1), side(2)))).length_squared()
        };
        (0..8).map(corner).fold(0.0, f64::max).sqrt()
    }

    /// The same for the blocks themselves. Looks at both ends of every row of blocks.
    fn block_speed(&self, vel: DVec3, spin: DVec3) -> f64 {
        let back = self.motion.rot.conjugate();
        let (v, w) = (back * vel, back * spin);
        let mut top = 0.0f64;
        self.hull.shape.solid.each_row_ends(|x, y, z| {
            for i in 0..8 {
                let end = [x[i & 1], y + (i as i32 >> 1 & 1), z + (i as i32 >> 2)];
                let at = DVec3::from_array(end.map(f64::from)) - self.com;
                top = top.max((v + w.cross(at)).length_squared());
            }
        });
        top.sqrt()
    }

    /// A bound on the speed of all blocks that is good enough to compare with `top`: if it is above,
    /// some block really is that fast.
    pub(crate) fn speed_against(&self, vel: DVec3, spin: DVec3, top: f64) -> f64 {
        let bound = self.corner_speed(vel, spin);
        if bound <= top {
            bound
        } else {
            self.block_speed(vel, spin)
        }
    }

    /// Upper bound on the speed of any block after a tick without contact.
    pub(crate) fn expected_speed(&self, env: &Env) -> f64 {
        let push = self.motion.force.length() + self.engine_force.length() + self.lift.abs();
        let turn =
            self.motion.torque.length() + self.engine_torque.length() + self.lift_arm.length();
        let i = self.inv_inertia;
        let least = (i.x_axis.length_squared() + i.y_axis.length_squared()).max(0.0);
        let gain = turn * (least + i.z_axis.length_squared()).sqrt() * self.radius;
        self.corner_speed(self.motion.vel, self.motion.spin)
            + (push / self.mass + env.gravity.abs() + gain) * TICK
    }

    /// Slows the ship until no block moves faster than `top` as seen from something that moves at
    /// `frame`. Spin goes first, so that nobody can brake by spinning. Returns the energy this took.
    pub(crate) fn limit_speed(&mut self, frame: DVec3, top: f64) -> f64 {
        let straight = self.motion.vel - frame;
        let speed = self.speed_against(straight, self.motion.spin, top);
        if speed <= top {
            return 0.0;
        }
        let before = self.kinetic_energy();
        let (own, top) = (straight.length(), top * (1.0 - 1e-12));
        if own < top {
            // Speed is convex in the spin, so this share of it is not too much.
            self.motion.spin *= (top - own) / (speed - own);
        } else {
            self.motion.spin = DVec3::ZERO;
            self.motion.vel = frame + straight * (top / own);
        }
        before - self.kinetic_energy()
    }

    /// Turns the ship slower until its blocks move no faster than `top` around the centre of mass.
    /// Returns the energy this took.
    pub(crate) fn limit_spin(&mut self, top: f64) -> f64 {
        let speed = self.speed_against(DVec3::ZERO, self.motion.spin, top);
        if speed <= top {
            return 0.0;
        }
        let before = self.kinetic_energy();
        self.motion.spin *= top / speed;
        before - self.kinetic_energy()
    }

    /// Sums the engines; their positions relative to the hull do not change until blocks break.
    pub(crate) fn gather_engines(&mut self) {
        (self.engine_force, self.engine_torque) = (DVec3::ZERO, DVec3::ZERO);
        (self.lift, self.lift_arm) = (0.0, DVec3::ZERO);
        for e in &self.motion.engines {
            let c = self.hull.to_hull(e.at);
            let arm = DVec3::from_array(c.map(|v| v as f64 + 0.5)) - self.com;
            match e.push {
                Push::Thrust(f) => {
                    self.engine_force += f;
                    self.engine_torque += arm.cross(f);
                }
                Push::Lift(f) => {
                    self.lift += f;
                    self.lift_arm += arm * f;
                }
            }
        }
    }

    pub(crate) fn push_velocity(&mut self, env: &Env, h: f64) {
        let up = DVec3::Y * self.lift;
        let force = self.motion.force + self.motion.rot * self.engine_force + up;
        let torque = self.motion.torque
            + self.motion.rot * self.engine_torque
            + (self.motion.rot * self.lift_arm).cross(DVec3::Y);
        self.motion.vel += (force / self.mass - DVec3::Y * env.gravity) * h;
        self.motion.spin += self.inv_world_inertia() * torque * h;
        if env.air_density > 0.0 {
            // Quadratic drag per hull axis, taken implicitly so that it can only slow the ship.
            let back = self.motion.rot.conjugate();
            let v = back * self.motion.vel;
            let k = self.drag * (env.air_density * v.length() * h / self.mass);
            self.motion.vel = self.motion.rot * (v / (DVec3::ONE + k));
            // Spin slows as a whole by the power that drag takes, so that no axis can gain from it.
            let w = back * self.motion.spin;
            let power = env.air_density * w.length() * (self.spin_drag * w).dot(w);
            let twice_energy = w.dot(self.inertia * w);
            if twice_energy > 0.0 {
                self.motion.spin /= 1.0 + power * h / twice_energy;
            }
        }
    }

    pub(crate) fn move_by(&mut self, linear: DVec3, h: f64) {
        self.motion.pos += linear * h;
        self.turn(h);
    }

    /// The world box around all cells the ship may ever have, if it were at another pose. Whatever breaks
    /// off has its own inside.
    fn reach(&self, pos: DVec3, rot: DQuat) -> [DVec3; 2] {
        let f = self.frame_at(pos, rot);
        let [lo, hi] = self.hull.room();
        let [lo, hi] = [lo, hi].map(|c| DVec3::from_array(self.hull.to_hull(c).map(f64::from)));
        let (centre, h) = (f.apply((lo + hi) * 0.5), (hi - lo) * 0.5);
        let half = f.rot.x_axis.abs() * h.x + f.rot.y_axis.abs() * h.y + f.rot.z_axis.abs() * h.z;
        [centre - half, centre + half]
    }

    /// The nearest position in which the ship is in the world.
    fn held(&self, pos: DVec3, rot: DQuat) -> DVec3 {
        // No cell and no load is further than this from the centre of mass.
        const NEAR: f64 = 8.0 * MAX_SIDES as f64;
        if pos.abs().max_element() <= FAR - NEAR {
            return pos;
        }
        let [lo, hi] = self.reach(pos, rot);
        let over = (hi - FAR).max(DVec3::ZERO) + (lo + FAR).min(DVec3::ZERO);
        // A hair is rounding. A ship that was held back once is not moved again.
        if over.abs().max_element() > 1e-3 {
            pos - over
        } else {
            pos
        }
    }

    /// Keeps a ship that moved in the world.
    pub(crate) fn hold_back(&mut self) {
        self.motion.pos = self.held(self.motion.pos, self.motion.rot);
    }

    /// Free rotation by the implicit midpoint rule in the turning frame. Energy and momentum are both
    /// quadratic in the angular momentum there, and this rule keeps every quadratic quantity exactly,
    /// however slender the ship and however long the step; only the timing of the motion is approximate.
    fn turn(&mut self, h: f64) {
        let mut local = self.inertia * (self.motion.rot.conjugate() * self.motion.spin);
        let steps = (self.motion.spin.length() * h / MAX_TURN)
            .ceil()
            .clamp(1.0, 512.0);
        for _ in 0..steps as u32 {
            // Stretches the step so that the turn about a steady axis has the right angle, to fourth order.
            let angle = (self.inv_inertia * local).length_squared() * (h / steps) * (h / steps);
            let half = 0.5 * h / steps * (1.0 + angle / 12.0);
            let mut mid = local;
            for _ in 0..8 {
                let spin = self.inv_inertia * mid;
                let off = mid - local - mid.cross(spin) * half;
                if off.length_squared() <= local.length_squared() * 1e-32 {
                    break;
                }
                let slope = DMat3::IDENTITY - (cross(mid) * self.inv_inertia - cross(spin)) * half;
                mid -= slope.inverse() * off;
            }
            let v = self.inv_inertia * mid * half;
            self.motion.rot = (self.motion.rot * DQuat::from_xyzw(v.x, v.y, v.z, 1.0)).normalize();
            local = mid * 2.0 - local;
        }
        self.motion.spin = self.motion.rot * (self.inv_inertia * local);
    }

    /// Remembers the present state as one to return to.
    pub(crate) fn mark_sound(&mut self) {
        self.sound = Some((self.state(), self.com));
    }

    /// The last sound state, about the centre of mass that the ship has now.
    fn last_sound(&self) -> Option<State> {
        let (state, com) = self.sound?;
        Some(state.about(self.com - com))
    }

    pub(crate) fn state(&self) -> State {
        let m = &self.motion;
        State {
            pos: m.pos,
            rot: m.rot,
            vel: m.vel,
            spin: m.spin,
        }
    }

    pub(crate) fn set_state(&mut self, s: State) {
        let m = &mut self.motion;
        (m.pos, m.rot, m.vel, m.spin) = (s.pos, s.rot, s.vel, s.spin);
    }

    /// The one door for what the host wrote into [`Motion`]: everything that uses or changes the state goes
    /// through here first. Afterwards the attitude is a rotation and all numbers are sound. What cannot be
    /// is replaced by the last sound state as a whole.
    ///
    /// A ship that was never in a world is not judged here, only its attitude is rounded: it may still be on
    /// its way to its place, and there is nothing to return to. [`crate::world::World::insert`] and
    /// [`Record::restore`] judge it once it is finished.
    pub(crate) fn enter(&mut self) {
        if self.sound.is_none() {
            self.motion.rot = unit(self.motion.rot);
        } else if !self.settle()
            && let Some(sound) = self.last_sound()
        {
            self.set_state(sound);
            self.repaired = true;
        }
    }

    /// Forgets loads that are absurd or not numbers, and engines without a block. Returns whether there
    /// were any.
    pub(crate) fn drop_bad_loads(&mut self) -> bool {
        let sane = |v: DVec3| v.is_finite() && v.abs().max_element() <= MAX_LOAD;
        let engines = self.motion.engines.len();
        let hull = &self.hull;
        self.motion.engines.retain(|e| {
            let good = match e.push {
                Push::Thrust(f) => sane(f),
                Push::Lift(f) => f.abs() <= MAX_LOAD,
            };
            good && hull.has_block(e.at)
        });
        let bad = !sane(self.motion.force) || !sane(self.motion.torque);
        if bad {
            (self.motion.force, self.motion.torque) = (DVec3::ZERO, DVec3::ZERO);
        }
        bad || self.motion.engines.len() != engines
    }

    pub fn is_finite(&self) -> bool {
        self.motion.pos.is_finite()
            && self.motion.vel.is_finite()
            && self.motion.spin.is_finite()
            && self.motion.rot.is_finite()
    }

    /// The pose that the ship has once it is put right, or nothing if its state is not one the engine can
    /// go on from. This is the one entrance for ships that come in, come back, live, or are stored: what it
    /// gives is what is kept, and it gives that back unchanged. First comes the attitude, because a rounded
    /// one makes a ship seem larger or smaller, then the edge of the world. A part passes if its ship does:
    /// it moves as that did, and its box lies inside. Speed is not checked, because too much of it is only
    /// cut down.
    pub(crate) fn fit(&self) -> Option<(DVec3, DQuat)> {
        let m = &self.motion;
        let speeds = m.vel.abs().max(m.spin.abs()).max_element();
        let whole = (m.rot.length_squared() - 1.0).abs() < ROUNDED;
        if !self.is_finite() || !whole || speeds > 1e12 {
            return None;
        }
        let rot = unit(m.rot);
        // Within a block it counts as rounding, and the ship is held back.
        let inside = |c: DVec3| c.abs().max_element() <= FAR + 1.0;
        let inside = self.reach(m.pos, rot).into_iter().all(inside);
        inside.then(|| (self.held(m.pos, rot), rot))
    }

    /// Takes on that pose. Returns false and changes nothing if there is none.
    pub(crate) fn settle(&mut self) -> bool {
        let fit = self.fit();
        if let Some(pose) = fit {
            (self.motion.pos, self.motion.rot) = pose;
        }
        fit.is_some()
    }

    /// Whether the pose is the one that everything remembered about the ship was found at. Between two
    /// calls the host may have set any other.
    pub(crate) fn is_where_seen(&self) -> bool {
        self.seen == (self.motion.pos, self.motion.rot)
    }

    /// Makes the present pose the one the engine knows about. Returns whether it already was.
    pub(crate) fn note_pose(&mut self) -> bool {
        let pose = (self.motion.pos, self.motion.rot);
        std::mem::replace(&mut self.seen, pose) == pose
    }

    /// Ticks the ship was moved through. It counts substeps, so a part of a tick would show.
    pub fn age(&self) -> f64 {
        self.age as f64 / crate::group::SLICES as f64
    }
}

impl Deref for Body {
    type Target = Motion;

    fn deref(&self) -> &Motion {
        &self.motion
    }
}

impl DerefMut for Body {
    fn deref_mut(&mut self) -> &mut Motion {
        &mut self.motion
    }
}

/// A ship in a world, for the host to steer: its [`Motion`] to change, the rest to look at.
pub struct ShipMut<'a>(pub(crate) &'a mut Body);

impl ShipMut<'_> {
    pub fn body(&self) -> &Body {
        self.0
    }

    pub fn mass(&self) -> f64 {
        self.0.mass
    }

    pub fn world_inertia(&self) -> DMat3 {
        self.0.world_inertia()
    }

    /// See [`Body::set_load`].
    pub fn set_load(&mut self, load: Load) -> bool {
        self.0.set_load(load)
    }

    /// Pushes for one tick with a constant force that adds up to `impulse`, in newton seconds on ship
    /// axes, at a point in host coordinates.
    pub fn push(&mut self, at: DVec3, impulse: DVec3) {
        self.0.enter();
        let force = self.0.motion.rot * impulse / TICK;
        let arm = self.0.host_to_world(at) - self.0.motion.pos;
        self.0.motion.force += force;
        self.0.motion.torque += arm.cross(force);
    }

    /// See [`Body::take_dirty_sections`].
    pub fn take_dirty_sections(&mut self) -> Vec<Section> {
        self.0.take_dirty_sections()
    }
}

impl Deref for ShipMut<'_> {
    type Target = Motion;

    fn deref(&self) -> &Motion {
        &self.0.motion
    }
}

impl DerefMut for ShipMut<'_> {
    fn deref_mut(&mut self) -> &mut Motion {
        &mut self.0.motion
    }
}

/// Takes the rounding out of an attitude. One that is as exact as numbers get stays as it is, so that a
/// stored ship comes back the same; one that is no rotation stays wrong, and is refused.
pub(crate) fn unit(rot: DQuat) -> DQuat {
    let off = (rot.length_squared() - 1.0).abs();
    if off > 1e-14 && off < ROUNDED {
        rot.normalize()
    } else {
        rot
    }
}

/// Matrix that takes the cross product with `v` from the left.
fn cross(v: DVec3) -> DMat3 {
    DMat3::from_cols(
        DVec3::new(0.0, v.z, -v.y),
        DVec3::new(-v.z, 0.0, v.x),
        DVec3::new(v.y, -v.x, 0.0),
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::scenery::{palette, solid_box};

    /// Blocks break between substeps, so an engine has to fall silent there and then, and the others
    /// have to push at the new lever arm.
    #[test]
    fn a_broken_engine_stops_at_once() {
        let hull = Hull::build(&solid_box([8, 4, 4]), palette()).unwrap();
        let mut body = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
        let push = Push::Lift(1e6);
        body.engines = vec![
            Engine {
                at: [7, 0, 0],
                push,
            },
            Engine {
                at: [0, 0, 0],
                push,
            },
        ];
        body.gather_engines();
        body.hull.crush(body.hull.to_hull([7, 0, 0]));
        body.after_damage();
        let left = (body.lift, body.lift_arm);
        body.gather_engines();
        assert_eq!(left, (body.lift, body.lift_arm));
        assert_eq!(body.lift, 1e6);
    }
}
