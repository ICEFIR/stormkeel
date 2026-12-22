//! Every shield of the world, and the one way in for whatever hits them.
//!
//! A shield belongs to a *space*: one ship, or the ground of one dimension. All positions are local to it, so a shield
//! works the same on a flying ship and on the ground. The caller numbers shields, blocks that help them and spaces, and
//! never gives a number out twice while the world runs, so a late command cannot reach another shield.

use glam::Vec3;
use serde::{Deserialize, Serialize};

use crate::abi::{RawEvent, EVT_SHIELD_HIT, EVT_SHIELD_REFUSED, EVT_SHIELD_STATE};
use crate::armor::DamageKind;
use crate::audio::{shield_strain_pitch, AudioCoalescer, AudioCue, AudioPriority, SoundId};
use crate::balance::{ShieldRules, ShieldTypeSpec, ShieldsConfig};
use crate::politics::EmpireId;
use crate::shield::{ShieldFieldType, ShieldHitResult, ShieldState, ShieldVolume};
use crate::ship_graph::VfxKind;
use crate::state_hash::{hashed, must, PLACE};

pub const MAX_SHIELDS: usize = 4096;
pub const MAX_HELPERS: usize = 4096;
/// Strength is told in this many steps: finer than an eye sees, and rare enough to send.
pub const STRENGTH_STEPS: f32 = 32.0;
/// The step of a broken shield.
pub const STEP_BROKEN: u8 = 255;
/// Told to nobody yet.
const STEP_UNKNOWN: u8 = 254;
/// More news than this waits for the next tick, so that a whole city that loads at once does not overflow the output.
const MAX_NEWS: usize = 512;

/// One shield and where it belongs.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PlacedShield {
    pub id: u32,
    pub space: u32,
    /// The block its centre counts from.
    pub block: [i32; 3],
    /// The step the caller knows.
    told: u8,
    pub volume: ShieldVolume,
}

hashed!(PlacedShield { id, space, block, told, volume });

/// A block that makes shields recharge faster.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ShieldHelper {
    pub id: u32,
    pub space: u32,
    /// The block its position counts from.
    pub block: [i32; 3],
    pub local_pos: Vec3,
    pub bonus: f32,
}

hashed!(ShieldHelper { id, space, block, local_pos in PLACE, bonus in 0.0..=100.0 });

/// Both lists are sorted by id.
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ShieldBank {
    pub placed: Vec<PlacedShield>,
    pub helpers: Vec<ShieldHelper>,
}

hashed!(ShieldBank { placed, helpers } if Self::fits);

/// Where the shots and blasts that follow in a batch fly.
#[derive(Debug, Clone, Copy, Default)]
pub struct HitFrame {
    pub space: u32,
    pub sub_level_id: u64,
    /// The block their positions count from.
    pub block: [i32; 3],
}

/// What the bank needs from the rest of the simulation.
pub struct Outlet<'a> {
    pub events: &'a mut Vec<RawEvent>,
    pub audio: &'a mut AudioCoalescer,
    /// Numbers that were not usable.
    pub refused_numbers: &'a mut u32,
}

impl Outlet<'_> {
    fn number_refused(&mut self) {
        *self.refused_numbers = self.refused_numbers.saturating_add(1);
    }
}

fn spec_of(config: &ShieldsConfig, kind: ShieldFieldType) -> &ShieldTypeSpec {
    config.shield_type.iter().find(|s| s.id == kind as u8).unwrap_or(&config.shield_type[0])
}

/// The way from one block to another. It is worked out in whole numbers, so it is exact wherever the two are.
fn way(from: [i32; 3], to: [i32; 3]) -> Vec3 {
    Vec3::from_array(std::array::from_fn(|i| (i64::from(to[i]) - i64::from(from[i])) as f32))
}

impl ShieldBank {
    fn fits(&self) -> Result<(), String> {
        must(self.placed.len() <= MAX_SHIELDS, || format!("{} shields are more than the {MAX_SHIELDS} allowed", self.placed.len()))?;
        must(self.helpers.len() <= MAX_HELPERS, || format!("{} helpers of shields are more than the {MAX_HELPERS} allowed", self.helpers.len()))?;
        must(self.placed.is_sorted_by(|a, b| a.id < b.id), || "shields are out of order".into())?;
        must(self.helpers.is_sorted_by(|a, b| a.id < b.id), || "helpers of shields are out of order".into())
    }

    /// A shield with values of its own, with the next free number.
    pub fn add(&mut self, space: u32, volume: ShieldVolume) {
        let id = self.placed.last().map_or(1, |s| s.id + 1);
        self.placed.push(PlacedShield { id, space, block: [0; 3], told: STEP_UNKNOWN, volume });
    }

    fn get(&mut self, id: u32) -> Option<&mut PlacedShield> {
        let at = self.placed.binary_search_by_key(&id, |s| s.id).ok()?;
        Some(&mut self.placed[at])
    }

    /// A new shield is empty and has to charge: taking a projector away and setting it again repairs nothing.
    pub fn place(&mut self, id: u32, frame: HitFrame, center: Vec3, kind: u32, config: &ShieldsConfig, out: &mut Outlet) {
        let kind = u8::try_from(kind).ok().and_then(ShieldFieldType::from_u8);
        let (Some(kind), true) = (kind, center.is_finite() && center.abs().max_element() <= *PLACE.end() as f32) else {
            return out.number_refused();
        };
        let Err(at) = self.placed.binary_search_by_key(&id, |s| s.id) else { return };
        if self.placed.len() >= MAX_SHIELDS {
            out.events.push(RawEvent { opcode: EVT_SHIELD_REFUSED, tag_or_bloc: id, primary_u64: MAX_SHIELDS as u64, a: 0, b: 0, c: 0, d: 0 });
            return;
        }
        let projector = &config.projector;
        let mut volume = ShieldVolume::new_typed(
            frame.sub_level_id, center, projector.radius, projector.strength, projector.recharge_per_sec, spec_of(config, kind), &config.rules,
        );
        volume.integrity = 0.0;
        volume.power = 0.0;
        self.placed.insert(at, PlacedShield { id, space: frame.space, block: frame.block, told: STEP_UNKNOWN, volume });
        self.add_up_bonuses(&config.rules);
    }

    /// Puts back what was saved with the block.
    pub fn restore(&mut self, id: u32, share: f32, quiet_timer: f32, overload_timer: f32, broken: bool, out: &mut Outlet) {
        let usable = share.is_finite() && quiet_timer.is_finite() && overload_timer.is_finite();
        let Some(PlacedShield { volume, .. }) = self.get(id) else { return };
        if !usable {
            return out.number_refused();
        }
        volume.integrity = if broken { 0.0 } else { volume.max_integrity * share.clamp(0.0, 1.0) };
        volume.quiet_timer = quiet_timer.clamp(0.0, volume.quiet_seconds);
        volume.overload_timer = if broken { overload_timer.clamp(0.0, volume.overload_cooldown) } else { 0.0 };
        volume.state = if broken { ShieldState::OverloadedCooldown } else { ShieldState::Active };
    }

    pub fn set_power(&mut self, id: u32, power: f32, out: &mut Outlet) {
        let Some(shield) = self.get(id) else { return };
        if power.is_finite() {
            shield.volume.power = power.clamp(0.0, 1.0);
        } else {
            out.number_refused();
        }
    }

    /// Another crystal keeps the share of strength, the wait and a break, so changing it repairs nothing.
    pub fn retune(&mut self, id: u32, kind: u32, config: &ShieldsConfig, out: &mut Outlet) {
        let Some(kind) = u8::try_from(kind).ok().and_then(ShieldFieldType::from_u8) else {
            return out.number_refused();
        };
        let Some(PlacedShield { volume, .. }) = self.get(id) else { return };
        let new = ShieldVolume::new_typed(
            volume.sub_level_id, volume.local_center, volume.radius, config.projector.strength, config.projector.recharge_per_sec, spec_of(config, kind), &config.rules,
        );
        *volume = ShieldVolume {
            integrity: new.max_integrity * volume.integrity_fraction(),
            quiet_timer: volume.quiet_timer,
            overload_timer: volume.overload_timer,
            power: volume.power,
            bonus: volume.bonus,
            state: volume.state,
            ..new
        };
    }

    pub fn remove(&mut self, id: u32) {
        if let Ok(at) = self.placed.binary_search_by_key(&id, |s| s.id) {
            self.placed.remove(at);
        }
    }

    /// The one way a block influences shields: how much faster it makes them recharge. It can only help; nothing makes
    /// it a disadvantage. A bonus of 0 takes the report back.
    pub fn report_helper(&mut self, id: u32, frame: HitFrame, local_pos: Vec3, bonus: f32, rules: &ShieldRules, out: &mut Outlet) {
        if !local_pos.is_finite() || local_pos.abs().max_element() > *PLACE.end() as f32 || !bonus.is_finite() || bonus < 0.0 {
            return out.number_refused();
        }
        let helper = ShieldHelper { id, space: frame.space, block: frame.block, local_pos, bonus: bonus.min(rules.max_bonus) };
        match self.helpers.binary_search_by_key(&id, |h| h.id) {
            Ok(at) if bonus == 0.0 => _ = self.helpers.remove(at),
            Ok(at) => self.helpers[at] = helper,
            Err(_) if bonus == 0.0 => return,
            Err(_) if self.helpers.len() >= MAX_HELPERS => {
                out.events.push(RawEvent { opcode: EVT_SHIELD_REFUSED, tag_or_bloc: id, primary_u64: MAX_HELPERS as u64, a: 1, b: 0, c: 0, d: 0 });
                return;
            }
            Err(at) => self.helpers.insert(at, helper),
        }
        self.add_up_bonuses(rules);
    }

    fn add_up_bonuses(&mut self, rules: &ShieldRules) {
        for PlacedShield { space, block, volume, .. } in &mut self.placed {
            let near = |h: &&ShieldHelper| h.space == *space && (volume.sub_level_id != 0 || (way(*block, h.block) + h.local_pos).distance(volume.local_center) <= rules.ground_reach);
            volume.bonus = self.helpers.iter().filter(near).map(|h| h.bonus).sum::<f32>().min(rules.max_bonus);
        }
    }

    /// A shot that flies from `from` to `to` hits the first shield it enters. Says nothing if there is none.
    #[allow(clippy::too_many_arguments)]
    pub fn shot(&mut self, tag: u32, frame: HitFrame, from: Vec3, to: Vec3, kind: u32, damage: f32, config: &ShieldsConfig, out: &mut Outlet) {
        let kind = u8::try_from(kind).ok().and_then(DamageKind::from_u8);
        let (Some(kind), true) = (kind, from.is_finite() && to.is_finite() && damage.is_finite() && damage >= 0.0) else {
            return out.number_refused();
        };
        let mut first: Option<(f32, usize)> = None;
        for (i, s) in self.placed.iter().enumerate().filter(|(_, s)| s.space == frame.space) {
            let shift = way(s.block, frame.block);
            if let Some(t) = s.volume.entry(from + shift, to + shift) {
                if first.is_none_or(|(best, _)| t < best) {
                    first = Some((t, i));
                }
            }
        }
        if let Some((t, i)) = first {
            let point = from.lerp(to, t);
            let shift = way(self.placed[i].block, frame.block);
            let outward = (point + shift - self.placed[i].volume.local_center).normalize_or(Vec3::Y);
            let angle = outward.dot((from - to).normalize_or_zero()).clamp(0.0, 1.0).acos().to_degrees();
            self.absorb(i, tag, frame, point, kind, angle, damage, config, out);
        }
    }

    /// An explosion hits every shield in reach that it is outside of. Its force falls to nothing at `reach`.
    #[allow(clippy::too_many_arguments)]
    pub fn blast(&mut self, tag: u32, frame: HitFrame, center: Vec3, reach: f32, damage: f32, config: &ShieldsConfig, out: &mut Outlet) {
        if !(center.is_finite() && reach.is_finite() && damage.is_finite() && reach > 0.0 && damage >= 0.0) {
            return out.number_refused();
        }
        for i in 0..self.placed.len() {
            let PlacedShield { space, block, volume, .. } = &self.placed[i];
            let middle = volume.local_center - way(*block, frame.block);
            let away = center - middle;
            let gap = away.length() - volume.radius;
            if *space != frame.space || gap <= 0.0 || gap >= reach || volume.state != ShieldState::Active || volume.integrity <= 0.0 {
                continue;
            }
            let point = middle + away.normalize_or(Vec3::Y) * volume.radius;
            self.absorb(i, tag, frame, point, DamageKind::ExplosiveHe, 0.0, damage * (1.0 - gap / reach), config, out);
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn absorb(&mut self, i: usize, tag: u32, frame: HitFrame, point: Vec3, kind: DamageKind, angle: f32, damage: f32, config: &ShieldsConfig, out: &mut Outlet) {
        let PlacedShield { id, volume, .. } = &mut self.placed[i];
        let hit = volume.absorb_typed_hit(spec_of(config, volume.field_type), kind, angle.min(89.0), damage);
        if hit.sanitized {
            out.number_refused();
        }
        if !hit.absorbed {
            return;
        }
        let flags = u64::from(hit.deflected) | u64::from(hit.reflected) << 1 | u64::from(hit.overloaded) << 2;
        out.events.push(RawEvent {
            opcode: EVT_SHIELD_HIT,
            tag_or_bloc: tag,
            primary_u64: flags << 32 | u64::from(*id),
            a: point.x.to_bits(),
            b: point.y.to_bits(),
            c: point.z.to_bits(),
            d: hit.damage_applied.to_bits(),
        });
        effects(volume, way([0; 3], frame.block) + point, &hit, out);
    }

    /// Lets time pass. A full shield with power costs a glance.
    pub fn step(&mut self, dt: f32) {
        self.placed.iter_mut().for_each(|s| s.volume.step(dt));
    }

    /// Tells the caller which shields look different from what it was told last.
    pub fn tell(&mut self, events: &mut Vec<RawEvent>) {
        for s in self.placed.iter_mut().filter(|s| s.told != step_of(&s.volume)).take(MAX_NEWS) {
            s.told = step_of(&s.volume);
            events.push(RawEvent {
                opcode: EVT_SHIELD_STATE,
                tag_or_bloc: s.id,
                primary_u64: u64::from(s.volume.radius.to_bits()) << 32 | u64::from(s.told),
                a: s.volume.integrity_fraction().to_bits(),
                b: s.volume.quiet_timer.to_bits(),
                c: s.volume.overload_timer.to_bits(),
                d: 0,
            });
        }
    }
}

/// Full and empty are steps of their own: a shield with a last bit of strength never looks empty.
fn step_of(volume: &ShieldVolume) -> u8 {
    match volume.state {
        ShieldState::Active => (volume.integrity_fraction() * STRENGTH_STEPS).ceil() as u8,
        _ => STEP_BROKEN,
    }
}

fn effects(volume: &ShieldVolume, point: Vec3, hit: &ShieldHitResult, out: &mut Outlet) {
    let style = EmpireId::Independent;
    let (sound_id, priority, gain, pitch) = if hit.overloaded {
        (SoundId::ShieldOverloadShatter, AudioPriority::P0Critical, 1.25, 1.0)
    } else if hit.deflected {
        (SoundId::ArmorRicochet, AudioPriority::P1Combat, 1.0, 1.15)
    } else {
        (SoundId::ShieldHexHit, AudioPriority::P1Combat, 0.95, shield_strain_pitch(hit.remaining_integrity_frac))
    };
    let local_pos = point.to_array();
    if hit.deflected || hit.reflected {
        out.events.push(RawEvent {
            opcode: crate::abi::EVT_VFX_EMIT,
            tag_or_bloc: (style as u32) << 8 | VfxKind::RicochetSparks as u32,
            primary_u64: volume.sub_level_id,
            a: local_pos[0].to_bits(),
            b: local_pos[1].to_bits(),
            c: local_pos[2].to_bits(),
            d: 1.0_f32.to_bits(),
        });
    }
    if out.audio.push(AudioCue { sound_id, priority, empire_style: style, sub_level_id: volume.sub_level_id, local_pos, gain, pitch, muffle: 0.0, delay_ticks: 0 }) {
        out.number_refused();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::abi::{RawCommand, StepInputHeader, ABI_VERSION, EVT_AUDIO_EMIT, FLAG_COMMANDS_ONLY};
    use crate::WorldSim;

    const GROUND: (u32, u64) = (1, 0);
    const SHIP: (u32, u64) = (2, 77);
    const AP: u32 = 0;
    const EMP: u32 = 5;

    fn run(w: &mut WorldSim, seconds: f32, commands: &[RawCommand]) -> Vec<RawEvent> {
        let mut seen = vec![];
        let ticks = (seconds * 20.0).round() as u64;
        for n in 0..ticks.max(1) {
            let commands = if n == 0 { commands } else { &[] };
            let header = StepInputHeader {
                abi_version: ABI_VERSION, _pad0: 0, tick: w.tick + 1, dt_seconds: 0.05, command_count: commands.len() as u32,
                flags: if ticks == 0 { FLAG_COMMANDS_ONLY } else { 0 }, _reserved: 0,
            };
            w.step_with_commands(header, commands);
            seen.extend_from_slice(w.last_events());
        }
        seen
    }

    fn placed(id: u32, at: (u32, u64), center: Vec3, kind: u32) -> [RawCommand; 4] {
        [RawCommand::hit_frame(at.0, at.1, [0; 3]), RawCommand::shield_place(id, center, kind), RawCommand::shield_restore(id, 1.0, 0.0, 0.0, false), RawCommand::shield_power(id, 1.0)]
    }

    fn shot(at: (u32, u64), from: Vec3, to: Vec3, kind: u32, damage: f32) -> [RawCommand; 3] {
        [RawCommand::hit_frame(at.0, at.1, [0; 3]), RawCommand::shot_from(from), RawCommand::shot_to(9, to, kind, damage, 0)]
    }

    fn help(id: u32, at: (u32, u64), bonus: f32) -> [RawCommand; 2] {
        [RawCommand::hit_frame(at.0, at.1, [0; 3]), RawCommand::shield_helper(id, Vec3::X, bonus)]
    }

    fn share(w: &WorldSim, id: u32) -> f32 {
        w.shields.placed.iter().find(|s| s.id == id).unwrap().volume.integrity_fraction()
    }

    fn hits(events: &[RawEvent]) -> Vec<(u32, u32)> {
        events.iter().filter(|e| e.opcode == EVT_SHIELD_HIT).map(|e| (e.primary_u64 as u32, (e.primary_u64 >> 32) as u32)).collect()
    }

    const FAR: Vec3 = Vec3::new(-20.0, 0.0, 0.0);
    const NEAR: Vec3 = Vec3::new(-1.0, 0.0, 0.0);

    #[test]
    fn it_drains_waits_recharges_breaks_and_comes_back() {
        let mut w = WorldSim::new();
        run(&mut w, 0.0, &placed(1, GROUND, Vec3::ZERO, 0));
        assert_eq!(hits(&run(&mut w, 0.0, &shot(GROUND, FAR, NEAR, AP, 300.0))), [(1, 0)]);
        assert!((share(&w, 1) - 0.5).abs() < 1e-5);
        run(&mut w, 2.95, &[]);
        assert!((share(&w, 1) - 0.5).abs() < 1e-5, "it must wait first");
        run(&mut w, 5.05, &[]);
        assert!((share(&w, 1) - 0.5 - 5.0 * 22.0 / 600.0).abs() < 0.01, "{}", share(&w, 1));

        let events = run(&mut w, 0.0, &shot(GROUND, FAR, NEAR, AP, 1e6));
        assert_eq!(hits(&events), [(1, 4)], "the shot that breaks it is stopped");
        assert!(events.iter().any(|e| e.opcode == EVT_SHIELD_STATE && e.primary_u64 as u32 == u32::from(STEP_BROKEN)));
        assert!(events.iter().any(|e| e.opcode == EVT_AUDIO_EMIT && e.tag_or_bloc & 0xFF == SoundId::ShieldOverloadShatter as u32));
        assert_eq!(hits(&run(&mut w, 0.0, &shot(GROUND, FAR, NEAR, AP, 1.0))), [], "a broken shield stops nothing");
        run(&mut w, 5.9, &[]);
        assert_eq!(share(&w, 1), 0.0);
        run(&mut w, 0.2, &[]);
        assert!((share(&w, 1) - 0.35).abs() < 0.02, "{}", share(&w, 1));
        run(&mut w, 60.0, &[]);
        assert_eq!(share(&w, 1), 1.0);
    }

    #[test]
    fn without_power_it_fades_and_stays_broken() {
        let mut w = WorldSim::new();
        run(&mut w, 0.0, &placed(1, GROUND, Vec3::ZERO, 0));
        run(&mut w, 10.0, &[RawCommand::shield_power(1, 0.0)]);
        assert!((share(&w, 1) - 0.8).abs() < 0.01);
        run(&mut w, 60.0, &[]);
        assert_eq!(share(&w, 1), 0.0);
        assert_eq!(hits(&run(&mut w, 0.0, &shot(GROUND, FAR, NEAR, AP, 1.0))), [], "an empty shield stops nothing");
        run(&mut w, 0.0, &[RawCommand::shield_restore(1, 0.0, 0.0, 6.0, true)]);
        run(&mut w, 30.0, &[]);
        assert_eq!(w.shields.placed[0].volume.state, ShieldState::OverloadedCooldown);
        run(&mut w, 0.1, &[RawCommand::shield_power(1, 0.5)]);
        assert_eq!(w.shields.placed[0].volume.state, ShieldState::Active);
    }

    #[test]
    fn shots_from_inside_go_out_and_those_that_miss_do_nothing() {
        let mut w = WorldSim::new();
        run(&mut w, 0.0, &placed(1, SHIP, Vec3::ZERO, 0));
        for (from, to) in [
            (NEAR, FAR),
            (NEAR, Vec3::X),
            (Vec3::new(-7.4, 0.0, 0.0), FAR),
            (FAR, Vec3::new(-8.0, 0.0, 0.0)),
            (Vec3::new(-8.0, 0.0, 0.0), FAR),
            (Vec3::new(-20.0, 8.0, 0.0), Vec3::new(20.0, 8.0, 0.0)),
            (FAR, FAR),
        ] {
            assert_eq!(hits(&run(&mut w, 0.0, &shot(SHIP, from, to, AP, 50.0))), [], "{from} to {to}");
        }
        assert_eq!(hits(&run(&mut w, 0.0, &shot(GROUND, FAR, NEAR, AP, 50.0))), [], "a shot in another space");
        // Fast shots cannot jump over it, and one the ship has just flown into still counts.
        assert_eq!(hits(&run(&mut w, 0.0, &shot(SHIP, FAR * 9.0, -FAR * 9.0, AP, 50.0))), [(1, 0)]);
        assert_eq!(hits(&run(&mut w, 0.0, &shot(SHIP, Vec3::new(-7.4, 0.0, 0.0), NEAR, AP, 50.0))), [(1, 0)]);
    }

    #[test]
    fn a_shot_hits_only_the_first_shield_and_a_glancing_one_bounces_off_gold() {
        let mut w = WorldSim::new();
        run(&mut w, 0.0, &[placed(1, SHIP, Vec3::ZERO, 1), placed(2, SHIP, Vec3::new(-3.0, 0.0, 0.0), 0)].concat());
        assert_eq!(hits(&run(&mut w, 0.0, &shot(SHIP, FAR, NEAR, AP, 50.0))), [(2, 0)]);
        run(&mut w, 0.0, &[RawCommand::shield_remove(2)]);
        let glancing = shot(SHIP, Vec3::new(-20.0, 7.0, 0.0), Vec3::new(20.0, 7.0, 0.0), AP, 50.0);
        assert_eq!(hits(&run(&mut w, 0.0, &glancing)), [(1, 1)]);
        assert_eq!(hits(&run(&mut w, 0.0, &shot(SHIP, FAR, NEAR, AP, 50.0))), [(1, 0)]);
    }

    /// A 32-bit fraction knows only whole blocks out there.
    #[test]
    fn it_is_as_exact_at_the_border_of_the_world_as_at_its_origin() {
        let corner = [29_999_983, -61, -29_999_000];
        let mut w = WorldSim::new();
        let half = Vec3::splat(0.5);
        run(&mut w, 0.0, &[RawCommand::hit_frame(1, 0, corner), RawCommand::shield_place(1, half, 0), RawCommand::shield_restore(1, 1.0, 0.0, 0.0, false), RawCommand::shield_helper(2, half, 0.5)]);
        assert_eq!(w.shields.placed[0].volume.bonus, 0.5);
        let beside = [corner[0] - 10, corner[1], corner[2]];
        for (reach, hit) in [(2.98, false), (3.02, true)] {
            let events = run(&mut w, 0.0, &[RawCommand::hit_frame(1, 0, beside), RawCommand::shot_from(half), RawCommand::shot_to(9, Vec3::new(reach, 0.5, 0.5), AP, 10.0, 0)]);
            let points: Vec<_> = events.iter().filter(|e| e.opcode == EVT_SHIELD_HIT).map(|e| f32::from_bits(e.a)).collect();
            assert_eq!(points.len(), usize::from(hit), "{reach}");
            assert!(points.iter().all(|x| (x - 3.0).abs() < 1e-3), "{points:?} from the block of the frame");
        }
        let events = run(&mut w, 0.0, &[RawCommand::hit_frame(1, 0, beside), RawCommand::blast(9, half, 8.0, 80.0, 0)]);
        assert_eq!(hits(&events), [(1, 0)]);
        let far = [corner[0] - 40, corner[1], corner[2]];
        run(&mut w, 0.0, &[RawCommand::hit_frame(1, 0, far), RawCommand::shield_helper(2, half, 0.5)]);
        assert_eq!(w.shields.placed[0].volume.bonus, 0.0);
    }

    #[test]
    fn minecraft_damage_is_counted_in_its_own_unit() {
        let mut w = WorldSim::new();
        run(&mut w, 0.0, &placed(1, GROUND, Vec3::ZERO, 0));
        run(&mut w, 0.0, &[RawCommand::hit_frame(1, 0, [0; 3]), RawCommand::shot_from(FAR), RawCommand::shot_to(9, NEAR, AP, 10.0, crate::abi::IN_HALF_HEARTS)]);
        assert!((share(&w, 1) - (1.0 - 40.0 / 600.0)).abs() < 1e-5);
    }

    #[test]
    fn a_blast_drains_every_shield_it_is_outside_of_and_weakens_with_distance() {
        let mut w = WorldSim::new();
        let near = Vec3::new(0.0, 0.0, 9.0);
        run(&mut w, 0.0, &[placed(1, GROUND, Vec3::ZERO, 0), placed(2, GROUND, Vec3::new(20.0, 0.0, 9.0), 0), placed(3, GROUND, near, 0), placed(4, SHIP, Vec3::ZERO, 0)].concat());
        let events = run(&mut w, 0.0, &[RawCommand::hit_frame(GROUND.0, GROUND.1, [0; 3]), RawCommand::blast(9, near, 16.0, 200.0, 0)]);
        assert_eq!(hits(&events), [(1, 0), (2, 0)], "not the one around it, nor the one on a ship");
        assert!(share(&w, 1) < share(&w, 2) && share(&w, 2) < 1.0 && share(&w, 3) == 1.0);
    }

    #[test]
    fn helpers_add_up_to_a_limit_on_their_own_ship_or_near_by() {
        let mut w = WorldSim::new();
        let far = Vec3::new(400.0, 0.0, 0.0);
        run(&mut w, 0.0, &[placed(1, GROUND, Vec3::ZERO, 0), placed(2, GROUND, far, 0), placed(3, SHIP, Vec3::ZERO, 0), placed(4, SHIP, far, 0)].concat());
        let bonuses = |w: &WorldSim| w.shields.placed.iter().map(|s| s.volume.bonus).collect::<Vec<_>>();
        run(&mut w, 0.0, &[help(10, GROUND, 0.25), help(11, SHIP, 0.5)].concat());
        assert_eq!(bonuses(&w), [0.25, 0.0, 0.5, 0.5]);
        run(&mut w, 0.0, &[help(12, SHIP, 0.25), help(13, GROUND, 900.0)].concat());
        assert_eq!(bonuses(&w), [1.0, 0.0, 0.75, 0.75]);
        // It is a bonus: nobody can use it against a shield.
        run(&mut w, 0.0, &[help(12, SHIP, -5.0), help(14, SHIP, f32::NAN)].concat());
        assert_eq!(bonuses(&w), [1.0, 0.0, 0.75, 0.75]);
        run(&mut w, 0.0, &[help(12, SHIP, 0.0), help(13, GROUND, 0.0)].concat());
        assert_eq!(bonuses(&w), [0.25, 0.0, 0.5, 0.5]);

        // A late shield gets it as well, and it recharges that much faster.
        run(&mut w, 0.0, &placed(5, SHIP, Vec3::ZERO, 0));
        run(&mut w, 2.0, &[RawCommand::shield_restore(5, 0.5, 0.0, 0.0, false), RawCommand::shield_restore(2, 0.5, 0.0, 0.0, false)]);
        assert!(((share(&w, 5) - 0.5) / (share(&w, 2) - 0.5) - 1.5).abs() < 0.01);
    }

    #[test]
    fn neither_a_new_projector_nor_another_crystal_repairs_a_shield() {
        let mut w = WorldSim::new();
        run(&mut w, 0.0, &[RawCommand::hit_frame(1, 0, [0; 3]), RawCommand::shield_place(1, Vec3::ZERO, 0)]);
        assert_eq!(share(&w, 1), 0.0);
        run(&mut w, 0.0, &[RawCommand::shield_restore(1, 0.4, 2.0, 0.0, false), RawCommand::shield_tune(1, 4)]);
        assert!((share(&w, 1) - 0.4).abs() < 1e-5);
        assert_eq!((w.shields.placed[0].volume.field_type, w.shields.placed[0].volume.quiet_timer), (ShieldFieldType::FaradayWard, 2.0));
        assert_eq!(hits(&run(&mut w, 0.0, &shot(GROUND, FAR, NEAR, EMP, 100.0))), [(1, 0)]);
        run(&mut w, 0.0, &shot(GROUND, FAR, NEAR, AP, 1e6));
        run(&mut w, 0.0, &[RawCommand::shield_tune(1, 0)]);
        assert_eq!(w.shields.placed[0].volume.state, ShieldState::OverloadedCooldown);
    }

    #[test]
    fn news_comes_only_when_a_shield_looks_different() {
        let mut w = WorldSim::new();
        let count = |events: Vec<RawEvent>| events.iter().filter(|e| e.opcode == EVT_SHIELD_STATE).count();
        assert_eq!(count(run(&mut w, 0.0, &placed(1, GROUND, Vec3::ZERO, 0))), 1);
        assert_eq!(count(run(&mut w, 10.0, &[])), 0);
        let events = run(&mut w, 60.0, &[RawCommand::shield_restore(1, 0.0, 0.0, 0.0, false)]);
        assert_eq!(count(events), 33, "empty and each of the 32 steps once");
    }

    #[test]
    fn one_too_many_is_refused_aloud_and_news_of_many_comes_in_turn() {
        let mut w = WorldSim::new();
        let mut commands = vec![RawCommand::hit_frame(1, 0, [0; 3])];
        commands.extend((0..=MAX_SHIELDS as u32).map(|i| RawCommand::shield_place(i + 1, Vec3::splat(i as f32), 0)));
        let events = run(&mut w, 0.0, &commands);
        let refused: Vec<_> = events.iter().filter(|e| e.opcode == EVT_SHIELD_REFUSED).map(|e| e.tag_or_bloc).collect();
        assert_eq!((w.shields.placed.len(), refused), (MAX_SHIELDS, vec![MAX_SHIELDS as u32 + 1]));
        let mut told = events.iter().filter(|e| e.opcode == EVT_SHIELD_STATE).count();
        assert_eq!(told, MAX_NEWS);
        for _ in 0..8 {
            told += run(&mut w, 0.0, &[]).iter().filter(|e| e.opcode == EVT_SHIELD_STATE).count();
        }
        assert_eq!(told, MAX_SHIELDS);
        run(&mut w, 0.0, &[RawCommand::shields_clear()]);
        assert!(w.shields.placed.is_empty() && w.shields.helpers.is_empty());
    }

    #[test]
    fn numbers_that_are_none_change_nothing() {
        let mut w = WorldSim::new();
        run(&mut w, 0.0, &placed(1, GROUND, Vec3::ZERO, 0));
        let before = w.state_hash();
        let nan = Vec3::new(f32::NAN, 0.0, 0.0);
        let mut bad = vec![
            RawCommand::hit_frame(1, 0, [0; 3]), RawCommand::shield_place(2, nan, 0), RawCommand::shield_place(2, Vec3::ZERO, 9), RawCommand::shield_place(2, Vec3::splat(1e30), 0),
            RawCommand::shield_restore(1, f32::NAN, 0.0, 0.0, false), RawCommand::shield_power(1, f32::INFINITY), RawCommand::shield_tune(1, 300),
            RawCommand::shield_helper(5, nan, 0.5), RawCommand::blast(1, nan, 9.0, 9.0, 0), RawCommand::blast(1, Vec3::X * 9.0, 9.0, f32::NAN, 0),
        ];
        bad.extend(shot(GROUND, nan, NEAR, AP, 5.0));
        bad.extend(shot(GROUND, FAR, NEAR, 99, 5.0));
        bad.extend(shot(GROUND, FAR, NEAR, AP, f32::NAN));
        let header = StepInputHeader { abi_version: ABI_VERSION, _pad0: 0, tick: w.tick, dt_seconds: 0.05, command_count: bad.len() as u32, flags: FLAG_COMMANDS_ONLY, _reserved: 0 };
        assert_eq!(w.step_with_commands(header, &bad).nan_sanitized_count, 12);
        assert_eq!(w.state_hash(), before);

        // The strongest hit there can be breaks it and leaves only numbers behind.
        let events = run(&mut w, 0.0, &shot(GROUND, FAR, NEAR, EMP, f32::MAX));
        assert!(events.iter().filter(|e| e.opcode == EVT_SHIELD_HIT).all(|e| f32::from_bits(e.d).is_finite()));
        assert_eq!(share(&w, 1), 0.0);
    }

    /// `just sim-soak`: a thousand shields under fire are a small part of a tick.
    #[test]
    #[ignore = "run via `just sim-soak`"]
    fn soak_a_thousand_shields() {
        let mut w = WorldSim::new();
        for i in 0..1000 {
            run(&mut w, 0.0, &placed(i + 1, (i % 50 + 1, u64::from(i % 50)), Vec3::new((i / 50) as f32 * 20.0, 0.0, 0.0), i % 5));
        }
        let fire: Vec<_> = (0..200).flat_map(|i| shot((i % 50 + 1, u64::from(i % 50)), FAR, Vec3::X * 400.0, AP, 20.0)).collect();
        let mut fastest = [f64::INFINITY; 2];
        for _ in 0..200 {
            for (kind, commands) in [&[][..], &fire[..]].into_iter().enumerate() {
                let start = std::time::Instant::now();
                run(&mut w, 0.05, commands);
                fastest[kind] = fastest[kind].min(start.elapsed().as_secs_f64() * 1e6);
            }
        }
        println!("1000 shields: {:.0} us a tick at rest, {:.0} us with 200 shots", fastest[0], fastest[1]);
        assert!(fastest[1] < 2000.0, "{fastest:?} us");
    }
}
