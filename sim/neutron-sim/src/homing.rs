//! Rigid-body self-steering missile flight on the shared `flights.rs` path.
//!
//! Where a missile POINTS (`nose`) and where it MOVES (`vel`) are separate physical quantities:
//! - Mass falls linearly as propellant burns (`dry_mass_kg + fuel_kg`).
//! - Motor thrust spools smoothly over 0.35 s and pushes strictly along `nose`; quadratic axial/induced drag,
//!   fin aerodynamic lift, and gravity (`9.81 m/s^2`) act every substep, so top speed emerges from thrust vs. drag
//!   with no artificial clamp and the body slides visibly through turns.
//! - Rotation is driven by real torque (`omega`, `inertia_kg_m2`): aerodynamic fin torque scales with `v^2`
//!   (lazy when slow, firm when fast), while tilted-jet TVC torque drives the weighty initial tip-over (~0.75 s
//!   with slight overshoot and one damped correction).
//! - All reviewed invariants remain intact: moving-hull clearance guard (`clear > 0`), arming, continuous closest-approach
//!   proximity fuse, target sight expiry (`MOST_UNSEEN = 20`), save/hash completeness, zero per-tick allocation, and
//!   pure algebraic vector math (zero trig) for bit-identical determinism across CPUs.

use glam::{DVec3, Vec3};
use serde::{Deserialize, Serialize};

use crate::balance::MissileSpec;
use crate::flights::{GRAVITY, TICK_SECONDS};
use crate::state_hash::{PLACE, Range, SECONDS, SHARE, SPEED, hashed};

/// Air density in kg/m^3.
pub const AIR_DENSITY: f32 = 1.2;
/// Wire-safe hard ceiling on missile speed (blocks/s), strictly below `NeutronFlightsPayload`'s 100,000 component limit.
pub const MAX_MISSILE_SPEED: f32 = 4_000.0;
/// Physics substeps per 50 ms tick (`dt = 12.5 ms`) for stiff high-speed fin damping without jitter.
const SUBSTEPS: u32 = 4;
/// Motor thrust ramp duration on ignition (seconds).
pub const SPOOL_SECONDS: f32 = 0.35;
/// Initial thrust fraction at ignition before spooling to 1.0.
const SPOOL_FLOOR: f32 = 0.20;
/// Fin moment arm from center of mass (m) for a 6.3-block missile.
const FIN_ARM_M: f32 = 2.4;
/// Cruciform fin + slender body normal lift slope C_N_alpha (1/rad) and stall sine cap.
const FIN_CL_ALPHA: f32 = 7.5;
const STALL_SIN: f32 = 0.65;
/// Induced drag factor per fin area * sin^2(alpha).
const INDUCED_DRAG_K: f32 = 1.3;
/// Fin control torque, weathercock stability, and pitch damping coefficients.
const FIN_CTRL_K: f32 = 1.05;
const FIN_STAB_K: f32 = 0.18;
const FIN_DAMP_K: f32 = 0.30;
/// Maximum visible TVC exhaust gimbal deflection tangent (~23 deg) so tip-over push reads clearly.
const TVC_GIMBAL_TAN: f32 = 0.42;
/// Slightly underdamped attitude loop -> natural slight overshoot and one damped correction.
const ATTITUDE_ZETA: f32 = 0.58;
const MAX_WN: f32 = 9.0;

/// So many ticks without word of its target, and it is lost.
const MOST_UNSEEN: u32 = 20;
/// Most blocks a missile can be told to stay clear of its own ship.
pub const MOST_CLEAR: u32 = (1 << 15) - 1;
const CLEAR: Range = 0.0..=MOST_CLEAR as f64;
const DIRECTION: Range = -1.01..=1.01;
const SPIN: Range = -60.0..=60.0;
const FUEL: Range = 0.0..=1e5;
const FLOWN: Range = 0.0..=2000.0;
const THRUST_SCALE: Range = 0.875..=1.125;
const TURN_SCALE: Range = 0.875..=1.125;
const AIM_OFFSET: Range = -4.0..=4.0;

/// Where a target is at the beginning of a tick, and how it moves in it.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Target {
    pub at: DVec3,
    pub vel: Vec3,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Homing {
    /// The caller's number of the target.
    pub target: u32,
    /// Where the target is now, as far as is known, and how it moves.
    pub seen_x: f64,
    pub seen_y: f64,
    pub seen_z: f64,
    pub seen_vel: Vec3,
    /// Ticks since the caller last told of the target.
    pub unseen: u32,
    pub blind: bool,
    /// The space that launched it (`0` for the ground).
    pub space: u32,
    /// Where its nest is now in world coordinates, moving with `space`.
    pub origin_x: f64,
    pub origin_y: f64,
    pub origin_z: f64,
    /// Away from its own ship: the way it was launched, turning with `space`.
    pub out: Vec3,
    /// Lateral blocks from its nest in the ship's frame before it may turn against `out`; `0` once clear.
    pub clear: f32,
    /// Completed ticks of actual flight (sum of accepted `seen_to` shares).
    pub flown: f32,
    /// Whole completed flight ticks stepped so far (at most one physics/steering step per flown tick).
    pub steered: u32,
    /// Whether the motor is currently burning.
    pub burns: bool,
    /// Unit vector where the missile nose currently points (separate from velocity).
    pub nose: Vec3,
    /// Pitch/yaw angular velocity perpendicular to `nose` (rad/s).
    pub omega: Vec3,
    /// Unit exhaust jet direction (`-nose` tilted sideways while TVC steers).
    pub jet: Vec3,
    /// Remaining propellant mass (kg).
    pub fuel_kg: f32,
    /// Current motor thrust share in `0..=1` (spools `0.20 -> 1.0` over `0.35 s`).
    pub thrust_share: f32,
    /// Elapsed powered burn seconds (drives the ignition thrust spool).
    pub burn_elapsed: f32,
    /// Server-seeded per-missile motor thrust multiplier (`0.94..=1.06`) so no two rounds fly identically.
    pub thrust_scale: f32,
    /// Server-seeded per-missile fin/TVC turning authority multiplier (`0.90..=1.10`).
    pub turn_scale: f32,
    /// Server-seeded small aim dispersion across the target face (blocks) to avoid robotic 1 cm hits.
    pub aim_offset: Vec3,
}

impl Default for Homing {
    fn default() -> Self {
        Self {
            target: 0,
            seen_x: 0.0,
            seen_y: 0.0,
            seen_z: 0.0,
            seen_vel: Vec3::ZERO,
            unseen: 0,
            blind: false,
            space: 0,
            origin_x: 0.0,
            origin_y: 0.0,
            origin_z: 0.0,
            out: Vec3::Y,
            clear: 0.0,
            flown: 0.0,
            steered: 0,
            burns: false,
            nose: Vec3::Y,
            omega: Vec3::ZERO,
            jet: Vec3::NEG_Y,
            fuel_kg: 0.0,
            thrust_share: 0.0,
            burn_elapsed: 0.0,
            thrust_scale: 1.0,
            turn_scale: 1.0,
            aim_offset: Vec3::ZERO,
        }
    }
}

hashed!(Homing {
    target, seen_x in PLACE, seen_y in PLACE, seen_z in PLACE, seen_vel in SPEED, unseen, blind,
    space, origin_x in PLACE, origin_y in PLACE, origin_z in PLACE, out in DIRECTION, clear in CLEAR, flown in FLOWN, steered, burns,
    nose in DIRECTION, omega in SPIN, jet in DIRECTION, fuel_kg in FUEL, thrust_share in SHARE, burn_elapsed in SECONDS,
    thrust_scale in THRUST_SCALE, turn_scale in TURN_SCALE, aim_offset in AIM_OFFSET,
});

impl Homing {
    pub fn new(target: u32, seen: Target, space: u32, origin: DVec3, out: Vec3, clear: u32, fuel_kg: f32) -> Self {
        let mut homing = Self {
            target,
            space,
            out,
            clear: clear.min(MOST_CLEAR) as f32,
            fuel_kg: fuel_kg.clamp(0.0, *FUEL.end() as f32),
            ..Self::default()
        };
        homing.set_launch(origin, out);
        homing.see(seen);
        homing
    }

    pub fn set_launch(&mut self, origin: DVec3, out: Vec3) {
        let dir = out.normalize_or(Vec3::Y);
        ([self.origin_x, self.origin_y, self.origin_z], self.out) = (origin.to_array(), dir);
        self.nose = dir;
        self.omega = Vec3::ZERO;
        self.jet = -dir;
        self.thrust_share = 0.0;
        self.burn_elapsed = 0.0;
    }

    /// Applies deterministic server-side per-missile thrust, turn, and aim variance so no two curves are copies.
    pub fn apply_seed(&mut self, seed: u64) {
        let s1 = splitmix64(seed);
        let s2 = splitmix64(s1);
        let s3 = splitmix64(s2);
        let s4 = splitmix64(s3);
        let s5 = splitmix64(s4);
        self.thrust_scale = (1.0 + 0.06 * unit_signed(s1)).clamp(*THRUST_SCALE.start() as f32, *THRUST_SCALE.end() as f32);
        self.turn_scale = (1.0 + 0.10 * unit_signed(s2)).clamp(*TURN_SCALE.start() as f32, *TURN_SCALE.end() as f32);
        self.aim_offset = Vec3::new(0.32 * unit_signed(s3), 0.25 * unit_signed(s4), 0.32 * unit_signed(s5));
    }

    pub fn origin(&self) -> DVec3 {
        DVec3::new(self.origin_x, self.origin_y, self.origin_z)
    }

    /// Moves the remembered launch site and axis along with its ship for one world tick.
    pub fn move_origin(&mut self, origin: DVec3, out: Vec3) {
        if origin.to_array().iter().all(|v| PLACE.contains(v)) {
            [self.origin_x, self.origin_y, self.origin_z] = origin.to_array();
        }
        if let Some(dir) = out.try_normalize() {
            self.out = dir;
        }
    }

    /// Clears the ship-avoidance guard once actual lateral distance from the moving nest reaches `clear`.
    pub fn update_clear(&mut self, at: DVec3) {
        if self.clear > 0.0 {
            let out = self.out.normalize_or(Vec3::Y);
            let rel = (at - self.origin()).as_vec3();
            let lateral = (rel - out * rel.dot(out)).length();
            if lateral >= self.clear {
                self.clear = 0.0;
            }
        }
    }

    /// Records the accepted share of a tick actually flown.
    pub fn flew(&mut self, share: f32) {
        self.flown = (self.flown + share).clamp(0.0, *FLOWN.end() as f32);
    }

    fn seen_at(&self) -> DVec3 {
        DVec3::new(self.seen_x, self.seen_y, self.seen_z)
    }

    /// Remembers where the target is at the end of the tick.
    fn see(&mut self, target: Target) {
        let at = target.at + (target.vel * TICK_SECONDS).as_dvec3();
        let sane = at.to_array().iter().all(|v| PLACE.contains(v)) && target.vel.to_array().iter().all(|v| SPEED.contains(&f64::from(*v)));
        if sane {
            ([self.seen_x, self.seen_y, self.seen_z], self.seen_vel) = (at.to_array(), target.vel);
        } else {
            self.blind = true;
        }
    }

    /// Updates target sight and expiry once per world tick, independent of whether a look arrived.
    pub fn follow(&mut self, told: Option<Target>) {
        self.unseen = if told.is_some() { 0 } else { self.unseen.saturating_add(1) };
        self.blind |= self.unseen > MOST_UNSEEN;
        if !self.blind {
            self.see(told.unwrap_or(Target { at: self.seen_at(), vel: self.seen_vel }));
        }
    }

    /// Whether the warhead is armed at `share` along the current tick segment.
    pub fn is_armed_at(&self, share: f32, spec: &MissileSpec) -> bool {
        self.flown + share >= ticks(spec.arm_seconds) as f32
    }

    /// Advances rigid-body attitude, mass, thrust, drag, fin lift, and gravity for one completed flown tick.
    pub fn steer(&mut self, at: DVec3, vel: Vec3, ship_vel: Vec3, spec: Option<&MissileSpec>) -> Vec3 {
        let Some(spec) = spec else {
            self.burns = false;
            self.thrust_share = 0.0;
            self.jet = -self.nose.normalize_or(Vec3::Y);
            return clamp_speed(vel - Vec3::Y * (GRAVITY * TICK_SECONDS));
        };
        let done = self.flown.floor() as u32;
        if done < self.steered.saturating_add(1) {
            return vel;
        }
        self.steered = done;

        let ship_vel = if ship_vel.is_finite() { ship_vel } else { Vec3::ZERO };
        let eject_ticks = ticks(spec.eject_seconds) as f32;
        let cold = self.flown < eject_ticks;
        let dt_sub = TICK_SECONDS / SUBSTEPS as f32;
        let m_dot = spec.fuel_mass_kg / spec.burn_seconds.max(0.1);
        let out = self.out.normalize_or(Vec3::Y);

        let mut pos = at;
        let mut cur_vel = vel;
        let mut nose = self.nose.normalize_or(out);
        let mut omega = self.omega;
        let mut fuel = self.fuel_kg.max(0.0);
        let mut burn_elapsed = self.burn_elapsed;
        let mut last_jet = -nose;
        let mut last_thrust_share = 0.0f32;
        let mut burning_now = false;

        for _ in 0..SUBSTEPS {
            let burns = !cold && fuel > 0.0;
            burning_now = burns;
            let mass = (spec.dry_mass_kg + fuel).max(1.0);
            let speed = cur_vel.length();
            let v_hat = cur_vel.normalize_or(nose);
            let q = 0.5 * AIR_DENSITY * speed * speed;

            // Angle of attack sine (pure vector algebra, zero trig).
            let alpha_perp = v_hat - nose * v_hat.dot(nose);
            let sin_alpha = alpha_perp.length();

            // Thrust spool on ignition (0.20 -> 1.0 over 0.35 s).
            let spool = if burns {
                (SPOOL_FLOOR + (1.0 - SPOOL_FLOOR) * (burn_elapsed / SPOOL_SECONDS)).clamp(SPOOL_FLOOR, 1.0)
            } else {
                0.0
            };
            let cur_thrust = spec.thrust_n * self.thrust_scale.clamp(0.875, 1.125) * spool;
            let f_thrust = nose * cur_thrust;
            let drag_area = spec.drag_area_m2 + INDUCED_DRAG_K * spec.fin_area_m2 * sin_alpha * sin_alpha;
            let drag_rate = 0.5 * AIR_DENSITY * drag_area * speed / mass;
            let acc_non_drag = f_thrust / mass - Vec3::Y * GRAVITY;

            // Control torque limit: aerodynamic fins scale with v^2 + TVC tilted jet while burning.
            let turn_k = self.turn_scale.clamp(0.875, 1.125);
            let tau_fin = q * FIN_CTRL_K * spec.fin_area_m2 * FIN_ARM_M * turn_k;
            let tau_tvc = if burns { spec.tvc_torque_nm * turn_k } else { 0.0 };
            let tau_max = tau_fin + tau_tvc;

            // Desired nose direction from guidance (or launch axis during cold rise, or weathercock when blind/coasting).
            let wish_nose = if cold {
                out
            } else if burns && !self.blind {
                self.wish_nose(pos, nose, cur_vel, v_hat, ship_vel, q, cur_thrust, mass, fuel / m_dot.max(1e-4), spec)
            } else {
                v_hat
            };

            // Natural aerodynamic weathercock stability + semi-implicit pitch damping (unconditionally stable at any speed).
            let inertia = spec.inertia_kg_m2.max(1.0);
            let tau_stab = if cold { Vec3::ZERO } else { nose.cross(v_hat) * (q * FIN_STAB_K * spec.fin_area_m2) };
            let damp_rate = 0.5 * AIR_DENSITY * speed * FIN_DAMP_K * spec.fin_area_m2 * (FIN_ARM_M * FIN_ARM_M) / inertia;

            let tau_ctrl = if burns && tau_max > 0.0 {
                let cross = nose.cross(wish_nose);
                let s = cross.length();
                let d = nose.dot(wish_nose).clamp(-1.0, 1.0);
                // Algebraic monotonic angle proxy (no trig!): exact for small angles, smooth through pi.
                let theta_err = (2.0 * (1.0 - d)).max(0.0).sqrt() * (1.0 + 0.08 * (1.0 - d));
                let e_axis = if s > 1e-6 { cross / s } else { aside(nose) };
                let wn = (tau_max / (inertia * 0.45)).sqrt().min(MAX_WN);
                let kp = inertia * wn * wn;
                let kd = 2.0 * ATTITUDE_ZETA * inertia * wn;
                let raw = e_axis * (kp * theta_err) - omega * kd;
                let mag = raw.length();
                if mag > tau_max { raw * (tau_max / mag) } else { raw }
            } else {
                Vec3::ZERO
            };

            // Exhaust jet tilts visibly sideways while TVC applies torque: to pitch nose along `tau_ctrl`, tail pushes
            // along `-(tau_ctrl x nose)`, so exhaust shoots along `+(tau_ctrl x nose)`.
            if burns {
                let gimbal = if tau_tvc > 0.0 {
                    let tvc_share = (tau_ctrl.length() / tau_max.max(1.0)).clamp(0.0, 1.0);
                    let side = tau_ctrl.cross(nose).normalize_or_zero();
                    side * (TVC_GIMBAL_TAN * tvc_share)
                } else {
                    Vec3::ZERO
                };
                last_jet = (-nose + gimbal).normalize_or(-nose);
                last_thrust_share = spool;
            } else {
                last_jet = -nose;
                last_thrust_share = 0.0;
            }

            // Integrate angular rate (semi-implicit damping) & algebraically rotate `nose` (2nd-order Rodrigues, zero trig).
            omega = (omega + ((tau_ctrl + tau_stab) / inertia) * dt_sub) / (1.0 + damp_rate * dt_sub);
            omega -= nose * omega.dot(nose);
            let max_spin = *SPIN.end() as f32 * 0.9;
            let spin_len = omega.length();
            if !omega.is_finite() {
                omega = Vec3::ZERO;
            } else if spin_len > max_spin {
                omega *= max_spin / spin_len;
            }
            let phi = omega * dt_sub;
            let dn = phi.cross(nose);
            nose = (nose + dn + phi.cross(dn) * 0.5).normalize_or(nose);

            // Integrate velocity: semi-implicit drag + exact algebraic aerodynamic lift rotation.
            // Pure lift rotates velocity strictly toward `+nose` by half-angle tangent `t = tan(dtheta/2)`,
            // preserving exact speed `v_len` (zero kinetic energy creation, zero trig, stable for any fin_area/mass,
            // and valid across all angles of attack including > 90 deg).
            let v_dragged = (cur_vel + acc_non_drag * dt_sub) / (1.0 + drag_rate * dt_sub);
            let v_len = v_dragged.length();
            let v_lifted = if v_len > 1e-4 {
                let v_dir = v_dragged / v_len;
                let cos_a = v_dir.dot(nose).clamp(-1.0, 1.0);
                let perp = nose - v_dir * cos_a;
                let sin_a = perp.length();
                if sin_a > 1e-6 {
                    let lift_hat = perp / sin_a;
                    let lift_gain = 0.5 * AIR_DENSITY * v_len * FIN_CL_ALPHA * spec.fin_area_m2 / mass;
                    let dtheta = lift_gain * sin_a.min(STALL_SIN) * dt_sub;
                    let t_max = sin_a / (1.0 + cos_a).max(1e-4);
                    let t = (0.5 * dtheta).min(t_max);
                    let denom = 1.0 + t * t;
                    let c = (1.0 - t * t) / denom;
                    let s = (2.0 * t) / denom;
                    (v_dir * c + lift_hat * s) * v_len
                } else {
                    v_dragged
                }
            } else {
                v_dragged
            };
            cur_vel = clamp_speed(v_lifted);
            // While guarded beside its own moving/rotating ship, never allow inward velocity drift relative to the hull along -out.
            if self.clear > 0.0 && burns {
                let req_out = ship_vel.dot(out).max(0.0);
                let cur_out = cur_vel.dot(out);
                if cur_out < req_out {
                    cur_vel = clamp_speed(cur_vel + out * (req_out - cur_out));
                }
                if nose.dot(out) < 0.0 {
                    nose = (nose - out * nose.dot(out)).normalize_or(out);
                    omega -= omega.project_onto_normalized(nose);
                }
            }
            pos += (cur_vel * dt_sub).as_dvec3();

            if burns {
                fuel = (fuel - m_dot * spool * dt_sub).clamp(0.0, *FUEL.end() as f32);
                burn_elapsed = (burn_elapsed + dt_sub).clamp(0.0, *SECONDS.end() as f32);
            }
        }

        self.burns = burning_now;
        self.nose = nose;
        self.omega = omega;
        self.jet = last_jet;
        self.fuel_kg = fuel;
        self.thrust_share = last_thrust_share;
        self.burn_elapsed = burn_elapsed;
        clamp_speed(cur_vel)
    }

    /// Desired nose direction from Augmented Proportional Navigation + lead intercept + ship-clearance guard.
    #[allow(clippy::too_many_arguments)]
    fn wish_nose(
        &self, at: DVec3, nose: Vec3, vel: Vec3, v_hat: Vec3, ship_vel: Vec3, q: f32, cur_thrust: f32, mass: f32,
        rem_burn: f32, spec: &MissileSpec,
    ) -> Vec3 {
        let r = (self.seen_at() + self.aim_offset.as_dvec3() - at).as_vec3();
        let dist = r.length().max(0.1);
        let v_est = vel.length().max(spec.terminal_speed_mps() * 0.65);
        let mut aim = r;
        for _ in 0..4 {
            let t_go = (aim.length() / v_est.max(1.0)).min(rem_burn.max(0.5));
            aim = r + self.seen_vel * t_go;
        }
        let u_lead = aim.normalize_or(nose);

        let u_los = r / dist;
        let wish = if self.clear == 0.0 && dist < 50.0 && v_hat.dot(u_los) < 0.05 {
            // Target is inside our minimum turning circle behind the beam: extend briefly to open space, then swing in.
            (v_hat * 0.85 - u_los * 0.35 + Vec3::Y * 0.15).normalize_or(v_hat)
        } else {
            let v_rel = self.seen_vel - vel;
            let v_close = (-v_rel.dot(u_los)).max(35.0);
            let omega_los = r.cross(v_rel) / (dist * dist).max(4.0);
            let a_pn = omega_los.cross(u_los) * (5.0 * v_close);
            let g_vec = Vec3::Y * GRAVITY;
            let g_perp = g_vec - v_hat * g_vec.dot(v_hat);
            let a_lat_cmd = a_pn + g_perp;

            let lat_per_rad = ((cur_thrust + q * FIN_CL_ALPHA * spec.fin_area_m2) / mass).max(25.0);
            let mut aoa_cmd = a_lat_cmd / lat_per_rad;
            let aoa_len = aoa_cmd.length();
            let max_aoa = 0.75;
            if aoa_len > max_aoa {
                aoa_cmd *= max_aoa / aoa_len;
            }
            let lead_mix = if dist > 50.0 { 0.18 } else { 0.08 };
            let pn_wish = (v_hat + aoa_cmd + (u_lead - v_hat) * lead_mix).normalize_or(u_lead);

            // Smooth blend from post-launch acquisition (lead + PN climb cancellation) to terminal PN homing.
            let mut pn_bias = a_pn / lat_per_rad.max(40.0);
            let bias_len = pn_bias.length();
            if bias_len > 0.55 {
                pn_bias *= 0.55 / bias_len;
            }
            let acq_wish = (u_lead + pn_bias).normalize_or(u_lead);
            let align = v_hat.dot(u_lead);
            if align <= 0.45 {
                acq_wish
            } else if align >= 0.78 {
                pn_wish
            } else {
                let blend = (align - 0.45) / (0.78 - 0.45);
                (acq_wish * (1.0 - blend) + pn_wish * blend).normalize_or(u_lead)
            }
        };

        if self.clear > 0.0 {
            let out = self.out.normalize_or(Vec3::Y);
            let s_out = ship_vel.dot(out);
            let w_out = wish.dot(out);
            let ref_speed = vel.length().max(spec.terminal_speed_mps());
            if w_out < 0.0 || w_out * ref_speed < s_out {
                let tgt_rel = (self.seen_at() - self.origin()).as_vec3();
                let tgt_lat = tgt_rel - out * tgt_rel.dot(out);
                let lat_dir = tgt_lat.try_normalize().unwrap_or_else(|| aside(out));
                let req_out = s_out.max(0.0);
                if req_out >= ref_speed {
                    return out;
                }
                let r2 = (ref_speed * ref_speed - req_out * req_out).max(0.0);
                return (out * req_out + lat_dir * r2.sqrt()).normalize_or(out);
            }
        }
        wish
    }

    /// The share of this way at which it passes its target closest, if that is near enough and it does not come closer still
    /// in the next tick. Between two ticks it flies several blocks, so looking only where they end would miss.
    pub fn fuse(&self, from: DVec3, way: Vec3, seen_to: f32, told: Option<Target>, spec: &MissileSpec) -> Option<f32> {
        if self.blind || (told.is_none() && self.unseen >= MOST_UNSEEN) {
            return None;
        }
        let target = told.unwrap_or(Target { at: self.seen_at(), vel: self.seen_vel });
        let start = (from - target.at).as_vec3();
        let way = way - target.vel * TICK_SECONDS;
        let share = (-start.dot(way) / way.length_squared().max(1e-9)).max(0.0);
        if share < seen_to && self.is_armed_at(share, spec) && (start + way * share).length() <= spec.fuse_radius {
            Some(share)
        } else {
            None
        }
    }
}

fn ticks(seconds: f32) -> u32 {
    (seconds / TICK_SECONDS).round().max(0.0) as u32
}

pub(crate) fn clamp_speed(vel: Vec3) -> Vec3 {
    if !vel.is_finite() {
        return Vec3::ZERO;
    }
    let limit = MAX_MISSILE_SPEED.min(*SPEED.end() as f32);
    let len = vel.length();
    if len > limit { vel * (limit / len) } else { vel }
}

/// Some direction square to this one, always the same.
fn aside(from: Vec3) -> Vec3 {
    from.any_orthogonal_vector().normalize_or(Vec3::X)
}

/// Deterministic server seed from launch handle, target, and launch block coordinates.
pub fn launch_seed(slot: u32, generation: u32, target: u32, block: [u32; 3]) -> u64 {
    let mut z = (u64::from(slot) << 32) | u64::from(generation);
    z = splitmix64(z ^ u64::from(target).wrapping_mul(0x9E37_79B9_7F4A_7C15));
    for coord in block {
        z = splitmix64(z ^ u64::from(coord));
    }
    z
}

fn splitmix64(mut x: u64) -> u64 {
    x = x.wrapping_add(0x9E37_79B9_7F4A_7C15);
    x = (x ^ (x >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    x = (x ^ (x >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    x ^ (x >> 31)
}

fn unit_signed(bits: u64) -> f32 {
    let u = (bits >> 40) as f32 / ((1u32 << 24) - 1) as f32;
    2.0 * u - 1.0
}
