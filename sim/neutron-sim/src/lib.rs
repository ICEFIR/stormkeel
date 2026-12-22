//! Stormkeel deterministic Rust SIMD simulation core.
//!
//! Server authority runs on `CpuSimdBackend` (D-003); optional `wgpu` compute accelerators
//! implement `SimBackend` without altering server authority.

pub mod abi;
pub mod arena;
pub mod armor;
pub mod audio;
pub mod balance;
pub mod cannon;
pub mod carrier;
pub mod economy;
pub mod fire_control;
pub mod fleet;
pub mod fluid;
pub mod handles;
pub mod lag_comp;
pub mod missile;
mod number_scan;
pub mod politics;
pub mod shield;
pub mod ship_csp;
pub mod ship_graph;
pub mod ship_router;
pub mod torpedo;
pub mod voxel;
pub mod world_graph;

use std::time::Instant;

use glam::Vec3;

use crate::abi::{
    RawCommand, RawEvent, StepInputHeader, StepOutputHeader, ABI_VERSION, CMD_DRYDOCK_REPAIR_STEP,
    CMD_EMIT_AUDIO_CUE, CMD_EVAL_AA_ENGAGEMENT, CMD_EVAL_ARMOR_IMPACT, CMD_EVAL_SALVAGE,
    CMD_EVAL_SHELL_FUSE, CMD_EVAL_TORPEDO_INTERCEPT, CMD_EVAL_TYPED_SHIELD_HIT,
    CMD_LAG_COMP_RAYCAST, CMD_LAUNCH_STRIKE_WING, CMD_MARKET_TRADE, CMD_PLAYER_BUBBLE_POS,
    CMD_RECORD_SHIP_POSE, CMD_REGISTER_CANONICAL_SHIP, CMD_SET_EFFECT_ORIGIN,
    CMD_SHIP_LOCALIZED_HIT, CMD_SHIP_TOGGLE_VALVE, CMD_SOLVE_FIRE_CONTROL, CMD_STEP_MACRO_HOURS,
    EVT_AA_ENGAGEMENT_RESULT,
    EVT_ARMOR_IMPACT_RESULT, EVT_DEHYDRATE_FLEET_ACTOR, EVT_DRYDOCK_PROGRESS,
    EVT_FIRE_CONTROL_SOLUTION, EVT_HYDRATE_FLEET_ACTOR, EVT_LAG_COMP_HIT_RESULT,
    EVT_MARKET_TRADE_RESULT, EVT_SALVAGE_RESULT, EVT_SHELL_FUSE_RESULT, EVT_SHIELD_HIT_RESULT,
    EVT_SHIP_DAMAGE_REPORT, EVT_STRIKE_WING_STATUS, EVT_TORPEDO_STATUS, EVT_VFX_EMIT,
    FLAG_COMMANDS_ONLY, MAX_SHIPS, MAX_TRADE_QTY, STATUS_OK,
};
use crate::armor::{
    evaluate_armor_impact, ArmorImpactInput, ArmorOutcomeKind, ArmorPlateState, DamageKind,
    PlateThickness,
};
use crate::audio::{
    shield_strain_pitch, unpack_audio_params, AudioCoalescer, AudioCue, AudioPriority, SoundId,
};
use crate::balance::BalanceConfig;
use crate::carrier::{
    evaluate_aa_engagement, AaEngagementInput, AaWeaponKind, SquadronPhase, SquadronUpdate,
    StrikeCraftKind, StrikeSquadronBank,
};
use crate::economy::{evaluate_salvage_credits, Commodity};
use crate::fire_control::{evaluate_shell_fuse, solve_ballistic_intercept};
use crate::fluid::FluidVessel;
use crate::lag_comp::PoseHistoryRing;
use crate::missile::MissileBank;
use crate::politics::EmpireId;
use crate::shield::ShieldVolume;
use crate::ship_graph::{ShipSubsystemGraph, VfxEmission, VfxKind};
use crate::torpedo::{evaluate_torpedo_intercept, TorpedoStatus};
use crate::world_graph::{BubbleEvent, BubbleEventKind, MacroWorldSim};

/// Sub-level and local point that a command's sounds and particles are placed relative to.
#[derive(Clone, Copy, Default)]
struct EffectFrame {
    sub_level_id: u64,
    pos: [f32; 3],
}

impl EffectFrame {
    /// A mounted ship emits in its own sub-level. Without one there is no pose, so the batch's origin applies.
    fn of(ship: Option<&ShipSubsystemGraph>, origin: Self) -> Self {
        match ship {
            Some(ship) if ship.sub_level_id != 0 => Self {
                sub_level_id: ship.sub_level_id,
                pos: [0.0; 3],
            },
            _ => origin,
        }
    }

    fn at(&self, offset: [f32; 3]) -> [f32; 3] {
        std::array::from_fn(|i| self.pos[i] + offset[i])
    }
}

pub trait SimBackend {
    fn name(&self) -> &'static str;
    fn step_world(&mut self, world: &mut WorldSim, dt: f32) -> StepOutputHeader;
}

#[derive(Default, Debug)]
pub struct CpuSimdBackend;

#[derive(Debug)]
pub struct WorldSim {
    pub tick: u64,
    pub missiles: MissileBank,
    pub shields: Vec<ShieldVolume>,
    pub fluid_vessels: Vec<FluidVessel>,
    pub ships: Vec<ShipSubsystemGraph>,
    pub squadrons: StrikeSquadronBank,
    pub pose_history: PoseHistoryRing,
    pub macro_world: MacroWorldSim,
    pub balance: BalanceConfig,
    /// Pre-allocated scratch buffers reused across ticks for zero per-tick JNI heap churn.
    bubble_positions_scratch: Vec<Vec3>,
    bubble_events_scratch: Vec<BubbleEvent>,
    vfx_scratch: Vec<VfxEmission>,
    squadron_updates_scratch: Vec<SquadronUpdate>,
    audio_coalescer: AudioCoalescer,
    events_scratch: Vec<RawEvent>,
}

impl Default for WorldSim {
    fn default() -> Self {
        Self::new()
    }
}

impl WorldSim {
    pub fn new() -> Self {
        Self::with_seed(2026_1218)
    }

    pub fn with_seed(seed: u64) -> Self {
        let cfg = BalanceConfig::embedded_default()
            .expect("compile-time embedded balance configs must be valid");
        Self {
            tick: 0,
            missiles: MissileBank::with_capacity(256),
            shields: Vec::new(),
            fluid_vessels: Vec::new(),
            ships: Vec::with_capacity(16),
            squadrons: StrikeSquadronBank::new(),
            pose_history: PoseHistoryRing::new(),
            macro_world: MacroWorldSim::canonical(&cfg, seed),
            balance: cfg,
            bubble_positions_scratch: Vec::with_capacity(64),
            bubble_events_scratch: Vec::with_capacity(64),
            vfx_scratch: Vec::with_capacity(128),
            squadron_updates_scratch: Vec::with_capacity(32),
            audio_coalescer: AudioCoalescer::new(),
            events_scratch: Vec::with_capacity(128),
        }
    }

    /// Replace macro world state atomically on `SavedData` import and clear transient ship/scratch state.
    pub fn replace_macro_world(&mut self, restored: MacroWorldSim) {
        self.macro_world = restored;
        self.ships.clear();
        self.squadrons = StrikeSquadronBank::new();
        self.pose_history.clear();
        self.bubble_positions_scratch.clear();
        self.bubble_events_scratch.clear();
        self.vfx_scratch.clear();
        self.squadron_updates_scratch.clear();
        self.audio_coalescer.clear();
        self.events_scratch.clear();
    }

    /// Deterministic FNV-1a state hash for soak & cross-run reproducibility verification (D-008).
    pub fn state_hash(&self) -> u64 {
        let mut h: u64 = 0xcbf29ce484222325;
        let mix = |h: &mut u64, v: u64| {
            *h ^= v;
            *h = h.wrapping_mul(0x100000001b3);
        };
        mix(&mut h, self.tick);
        mix(&mut h, self.macro_world.state_hash());
        mix(&mut h, self.missiles.active_count() as u64);
        for (i, &active) in self.missiles.active.iter().enumerate() {
            if active {
                let p = self.missiles.pos[i];
                mix(&mut h, p.x.to_bits() as u64);
                mix(&mut h, p.y.to_bits() as u64);
                mix(&mut h, p.z.to_bits() as u64);
            }
        }
        for s in &self.shields {
            mix(&mut h, s.integrity.to_bits() as u64);
            mix(&mut h, s.state as u64);
        }
        for f in &self.fluid_vessels {
            mix(&mut h, f.temperature_k.to_bits() as u64);
            mix(&mut h, f.pressure_kpa.to_bits() as u64);
        }
        for ship in &self.ships {
            mix(&mut h, ship.state_hash());
        }
        mix(&mut h, self.squadrons.active_count as u64);
        for (i, &active) in self.squadrons.active.iter().enumerate() {
            if active {
                let p = self.squadrons.pos[i];
                mix(&mut h, p.x.to_bits() as u64);
                mix(&mut h, p.y.to_bits() as u64);
                mix(&mut h, p.z.to_bits() as u64);
                mix(&mut h, self.squadrons.craft_alive[i] as u64);
            }
        }
        h
    }

    pub fn step_with_header(&mut self, input: StepInputHeader) -> StepOutputHeader {
        let mut backend = CpuSimdBackend;
        self.tick = input.tick;
        let dt = if input.dt_seconds.is_finite() {
            input.dt_seconds.clamp(0.001, 0.1)
        } else {
            0.05
        };
        backend.step_world(self, dt)
    }

    /// Step physics + batched macro/economy/bubble commands in one zero-copy tick.
    /// Emitted `RawEvent` records are written into `self.events_scratch` and exposed via `last_events()`.
    pub fn step_with_commands(
        &mut self,
        input: StepInputHeader,
        commands: &[RawCommand],
    ) -> StepOutputHeader {
        self.events_scratch.clear();
        self.bubble_positions_scratch.clear();
        self.audio_coalescer.clear();

        let mut nan_sanitized_cmds = 0u32;
        let mut bubble_hydrate_r = 256.0_f32;
        let mut bubble_dehydrate_r = 384.0_f32;
        let mut effect_origin = EffectFrame::default();

        for cmd in commands {
            match cmd.opcode {
                CMD_STEP_MACRO_HOURS => {
                    let hours = cmd.p0.min(24);
                    for _ in 0..hours {
                        self.macro_world.step_macro_hour();
                    }
                }
                CMD_PLAYER_BUBBLE_POS => {
                    let x = f32::from_bits(cmd.p0);
                    let y = f32::from_bits(cmd.p1);
                    let z = f32::from_bits(cmd.p2);
                    let hr = f32::from_bits(cmd.p3);
                    let dr = f32::from_bits(cmd.p4);
                    if x.is_finite() && y.is_finite() && z.is_finite() {
                        self.bubble_positions_scratch.push(Vec3::new(x, y, z));
                        if hr.is_finite() {
                            if hr >= 32.0 {
                                bubble_hydrate_r = hr;
                            }
                        } else {
                            nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                        }
                        if dr.is_finite() {
                            if dr > bubble_hydrate_r {
                                bubble_dehydrate_r = dr;
                            }
                        } else {
                            nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                        }
                    } else {
                        nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                    }
                }
                CMD_MARKET_TRADE => {
                    let city_idx = cmd.p0 as usize;
                    let comm_idx = cmd.p1 as usize;
                    let qty = cmd.p2;
                    let standing = cmd.p3 as i32;
                    let is_sell = cmd.p4 != 0;

                    if city_idx < self.macro_world.cities.len()
                        && comm_idx < Commodity::COUNT
                        && qty > 0
                        && qty <= MAX_TRADE_QTY
                    {
                        let comm = Commodity::ALL[comm_idx];
                        let market = &mut self.macro_world.cities[city_idx].market;
                        let (accepted, total_credits) = if is_sell {
                            (1u32, market.sell_to_station(comm, qty, standing))
                        } else {
                            match market.buy_from_station(comm, qty, standing) {
                                Some(cost) => (1u32, cost),
                                None => (0u32, 0u64),
                            }
                        };
                        let remaining = market.stock[comm_idx];
                        self.events_scratch.push(RawEvent {
                            opcode: EVT_MARKET_TRADE_RESULT,
                            tag_or_bloc: cmd.tag,
                            primary_u64: total_credits,
                            a: accepted,
                            b: remaining,
                            c: u32::from(is_sell),
                            d: 0,
                        });
                    } else {
                        self.events_scratch.push(RawEvent {
                            opcode: EVT_MARKET_TRADE_RESULT,
                            tag_or_bloc: cmd.tag,
                            primary_u64: 0,
                            a: 0,
                            b: 0,
                            c: u32::from(is_sell),
                            d: 0,
                        });
                    }
                }
                CMD_EVAL_SALVAGE => {
                    let base_val = (cmd.p0 as u64) | ((cmd.p1 as u64) << 32);
                    let hull_frac = f32::from_bits(cmd.p2);
                    let emp_disabled = cmd.p3 != 0;
                    if !hull_frac.is_finite() {
                        nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                    }
                    let payout = evaluate_salvage_credits(base_val, hull_frac, emp_disabled);
                    self.events_scratch.push(RawEvent {
                        opcode: EVT_SALVAGE_RESULT,
                        tag_or_bloc: cmd.tag,
                        primary_u64: payout,
                        a: u32::from(emp_disabled),
                        b: 0,
                        c: 0,
                        d: 0,
                    });
                }
                CMD_REGISTER_CANONICAL_SHIP => {
                    if self.ships.len() < MAX_SHIPS {
                        let sub_level_id = (cmd.p0 as u64) | ((cmd.p1 as u64) << 32);
                        let style = match cmd.p2 {
                            0 => EmpireId::Solaric,
                            1 => EmpireId::Koldrun,
                            2 => EmpireId::Ilora,
                            _ => EmpireId::Independent,
                        };
                        self.ships
                            .push(ShipSubsystemGraph::canonical_cruiser(sub_level_id, style));
                    }
                }
                CMD_SHIP_LOCALIZED_HIT => {
                    let ship_idx = cmd.p0 as usize;
                    let x = f32::from_bits(cmd.p1);
                    let y = f32::from_bits(cmd.p2);
                    let z = f32::from_bits(cmd.p3);
                    let radius = f32::from_bits(cmd.p4);
                    let damage = f32::from_bits(cmd.p5);
                    if !(x.is_finite()
                        && y.is_finite()
                        && z.is_finite()
                        && radius.is_finite()
                        && damage.is_finite())
                    {
                        nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                    } else if radius > 0.0 && damage >= 0.0 {
                        if let Some(ship) = self.ships.get_mut(ship_idx) {
                            self.vfx_scratch.clear();
                            let rep = ship.apply_localized_hit(
                                Vec3::new(x, y, z),
                                radius,
                                damage,
                                0.0,
                                &mut self.vfx_scratch,
                            );
                            let sub_id = ship.sub_level_id;
                            let frame = EffectFrame::of(Some(ship), effect_origin);
                            self.events_scratch.push(RawEvent {
                                opcode: EVT_SHIP_DAMAGE_REPORT,
                                tag_or_bloc: cmd.tag,
                                primary_u64: sub_id,
                                a: ((rep.nodes_destroyed.min(0xFFFF)) << 16)
                                    | rep.edges_severed.min(0xFFFF),
                                b: ((rep.turrets_disconnected.min(0xFFFF)) << 16)
                                    | rep.shields_offline.min(0xFFFF),
                                c: ((rep.active_leaks.min(0xFFFF)) << 16)
                                    | rep.ammo_rails_broken.min(0xFFFF),
                                d: u32::from(rep.became_derelict),
                            });
                            for v in &self.vfx_scratch {
                                let pos = frame.at(v.local_pos);
                                self.events_scratch.push(RawEvent {
                                    opcode: EVT_VFX_EMIT,
                                    tag_or_bloc: ((v.empire_style as u32) << 8) | (v.kind as u32),
                                    primary_u64: frame.sub_level_id,
                                    a: pos[0].to_bits(),
                                    b: pos[1].to_bits(),
                                    c: pos[2].to_bits(),
                                    d: v.intensity.to_bits(),
                                });
                                let audio_mapping = match v.kind {
                                    VfxKind::SteamVent => {
                                        Some((SoundId::SteamLeakLoop, AudioPriority::P2ShipLoop))
                                    }
                                    VfxKind::HoneyLeak => {
                                        Some((SoundId::HoneyLeakLoop, AudioPriority::P2ShipLoop))
                                    }
                                    VfxKind::BarrelThermalGlow => Some((
                                        SoundId::BarrelOverheatTick,
                                        AudioPriority::P2ShipLoop,
                                    )),
                                    VfxKind::EmpSpark => {
                                        Some((SoundId::EmpArcCrackle, AudioPriority::P1Combat))
                                    }
                                    _ => None,
                                };
                                if let Some((sound_id, priority)) = audio_mapping {
                                    if self.audio_coalescer.push(AudioCue {
                                        sound_id,
                                        priority,
                                        empire_style: v.empire_style,
                                        sub_level_id: frame.sub_level_id,
                                        local_pos: pos,
                                        gain: v.intensity.clamp(0.4, 1.0),
                                        pitch: 1.0,
                                        muffle: 0.0,
                                        delay_ticks: 0,
                                    }) {
                                        nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                                    }
                                }
                            }
                            if rep.became_derelict
                                && self.audio_coalescer.push(AudioCue {
                                    sound_id: SoundId::HullDerelictGroan,
                                    priority: AudioPriority::P0Critical,
                                    empire_style: ship.empire_style,
                                    sub_level_id: frame.sub_level_id,
                                    local_pos: frame.pos,
                                    gain: 1.25,
                                    pitch: 0.92,
                                    muffle: 0.0,
                                    delay_ticks: 0,
                                })
                            {
                                nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                            }
                        }
                    }
                }
                CMD_SHIP_TOGGLE_VALVE => {
                    let ship_idx = cmd.p0 as usize;
                    let node_idx = cmd.p1 as usize;
                    let closed = cmd.p2 != 0;
                    if let Some(ship) = self.ships.get_mut(ship_idx) {
                        if ship.set_isolation_valve(node_idx, closed) {
                            let frame = EffectFrame::of(Some(ship), effect_origin);
                            let pos = frame.at(ship.node_pos(node_idx).unwrap_or([0.0, 0.0, 0.0]));
                            if self.audio_coalescer.push(AudioCue {
                                sound_id: SoundId::ValveCrank,
                                priority: AudioPriority::P0Critical,
                                empire_style: ship.empire_style,
                                sub_level_id: frame.sub_level_id,
                                local_pos: pos,
                                gain: 1.0,
                                pitch: if closed { 0.95 } else { 1.08 },
                                muffle: 0.0,
                                delay_ticks: 0,
                            }) {
                                nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                            }
                        }
                    }
                }
                CMD_DRYDOCK_REPAIR_STEP => {
                    let ship_idx = cmd.p0 as usize;
                    let max_ops = cmd.p1;
                    if let Some(ship) = self.ships.get_mut(ship_idx) {
                        self.vfx_scratch.clear();
                        let res = ship.step_blueprint_drydock_repair(max_ops, &mut self.vfx_scratch);
                        let sub_id = ship.sub_level_id;
                        let frame = EffectFrame::of(Some(ship), effect_origin);
                        let style = ship.empire_style;
                        self.events_scratch.push(RawEvent {
                            opcode: EVT_DRYDOCK_PROGRESS,
                            tag_or_bloc: cmd.tag,
                            primary_u64: sub_id,
                            a: res.nodes_repaired,
                            b: res.edges_repaired,
                            c: res.progress_fraction.to_bits(),
                            d: u32::from(res.completed),
                        });
                        for v in &self.vfx_scratch {
                            let pos = frame.at(v.local_pos);
                            self.events_scratch.push(RawEvent {
                                opcode: EVT_VFX_EMIT,
                                tag_or_bloc: ((v.empire_style as u32) << 8) | (v.kind as u32),
                                primary_u64: frame.sub_level_id,
                                a: pos[0].to_bits(),
                                b: pos[1].to_bits(),
                                c: pos[2].to_bits(),
                                d: v.intensity.to_bits(),
                            });
                        }
                        if res.nodes_repaired > 0 || res.edges_repaired > 0 {
                            let repair_pos = self
                                .vfx_scratch
                                .first()
                                .map(|v| v.local_pos)
                                .unwrap_or([0.0, 0.0, 0.0]);
                            if self.audio_coalescer.push(AudioCue {
                                sound_id: SoundId::drydock_for_empire(style),
                                priority: AudioPriority::P2ShipLoop,
                                empire_style: style,
                                sub_level_id: frame.sub_level_id,
                                local_pos: frame.at(repair_pos),
                                gain: 0.9,
                                pitch: 1.0,
                                muffle: 0.0,
                                delay_ticks: 0,
                            }) {
                                nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                            }
                        }
                        if res.completed
                            && self.audio_coalescer.push(AudioCue {
                                sound_id: SoundId::DrydockCompleteHorn,
                                priority: AudioPriority::P0Critical,
                                empire_style: style,
                                sub_level_id: frame.sub_level_id,
                                local_pos: frame.at([0.0, 2.0, 0.0]),
                                gain: 1.35,
                                pitch: 1.0,
                                muffle: 0.0,
                                delay_ticks: 0,
                            })
                        {
                            nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                        }
                    }
                }
                CMD_SET_EFFECT_ORIGIN => {
                    let pos = [cmd.p2, cmd.p3, cmd.p4].map(f32::from_bits);
                    if pos.iter().all(|v| v.is_finite()) {
                        effect_origin = EffectFrame {
                            sub_level_id: (cmd.p0 as u64) | ((cmd.p1 as u64) << 32),
                            pos,
                        };
                    } else {
                        nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                    }
                }
                CMD_EMIT_AUDIO_CUE => {
                    let sound_raw = (cmd.tag & 0xFF) as u8;
                    let empire_raw = ((cmd.tag >> 8) & 0xFF) as u8;
                    let prio_raw = ((cmd.tag >> 16) & 0xFF) as u8;
                    if let Some(sound_id) = SoundId::from_u8(sound_raw) {
                        let empire_style = match empire_raw {
                            0 => EmpireId::Solaric,
                            1 => EmpireId::Koldrun,
                            2 => EmpireId::Ilora,
                            _ => EmpireId::Independent,
                        };
                        let priority = AudioPriority::from_u8(prio_raw);
                        let sub_level_id = (cmd.p0 as u64) | ((cmd.p1 as u64) << 32);
                        let x = f32::from_bits(cmd.p2);
                        let y = f32::from_bits(cmd.p3);
                        let z = f32::from_bits(cmd.p4);
                        let (gain, pitch, muffle, delay_ticks) = unpack_audio_params(cmd.p5);
                        if self.audio_coalescer.push(AudioCue {
                            sound_id,
                            priority,
                            empire_style,
                            sub_level_id,
                            local_pos: [x, y, z],
                            gain,
                            pitch,
                            muffle,
                            delay_ticks,
                        }) {
                            nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                        } else if sound_id == SoundId::LeviathanCannon && gain > 0.0 {
                            // Pair audible close Leviathan cannon blasts with a delayed distant thunder tail.
                            if self.audio_coalescer.push(AudioCue {
                                sound_id: SoundId::LeviathanDistant,
                                priority: AudioPriority::P3DistantAmbient,
                                empire_style,
                                sub_level_id,
                                local_pos: [x, y, z],
                                gain: (gain * 0.72).clamp(0.1, 1.5),
                                pitch: (pitch * 0.94).clamp(0.5, 2.0),
                                muffle: 0.65,
                                delay_ticks: delay_ticks.saturating_add(8),
                            }) {
                                nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                            }
                        }
                    }
                }
                CMD_EVAL_ARMOR_IMPACT => {
                    let material_id = (cmd.p0 & 0xFF) as u8;
                    let dmg_kind_raw = ((cmd.p0 >> 8) & 0xFF) as u8;
                    let empire_raw = ((cmd.p0 >> 16) & 0x0F) as u8;
                    let thickness =
                        PlateThickness::from_u8(((cmd.p0 >> 20) & 0x03) as u8).unwrap_or(PlateThickness::Full);
                    let durability = ((cmd.p0 >> 22) & 0x0F) as u8;
                    let reactive_armed = ((cmd.p0 >> 26) & 1) != 0;
                    let spall_liner = ((cmd.p0 >> 27) & 1) != 0;
                    let is_tandem = ((cmd.p0 >> 28) & 1) != 0;

                    let impact_deg = f32::from_bits(cmd.p1);
                    let caliber_mm = f32::from_bits(cmd.p2);
                    let penetration = f32::from_bits(cmd.p3);
                    let raw_damage = f32::from_bits(cmd.p4);
                    let ship_idx = cmd.p5;

                    if !(impact_deg.is_finite()
                        && caliber_mm.is_finite()
                        && penetration.is_finite()
                        && raw_damage.is_finite())
                        || impact_deg < 0.0
                        || impact_deg > 89.0
                        || caliber_mm < 0.0
                        || penetration < 0.0
                        || raw_damage < 0.0
                    {
                        nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                    } else if let (Some(mat), Some(damage_kind)) = (
                        self.balance.find_material_by_id(material_id),
                        DamageKind::from_u8(dmg_kind_raw),
                    ) {
                        let fallback_style = match empire_raw {
                            0 => EmpireId::Solaric,
                            1 => EmpireId::Koldrun,
                            2 => EmpireId::Ilora,
                            _ => EmpireId::Independent,
                        };
                        let ship = self.ships.get(ship_idx as usize);
                        let style = ship.map_or(fallback_style, |s| s.empire_style);
                        let frame = EffectFrame::of(ship, effect_origin);

                        let rad = impact_deg.to_radians();
                        let incoming_dir = Vec3::new(-rad.cos(), -rad.sin(), 0.0);
                        let res = evaluate_armor_impact(
                            mat,
                            ArmorImpactInput {
                                incoming_dir,
                                surface_normal: Vec3::X,
                                damage_kind,
                                caliber_mm,
                                penetration,
                                raw_damage,
                                plate: ArmorPlateState {
                                    thickness,
                                    durability,
                                    reactive_armed,
                                    spall_liner,
                                },
                                is_tandem,
                            },
                        );
                        if res.sanitized {
                            nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                        }
                        self.events_scratch.push(RawEvent {
                            opcode: EVT_ARMOR_IMPACT_RESULT,
                            tag_or_bloc: cmd.tag,
                            primary_u64: (u64::from(res.era_triggered) << 48)
                                | ((res.durability_loss as u64) << 40)
                                | ((res.outcome as u64) << 32)
                                | (material_id as u64),
                            a: res.hull_damage.to_bits(),
                            b: res.penetrating_damage.to_bits(),
                            c: res.spall_damage.to_bits(),
                            d: res.effective_thickness_mm.to_bits(),
                        });
                        if res.era_triggered {
                            self.events_scratch.push(RawEvent {
                                opcode: EVT_VFX_EMIT,
                                tag_or_bloc: ((style as u32) << 8)
                                    | (VfxKind::EraCounterBlast as u32),
                                primary_u64: frame.sub_level_id,
                                a: frame.pos[0].to_bits(),
                                b: frame.pos[1].to_bits(),
                                c: frame.pos[2].to_bits(),
                                d: 1.0_f32.to_bits(),
                            });
                            if self.audio_coalescer.push(AudioCue {
                                sound_id: SoundId::EraDetonate,
                                priority: AudioPriority::P1Combat,
                                empire_style: style,
                                sub_level_id: frame.sub_level_id,
                                local_pos: frame.pos,
                                gain: 1.10,
                                pitch: 1.0,
                                muffle: 0.0,
                                delay_ticks: 0,
                            }) {
                                nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                            }
                        }
                        if res.outcome == ArmorOutcomeKind::Ricochet {
                            self.events_scratch.push(RawEvent {
                                opcode: EVT_VFX_EMIT,
                                tag_or_bloc: ((style as u32) << 8)
                                    | (VfxKind::RicochetSparks as u32),
                                primary_u64: frame.sub_level_id,
                                a: frame.pos[0].to_bits(),
                                b: frame.pos[1].to_bits(),
                                c: frame.pos[2].to_bits(),
                                d: 1.0_f32.to_bits(),
                            });
                            if self.audio_coalescer.push(AudioCue {
                                sound_id: SoundId::ArmorRicochet,
                                priority: AudioPriority::P1Combat,
                                empire_style: style,
                                sub_level_id: frame.sub_level_id,
                                local_pos: frame.pos,
                                gain: 1.05,
                                pitch: (0.95 + (impact_deg / 90.0) * 0.25).clamp(0.5, 2.0),
                                muffle: 0.0,
                                delay_ticks: 0,
                            }) {
                                nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                            }
                        } else if res.outcome == ArmorOutcomeKind::Reflected {
                            self.events_scratch.push(RawEvent {
                                opcode: EVT_VFX_EMIT,
                                tag_or_bloc: ((style as u32) << 8)
                                    | (VfxKind::RicochetSparks as u32),
                                primary_u64: frame.sub_level_id,
                                a: frame.pos[0].to_bits(),
                                b: frame.pos[1].to_bits(),
                                c: frame.pos[2].to_bits(),
                                d: 0.9_f32.to_bits(),
                            });
                        }
                    }
                }
                CMD_EVAL_TYPED_SHIELD_HIT => {
                    let shield_type_id = (cmd.p0 & 0xFF) as u8;
                    let dmg_kind_raw = ((cmd.p0 >> 8) & 0xFF) as u8;
                    let empire_raw = ((cmd.p0 >> 16) & 0xFF) as u8;
                    let current_integrity = f32::from_bits(cmd.p1);
                    let max_integrity = f32::from_bits(cmd.p2);
                    let impact_deg = f32::from_bits(cmd.p3);
                    let raw_damage = f32::from_bits(cmd.p4);
                    let ship_idx = cmd.p5;

                    if !(current_integrity.is_finite()
                        && max_integrity.is_finite()
                        && impact_deg.is_finite()
                        && raw_damage.is_finite())
                        || current_integrity < 0.0
                        || max_integrity <= 0.0
                        || impact_deg < 0.0
                        || impact_deg > 89.0
                        || raw_damage < 0.0
                    {
                        nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                    } else if let (Some(spec), Some(damage_kind)) = (
                        self.balance.find_shield_type_by_id(shield_type_id),
                        DamageKind::from_u8(dmg_kind_raw),
                    ) {
                        let fallback_style = match empire_raw {
                            0 => EmpireId::Solaric,
                            1 => EmpireId::Koldrun,
                            2 => EmpireId::Ilora,
                            _ => EmpireId::Independent,
                        };
                        let ship = self.ships.get(ship_idx as usize);
                        let style = ship.map_or(fallback_style, |s| s.empire_style);
                        let frame = EffectFrame::of(ship, effect_origin);

                        let mut vol = ShieldVolume::new(frame.sub_level_id, Vec3::ZERO, 8.0, max_integrity);
                        vol.integrity = current_integrity.min(max_integrity);
                        let res = vol.absorb_typed_hit(spec, damage_kind, impact_deg, raw_damage);
                        if res.sanitized {
                            nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                        }
                        let flags = u32::from(res.absorbed)
                            | (u32::from(res.deflected) << 1)
                            | (u32::from(res.reflected) << 2)
                            | (u32::from(res.overloaded) << 3);
                        self.events_scratch.push(RawEvent {
                            opcode: EVT_SHIELD_HIT_RESULT,
                            tag_or_bloc: cmd.tag,
                            primary_u64: ((flags as u64) << 32) | (shield_type_id as u64),
                            a: res.damage_applied.to_bits(),
                            b: vol.integrity.to_bits(),
                            c: res.remaining_integrity_frac.to_bits(),
                            d: 0,
                        });
                        if res.overloaded {
                            if self.audio_coalescer.push(AudioCue {
                                sound_id: SoundId::ShieldOverloadShatter,
                                priority: AudioPriority::P0Critical,
                                empire_style: style,
                                sub_level_id: frame.sub_level_id,
                                local_pos: frame.pos,
                                gain: 1.25,
                                pitch: 1.0,
                                muffle: 0.0,
                                delay_ticks: 0,
                            }) {
                                nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                            }
                        } else if res.deflected {
                            self.events_scratch.push(RawEvent {
                                opcode: EVT_VFX_EMIT,
                                tag_or_bloc: ((style as u32) << 8)
                                    | (VfxKind::RicochetSparks as u32),
                                primary_u64: frame.sub_level_id,
                                a: frame.pos[0].to_bits(),
                                b: frame.pos[1].to_bits(),
                                c: frame.pos[2].to_bits(),
                                d: 1.0_f32.to_bits(),
                            });
                            if self.audio_coalescer.push(AudioCue {
                                sound_id: SoundId::ArmorRicochet,
                                priority: AudioPriority::P1Combat,
                                empire_style: style,
                                sub_level_id: frame.sub_level_id,
                                local_pos: frame.pos,
                                gain: 1.0,
                                pitch: 1.15,
                                muffle: 0.0,
                                delay_ticks: 0,
                            }) {
                                nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                            }
                        } else if res.reflected {
                            self.events_scratch.push(RawEvent {
                                opcode: EVT_VFX_EMIT,
                                tag_or_bloc: ((style as u32) << 8)
                                    | (VfxKind::RicochetSparks as u32),
                                primary_u64: frame.sub_level_id,
                                a: frame.pos[0].to_bits(),
                                b: frame.pos[1].to_bits(),
                                c: frame.pos[2].to_bits(),
                                d: 0.9_f32.to_bits(),
                            });
                            if self.audio_coalescer.push(AudioCue {
                                sound_id: SoundId::ShieldHexHit,
                                priority: AudioPriority::P1Combat,
                                empire_style: style,
                                sub_level_id: frame.sub_level_id,
                                local_pos: frame.pos,
                                gain: 0.90,
                                pitch: shield_strain_pitch(res.remaining_integrity_frac),
                                muffle: 0.0,
                                delay_ticks: 0,
                            }) {
                                nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                            }
                        } else if res.absorbed {
                            if self.audio_coalescer.push(AudioCue {
                                sound_id: SoundId::ShieldHexHit,
                                priority: AudioPriority::P1Combat,
                                empire_style: style,
                                sub_level_id: frame.sub_level_id,
                                local_pos: frame.pos,
                                gain: 0.95,
                                pitch: shield_strain_pitch(res.remaining_integrity_frac),
                                muffle: 0.0,
                                delay_ticks: 0,
                            }) {
                                nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                            }
                        }
                    }
                }
                CMD_SOLVE_FIRE_CONTROL => {
                    let rel_x = f32::from_bits(cmd.p0);
                    let rel_y = f32::from_bits(cmd.p1);
                    let rel_z = f32::from_bits(cmd.p2);
                    let rel_vx = ((cmd.p3 >> 16) as u16 as i16) as f32 * 0.1;
                    let rel_vy = ((cmd.p3 & 0xFFFF) as u16 as i16) as f32 * 0.1;
                    let rel_vz = ((cmd.p4 & 0xFFFF) as u16 as i16) as f32 * 0.1;
                    let gravity = (((cmd.p4 >> 16) & 0x7FFF) as f32) * 0.01;
                    let high_arc = (cmd.p4 >> 31) != 0;
                    let muzzle_speed = f32::from_bits(cmd.p5);

                    let sol = solve_ballistic_intercept(
                        Vec3::ZERO,
                        Vec3::ZERO,
                        Vec3::new(rel_x, rel_y, rel_z),
                        Vec3::new(rel_vx, rel_vy, rel_vz),
                        muzzle_speed,
                        gravity,
                        high_arc,
                    );
                    if sol.sanitized {
                        nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                    } else {
                        self.events_scratch.push(RawEvent {
                            opcode: EVT_FIRE_CONTROL_SOLUTION,
                            tag_or_bloc: cmd.tag,
                            primary_u64: u64::from(sol.solvable),
                            a: sol.yaw_rad.to_bits(),
                            b: sol.pitch_rad.to_bits(),
                            c: sol.flight_time_sec.to_bits(),
                            d: 0,
                        });
                    }
                }
                CMD_EVAL_TORPEDO_INTERCEPT => {
                    let torp_id = (cmd.p0 & 0xFF) as u8;
                    let current_hp = f32::from_bits(cmd.p1);
                    let pd_damage = f32::from_bits(cmd.p2);
                    let pd_pen = f32::from_bits(cmd.p3);
                    let dist_m = f32::from_bits(cmd.p4);
                    let ship_idx = cmd.p5;

                    if !(current_hp.is_finite()
                        && pd_damage.is_finite()
                        && pd_pen.is_finite()
                        && dist_m.is_finite())
                        || current_hp < 0.0
                        || pd_damage < 0.0
                        || pd_pen < 0.0
                        || dist_m < 0.0
                    {
                        nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                    } else if let Some(spec) = self.balance.find_torpedo_by_id(torp_id) {
                        let rep =
                            evaluate_torpedo_intercept(spec, current_hp, pd_damage, pd_pen, dist_m);
                        if rep.sanitized {
                            nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                        } else {
                            let ship = self.ships.get(ship_idx as usize);
                            let style = ship.map_or(EmpireId::Solaric, |s| s.empire_style);
                            let frame = EffectFrame::of(ship, effect_origin);
                            self.events_scratch.push(RawEvent {
                                opcode: EVT_TORPEDO_STATUS,
                                tag_or_bloc: cmd.tag,
                                primary_u64: ((rep.boarding_troops_delivered.min(0xFF) as u64)
                                    << 40)
                                    | ((rep.status as u64) << 32)
                                    | (torp_id as u64),
                                a: rep.remaining_hp.to_bits(),
                                b: rep.remaining_payload_damage.to_bits(),
                                c: rep.shield_drain_aura.to_bits(),
                                d: rep.burrow_blocks,
                            });
                            if rep.status == TorpedoStatus::InterceptedDestroyed {
                                if self.audio_coalescer.push(AudioCue {
                                    sound_id: SoundId::FlakIntercept,
                                    priority: AudioPriority::P1Combat,
                                    empire_style: style,
                                    sub_level_id: frame.sub_level_id,
                                    local_pos: frame.pos,
                                    gain: 1.0,
                                    pitch: 1.0,
                                    muffle: 0.0,
                                    delay_ticks: 0,
                                }) {
                                    nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                                }
                            }
                        }
                    }
                }
                CMD_EVAL_SHELL_FUSE => {
                    let shell_id = (cmd.p0 & 0xFF) as u8;
                    let base_dmg = f32::from_bits(cmd.p1);
                    let struck_mm = f32::from_bits(cmd.p2);
                    let approach_m = f32::from_bits(cmd.p3);
                    let elapsed_s = f32::from_bits(cmd.p4);
                    let prog_s = f32::from_bits(cmd.p5);

                    if !(base_dmg.is_finite()
                        && struck_mm.is_finite()
                        && approach_m.is_finite()
                        && elapsed_s.is_finite()
                        && prog_s.is_finite())
                        || base_dmg < 0.0
                        || struck_mm < 0.0
                        || approach_m < 0.0
                        || elapsed_s < 0.0
                        || prog_s < 0.0
                    {
                        nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                    } else if let Some(shell) = self.balance.find_shell_by_id(shell_id) {
                        let res = evaluate_shell_fuse(
                            shell, base_dmg, struck_mm, approach_m, elapsed_s, prog_s,
                        );
                        if res.sanitized {
                            nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                        } else {
                            self.events_scratch.push(RawEvent {
                                opcode: EVT_SHELL_FUSE_RESULT,
                                tag_or_bloc: cmd.tag,
                                primary_u64: ((res.outcome as u64) << 32) | (shell_id as u64),
                                a: res.total_damage.to_bits(),
                                b: res.internal_blast_damage.to_bits(),
                                c: 0,
                                d: 0,
                            });
                        }
                    }
                }
                CMD_EVAL_AA_ENGAGEMENT => {
                    let craft_kind_raw = (cmd.p0 & 0xFF) as u8;
                    let aa_kind_raw = ((cmd.p0 >> 8) & 0xFF) as u8;
                    let craft_count = (cmd.p0 >> 16) & 0xFFFF;
                    let range_m = f32::from_bits(cmd.p1);
                    let exposure_s = f32::from_bits(cmd.p2);
                    let ecm = f32::from_bits(cmd.p3);
                    let radar_range = f32::from_bits(cmd.p4);
                    let ship_idx = cmd.p5;

                    if !(range_m.is_finite()
                        && exposure_s.is_finite()
                        && ecm.is_finite()
                        && radar_range.is_finite())
                        || range_m < 0.0
                        || exposure_s < 0.0
                        || ecm < 0.0
                        || radar_range <= 0.0
                    {
                        nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                    } else if let (Some(craft_kind), Some(aa_kind)) = (
                        StrikeCraftKind::from_u8(craft_kind_raw),
                        AaWeaponKind::from_u8(aa_kind_raw),
                    ) {
                        let ship = self.ships.get(ship_idx as usize);
                        let style = ship.map_or(EmpireId::Koldrun, |s| s.empire_style);
                        let frame = EffectFrame::of(ship, effect_origin);
                        let res = evaluate_aa_engagement(AaEngagementInput {
                            craft_kind,
                            craft_count,
                            aa_kind,
                            range_m,
                            exposure_seconds: exposure_s,
                            ecm_jamming: ecm,
                            defender_radar_range_m: radar_range,
                        });
                        self.events_scratch.push(RawEvent {
                            opcode: EVT_AA_ENGAGEMENT_RESULT,
                            tag_or_bloc: cmd.tag,
                            primary_u64: (u64::from(res.flak_burst_triggered) << 40)
                                | ((res.craft_surviving.min(0xFF) as u64) << 32)
                                | ((res.craft_destroyed.min(0xFF) as u64) << 16)
                                | ((aa_kind as u64) << 8)
                                | (craft_kind as u64),
                            a: res.payload_delivered_frac.to_bits(),
                            b: res.radar_lock_quality.to_bits(),
                            c: res.craft_destroyed,
                            d: res.craft_surviving,
                        });
                        if res.flak_burst_triggered {
                            self.events_scratch.push(RawEvent {
                                opcode: EVT_VFX_EMIT,
                                tag_or_bloc: ((style as u32) << 8) | (VfxKind::FlakAirburst as u32),
                                primary_u64: frame.sub_level_id,
                                a: frame.pos[0].to_bits(),
                                b: (frame.pos[1] + 12.0).to_bits(),
                                c: frame.pos[2].to_bits(),
                                d: 1.0_f32.to_bits(),
                            });
                            if self.audio_coalescer.push(AudioCue {
                                sound_id: SoundId::AaFlakAirburst,
                                priority: AudioPriority::P1Combat,
                                empire_style: style,
                                sub_level_id: frame.sub_level_id,
                                local_pos: frame.at([0.0, 12.0, 0.0]),
                                gain: 1.0,
                                pitch: 1.0,
                                muffle: 0.0,
                                delay_ticks: 0,
                            }) {
                                nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                            }
                        } else if res.craft_destroyed > 0 {
                            if self.audio_coalescer.push(AudioCue {
                                sound_id: SoundId::CiwsBurst,
                                priority: AudioPriority::P1Combat,
                                empire_style: style,
                                sub_level_id: frame.sub_level_id,
                                local_pos: frame.at([0.0, 4.0, 0.0]),
                                gain: 0.95,
                                pitch: 1.0,
                                muffle: 0.0,
                                delay_ticks: 0,
                            }) {
                                nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                            }
                        }
                    }
                }
                CMD_LAUNCH_STRIKE_WING => {
                    let craft_kind_raw = (cmd.p0 & 0xFF) as u8;
                    let empire_raw = ((cmd.p0 >> 8) & 0xFF) as u8;
                    let craft_count = (cmd.p0 >> 16) & 0xFFFF;
                    let ship_idx = cmd.p1;
                    let dx = f32::from_bits(cmd.p2);
                    let dy = f32::from_bits(cmd.p3);
                    let dz = f32::from_bits(cmd.p4);

                    let target_vec = Vec3::new(dx, dy, dz);
                    if !(dx.is_finite()
                        && dy.is_finite()
                        && dz.is_finite()
                        && target_vec.length_squared().is_finite()
                        && target_vec.length() <= 1_000_000.0)
                    {
                        nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                    } else if let Some(craft_kind) = StrikeCraftKind::from_u8(craft_kind_raw) {
                        let fallback_style = match empire_raw {
                            0 => EmpireId::Solaric,
                            1 => EmpireId::Koldrun,
                            2 => EmpireId::Ilora,
                            _ => EmpireId::Independent,
                        };
                        let ship = self.ships.get(ship_idx as usize);
                        let style = ship.map_or(fallback_style, |s| s.empire_style);
                        let frame = EffectFrame::of(ship, effect_origin);
                        if let Some(slot) = self.squadrons.launch_wing(
                            ship.map_or(0, |s| s.sub_level_id),
                            craft_kind,
                            craft_count.max(1),
                            Vec3::ZERO,
                            target_vec,
                        ) {
                            self.events_scratch.push(RawEvent {
                                opcode: EVT_STRIKE_WING_STATUS,
                                tag_or_bloc: cmd.tag,
                                primary_u64: ((SquadronPhase::Outbound as u64) << 48)
                                    | ((craft_count.clamp(1, 16) as u64) << 40)
                                    | ((craft_kind as u64) << 32)
                                    | (slot as u64),
                                a: 0.0_f32.to_bits(),
                                b: 0.0_f32.to_bits(),
                                c: 0.0_f32.to_bits(),
                                d: 0.0_f32.to_bits(),
                            });
                            self.events_scratch.push(RawEvent {
                                opcode: EVT_VFX_EMIT,
                                tag_or_bloc: ((style as u32) << 8)
                                    | (VfxKind::CarrierLaunch as u32),
                                primary_u64: frame.sub_level_id,
                                a: frame.pos[0].to_bits(),
                                b: (frame.pos[1] + 2.0).to_bits(),
                                c: frame.pos[2].to_bits(),
                                d: 1.0_f32.to_bits(),
                            });
                            if self.audio_coalescer.push(AudioCue {
                                sound_id: SoundId::CarrierCatapult,
                                priority: AudioPriority::P1Combat,
                                empire_style: style,
                                sub_level_id: frame.sub_level_id,
                                local_pos: frame.at([0.0, 2.0, 0.0]),
                                gain: 1.05,
                                pitch: 1.0,
                                muffle: 0.0,
                                delay_ticks: 0,
                            }) {
                                nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                            }
                        }
                    }
                }
                CMD_RECORD_SHIP_POSE => {
                    let ship_idx = cmd.p0 as usize;
                    let x = f32::from_bits(cmd.p1);
                    let y = f32::from_bits(cmd.p2);
                    let z = f32::from_bits(cmd.p3);
                    let radius = f32::from_bits(cmd.p4);
                    if let Some(ship) = self.ships.get(ship_idx) {
                        if !self.pose_history.record_pose(
                            input.tick,
                            ship.sub_level_id,
                            Vec3::new(x, y, z),
                            Vec3::ZERO,
                            radius,
                        ) {
                            nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                        }
                    }
                }
                CMD_LAG_COMP_RAYCAST => {
                    let ship_idx = (cmd.p0 & 0xFFFF) as usize;
                    let req_rewind = ((cmd.p0 >> 16) & 0xFFFF) as u64;
                    let ox = f32::from_bits(cmd.p1);
                    let oy = f32::from_bits(cmd.p2);
                    let oz = f32::from_bits(cmd.p3);
                    let q_yaw = ((cmd.p4 >> 16) as u16) as i16;
                    let q_pitch = (cmd.p4 & 0xFFFF) as u16 as i16;
                    let yaw = (q_yaw as f32 / 32767.0) * std::f32::consts::PI;
                    let pitch = (q_pitch as f32 / 32767.0) * std::f32::consts::FRAC_PI_2;
                    let max_range = f32::from_bits(cmd.p5);

                    let dir = Vec3::new(
                        yaw.sin() * pitch.cos(),
                        pitch.sin(),
                        yaw.cos() * pitch.cos(),
                    );
                    if let Some(ship) = self.ships.get(ship_idx) {
                        let req_tick = input.tick.saturating_sub(req_rewind);
                        let res = self.pose_history.raycast_clamped(
                            input.tick,
                            req_tick,
                            ship.sub_level_id,
                            Vec3::new(ox, oy, oz),
                            dir,
                            max_range,
                        );
                        if res.sanitized {
                            nan_sanitized_cmds = nan_sanitized_cmds.saturating_add(1);
                        } else {
                            let lx = (res.ship_local_hit.x * 64.0)
                                .clamp(-32767.0, 32767.0)
                                .round() as i16;
                            let ly = (res.ship_local_hit.y * 64.0)
                                .clamp(-32767.0, 32767.0)
                                .round() as i16;
                            let lz = (res.ship_local_hit.z * 64.0)
                                .clamp(-32767.0, 32767.0)
                                .round() as i16;
                            self.events_scratch.push(RawEvent {
                                opcode: EVT_LAG_COMP_HIT_RESULT,
                                tag_or_bloc: cmd.tag,
                                primary_u64: ((res.clamped_rewind_ticks as u64) << 32)
                                    | u64::from(res.hit),
                                a: res.hit_distance.to_bits(),
                                b: res.impact_angle_deg.to_bits(),
                                c: (((lx as u16) as u32) << 16) | ((ly as u16) as u32),
                                d: (lz as u16) as u32,
                            });
                        }
                    }
                }
                _ => {}
            }
        }

        if !self.bubble_positions_scratch.is_empty() {
            self.macro_world.update_player_bubbles_into(
                &self.bubble_positions_scratch,
                bubble_hydrate_r,
                bubble_dehydrate_r,
                &mut self.bubble_events_scratch,
            );
            for ev in &self.bubble_events_scratch {
                self.events_scratch.push(RawEvent {
                    opcode: match ev.kind {
                        BubbleEventKind::HydrateFleetActor => EVT_HYDRATE_FLEET_ACTOR,
                        BubbleEventKind::DehydrateFleetActor => EVT_DEHYDRATE_FLEET_ACTOR,
                    },
                    tag_or_bloc: ev.owner_bloc as u32,
                    primary_u64: ev.convoy_id,
                    a: ev.world_pos[0].to_bits(),
                    b: ev.world_pos[1].to_bits(),
                    c: ev.world_pos[2].to_bits(),
                    d: 0,
                });
            }
        }

        let commands_only = (input.flags & FLAG_COMMANDS_ONLY) != 0;
        if !commands_only {
            let dt_safe = if input.dt_seconds.is_finite() {
                input.dt_seconds.clamp(0.001, 0.1)
            } else {
                0.05
            };
            self.squadrons
                .step_into(dt_safe, &mut self.squadron_updates_scratch);
            for upd in &self.squadron_updates_scratch {
                self.events_scratch.push(RawEvent {
                    opcode: EVT_STRIKE_WING_STATUS,
                    tag_or_bloc: 0,
                    primary_u64: ((upd.phase as u64) << 48)
                        | ((upd.craft_alive.min(0xFF) as u64) << 40)
                        | ((upd.kind as u64) << 32)
                        | (upd.slot as u64),
                    a: upd.pos.x.to_bits(),
                    b: upd.pos.y.to_bits(),
                    c: upd.pos.z.to_bits(),
                    d: upd.payload_delivered.to_bits(),
                });
            }
        }

        // Emit priority-budgeted, spatially coalesced audio cues last (P0 -> P1 -> P2 -> P3).
        self.audio_coalescer
            .drain_budgeted_into(&mut self.events_scratch);

        let mut out = if commands_only {
            StepOutputHeader {
                abi_version: ABI_VERSION,
                status_code: STATUS_OK,
                step_micros: 0,
                active_missiles: self.missiles.active_count() as u32,
                active_shields: self.shields.len() as u32,
                active_fluid_vessels: self.fluid_vessels.len() as u32,
                event_count: 0,
                nan_sanitized_count: 0,
                state_hash: self.state_hash(),
            }
        } else {
            self.step_with_header(input)
        };
        out.nan_sanitized_count = out.nan_sanitized_count.saturating_add(nan_sanitized_cmds);
        out.event_count = self.events_scratch.len().min(u32::MAX as usize) as u32;
        out
    }

    pub fn last_events(&self) -> &[RawEvent] {
        &self.events_scratch
    }
}

impl SimBackend for CpuSimdBackend {
    fn name(&self) -> &'static str {
        "cpu-simd"
    }

    fn step_world(&mut self, world: &mut WorldSim, dt: f32) -> StepOutputHeader {
        let start = Instant::now();
        let mut nan_sanitized = 0u32;

        let detonated = world.missiles.step(dt, &mut nan_sanitized);
        for shield in &mut world.shields {
            shield.step(dt);
        }
        for vessel in &mut world.fluid_vessels {
            vessel.step(dt, 0.0, Vec3::ZERO);
        }
        world.vfx_scratch.clear();
        for ship in &mut world.ships {
            ship.step_timers(dt, &mut world.vfx_scratch);
        }

        StepOutputHeader {
            abi_version: ABI_VERSION,
            status_code: STATUS_OK,
            step_micros: start.elapsed().as_micros().min(u32::MAX as u128) as u32,
            active_missiles: world.missiles.active_count() as u32,
            active_shields: world.shields.len() as u32,
            active_fluid_vessels: world.fluid_vessels.len() as u32,
            event_count: detonated,
            nan_sanitized_count: nan_sanitized,
            state_hash: world.state_hash(),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::fluid::FluidKind;
    use crate::missile::{MissileKind, MissileSpawn};
    use crate::shield::ShieldState;
    use crate::voxel::VoxelChunkMask;

    #[test]
    fn abi_headers_roundtrip_exact_bytes() {
        assert_eq!(std::mem::size_of::<StepInputHeader>(), StepInputHeader::SIZE);
        let input = StepInputHeader {
            abi_version: ABI_VERSION,
            _pad0: 0,
            tick: 42,
            dt_seconds: 0.05,
            command_count: 7,
            flags: 3,
            _reserved: 0,
        };
        let decoded = StepInputHeader::from_le_bytes(&input.to_le_bytes()).unwrap();
        assert_eq!(input, decoded);

        let output = StepOutputHeader {
            abi_version: ABI_VERSION,
            status_code: STATUS_OK,
            step_micros: 120,
            active_missiles: 24,
            active_shields: 4,
            active_fluid_vessels: 8,
            event_count: 2,
            nan_sanitized_count: 0,
            state_hash: 0x1234_5678_9abc_def0,
        };
        assert_eq!(
            output,
            StepOutputHeader::from_le_bytes(&output.to_le_bytes()).unwrap()
        );
    }

    #[test]
    fn voxel_mask_raycast_hits_solid_block() {
        let mut mask = VoxelChunkMask::default();
        mask.set_solid(5, 3, 7, true);
        assert_eq!(mask.solid_count(), 1);
        let hit = mask.raycast(Vec3::new(0.5, 3.5, 7.5), Vec3::X, 16.0);
        assert!(hit.is_some());
        let (cell, dist) = hit.unwrap();
        assert_eq!(cell, [5, 3, 7]);
        assert!((dist - 4.5).abs() < 0.05);
    }

    #[test]
    fn swarm_missile_tracks_and_intercepts_moving_target() {
        let mut world = WorldSim::new();
        world.missiles.spawn(MissileSpawn {
            pos: Vec3::new(0.0, 10.0, 0.0),
            vel: Vec3::new(0.0, 12.0, 0.0),
            target_pos: Vec3::new(40.0, 15.0, 0.0),
            target_vel: Vec3::ZERO,
            kind: MissileKind::KineticDirect,
            max_speed: 65.0,
            max_lateral_accel: 120.0,
            fuel_seconds: 6.0,
            boost_seconds: 0.15,
        });

        let mut hit = false;
        for tick in 1..=120 {
            let out = world.step_with_header(StepInputHeader {
                abi_version: ABI_VERSION,
                _pad0: 0,
                tick,
                dt_seconds: 0.05,
                command_count: 0,
                flags: 0,
                _reserved: 0,
            });
            assert_eq!(out.nan_sanitized_count, 0);
            if out.event_count > 0 && out.active_missiles == 0 {
                hit = true;
                break;
            }
        }
        assert!(hit, "missile should intercept target within fuel budget");
    }

    #[test]
    fn shield_absorbs_and_emp_overloads_into_cooldown() {
        let mut shield = ShieldVolume::new(1, Vec3::ZERO, 6.0, 100.0);
        assert!(shield.ray_intersect(Vec3::new(-12.0, 0.0, 0.0), Vec3::X, 20.0).is_some());
        assert!(shield.absorb_hit(40.0, false));
        assert_eq!(shield.state, ShieldState::Active);
        // EMP deals 3x overload damage (25 * 3 = 75 > remaining 60).
        assert!(shield.absorb_hit(25.0, true));
        assert_eq!(shield.state, ShieldState::OverloadedCooldown);
        assert!(!shield.absorb_hit(10.0, false));
        shield.step(6.5);
        assert_eq!(shield.state, ShieldState::Active);
    }

    #[test]
    fn honey_has_stronger_viscous_coupling_and_slosh_damping_than_water() {
        let mut honey = FluidVessel::new(1, FluidKind::Honey, 4.0, 0.8);
        let mut water = FluidVessel::new(1, FluidKind::Water, 4.0, 0.8);
        assert!(honey.viscous_turbine_output(20.0) > water.viscous_turbine_output(20.0) * 5.0);

        // Apply a lateral gust, then let both damp out.
        honey.step(0.05, 0.0, Vec3::new(15.0, 0.0, 0.0));
        water.step(0.05, 0.0, Vec3::new(15.0, 0.0, 0.0));
        for _ in 0..40 {
            honey.step(0.05, 0.0, Vec3::ZERO);
            water.step(0.05, 0.0, Vec3::ZERO);
        }
        assert!(honey.slosh_offset.length() < water.slosh_offset.length());
    }

    #[test]
    fn modular_cannon_scales_with_length_coolant_and_honey_dampers() {
        use crate::cannon::{CannonKind, CannonState, ModularCannon};

        let mut short_gun = ModularCannon::new(1, CannonKind::ParticleAccelerator, 3, 1);
        let mut long_gun = ModularCannon::new(1, CannonKind::ParticleAccelerator, 12, 3);
        long_gun.honey_recoil_dampers = true;

        let mut cryo = FluidVessel::new(1, FluidKind::CryoCoolant, 4.0, 0.9);
        for _ in 0..80 {
            short_gun.step_charge_and_cooling(0.05, 25.0, None);
            long_gun.step_charge_and_cooling(0.05, 40.0, Some(&mut cryo));
        }

        assert!(cryo.temperature_k > 295.0, "coolant jacket should absorb waste heat");
        let short_shot = short_gun.fire().expect("short cannon should fire");
        let long_shot = long_gun.fire().expect("long cannon should fire");

        assert!(long_shot.energy_mj > short_shot.energy_mj * 2.5);
        assert!(long_shot.muzzle_velocity > short_shot.muzzle_velocity * 1.8);

        // Overheated cannon enters thermal quench until cooled back down.
        let mut hot = ModularCannon::new(1, CannonKind::EnergyBeamCannon, 8, 2);
        hot.barrel_temp_k = hot.quench_temp_k + 50.0;
        hot.charge = 1.0;
        hot.step_charge_and_cooling(0.05, 0.0, None);
        assert_eq!(hot.state, CannonState::QuenchedCooldown);
        assert!(hot.fire().is_none(), "quenched cannon must not fire");
    }

    #[test]
    fn kinetic_railgun_and_rotary_autocannon_require_ammo_and_spread_barrel_heat() {
        use crate::cannon::{AmmoKind, CannonKind, ModularCannon};

        // Railgun cannot fire without loaded shell from ammo rail / manual crate.
        let mut railgun = ModularCannon::new(1, CannonKind::KineticRailgun, 10, 0);
        railgun.charge = 1.0;
        assert!(railgun.fire().is_none(), "empty railgun must not fire");

        assert!(railgun.load_ammo(AmmoKind::StandardAp));
        assert!(railgun.load_ammo(AmmoKind::CrystalSabot));
        assert_eq!(railgun.ammo_count(), 2);

        let ap_shot = railgun.fire().expect("loaded AP shell should fire");
        assert_eq!(ap_shot.ammo, Some(AmmoKind::StandardAp));
        railgun.charge = 1.0;
        let crystal_shot = railgun.fire().expect("loaded CrystalSabot should fire");
        assert_eq!(crystal_shot.ammo, Some(AmmoKind::CrystalSabot));
        assert!(crystal_shot.energy_mj > ap_shot.energy_mj * 1.4);
        assert_eq!(railgun.ammo_count(), 0);

        // Multi-barrel rotary autocannon spreads heat across barrels compared to 1-barrel gun.
        let mut single = ModularCannon::new(1, CannonKind::RotaryAutocannon, 4, 0).with_barrels(1);
        let mut gatling = ModularCannon::new(1, CannonKind::RotaryAutocannon, 4, 0).with_barrels(6);
        single.charge = 1.0;
        gatling.charge = 1.0;
        for _ in 0..10 {
            assert!(single.load_ammo(AmmoKind::FlakAirburst));
            assert!(gatling.load_ammo(AmmoKind::FlakAirburst));
        }
        for _ in 0..10 {
            assert!(single.fire().is_some());
            assert!(gatling.fire().is_some());
        }
        assert!(
            gatling.barrel_temp_k < single.barrel_temp_k,
            "6-barrel rotary gun must stay cooler than 1-barrel gun across a 10-round burst"
        );
    }

    #[test]
    fn naval_multi_barrel_broadside_scales_across_calibers_and_quintuple_mounts() {
        use crate::cannon::{AmmoKind, CaliberTier, CannonKind, FireMode, ModularCannon};

        let mut twin_light = ModularCannon::new(1, CannonKind::NavalBigCannon, 5, 0)
            .with_caliber(CaliberTier::Light100mm)
            .with_barrels(2)
            .with_fire_mode(FireMode::SynchronizedBroadside);
        let mut quint_dreadnought = ModularCannon::new(1, CannonKind::NavalBigCannon, 12, 0)
            .with_caliber(CaliberTier::Dreadnought460mm)
            .with_barrels(5)
            .with_fire_mode(FireMode::SynchronizedBroadside);

        twin_light.charge = 1.0;
        quint_dreadnought.charge = 1.0;
        for _ in 0..2 {
            assert!(twin_light.load_ammo(AmmoKind::StandardAp));
        }
        for _ in 0..5 {
            assert!(quint_dreadnought.load_ammo(AmmoKind::HighExplosive));
        }

        let light_salvo = twin_light.fire().expect("twin light naval salvo should fire");
        let dread_salvo = quint_dreadnought
            .fire()
            .expect("quintuple dreadnought broadside should fire");

        assert_eq!(light_salvo.barrels_fired, 2);
        assert_eq!(dread_salvo.barrels_fired, 5);
        assert_eq!(quint_dreadnought.ammo_count(), 0);
        assert!(dread_salvo.energy_mj > light_salvo.energy_mj * 25.0);
        assert!(dread_salvo.recoil_impulse_ns > light_salvo.recoil_impulse_ns * 30.0);

        // Staggered ripple mode fires one barrel at a time from a quad turret.
        let mut quad_ripple = ModularCannon::new(1, CannonKind::NavalBigCannon, 8, 0)
            .with_caliber(CaliberTier::Battleship380mm)
            .with_barrels(4)
            .with_fire_mode(FireMode::StaggeredRipple);
        quad_ripple.charge = 1.0;
        for _ in 0..4 {
            assert!(quad_ripple.load_ammo(AmmoKind::StandardAp));
        }
        let first = quad_ripple.fire().expect("first staggered barrel fires");
        assert_eq!(first.barrels_fired, 1);
        assert_eq!(quad_ripple.ammo_count(), 3);

        // Ultra-long 32-block Triple Leviathan 800mm super-cannon dwarfs standard dreadnought mounts.
        let mut leviathan = ModularCannon::new(1, CannonKind::NavalBigCannon, 32, 0)
            .with_caliber(CaliberTier::Leviathan800mm)
            .with_barrels(3)
            .with_fire_mode(FireMode::SynchronizedBroadside);
        leviathan.charge = 1.0;
        for _ in 0..3 {
            assert!(leviathan.load_ammo(AmmoKind::CrystalSabot));
        }
        let lev_salvo = leviathan.fire().expect("triple leviathan super-cannon fires");
        assert_eq!(lev_salvo.barrels_fired, 3);
        assert!(lev_salvo.energy_mj > dread_salvo.energy_mj * 3.0);
        assert!(lev_salvo.muzzle_velocity > dread_salvo.muzzle_velocity * 1.8);
    }

    #[test]
    fn economy_market_salvage_and_fleet_broadside_command_work_deterministically() {
        use crate::economy::{evaluate_salvage_credits, Commodity, StationMarket};
        use crate::fleet::{FleetOrder, FleetUnit, ShipRole};
        use crate::politics::PowerBlocId;

        // Dynamic supply/demand + faction standing buy/sell spread.
        let mut market = StationMarket::new(101, PowerBlocId::SolaricTrader, 100);
        let neutral_buy = market.buy_unit_price(Commodity::HoneyFluid, 0);
        let allied_buy = market.buy_unit_price(Commodity::HoneyFluid, 900);
        let neutral_sell = market.sell_unit_price(Commodity::HoneyFluid, 0);
        let allied_sell = market.sell_unit_price(Commodity::HoneyFluid, 900);
        let hostile_sell = market.sell_unit_price(Commodity::HoneyFluid, -500);
        assert!(allied_buy < neutral_buy, "allied standing must discount purchases");
        assert!(allied_sell > neutral_sell, "allied standing must improve sell payouts");
        assert!(hostile_sell < neutral_sell, "hostile standing must penalize sell payouts");
        assert!(allied_sell < allied_buy, "bid-ask spread must prevent same-station arbitrage");

        // Bulk buy then immediate sell (even with Allied standing) must never profit.
        let cost_80 = market
            .buy_from_station(Commodity::HoneyFluid, 80, 900)
            .expect("should buy 80 units");
        let scarce_buy = market.buy_unit_price(Commodity::HoneyFluid, 0);
        assert!(scarce_buy > neutral_buy, "scarcity must raise subsequent ask price");
        assert!(market.buy_from_station(Commodity::HoneyFluid, 25, 0).is_none());

        let refund_80 = market.sell_to_station(Commodity::HoneyFluid, 80, 900);
        assert!(refund_80 < cost_80, "bulk buy+sell round-trip must never yield profit");

        // Single-unit buy then sell (even with cross-player Allied/Hostile collusion) must never profit.
        let cost_1 = market.buy_from_station(Commodity::HoneyFluid, 1, 900).unwrap();
        let refund_1 = market.sell_to_station(Commodity::HoneyFluid, 1, 900);
        assert!(refund_1 < cost_1, "1-unit buy+sell round-trip must never yield profit");

        // Split-order arbitrage across the 0.45 scarcity kink must be mathematically impossible.
        let mut kink_market = StationMarket::new(102, PowerBlocId::SolaricTrader, 100);
        kink_market.stock[Commodity::HoneyFluid as usize] = 320;
        let bulk_buy = kink_market
            .buy_from_station(Commodity::HoneyFluid, 320, 900)
            .unwrap();
        let split_sell = kink_market.sell_to_station(Commodity::HoneyFluid, 160, 900)
            + kink_market.sell_to_station(Commodity::HoneyFluid, 160, 900);
        assert!(
            split_sell < bulk_buy,
            "bulk buy across scarcity kink + split sell back must never yield profit ({split_sell} vs {bulk_buy})"
        );
        // Also test sell-first -> bulk-buy -> sell-back cycle from stock=100.
        let mut cycle_market = StationMarket::new(103, PowerBlocId::SolaricTrader, 100);
        let earned_a = cycle_market.sell_to_station(Commodity::HoneyFluid, 160, 900);
        let spent = cycle_market
            .buy_from_station(Commodity::HoneyFluid, 260, 900)
            .unwrap();
        let earned_b = cycle_market.sell_to_station(Commodity::HoneyFluid, 100, 900);
        assert!(
            earned_a + earned_b < spent,
            "sell->bulk-buy->sell cycle across kink must never profit"
        );

        // EMP intact capture pays significantly more salvage than obliterated wreckage, and NaN clamps safely.
        let emp_capture = evaluate_salvage_credits(10_000, 0.85, true);
        let obliterated = evaluate_salvage_credits(10_000, 0.15, false);
        let nan_salvage = evaluate_salvage_credits(10_000, f32::NAN, false);
        assert!(emp_capture > obliterated * 8);
        assert_eq!(nan_salvage, evaluate_salvage_credits(10_000, 0.05, false));

        // Fleet broadside orbit steers tangentially when already at preferred range.
        let dreadnought = FleetUnit {
            sub_level_id: 7,
            role: ShipRole::Dreadnought,
            order: FleetOrder::BroadsideOrbit,
            pos: Vec3::new(100.0, 120.0, 0.0),
            vel: Vec3::ZERO,
            max_speed: 22.0,
            preferred_range: 100.0,
            formation_offset: Vec3::ZERO,
        };
        let target = Vec3::new(0.0, 120.0, 0.0);
        let desired = dreadnought.compute_desired_velocity(target);
        assert!(desired.is_finite());
        assert!(desired.x.abs() < 0.5, "at exact broadside range radial component should be ~0");
        assert!(desired.z.abs() > 20.0, "dreadnought should orbit tangentially to bear broadside");
    }

    #[test]
    fn macro_world_bubble_hydration_politics_and_snapshot_roundtrip() {
        use crate::balance::BalanceConfig;
        use crate::politics::PowerBlocId;
        use crate::world_graph::{BubbleEventKind, MacroWorldSim};

        let cfg = BalanceConfig::embedded_default().expect("embedded balance TOML must validate");
        let mut world = MacroWorldSim::canonical(&cfg, 999);
        assert!(
            world.politics.relation(PowerBlocId::KoldrunHawk, PowerBlocId::IloraHawk) < -500,
            "Thrundak and Talenis should start in active friction"
        );
        assert!(
            world.politics.relation(PowerBlocId::KoldrunWorks, PowerBlocId::SolaricWorks) > 400,
            "Dwarven Skoldrim and Human Gantrel should start as industrial allies"
        );

        // Step 10 macro hours, verify atomic snapshot round-trip AND post-restore step parity!
        for _ in 0..10 {
            world.step_macro_hour();
        }
        let snap = world.to_snapshot_toml().expect("snapshot encode");
        let mut restored = MacroWorldSim::from_snapshot_toml(&snap).expect("snapshot decode");
        assert_eq!(world.state_hash(), restored.state_hash());
        for _ in 0..5 {
            world.step_macro_hour();
            restored.step_macro_hour();
        }
        assert_eq!(
            world.state_hash(),
            restored.state_hash(),
            "post-restore macro steps must stay bit-identical"
        );

        // NaN inputs into politics must never poison harmonic_strain.
        world.politics.step_hours(1.0, f32::NAN, f32::INFINITY);
        assert!(world.politics.harmonic_strain.is_finite());

        // Bubble hydration triggers cleanly when player enters convoy range and dehydrates on departure.
        let convoy_pos = world.convoy_world_pos(&world.convoys[0]);
        let ev_enter = world.update_player_bubbles(&[convoy_pos], 256.0, 384.0);
        assert!(ev_enter.iter().any(|e| e.kind == BubbleEventKind::HydrateFleetActor));
        let ev_leave = world.update_player_bubbles(&[convoy_pos + Vec3::new(1000.0, 0.0, 0.0)], 256.0, 384.0);
        assert!(ev_leave.iter().any(|e| e.kind == BubbleEventKind::DehydrateFleetActor));
    }

    #[test]
    fn ship_partial_failure_isolation_valve_and_animated_drydock_repair() {
        use crate::politics::EmpireId;
        use crate::ship_graph::{ShipSubsystemGraph, VfxKind};

        let mut ship = ShipSubsystemGraph::canonical_cruiser(77, EmpireId::Koldrun);
        let mut vfx = Vec::new();
        assert!(!ship.derelict);
        assert!(ship.nodes[7].cooled && ship.nodes[8].cooled);

        // Localized hit right on the Port Turret (7) & Port Coolant Pipe: destroys Port Turret,
        // triggers a pressurized honey leak at Port Isolation Valve (5), while Starboard (8) stays intact!
        let rep = ship.apply_localized_hit(Vec3::new(-7.0, 2.0, 5.0), 3.0, 250.0, 0.0, &mut vfx);
        assert_eq!(rep.nodes_destroyed, 1);
        assert!(rep.active_leaks >= 1, "severed port honey branch should leak");
        assert!(ship.nodes[5].leaking, "port valve should vent honey before being closed");
        assert!(ship.nodes[8].cooled && ship.nodes[8].ammo_fed, "starboard turret must stay fully operational");
        assert!(ship.leak_mass_shift.length() > 0.1, "asymmetric honey leak must shift Sable center-of-mass");
        assert!(vfx.iter().any(|e| e.kind == VfxKind::HoneyLeak));
        assert!(!ship.derelict);

        // NaN hit must never teleport damage to ship core (0, 0, 0).
        let spine_before = ship.nodes[0].hp;
        let nan_rep = ship.apply_localized_hit(Vec3::new(f32::NAN, 0.0, 0.0), 4.0, 500.0, 2.0, &mut vfx);
        assert_eq!(nan_rep.nodes_destroyed, 0);
        assert_eq!(ship.nodes[0].hp, spine_before);

        // Crewmate cranks red Emergency Isolation Valve (5) closed (`D-016` Tier 1) -> stops leak immediately!
        assert!(ship.set_isolation_valve(5, true));
        assert!(!ship.nodes[5].leaking, "closing isolation valve must seal honey leak");
        assert_eq!(ship.leak_mass_shift, Vec3::ZERO);

        // Animated Blueprint Drydock repair with `max_ops = 1` must keep valve 5 closed until
        // Port Turret (7) & CoolantPipe are restored (never unsealing leak mid-repair!).
        vfx.clear();
        let mut waves = 0;
        let mut done = false;
        while waves < 12 && !done {
            let res = ship.step_blueprint_drydock_repair(1, &mut vfx);
            assert!(!ship.nodes[5].leaking, "drydock wave {waves} must never reopen valve early and leak");
            done = res.completed;
            waves += 1;
        }
        assert!(done, "drydock blueprint repair should complete cleanly");
        assert!(!ship.nodes[5].valve_closed, "completed drydock repair must reopen isolation valve");
        assert!(ship.nodes[7].is_intact() && ship.nodes[7].cooled && ship.nodes[7].ammo_fed);
        assert!(vfx.iter().any(|e| e.kind == VfxKind::BlueprintScanWave));
        assert!(vfx.iter().any(|e| e.kind == VfxKind::BlockMaterialize));
        assert!(vfx.iter().any(|e| e.kind == VfxKind::WeldingArc));

        // Verify EMP timer decay via step_timers.
        let mut emp_vfx = Vec::new();
        ship.apply_localized_hit(Vec3::new(7.0, 2.0, 5.0), 2.5, 0.0, 3.0, &mut emp_vfx);
        assert!(ship.nodes[8].emp_stun_seconds > 0.0);
        ship.step_timers(4.0, &mut emp_vfx);
        assert_eq!(ship.nodes[8].emp_stun_seconds, 0.0);
    }

    /// Headless battle soak test (`just sim-soak`): 500 swarm missiles, shields, viscous fluid vessels,
    /// deterministic replay hash check, zero NaNs, and tight tick budget (D-008).
    ///
    /// Other jobs on the machine can hold up any single step. The battle is the same every time, so a step that is
    /// slow by its own work is slow in all three runs, and only the fastest of the three counts. The time of a step
    /// still varies: a stall that misses one of the runs is not seen.
    #[test]
    #[ignore = "run via `just sim-soak`"]
    fn soak_multi_ship_swarm_battle() {
        /// The hash and the microseconds of every step, and the whole world at the end. The hash leaves out shield
        /// timers, slosh and the order of free missile slots; the printed world has every field.
        fn run_scenario() -> (Vec<u64>, Vec<u32>, String) {
            let mut world = WorldSim::new();
            for s in 0..20 {
                world.shields.push(ShieldVolume::new(s, Vec3::ZERO, 8.0, 250.0));
                world.fluid_vessels.push(FluidVessel::new(
                    s,
                    if s % 2 == 0 { FluidKind::Honey } else { FluidKind::CryoCoolant },
                    6.0,
                    0.75,
                ));
            }
            for m in 0..500 {
                let angle = (m as f32) * 0.0125;
                world.missiles.spawn(MissileSpawn {
                    pos: Vec3::new(angle.cos() * 20.0, 20.0, angle.sin() * 20.0),
                    vel: Vec3::new(angle.cos() * 10.0, 15.0, angle.sin() * 10.0),
                    target_pos: Vec3::new(120.0, 35.0, -80.0),
                    target_vel: Vec3::new(-4.0, 0.0, 3.0),
                    kind: MissileKind::EnergyPlasma,
                    max_speed: 70.0,
                    max_lateral_accel: 110.0,
                    fuel_seconds: 12.0,
                    boost_seconds: 0.25,
                });
            }

            let (mut hashes, mut micros) = (Vec::with_capacity(2000), Vec::with_capacity(2000));
            for tick in 1..=2000 {
                let out = world.step_with_header(StepInputHeader {
                    abi_version: ABI_VERSION,
                    _pad0: 0,
                    tick,
                    dt_seconds: 0.05,
                    command_count: 0,
                    flags: 0,
                    _reserved: 0,
                });
                assert_eq!(out.nan_sanitized_count, 0, "NaN sanitized during soak at tick {tick}");
                hashes.push(world.state_hash());
                micros.push(out.step_micros);
            }
            (hashes, micros, format!("{world:?}"))
        }

        let [(hashes, a, end), (hashes_b, b, end_b), (hashes_c, c, end_c)] = [(); 3].map(|()| run_scenario());
        for (other, other_end) in [(hashes_b, end_b), (hashes_c, end_c)] {
            let parted = hashes.iter().zip(&other).position(|(x, y)| x != y);
            assert_eq!(parted, None, "soak must be bit-deterministic across runs, but one parts from another after this many steps");
            assert!(end == other_end, "two runs end in different worlds although every step hashed the same");
        }
        let fastest = a.iter().zip(&b).zip(&c).map(|((a, b), c)| *a.min(b).min(c));
        let (slowest_us, tick) = fastest.zip(1..).max().expect("the battle has steps");
        assert!(slowest_us < 5_000, "step {tick} took at least {slowest_us}us in each of three runs, over the 5ms budget");
    }

    #[test]
    fn cmd_eval_armor_impact_sanitizes_bad_abi_and_preserves_64bit_ship_id() {
        let mut world = WorldSim::new();
        let high_sub = 0x1234_5678_8000_0055_u64;
        let cmds = [
            RawCommand::register_canonical_ship(1, high_sub, EmpireId::Koldrun as u32),
            // Negative angle & NaN damage must increment nan_sanitized_count and emit nothing.
            RawCommand::eval_armor_impact(2, 2, 0, 1, 3, 15, false, false, false, -68.0, 380.0, 64.0, 100.0, 0),
            RawCommand::eval_armor_impact(3, 2, 0, 1, 3, 15, false, false, false, 68.0, 380.0, 64.0, f32::NAN, 0),
            // Unknown material_id=99 and damage_kind=99 safely ignored.
            RawCommand::eval_armor_impact(4, 99, 0, 1, 3, 15, false, false, false, 10.0, 380.0, 64.0, 100.0, 0),
            RawCommand::eval_armor_impact(5, 2, 99, 1, 3, 15, false, false, false, 10.0, 380.0, 64.0, 100.0, 0),
            // Valid 68-degree ricochet on registered ship 0 -> emits full 64-bit sub_level_id on VFX & Audio!
            RawCommand::eval_armor_impact(6, 2, 0, 1, 3, 15, false, false, false, 68.0, 380.0, 64.0, 100.0, 0),
        ];
        let out = world.step_with_commands(
            StepInputHeader {
                abi_version: ABI_VERSION,
                _pad0: 0,
                tick: 1,
                dt_seconds: 0.05,
                command_count: cmds.len() as u32,
                flags: 0,
                _reserved: 0,
            },
            &cmds,
        );
        assert_eq!(out.nan_sanitized_count, 2);
        let evs = world.last_events();
        assert_eq!(evs.len(), 3, "valid ricochet emits RESULT + VFX + AUDIO");
        assert_eq!(evs[0].opcode, EVT_ARMOR_IMPACT_RESULT);
        assert_eq!(evs[1].opcode, EVT_VFX_EMIT);
        assert_eq!(evs[1].primary_u64, high_sub);
        assert_eq!(evs[2].opcode, crate::abi::EVT_AUDIO_EMIT);
        assert_eq!(evs[2].primary_u64, high_sub);

        // Verify CMD_EVAL_TYPED_SHIELD_HIT handles sub-unit max, zero damage, f32::MAX overflow, and Prism reflection VFX!
        let shield_cmds = [
            RawCommand::eval_typed_shield_hit(10, 2, 3, 2, 1000.0, 1000.0, 40.0, 200.0, 0),
            RawCommand::eval_typed_shield_hit(11, 0, 5, 0, 500.0, 500.0, 0.0, f32::MAX, 0),
            RawCommand::eval_typed_shield_hit(12, 1, 0, 1, 0.5, 0.5, 60.0, 0.0, 0),
        ];
        let out_sh = world.step_with_commands(
            StepInputHeader {
                abi_version: ABI_VERSION,
                _pad0: 0,
                tick: 2,
                dt_seconds: 0.05,
                command_count: shield_cmds.len() as u32,
                flags: 0,
                _reserved: 0,
            },
            &shield_cmds,
        );
        assert_eq!(out_sh.nan_sanitized_count, 1, "f32::MAX * 2.5x EMP overflow must be counted as sanitized");
        let sh_evs = world.last_events();
        assert!(sh_evs.iter().any(|e| e.opcode == EVT_VFX_EMIT && e.primary_u64 == high_sub),
            "Prism Refractor beam reflection must emit RicochetSparks VFX");
        let ev_tiny = sh_evs
            .iter()
            .find(|e| e.opcode == EVT_SHIELD_HIT_RESULT && e.tag_or_bloc == 12)
            .expect("zero-damage shield hit result");
        assert!((f32::from_bits(ev_tiny.c) - 1.0).abs() < 1e-4, "0.5/0.5 max_integrity must report 1.0 fraction");
        let ev_ovf = sh_evs
            .iter()
            .find(|e| e.opcode == EVT_SHIELD_HIT_RESULT && e.tag_or_bloc == 11)
            .expect("overflow shield hit result");
        assert!(f32::from_bits(ev_ovf.a).is_finite(), "overflow shield hit must never leak INFINITY");

        // Verify ABI v7 sanitization even on unknown IDs + NaN fire-control + APHE overflow!
        let v7_bad = [
            RawCommand::solve_fire_control(20, f32::NAN, 0.0, 0.0, 0.0, 0.0, 0.0, 95.0, 9.81, false),
            RawCommand::eval_torpedo_intercept(21, 99, f32::NAN, 0.0, 0.0, 10.0, 0),
            RawCommand::eval_shell_fuse(22, 99, f32::NAN, 100.0, 0.0, 1.0, 1.0),
            RawCommand::eval_shell_fuse(23, 2, f32::MAX, 260.0, 0.0, 1.0, 1.0),
        ];
        let out_v7 = world.step_with_commands(
            StepInputHeader {
                abi_version: ABI_VERSION,
                _pad0: 0,
                tick: 3,
                dt_seconds: 0.05,
                command_count: v7_bad.len() as u32,
                flags: 0,
                _reserved: 0,
            },
            &v7_bad,
        );
        assert_eq!(out_v7.nan_sanitized_count, 4);
        assert_eq!(world.last_events().len(), 0);
    }

    #[test]
    fn unmounted_effects_start_at_the_batch_origin() {
        let input = StepInputHeader {
            abi_version: ABI_VERSION,
            _pad0: 0,
            tick: 1,
            dt_seconds: 0.05,
            command_count: 0,
            flags: FLAG_COMMANDS_ONLY,
            _reserved: 0,
        };
        let hit = |ship_idx| {
            RawCommand::eval_typed_shield_hit(1, 1, 0, 0, 2000.0, 2000.0, 60.0, 150.0, ship_idx)
        };
        let effects = |world: &mut WorldSim, commands: &[RawCommand]| {
            world.step_with_commands(input, commands);
            world
                .last_events()
                .iter()
                .filter(|ev| ev.opcode == EVT_VFX_EMIT || ev.opcode == crate::abi::EVT_AUDIO_EMIT)
                .map(|ev| (ev.primary_u64, [ev.a, ev.b, ev.c].map(f32::from_bits)))
                .collect::<Vec<_>>()
        };
        let origin = RawCommand::set_effect_origin(1 << 40, 4.5, 0.5, -3.5);
        let at_origin = (1 << 40, [4.5, 0.5, -3.5]);

        let mut world = WorldSim::new();
        world.step_with_commands(
            input,
            &[
                RawCommand::register_canonical_ship(1, 0, 0),
                RawCommand::register_canonical_ship(2, 77, 0),
            ],
        );

        // No ship, and a ship without a sub-level, both use the origin. A mounted ship keeps its own frame.
        assert_eq!(effects(&mut world, &[origin, hit(u32::MAX)]), vec![at_origin; 2]);
        assert_eq!(effects(&mut world, &[origin, hit(0)]), vec![at_origin; 2]);
        assert_eq!(effects(&mut world, &[origin, hit(1)]), vec![(77, [0.0; 3]); 2]);
        // The origin ends with its batch.
        assert_eq!(effects(&mut world, &[hit(u32::MAX)]), vec![(0, [0.0; 3]); 2]);
    }
}
