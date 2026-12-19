//! Deterministic zero-GC Spatial Audio Coalescer & Voice-Budget Engine (`EVT_AUDIO_EMIT`).
//!
//! Prevents Minecraft's ~247-source OpenAL mixer from clipping or starving critical combat cues
//! during 120-missile swarm salvos and fleet broadsides by coalescing, ripple-staggering,
//! distance-muffling, and priority-budgeting (`P0–P3`) audio cues in Rust before crossing JNI.

use glam::Vec3;

use crate::abi::{RawEvent, EVT_AUDIO_EMIT};
use crate::politics::EmpireId;

/// Hard cap on spatial audio cues emitted across JNI per server tick (`D-008`).
pub const MAX_AUDIO_EVENTS_PER_TICK: usize = 48;
/// Hard cap on simultaneous `P2` looping damage/repair emitters per ship per tick.
pub const MAX_P2_LOOPS_PER_SHIP: usize = 6;
/// Spatial coalescing radius (meters) for `P1` combat events on the same ship/world.
pub const P1_COALESCE_RADIUS_SQ: f32 = 8.0 * 8.0;
/// Spatial deduplication radius (meters) for `P2` ship-local loop emitters.
pub const P2_DEDUP_RADIUS_SQ: f32 = 4.0 * 4.0;

/// Canonical 1:1 Sound IDs synchronized with `scripts/generate_audio.py` and `sounds.json`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum SoundId {
    LeviathanCannon = 1,
    LeviathanDistant = 2,
    RailgunFire = 3,
    SwarmMissileLaunch = 4,
    CiwsBurst = 5,
    FlakIntercept = 6,
    ArcaneMissile = 7,
    SpellBeamLoop = 8,
    ShieldHexHit = 9,
    ShieldOverloadShatter = 10,
    ShieldEmpDischarge = 11,
    SteamLeakLoop = 12,
    HoneyLeakLoop = 13,
    BarrelOverheatTick = 14,
    EmpArcCrackle = 15,
    HullDerelictGroan = 16,
    ValveCrank = 17,
    BreechLock = 18,
    CrystalSocket = 19,
    DrydockRepairDwarf = 20,
    DrydockRepairHuman = 21,
    DrydockRepairElf = 22,
    DrydockCompleteHorn = 23,
    AmbientAltitudeCavern = 24,
    AmbientAltitudeCity = 25,
    AmbientAltitudeHighsky = 26,
    ArmorRicochet = 27,
    EraDetonate = 28,
    TorpedoLaunch = 29,
    RadarPing = 30,
    CarrierCatapult = 31,
    AaFlakAirburst = 32,
}

impl SoundId {
    pub const COUNT: usize = 32;

    pub fn from_u8(v: u8) -> Option<Self> {
        match v {
            1 => Some(Self::LeviathanCannon),
            2 => Some(Self::LeviathanDistant),
            3 => Some(Self::RailgunFire),
            4 => Some(Self::SwarmMissileLaunch),
            5 => Some(Self::CiwsBurst),
            6 => Some(Self::FlakIntercept),
            7 => Some(Self::ArcaneMissile),
            8 => Some(Self::SpellBeamLoop),
            9 => Some(Self::ShieldHexHit),
            10 => Some(Self::ShieldOverloadShatter),
            11 => Some(Self::ShieldEmpDischarge),
            12 => Some(Self::SteamLeakLoop),
            13 => Some(Self::HoneyLeakLoop),
            14 => Some(Self::BarrelOverheatTick),
            15 => Some(Self::EmpArcCrackle),
            16 => Some(Self::HullDerelictGroan),
            17 => Some(Self::ValveCrank),
            18 => Some(Self::BreechLock),
            19 => Some(Self::CrystalSocket),
            20 => Some(Self::DrydockRepairDwarf),
            21 => Some(Self::DrydockRepairHuman),
            22 => Some(Self::DrydockRepairElf),
            23 => Some(Self::DrydockCompleteHorn),
            24 => Some(Self::AmbientAltitudeCavern),
            25 => Some(Self::AmbientAltitudeCity),
            26 => Some(Self::AmbientAltitudeHighsky),
            27 => Some(Self::ArmorRicochet),
            28 => Some(Self::EraDetonate),
            29 => Some(Self::TorpedoLaunch),
            30 => Some(Self::RadarPing),
            31 => Some(Self::CarrierCatapult),
            32 => Some(Self::AaFlakAirburst),
            _ => None,
        }
    }

    pub fn event_key(self) -> &'static str {
        match self {
            Self::LeviathanCannon => "weapon.leviathan_cannon",
            Self::LeviathanDistant => "weapon.leviathan_distant",
            Self::RailgunFire => "weapon.railgun_fire",
            Self::SwarmMissileLaunch => "weapon.swarm_missile_launch",
            Self::CiwsBurst => "weapon.ciws_burst",
            Self::FlakIntercept => "weapon.flak_intercept",
            Self::ArcaneMissile => "weapon.arcane_missile",
            Self::SpellBeamLoop => "weapon.spell_beam_loop",
            Self::ShieldHexHit => "shield.hex_hit",
            Self::ShieldOverloadShatter => "shield.overload_shatter",
            Self::ShieldEmpDischarge => "shield.emp_discharge",
            Self::SteamLeakLoop => "damage.steam_leak_loop",
            Self::HoneyLeakLoop => "damage.honey_leak_loop",
            Self::BarrelOverheatTick => "damage.barrel_overheat_tick",
            Self::EmpArcCrackle => "damage.emp_arc_crackle",
            Self::HullDerelictGroan => "damage.hull_derelict_groan",
            Self::ValveCrank => "diegetic.valve_crank",
            Self::BreechLock => "diegetic.breech_lock",
            Self::CrystalSocket => "diegetic.crystal_socket",
            Self::DrydockRepairDwarf => "drydock.repair_dwarf",
            Self::DrydockRepairHuman => "drydock.repair_human",
            Self::DrydockRepairElf => "drydock.repair_elf",
            Self::DrydockCompleteHorn => "drydock.complete_horn",
            Self::AmbientAltitudeCavern => "ambient.altitude_cavern",
            Self::AmbientAltitudeCity => "ambient.altitude_city",
            Self::AmbientAltitudeHighsky => "ambient.altitude_highsky",
            Self::ArmorRicochet => "weapon.armor_ricochet",
            Self::EraDetonate => "weapon.era_detonate",
            Self::TorpedoLaunch => "weapon.torpedo_launch",
            Self::RadarPing => "diegetic.radar_ping",
            Self::CarrierCatapult => "weapon.carrier_catapult",
            Self::AaFlakAirburst => "weapon.aa_flak_airburst",
        }
    }

    pub fn supports_ripple_stagger(self) -> bool {
        matches!(
            self,
            Self::SwarmMissileLaunch | Self::FlakIntercept | Self::CiwsBurst
        )
    }

    pub fn drydock_for_empire(empire: EmpireId) -> Self {
        match empire {
            EmpireId::Koldrun => Self::DrydockRepairDwarf,
            EmpireId::Ilora => Self::DrydockRepairElf,
            EmpireId::Solaric | EmpireId::Independent => Self::DrydockRepairHuman,
        }
    }
}

/// Priority tiers drained strictly in order `P0 -> P1 -> P2 -> P3` within the per-tick voice cap.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
#[repr(u8)]
pub enum AudioPriority {
    P0Critical = 0,
    P1Combat = 1,
    P2ShipLoop = 2,
    P3DistantAmbient = 3,
}

impl AudioPriority {
    pub fn from_u8(v: u8) -> Self {
        match v {
            0 => Self::P0Critical,
            1 => Self::P1Combat,
            2 => Self::P2ShipLoop,
            _ => Self::P3DistantAmbient,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct AudioCue {
    pub sound_id: SoundId,
    pub priority: AudioPriority,
    pub empire_style: EmpireId,
    /// `0` for Overworld coordinates; non-zero for Sable ship-local coordinates.
    pub sub_level_id: u64,
    pub local_pos: [f32; 3],
    /// Gain in `[0.0, 2.0]` (1.0 = nominal).
    pub gain: f32,
    /// Pitch multiplier in `[0.5, 2.0]` (1.0 = nominal).
    pub pitch: f32,
    /// Low-pass occlusion / distance muffle in `[0.0, 1.0]` (0.0 = dry, 1.0 = heavy muffle).
    pub muffle: f32,
    /// Tick delay (`0..=255`) for speed-of-sound distant thunder or swarm salvo stagger.
    pub delay_ticks: u8,
}

impl AudioCue {
    pub fn to_raw_event(self) -> RawEvent {
        RawEvent {
            opcode: EVT_AUDIO_EMIT,
            tag_or_bloc: ((self.priority as u32) << 16)
                | ((self.empire_style as u32) << 8)
                | (self.sound_id as u32),
            primary_u64: self.sub_level_id,
            a: self.local_pos[0].to_bits(),
            b: self.local_pos[1].to_bits(),
            c: self.local_pos[2].to_bits(),
            d: pack_audio_params(self.gain, self.pitch, self.muffle, self.delay_ticks),
        }
    }
}

/// Pack `(gain, pitch, muffle, delay_ticks)` into a single `u32` wire word.
pub fn pack_audio_params(gain: f32, pitch: f32, muffle: f32, delay_ticks: u8) -> u32 {
    let g = if gain.is_finite() {
        (gain.clamp(0.0, 2.0) * 127.5).round() as u32
    } else {
        128
    };
    let p = if pitch.is_finite() {
        (((pitch.clamp(0.5, 2.0) - 0.5) / 1.5) * 255.0).round() as u32
    } else {
        85
    };
    let m = if muffle.is_finite() {
        (muffle.clamp(0.0, 1.0) * 255.0).round() as u32
    } else {
        0
    };
    ((g & 0xFF) << 24) | ((p & 0xFF) << 16) | ((m & 0xFF) << 8) | (delay_ticks as u32)
}

/// Unpack a wire `u32` into `(gain, pitch, muffle, delay_ticks)`.
pub fn unpack_audio_params(packed: u32) -> (f32, f32, f32, u8) {
    let g = ((packed >> 24) & 0xFF) as f32 / 127.5;
    let p = 0.5 + (((packed >> 16) & 0xFF) as f32 / 255.0) * 1.5;
    let m = ((packed >> 8) & 0xFF) as f32 / 255.0;
    let d = (packed & 0xFF) as u8;
    (g, p, m, d)
}

/// Compute speed-of-sound delay (`20 ticks/sec`, `343 m/s`) and low-pass muffle (`0.0..=1.0`)
/// from acoustic distance and intervening solid voxel count.
pub fn compute_distant_muffle_and_delay(distance_m: f32, occluded_voxels: u32) -> (f32, u8) {
    if !distance_m.is_finite() || distance_m <= 0.0 {
        return ((occluded_voxels as f32 * 0.14).clamp(0.0, 0.95), 0);
    }
    let delay_ticks = ((distance_m / 343.0) * 20.0).round().clamp(0.0, 60.0) as u8;
    let dist_muffle = ((distance_m - 64.0) / 360.0).clamp(0.0, 0.78);
    let wall_muffle = (occluded_voxels as f32 * 0.14).clamp(0.0, 0.75);
    let muffle = (dist_muffle + wall_muffle).clamp(0.0, 1.0);
    (muffle, delay_ticks)
}

/// Map remaining shield integrity fraction (`1.0 -> 0.0`) to rising glass/bell pitch (`0.85 -> 1.45`).
pub fn shield_strain_pitch(integrity_fraction: f32) -> f32 {
    if !integrity_fraction.is_finite() {
        return 1.0;
    }
    let f = integrity_fraction.clamp(0.0, 1.0);
    0.85 + (1.0 - f) * 0.60
}

/// Pre-allocated per-tick audio coalescer enforcing strict voice budgets with zero heap churn.
#[derive(Debug)]
pub struct AudioCoalescer {
    p0: Vec<AudioCue>,
    p1: Vec<AudioCue>,
    p2: Vec<AudioCue>,
    p3: Vec<AudioCue>,
}

impl Default for AudioCoalescer {
    fn default() -> Self {
        Self::new()
    }
}

impl AudioCoalescer {
    pub fn new() -> Self {
        Self {
            p0: Vec::with_capacity(MAX_AUDIO_EVENTS_PER_TICK),
            p1: Vec::with_capacity(MAX_AUDIO_EVENTS_PER_TICK),
            p2: Vec::with_capacity(MAX_AUDIO_EVENTS_PER_TICK),
            p3: Vec::with_capacity(MAX_AUDIO_EVENTS_PER_TICK),
        }
    }

    pub fn clear(&mut self) {
        self.p0.clear();
        self.p1.clear();
        self.p2.clear();
        self.p3.clear();
    }

    /// Enqueue a cue with finite sanitization and spatial/ripple coalescing.
    /// Returns `true` if any non-finite input was rejected/sanitized.
    pub fn push(&mut self, mut cue: AudioCue) -> bool {
        let mut sanitized = false;
        if !(cue.local_pos[0].is_finite()
            && cue.local_pos[1].is_finite()
            && cue.local_pos[2].is_finite())
        {
            return true;
        }
        if !cue.gain.is_finite() {
            cue.gain = 1.0;
            sanitized = true;
        } else {
            cue.gain = cue.gain.clamp(0.0, 2.0);
        }
        if !cue.pitch.is_finite() {
            cue.pitch = 1.0;
            sanitized = true;
        } else {
            cue.pitch = cue.pitch.clamp(0.5, 2.0);
        }
        if !cue.muffle.is_finite() {
            cue.muffle = 0.0;
            sanitized = true;
        } else {
            cue.muffle = cue.muffle.clamp(0.0, 1.0);
        }

        let pos = Vec3::from_array(cue.local_pos);
        match cue.priority {
            AudioPriority::P0Critical => {
                if self.p0.len() < MAX_AUDIO_EVENTS_PER_TICK {
                    self.p0.push(cue);
                }
            }
            AudioPriority::P1Combat => {
                let mut nearby_count = 0u8;
                let mut merge_idx: Option<usize> = None;
                for (i, existing) in self.p1.iter().enumerate() {
                    if existing.sub_level_id == cue.sub_level_id
                        && existing.sound_id == cue.sound_id
                        && Vec3::from_array(existing.local_pos).distance_squared(pos)
                            <= P1_COALESCE_RADIUS_SQ
                    {
                        nearby_count = nearby_count.saturating_add(1);
                        merge_idx = Some(i);
                    }
                }
                if cue.sound_id.supports_ripple_stagger() && nearby_count > 0 && nearby_count < 3 {
                    // Preserve swarm salvo feel by staggering up to 3 nearby launches by 1 tick each.
                    cue.delay_ticks = cue.delay_ticks.saturating_add(nearby_count);
                    cue.pitch = (cue.pitch + nearby_count as f32 * 0.04).clamp(0.5, 2.0);
                    if self.p1.len() < MAX_AUDIO_EVENTS_PER_TICK {
                        self.p1.push(cue);
                    }
                } else if let Some(idx) = merge_idx {
                    let base = self.p1[idx].gain.max(cue.gain);
                    self.p1[idx].gain = base.max((base + 0.15).min(1.6));
                } else if self.p1.len() < MAX_AUDIO_EVENTS_PER_TICK {
                    self.p1.push(cue);
                }
            }
            AudioPriority::P2ShipLoop => {
                let mut ship_loops = 0usize;
                for existing in &mut self.p2 {
                    if existing.sub_level_id == cue.sub_level_id {
                        ship_loops += 1;
                        if existing.sound_id == cue.sound_id
                            && Vec3::from_array(existing.local_pos).distance_squared(pos)
                                <= P2_DEDUP_RADIUS_SQ
                        {
                            existing.gain = existing.gain.max(cue.gain);
                            return sanitized;
                        }
                    }
                }
                if ship_loops < MAX_P2_LOOPS_PER_SHIP && self.p2.len() < MAX_AUDIO_EVENTS_PER_TICK {
                    self.p2.push(cue);
                }
            }
            AudioPriority::P3DistantAmbient => {
                for existing in &mut self.p3 {
                    if existing.sub_level_id == cue.sub_level_id
                        && existing.sound_id == cue.sound_id
                        && Vec3::from_array(existing.local_pos).distance_squared(pos)
                            <= P1_COALESCE_RADIUS_SQ * 4.0
                    {
                        existing.gain = existing.gain.max(cue.gain);
                        return sanitized;
                    }
                }
                if self.p3.len() < MAX_AUDIO_EVENTS_PER_TICK {
                    self.p3.push(cue);
                }
            }
        }
        sanitized
    }

    /// Drain cues strictly in `P0 -> P1 -> P2 -> P3` order up to `MAX_AUDIO_EVENTS_PER_TICK`.
    pub fn drain_budgeted_into(&mut self, out: &mut Vec<RawEvent>) -> usize {
        let mut emitted = 0usize;
        'drain: for bucket in [&self.p0, &self.p1, &self.p2, &self.p3] {
            for cue in bucket {
                if emitted >= MAX_AUDIO_EVENTS_PER_TICK {
                    break 'drain;
                }
                out.push(cue.to_raw_event());
                emitted += 1;
            }
        }
        self.clear();
        emitted
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn audio_params_pack_and_unpack_accurately() {
        let packed = pack_audio_params(1.25, 1.40, 0.50, 14);
        let (g, p, m, d) = unpack_audio_params(packed);
        assert!((g - 1.25).abs() < 0.02);
        assert!((p - 1.40).abs() < 0.02);
        assert!((m - 0.50).abs() < 0.02);
        assert_eq!(d, 14);
    }

    #[test]
    fn swarm_salvo_staggers_into_three_ripple_voices_instead_of_clipping() {
        let mut coalescer = AudioCoalescer::new();
        for i in 0..24 {
            let sanitized = coalescer.push(AudioCue {
                sound_id: SoundId::SwarmMissileLaunch,
                priority: AudioPriority::P1Combat,
                empire_style: EmpireId::Solaric,
                sub_level_id: 77,
                local_pos: [1.0 + (i as f32) * 0.1, 2.0, 0.0],
                gain: 0.9,
                pitch: 1.0,
                muffle: 0.0,
                delay_ticks: 0,
            });
            assert!(!sanitized);
        }
        let mut events = Vec::new();
        let emitted = coalescer.drain_budgeted_into(&mut events);
        assert_eq!(emitted, 3, "24 clustered swarm launches must ripple into 3 staggered voices");
        assert_eq!(unpack_audio_params(events[0].d).3, 0);
        assert_eq!(unpack_audio_params(events[1].d).3, 1);
        assert_eq!(unpack_audio_params(events[2].d).3, 2);
    }

    #[test]
    fn p0_critical_cues_never_starve_under_fleet_flood() {
        let mut coalescer = AudioCoalescer::new();
        // Flood 40 P1 and 40 P3 events at spaced locations first.
        for i in 0..40 {
            coalescer.push(AudioCue {
                sound_id: SoundId::ShieldHexHit,
                priority: AudioPriority::P1Combat,
                empire_style: EmpireId::Ilora,
                sub_level_id: 1,
                local_pos: [i as f32 * 25.0, 0.0, 0.0],
                gain: 0.8,
                pitch: 1.0,
                muffle: 0.0,
                delay_ticks: 0,
            });
            coalescer.push(AudioCue {
                sound_id: SoundId::LeviathanDistant,
                priority: AudioPriority::P3DistantAmbient,
                empire_style: EmpireId::Koldrun,
                sub_level_id: 0,
                local_pos: [i as f32 * 50.0, 120.0, 0.0],
                gain: 0.7,
                pitch: 1.0,
                muffle: 0.6,
                delay_ticks: 12,
            });
        }
        // Push 4 critical P0 cues AFTER the flood.
        for i in 0..4 {
            coalescer.push(AudioCue {
                sound_id: SoundId::ShieldOverloadShatter,
                priority: AudioPriority::P0Critical,
                empire_style: EmpireId::Ilora,
                sub_level_id: 99,
                local_pos: [i as f32, 0.0, 0.0],
                gain: 1.0,
                pitch: 1.0,
                muffle: 0.0,
                delay_ticks: 0,
            });
        }
        let mut events = Vec::new();
        let emitted = coalescer.drain_budgeted_into(&mut events);
        assert_eq!(emitted, MAX_AUDIO_EVENTS_PER_TICK);
        for ev in &events[..4] {
            assert_eq!(ev.opcode, EVT_AUDIO_EMIT);
            assert_eq!(ev.tag_or_bloc & 0xFF, SoundId::ShieldOverloadShatter as u32);
            assert_eq!((ev.tag_or_bloc >> 16) & 0xFF, AudioPriority::P0Critical as u32);
        }
    }

    #[test]
    fn p2_ship_loops_respect_per_ship_cap_and_nan_is_rejected() {
        let mut coalescer = AudioCoalescer::new();
        assert!(coalescer.push(AudioCue {
            sound_id: SoundId::SteamLeakLoop,
            priority: AudioPriority::P2ShipLoop,
            empire_style: EmpireId::Solaric,
            sub_level_id: 5,
            local_pos: [f32::NAN, 0.0, 0.0],
            gain: 1.0,
            pitch: 1.0,
            muffle: 0.0,
            delay_ticks: 0,
        }));
        for i in 0..12 {
            coalescer.push(AudioCue {
                sound_id: SoundId::SteamLeakLoop,
                priority: AudioPriority::P2ShipLoop,
                empire_style: EmpireId::Solaric,
                sub_level_id: 5,
                local_pos: [i as f32 * 10.0, 0.0, 0.0],
                gain: 0.85,
                pitch: 1.0,
                muffle: 0.0,
                delay_ticks: 0,
            });
        }
        let mut events = Vec::new();
        assert_eq!(coalescer.drain_budgeted_into(&mut events), MAX_P2_LOOPS_PER_SHIP);
    }

    #[test]
    fn shield_strain_and_distant_thunder_math_behaves_physically() {
        assert!(shield_strain_pitch(0.1) > shield_strain_pitch(0.9));
        let (muffle_near, delay_near) = compute_distant_muffle_and_delay(20.0, 0);
        let (muffle_far, delay_far) = compute_distant_muffle_and_delay(343.0, 3);
        assert_eq!(delay_near, 1);
        assert_eq!(delay_far, 20);
        assert!(muffle_far > muffle_near + 0.5);
    }

    #[test]
    fn exhaustive_sound_ids_nan_sanitization_and_p1_gain_preservation() {
        assert_eq!(SoundId::from_u8(0), None);
        assert_eq!(SoundId::from_u8((SoundId::COUNT as u8) + 1), None);
        for id in 1..=(SoundId::COUNT as u8) {
            let sid = SoundId::from_u8(id).expect("all canonical SoundIds must resolve");
            assert!(!sid.event_key().is_empty());
        }

        // Non-finite pack & math helpers fall back deterministically without NaN.
        let packed = pack_audio_params(f32::NAN, f32::INFINITY, f32::NEG_INFINITY, 0);
        assert_eq!(packed, (128 << 24) | (85 << 16));
        assert_eq!(shield_strain_pitch(f32::NAN), 1.0);
        let (m_nan, d_nan) = compute_distant_muffle_and_delay(f32::NAN, 2);
        assert!(m_nan.is_finite() && d_nan == 0);

        // Non-finite scalar fields in AudioCoalescer are sanitized and flagged; P1 merge preserves louder cue.
        let mut coalescer = AudioCoalescer::new();
        assert!(coalescer.push(AudioCue {
            sound_id: SoundId::ShieldHexHit,
            priority: AudioPriority::P1Combat,
            empire_style: EmpireId::Ilora,
            sub_level_id: 10,
            local_pos: [0.0, 0.0, 0.0],
            gain: f32::NAN,
            pitch: f32::INFINITY,
            muffle: f32::NEG_INFINITY,
            delay_ticks: 0,
        }));
        assert!(!coalescer.push(AudioCue {
            sound_id: SoundId::ShieldHexHit,
            priority: AudioPriority::P1Combat,
            empire_style: EmpireId::Ilora,
            sub_level_id: 10,
            local_pos: [1.0, 0.0, 0.0],
            gain: 1.9,
            pitch: 1.0,
            muffle: 0.0,
            delay_ticks: 0,
        }));
        assert!(!coalescer.push(AudioCue {
            sound_id: SoundId::ShieldHexHit,
            priority: AudioPriority::P1Combat,
            empire_style: EmpireId::Ilora,
            sub_level_id: 10,
            local_pos: [1.0, 0.0, 0.0],
            gain: 0.2,
            pitch: 1.0,
            muffle: 0.0,
            delay_ticks: 0,
        }));
        let mut events = Vec::new();
        assert_eq!(coalescer.drain_budgeted_into(&mut events), 1);
        let (g, p, m, _) = unpack_audio_params(events[0].d);
        assert!((g - 1.9).abs() < 0.02, "P1 merge must never reduce a louder 1.9 cue");
        assert!((p - 1.0).abs() < 0.02);
        assert!(m < 0.02);
    }
}
