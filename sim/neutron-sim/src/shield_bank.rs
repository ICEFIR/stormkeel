//! Every shield of the world, and the one way in for whatever hits them.
//!
//! The order within a tick is fixed: first what changed about projectors, then all shots, then time passes, then the
//! caller is told what looks different. Explosions come one by one while the game's own tick runs, each after every
//! change known by then. A batch holds its commands in that order and they are worked off one after the other.
//!
//! What decides, hits and refusals, are *facts*: there is at most one for each command, so the caller knows beforehand
//! how much room it needs, and none is ever cut. What only shows, the steps of strength, waits until there is room.
//!
//! The caller numbers shields and helpers and never gives a number out twice while the world runs, so a late command
//! cannot reach another shield. It also says which shields a shot or blast may meet; which it does meet is decided here.

use glam::Vec3;
use serde::{Deserialize, Serialize};

use crate::abi::*;
use crate::armor::DamageKind;
use crate::balance::{ShieldMakerSpec, ShieldRules, ShieldTypeSpec, ShieldsConfig};
use crate::shield_oval::{self, MOST_HALF};
use crate::shield_sheets::{self, Sheets};
use crate::shield::{ShieldFieldType, ShieldHitResult, ShieldState, ShieldVolume};
use crate::state_hash::{hashed, must};

pub const MAX_SHIELDS: usize = 4096;
pub const MAX_HELPERS: usize = 4096;
/// Strength is told in this many steps: finer than an eye sees, and rare enough to send.
pub const STRENGTH_STEPS: f32 = 32.0;
/// The step of a broken shield.
pub const STEP_BROKEN: u8 = 255;
/// Told to nobody yet.
const STEP_UNKNOWN: u8 = 254;
/// More news than this waits for the next tick.
const MAX_NEWS: usize = 512;
const MIDDLE: Vec3 = Vec3::splat(0.5);

/// One shield and where it stands. Its volume lies in the coordinates of its block; `sub_level_id` there is its space.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PlacedShield {
    pub id: u32,
    pub block: [i32; 3],
    pub aboard: bool,
    /// Which of [`ShieldsConfig`] says how large and strong it is.
    pub maker: u8,
    /// The step the caller knows.
    told: u8,
    pub volume: ShieldVolume,
    /// Instead of the smooth oval, round a dwarven ship.
    pub sheets: Option<Sheets>,
}

hashed!(PlacedShield { id, block, aboard, maker, told, volume, sheets });

/// A block that makes shields recharge faster.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ShieldHelper {
    pub id: u32,
    pub space: u32,
    pub block: [i32; 3],
    pub bonus: f32,
}

hashed!(ShieldHelper { id, space, block, bonus in 0.0..=100.0 });

/// Both lists are sorted by id.
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ShieldBank {
    pub placed: Vec<PlacedShield>,
    pub helpers: Vec<ShieldHelper>,
}

hashed!(ShieldBank { placed, helpers } if Self::fits);

/// Where a way comes into a shield.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ShieldEntry {
    /// Which shield takes the hit. `point` is seen from its block.
    pub id: u32,
    /// After which share of the way. If the way was only a part of a flight, the caller puts it on the scale of the whole.
    pub share: f32,
    pub point: Vec3,
    /// Between the way and the line straight into the body there: 0 is head on.
    pub angle_deg: f32,
    /// Which sheet of light, if it has any.
    pub sheet: u8,
}

/// How heavy a blow is for the eye, from 0 to 255. An arrow is just more than nothing and a shell of 800 mm nearly all; between them it
/// grows with each doubling, so that small ones can be told apart as well. It does not depend on the shield.
fn blow(damage: f32, bounced: bool) -> u8 {
    const LEAST: f32 = 10.0;
    const MOST: f32 = 2000.0;
    let damage = if bounced { damage / 4.0 } else { damage };
    ((damage / LEAST).ln() / (MOST / LEAST).ln() * 255.0).clamp(0.0, 255.0) as u8
}

/// Marks a hit by one of our own rounds, whose tag is no arrow of the caller's.
const BY_ROUND: u64 = 8;

/// A shot whose paths are being gathered.
#[derive(Debug, Clone)]
pub struct Shot {
    tag: u32,
    kind: DamageKind,
    damage: f32,
    limit: f32,
    /// The part of its way that the next paths are about.
    part: (f32, f32),
    /// When it enters which shield, and where; the earliest found so far.
    first: Option<(f32, ShieldEntry)>,
}

#[derive(Debug, Clone, Copy)]
struct Blast {
    tag: u32,
    reach: f32,
    damage: f32,
}

/// A batch being worked off. It gathers a shot until all its paths are known.
pub struct ShieldBatch<'a> {
    pub config: &'a ShieldsConfig,
    pub facts: &'a mut Vec<RawEvent>,
    /// Commands with numbers that were not usable.
    pub refused_numbers: u32,
    /// A shot with more paths than one batch holds. It goes on in the next one.
    pub held: Option<Shot>,
    shot: Option<Shot>,
    /// If nothing stops the shot: the shields with sheets that it comes near, where it is then, and how far it flies in a tick. The
    /// caller keeps the list from batch to batch, as a shot can be held.
    pub comes: Vec<(u32, Vec3, Vec3)>,
    blast: Option<Blast>,
    bonuses_changed: bool,
    pub ships: Ships,
}

impl<'a> ShieldBatch<'a> {
    /// `held` and `comes` are what the batch before left.
    pub fn new(config: &'a ShieldsConfig, facts: &'a mut Vec<RawEvent>, held: Option<Shot>, comes: Vec<(u32, Vec3, Vec3)>) -> Self {
        Self { config, facts, refused_numbers: 0, held: None, shot: held, comes, blast: None, bonuses_changed: false, ships: Ships::default() }
    }

    fn refuse_numbers(&mut self) {
        self.refused_numbers = self.refused_numbers.saturating_add(1);
    }
}

/// Strength as it is, unless the full strength is another one now: a detour over the share would change its last digits,
/// and with them which hit breaks the shield.
fn rescaled(strength: f32, from: f32, to: f32) -> f32 {
    if from == to { strength.clamp(0.0, to) } else { to * (strength / from).clamp(0.0, 1.0) }
}

fn spec_of(config: &ShieldsConfig, kind: ShieldFieldType) -> &ShieldTypeSpec {
    config.shield_type.iter().find(|s| s.id == kind as u8).unwrap_or(&config.shield_type[0])
}

fn type_of(v: u32) -> Option<ShieldFieldType> {
    u8::try_from(v).ok().and_then(ShieldFieldType::from_u8)
}

/// Which projectors each ship has, by ship and then by number. Worked out once for a batch, when the first way to a ship comes.
#[derive(Debug, Default)]
pub struct Ships(Option<Vec<(u64, u32)>>);

/// Where a way comes into this shield, whose middle is there for whoever sees the way.
fn way_in((PlacedShield { id, volume, sheets, .. }, middle): (&PlacedShield, Vec3), from: Vec3, to: Vec3) -> Option<ShieldEntry> {
    let there = middle.as_dvec3();
    let (start, end) = (from.as_dvec3() - there, to.as_dvec3() - there);
    let (share, outward, sheet) = match sheets {
        Some(sheets) => sheets.entry(start, end)?,
        None => shield_oval::entry(volume.half, start, end).map(|(share, outward)| (share, outward, 0))?,
    };
    let share = share as f32;
    let point = from.lerp(to, share) + (volume.local_center - middle);
    let angle_deg = outward.dot((from - to).normalize_or_zero()).clamp(0.0, 1.0).acos().to_degrees();
    Some(ShieldEntry { id: *id, share, point, angle_deg, sheet })
}

/// Whole blocks between two blocks. It is worked out in whole numbers, so it is exact wherever they are.
fn blocks_apart(a: [i32; 3], b: [i32; 3]) -> f32 {
    let way: [f32; 3] = std::array::from_fn(|i| (i64::from(b[i]) - i64::from(a[i])) as f32);
    Vec3::from_array(way).length()
}

impl ShieldBank {
    fn fits(&self) -> Result<(), String> {
        must(self.placed.len() <= MAX_SHIELDS, || format!("{} shields are more than the {MAX_SHIELDS} allowed", self.placed.len()))?;
        must(self.helpers.len() <= MAX_HELPERS, || format!("{} helpers of shields are more than the {MAX_HELPERS} allowed", self.helpers.len()))?;
        must(self.placed.is_sorted_by(|a, b| a.id < b.id), || "shields are out of order".into())?;
        must(self.helpers.is_sorted_by(|a, b| a.id < b.id), || "helpers of shields are out of order".into())
    }

    /// A shield with values of its own, with the next free number.
    pub fn add(&mut self, volume: ShieldVolume) {
        let id = self.placed.last().map_or(1, |s| s.id + 1);
        self.placed.push(PlacedShield { id, block: [0; 3], aboard: false, maker: 0, told: STEP_UNKNOWN, volume, sheets: None });
    }

    fn find(&self, id: u32) -> Option<&PlacedShield> {
        self.placed.binary_search_by_key(&id, |s| s.id).ok().map(|at| &self.placed[at])
    }

    /// Who takes what comes at a shield or at a ship, and where the middle of its oval is for whoever asks. All projectors of a ship
    /// make one oval round her, so the question names the ship, seen from the middle of that oval, and the lowest number that
    /// stands takes the hit. Whoever asks need not know which of them has a place here, is charged, or has just been broken.
    fn standing(&self, number: u32, ships: &mut Ships) -> Option<(&PlacedShield, Vec3)> {
        if let Some(shield) = self.find(number) {
            return shield.volume.stands().then_some((shield, shield.volume.local_center));
        }
        let ships = ships.0.get_or_insert_with(|| {
            let round_a_ship = self.placed.iter().filter(|s| s.aboard && u32::from(s.maker) == SHIELD_MAKER_PROJECTOR);
            let mut all: Vec<_> = round_a_ship.map(|s| (s.volume.sub_level_id, s.id)).collect();
            all.sort_unstable();
            all
        });
        let hers = ships.partition_point(|s| s.0 < u64::from(number));
        let mut hers = ships[hers..].iter().take_while(|s| s.0 == u64::from(number)).filter_map(|s| self.find(s.1));
        hers.find(|s| s.volume.stands()).map(|s| (s, MIDDLE))
    }

    fn get(&mut self, id: u32) -> Option<&mut PlacedShield> {
        let at = self.placed.binary_search_by_key(&id, |s| s.id).ok()?;
        Some(&mut self.placed[at])
    }

    /// Works off one command. Says whether it was one about shields.
    pub fn command(&mut self, cmd: &RawCommand, batch: &mut ShieldBatch) -> bool {
        if !matches!(cmd.opcode, CMD_SHOT_PATH | CMD_SHOT_PART | CMD_SHOT_HOLD) {
            self.land(batch);
        }
        if batch.bonuses_changed && matches!(cmd.opcode, CMD_SHOT | CMD_BLAST) {
            self.settle(batch);
        }
        let first = f32::from_bits(cmd.p0);
        match cmd.opcode {
            CMD_SHIELD_PLACE => self.place(cmd, batch),
            CMD_SHIELD_RESTORE => self.restore(cmd, batch),
            CMD_SHIELD_POWER if !first.is_finite() => batch.refuse_numbers(),
            CMD_SHIELD_POWER => {
                if let Some(s) = self.get(cmd.tag) {
                    s.volume.power = first.clamp(0.0, 1.0);
                }
            }
            CMD_SHIELD_TUNE => self.tune(cmd, batch),
            CMD_SHIELD_OVAL => self.shape(cmd, batch),
            CMD_SHIELD_SHEETS => self.cut(cmd, batch),
            CMD_SHIELD_REMOVE => {
                if let Ok(at) = self.placed.binary_search_by_key(&cmd.tag, |s| s.id) {
                    self.placed.remove(at);
                    batch.ships = Ships::default();
                }
            }
            CMD_SHIELDS_CLEAR => {
                *self = Self::default();
                batch.ships = Ships::default();
            }
            CMD_SHIELD_HELPER => self.report_helper(cmd, batch),
            CMD_SHOT => {
                let (kind, damage, limit) = (u8::try_from(cmd.p0).ok().and_then(DamageKind::from_u8), f32::from_bits(cmd.p1), f32::from_bits(cmd.p3));
                batch.comes.clear();
                match kind {
                    Some(kind) if damage.is_finite() && damage >= 0.0 && limit.is_finite() => {
                        batch.shot = Some(Shot { tag: cmd.tag, kind, damage: (damage * unit(cmd.p2, batch.config)).min(f32::MAX), limit, part: (0.0, 1.0), first: None });
                    }
                    _ => batch.refuse_numbers(),
                }
            }
            CMD_SHOT_PATH => self.path(cmd, batch),
            CMD_SHOT_PART => {
                let part = (first, f32::from_bits(cmd.p1));
                match &mut batch.shot {
                    _ if !(0.0 <= part.0 && part.0 < part.1 && part.1 <= 1.0) => batch.refuse_numbers(),
                    Some(shot) => shot.part = part,
                    None => {}
                }
            }
            CMD_SHOT_HOLD => batch.held = batch.shot.take(),
            CMD_BLAST => {
                let (reach, damage) = (first, f32::from_bits(cmd.p1));
                batch.blast = (reach.is_finite() && reach > 0.0 && damage.is_finite() && damage >= 0.0)
                    .then(|| Blast { tag: cmd.tag, reach, damage: (damage * unit(cmd.p2, batch.config)).min(f32::MAX) });
                if batch.blast.is_none() {
                    batch.refuse_numbers();
                }
            }
            CMD_BLAST_AT => self.blast_at(cmd, batch),
            _ => return false,
        }
        true
    }

    /// The end of a batch: the last shot lands, and helpers count.
    pub fn finish(&mut self, batch: &mut ShieldBatch) {
        self.land(batch);
        self.settle(batch);
    }

    /// A new shield is empty and has to charge: taking a projector away and setting it again repairs nothing.
    fn place(&mut self, cmd: &RawCommand, batch: &mut ShieldBatch) {
        let (id, block, aboard) = (cmd.tag, cmd.block(), cmd.p4 >> 8 & 1 != 0);
        let maker = (cmd.p4 >> 16) as u8;
        let (Some(kind), Some(size)) = (type_of(cmd.p4 & 0xFF), maker_of(maker, batch.config)) else { return batch.refuse_numbers() };
        let Err(at) = self.placed.binary_search_by_key(&id, |s| s.id) else { return };
        if self.placed.len() >= MAX_SHIELDS {
            return batch.facts.push(RawEvent { opcode: EVT_SHIELD_REFUSED, tag_or_bloc: id, primary_u64: MAX_SHIELDS as u64, a: 0, b: 0, c: 0, d: 0 });
        }
        let mut volume = new_volume(u64::from(cmd.p0), kind, size, batch.config);
        volume.integrity = 0.0;
        volume.power = 0.0;
        self.placed.insert(at, PlacedShield { id, block, aboard, maker, told: STEP_UNKNOWN, volume, sheets: None });
        batch.bonuses_changed = true;
        batch.ships = Ships::default();
    }

    /// Puts back what was saved with the block.
    fn restore(&mut self, cmd: &RawCommand, batch: &mut ShieldBatch) {
        let (full, Vec3 { x: strength, y: quiet, z: overload }) = (f32::from_bits(cmd.p1), cmd.last_pos());
        if !(full.is_finite() && full > 0.0 && strength.is_finite() && quiet.is_finite() && overload.is_finite()) {
            return batch.refuse_numbers();
        }
        let (Some(PlacedShield { volume, .. }), broken) = (self.get(cmd.tag), cmd.p0 != 0) else { return };
        volume.integrity = if broken { 0.0 } else { rescaled(strength, full, volume.max_integrity) };
        volume.quiet_timer = quiet.clamp(0.0, volume.quiet_seconds);
        volume.overload_timer = if broken { overload.clamp(0.0, volume.overload_cooldown) } else { 0.0 };
        volume.state = if broken { ShieldState::OverloadedCooldown } else { ShieldState::Active };
    }

    /// Another crystal keeps the share of strength, the wait and a break, so changing it repairs nothing.
    fn tune(&mut self, cmd: &RawCommand, batch: &mut ShieldBatch) {
        let Some(kind) = type_of(cmd.p0) else { return batch.refuse_numbers() };
        let Some(PlacedShield { volume, maker, .. }) = self.get(cmd.tag) else { return };
        let Some(size) = maker_of(*maker, batch.config) else { return batch.refuse_numbers() };
        let new = new_volume(volume.sub_level_id, kind, size, batch.config);
        *volume = ShieldVolume {
            local_center: volume.local_center,
            half: volume.half,
            integrity: rescaled(volume.integrity, volume.max_integrity, new.max_integrity),
            quiet_timer: volume.quiet_timer,
            overload_timer: volume.overload_timer,
            power: volume.power,
            bonus: volume.bonus,
            state: volume.state,
            ..new
        };
    }

    /// The oval round a whole ship. Nothing else about the shield changes.
    fn shape(&mut self, cmd: &RawCommand, batch: &mut ShieldBatch) {
        let (middle, half) = (cmd.first_pos(), cmd.last_pos());
        if !(middle.is_finite() && middle.abs().max_element() <= 2.0 * MOST_HALF && half.is_finite() && half.min_element() >= 0.5 && half.max_element() <= MOST_HALF) {
            return batch.refuse_numbers();
        }
        let Some(PlacedShield { volume, .. }) = self.get(cmd.tag) else { return };
        volume.local_center = middle;
        volume.half = half;
    }

    /// Sheets of light instead of the smooth oval, or the oval again.
    fn cut(&mut self, cmd: &RawCommand, batch: &mut ShieldBatch) {
        let size = cmd.first_pos();
        let sound = shield_sheets::is_sound(size);
        if size != Vec3::ZERO && !sound {
            return batch.refuse_numbers();
        }
        let Some(PlacedShield { sheets, .. }) = self.get(cmd.tag) else { return };
        if sheets.as_ref().map_or(Vec3::ZERO, |s| s.size) != size {
            *sheets = sound.then(|| Sheets::new(size));
        }
    }

    /// The one way a block influences shields: how much faster it makes them recharge. It can only help; nothing makes
    /// it a disadvantage. A bonus of 0 takes the report back.
    fn report_helper(&mut self, cmd: &RawCommand, batch: &mut ShieldBatch) {
        let (id, bonus) = (cmd.tag, f32::from_bits(cmd.p4));
        if !bonus.is_finite() || bonus < 0.0 {
            return batch.refuse_numbers();
        }
        let helper = ShieldHelper { id, space: cmd.p0, block: cmd.block(), bonus: bonus.min(batch.config.rules.max_bonus) };
        match self.helpers.binary_search_by_key(&id, |h| h.id) {
            Ok(at) if bonus == 0.0 => _ = self.helpers.remove(at),
            Ok(at) => self.helpers[at] = helper,
            Err(_) if bonus == 0.0 => return,
            Err(_) if self.helpers.len() >= MAX_HELPERS => {
                return batch.facts.push(RawEvent { opcode: EVT_SHIELD_REFUSED, tag_or_bloc: id, primary_u64: MAX_HELPERS as u64, a: 1, b: 0, c: 0, d: 0 });
            }
            Err(at) => self.helpers.insert(at, helper),
        }
        batch.bonuses_changed = true;
    }

    /// Adds up what helps each shield, once for all changes of a batch.
    fn settle(&mut self, batch: &mut ShieldBatch) {
        if !std::mem::take(&mut batch.bonuses_changed) {
            return;
        }
        let ShieldRules { max_bonus, ground_reach, .. } = batch.config.rules;
        for PlacedShield { block, aboard, volume, .. } in &mut self.placed {
            let near = |h: &&ShieldHelper| u64::from(h.space) == volume.sub_level_id && (*aboard || blocks_apart(*block, h.block) <= ground_reach);
            volume.bonus = self.helpers.iter().filter(near).map(|h| h.bonus).sum::<f32>().min(max_bonus);
        }
    }

    /// One more shield the shot may meet. The earliest entry wins, and of two at once the shield with the lower number.
    fn path(&mut self, cmd: &RawCommand, batch: &mut ShieldBatch) {
        let (from, to) = (cmd.first_pos(), cmd.last_pos());
        let Some(shot) = &mut batch.shot else { return };
        if !(from.is_finite() && to.is_finite()) {
            return batch.refuse_numbers();
        }
        let Some(shield) = self.standing(cmd.tag, &mut batch.ships) else { return };
        let Some(entry) = way_in(shield, from, to) else {
            if shot.part.1 == 1.0 && shot.limit >= 1.0 && shield.0.sheets.is_some() && shot.damage >= batch.config.rules.calls_sheet_from {
                batch.comes.push((cmd.tag, to - MIDDLE, (to - from) / (1.0 - shot.part.0)));
            }
            return;
        };
        let t = shot.part.0 + (shot.part.1 - shot.part.0) * entry.share;
        if t <= shot.limit && shot.first.is_none_or(|(best, other)| (t, entry.id) < (best, other.id)) {
            shot.first = Some((t, entry));
        }
    }

    // --- For our own rounds, which find out on their way what stops them ---

    /// Where this way comes into the shield or the ship with this number, if it is up. Both ends are seen from the middle of the
    /// shield's block or of the ship's oval. Who starts inside goes out freely. Of two shields at once the one with the lower number
    /// comes first.
    pub fn entry(&self, number: u32, from: Vec3, to: Vec3, ships: &mut Ships) -> Option<ShieldEntry> {
        let entry = way_in(self.standing(number, ships)?, from + MIDDLE, to + MIDDLE)?;
        Some(ShieldEntry { point: entry.point - MIDDLE, ..entry })
    }

    /// A shot that no shield has stopped in this tick is there and flies so far in each. If it is heavy, a sheet may come to it.
    pub fn comes(&mut self, number: u32, at: Vec3, way: Vec3, damage: f32, batch: &mut ShieldBatch) {
        if damage < batch.config.rules.calls_sheet_from {
            return;
        }
        let Some((&PlacedShield { id, sheets: Some(_), .. }, there)) = self.standing(number, &mut batch.ships) else { return };
        let Some(PlacedShield { sheets: Some(sheets), .. }) = self.get(id) else { return };
        sheets.call((at + MIDDLE - there).as_dvec3(), way.as_dvec3());
    }

    /// The shield takes this hit, with the damage in its own points. The hit that breaks it is swallowed whole. Call it after
    /// [`Self::finish`], when all changes and shots of the batch have been worked off; the caller learns of it as a fact with
    /// this tag. If nothing was absorbed, the shield is gone or down by now, or there was no damage, and the round flies on.
    /// The caller takes the hits in the order of the whole flight, stops at the first that absorbs, and sends none twice.
    pub fn take(&mut self, entry: &ShieldEntry, kind: DamageKind, damage: f32, tag: u32, batch: &mut ShieldBatch) -> Option<ShieldHitResult> {
        let facts = batch.facts.len();
        let hit = self.absorb(ShieldEntry { point: entry.point + MIDDLE, ..*entry }, tag, kind, damage, batch);
        batch.facts[facts..].iter_mut().for_each(|fact| fact.primary_u64 |= BY_ROUND << 32);
        hit
    }

    /// All paths of the shot are known: the first shield it enters takes it, no other pays. Only if there is none does a sheet come.
    fn land(&mut self, batch: &mut ShieldBatch) {
        let Some(Shot { tag, kind, damage, first, .. }) = batch.shot.take() else { return };
        if let Some((share, entry)) = first {
            self.absorb(ShieldEntry { share, ..entry }, tag, kind, damage, batch);
        } else {
            let mut comes = std::mem::take(&mut batch.comes);
            comes.drain(..).for_each(|(number, at, way)| self.comes(number, at, way, damage, batch));
            batch.comes = comes; // with its room
        }
    }

    /// An explosion hits every shield in reach that it is outside of. Its force falls to nothing at the end of its reach.
    fn blast_at(&mut self, cmd: &RawCommand, batch: &mut ShieldBatch) {
        let (Some(Blast { tag, reach, damage }), middle) = (batch.blast, cmd.first_pos()) else { return };
        if !middle.is_finite() {
            return batch.refuse_numbers();
        }
        let Some((&PlacedShield { id, ref volume, ref sheets, .. }, there)) = self.standing(cmd.tag, &mut batch.ships) else { return };
        let from = (middle - there).as_dvec3();
        let away = sheets.as_ref().map_or_else(|| shield_oval::away(volume.half, from).map(|(gap, point)| (gap, point, 0)), |s| s.away(from));
        let Some((gap, point, sheet)) = away else { return };
        let (gap, point) = (gap as f32, volume.local_center + point);
        if gap < reach {
            self.absorb(ShieldEntry { id, share: 0.0, point, angle_deg: 0.0, sheet }, tag, DamageKind::ExplosiveHe, damage * (1.0 - gap / reach), batch);
        }
    }

    /// `at` is seen from the corner of the shield's block.
    fn absorb(&mut self, at: ShieldEntry, tag: u32, kind: DamageKind, damage: f32, batch: &mut ShieldBatch) -> Option<ShieldHitResult> {
        let ShieldEntry { id, share, point, angle_deg, sheet } = at;
        let PlacedShield { volume, .. } = self.get(id)?;
        let hit = volume.absorb_typed_hit(spec_of(batch.config, volume.field_type), kind, angle_deg.min(89.0), damage);
        if hit.sanitized {
            batch.refuse_numbers();
        }
        if hit.absorbed {
            let flags = u64::from(hit.deflected) | u64::from(hit.reflected) << 1 | u64::from(hit.overloaded) << 2 | u64::from(sheet) << 8 | u64::from(blow(damage, hit.deflected)) << 16;
            let [a, b, c] = point.to_array().map(f32::to_bits);
            batch.facts.push(RawEvent { opcode: EVT_SHIELD_HIT, tag_or_bloc: tag, primary_u64: flags << 32 | u64::from(id), a, b, c, d: share.to_bits() });
        }
        Some(hit)
    }

    /// Lets time pass. A full shield with power costs a glance.
    pub fn step(&mut self, dt: f32) {
        for shield in &mut self.placed {
            shield.volume.step(dt);
            shield.sheets.iter_mut().for_each(Sheets::step);
        }
    }

    /// Tells which shields look different from what was told last, as many as there is room for. The rest keep waiting.
    pub fn tell(&mut self, room: usize, events: &mut Vec<RawEvent>) {
        let before = events.len();
        let room = room.min(MAX_NEWS);
        let sheets = self.placed.iter_mut().filter_map(|s| Some((s.id, s.sheets.as_mut()?)));
        let pushes = sheets.flat_map(|(id, sheets)| sheets.pushes.iter_mut().map(move |push| (id, push)));
        for (id, push) in pushes.filter(|(_, push)| push.is_news()).take(room) {
            (push.told, push.told_hurries) = (push.goal, push.hurries());
            let ([a, b], [c, d]) = (push.goal.map(f32::to_bits), push.now.map(f32::to_bits));
            events.push(RawEvent { opcode: EVT_SHIELD_SHEET, tag_or_bloc: id, primary_u64: u64::from(push.sheet) | u64::from(push.hurries()) << 8, a, b, c, d });
        }
        let room = room.saturating_sub(events.len() - before);
        for s in self.placed.iter_mut().filter(|s| s.told != step_of(&s.volume)).take(room) {
            s.told = step_of(&s.volume);
            events.push(RawEvent { opcode: EVT_SHIELD_STATE, tag_or_bloc: s.id, primary_u64: u64::from(s.told), a: 0, b: 0, c: 0, d: 0 });
        }
    }

    pub fn mirror_bytes(&self) -> usize {
        MIRROR_HEADER + self.placed.len() * MIRROR_ENTRY
    }

    /// Writes the exact state of all shields. `out` has room for [`Self::mirror_bytes`].
    pub fn mirror(&self, out: &mut [u8]) {
        out[..4].copy_from_slice(&(self.placed.len() as u32).to_le_bytes());
        for (s, out) in self.placed.iter().zip(out[MIRROR_HEADER..].as_chunks_mut::<MIRROR_ENTRY>().0) {
            s.mirror(out);
        }
    }

    /// The same for the shields these facts are about. Only right if no shield came or went since the last full mirror.
    pub fn mirror_hits(&self, facts: &[RawEvent], out: &mut [u8]) {
        let entries = out[MIRROR_HEADER..].as_chunks_mut::<MIRROR_ENTRY>().0;
        for fact in facts.iter().filter(|f| f.opcode == EVT_SHIELD_HIT) {
            if let Ok(at) = self.placed.binary_search_by_key(&(fact.primary_u64 as u32), |s| s.id) {
                self.placed[at].mirror(&mut entries[at]);
            }
        }
    }
}

fn unit(unit: u32, config: &ShieldsConfig) -> f32 {
    if unit == IN_HALF_HEARTS { config.minecraft.per_half_heart } else { 1.0 }
}

fn maker_of(maker: u8, config: &ShieldsConfig) -> Option<&ShieldMakerSpec> {
    match u32::from(maker) {
        SHIELD_MAKER_PROJECTOR => Some(&config.projector),
        SHIELD_MAKER_FIORWING => Some(&config.fiorwing),
        _ => None,
    }
}

fn new_volume(space: u64, kind: ShieldFieldType, size: &ShieldMakerSpec, config: &ShieldsConfig) -> ShieldVolume {
    ShieldVolume::new_typed(space, MIDDLE, size.radius, size.strength, size.recharge_per_sec, spec_of(config, kind), &config.rules)
}

/// Full and empty are steps of their own: a shield with a last bit of strength never looks empty.
fn step_of(volume: &ShieldVolume) -> u8 {
    match volume.state {
        ShieldState::Active => (volume.integrity_fraction() * STRENGTH_STEPS).ceil() as u8,
        _ => STEP_BROKEN,
    }
}

impl PlacedShield {
    fn mirror(&self, out: &mut [u8; MIRROR_ENTRY]) {
        let v = &self.volume;
        let broken = u32::from(v.state != ShieldState::Active);
        let words = [self.id, v.integrity.to_bits(), v.max_integrity.to_bits(), v.quiet_timer.to_bits(), v.overload_timer.to_bits(), broken];
        for (out, word) in out.as_chunks_mut::<4>().0.iter_mut().zip(words) {
            *out = word.to_le_bytes();
        }
    }
}

#[cfg(test)]
#[path = "shield_bank_tests.rs"]
mod tests;
