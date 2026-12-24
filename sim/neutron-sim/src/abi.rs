//! Versioned binary wire layout shared between Rust (`neutron-ffi`) and Java (`NativeSimBridge`).
//!
//! It appends fixed 32-byte batched `SimCommand` slots after `StepInputHeader` in the reusable
//! input `ByteBuffer`, and fixed 32-byte `SimEvent` slots after `StepOutputHeader` in the reusable
//! output `ByteBuffer`—covering macro empire/market/bubble commands, ship subsystem damage/valves,
//! animated Blueprint Drydock repair, sub-block ERA/durability armor impacts, typed energy fields,
//! armored sky-torpedoes, APHE/Close/Timed shell fuses, ballistic fire-control, carrier strike wings,
//! layered AA, bounded `<= 200 ms` server lag compensation, GPU VFX, and priority-budgeted spatial
//! audio (`EVT_AUDIO_EMIT`) with zero per-entity JNI calls (D-002).

pub const ABI_VERSION: u32 = 19;

/// Fixed 32-byte input header placed at the start of the reusable direct `ByteBuffer` each tick.
#[derive(Debug, Clone, Copy, PartialEq)]
#[repr(C)]
pub struct StepInputHeader {
    pub abi_version: u32,
    pub _pad0: u32,
    pub tick: u64,
    pub dt_seconds: f32,
    pub command_count: u32,
    pub flags: u32,
    pub _reserved: u32,
}

/// Fixed 40-byte output header written back into the reusable direct `ByteBuffer` each tick.
#[derive(Debug, Clone, Copy, PartialEq)]
#[repr(C)]
pub struct StepOutputHeader {
    pub abi_version: u32,
    pub status_code: u32,
    pub step_micros: u32,
    pub active_missiles: u32,
    pub active_shields: u32,
    pub active_fluid_vessels: u32,
    pub event_count: u32,
    pub nan_sanitized_count: u32,
    pub state_hash: u64,
}

pub const STATUS_OK: u32 = 0;
pub const STATUS_ABI_MISMATCH: u32 = 1;
pub const STATUS_BUFFER_TOO_SMALL: u32 = 2;
pub const STATUS_PANIC_RECOVERED: u32 = 3;
pub const STATUS_INVALID_WORLD: u32 = 4;
pub const STATUS_EVENT_OVERFLOW: u32 = 5;

pub const MAX_COMMANDS_PER_TICK: usize = 4096;
pub const MAX_SNAPSHOT_BYTES: usize = 16 * 1024 * 1024;
pub const MAX_TRADE_QTY: u32 = 10_000;
pub const MAX_SHIPS: usize = 256;

/// `StepInputHeader::flags` bit: execute batched commands & emit events without advancing physics time.
pub const FLAG_COMMANDS_ONLY: u32 = 1;

// --- Batched 32-byte Command Opcodes (Java -> Rust) ---
pub const CMD_STEP_MACRO_HOURS: u32 = 1;
pub const CMD_PLAYER_BUBBLE_POS: u32 = 2;
pub const CMD_MARKET_TRADE: u32 = 3;
pub const CMD_EVAL_SALVAGE: u32 = 4;
pub const CMD_REGISTER_CANONICAL_SHIP: u32 = 5;
pub const CMD_SHIP_LOCALIZED_HIT: u32 = 6;
pub const CMD_SHIP_TOGGLE_VALVE: u32 = 7;
pub const CMD_DRYDOCK_REPAIR_STEP: u32 = 8;
pub const CMD_EMIT_AUDIO_CUE: u32 = 9;
pub const CMD_EVAL_ARMOR_IMPACT: u32 = 10;
pub const CMD_SOLVE_FIRE_CONTROL: u32 = 12;
pub const CMD_EVAL_TORPEDO_INTERCEPT: u32 = 13;
pub const CMD_EVAL_SHELL_FUSE: u32 = 14;
pub const CMD_EVAL_AA_ENGAGEMENT: u32 = 15;
pub const CMD_LAUNCH_STRIKE_WING: u32 = 16;
pub const CMD_RECORD_SHIP_POSE: u32 = 17;
pub const CMD_LAG_COMP_RAYCAST: u32 = 18;
/// Where the rest of the batch emits effects that belong to no mounted ship.
pub const CMD_SET_EFFECT_ORIGIN: u32 = 19;
pub const SHIELD_MAKER_PROJECTOR: u32 = 0;
pub const SHIELD_MAKER_FIORWING: u32 = 1;
// Shields. A batch first says what changed about projectors, then what is shot, then what explodes. Every position counts
// from the corner of the shield's own block, so it is as exact at the border of the world as at its origin.
/// Id; space, block (3 words), `type | aboard a ship << 8 | maker << 16`. A space is one ship or the ground of one dimension.
pub const CMD_SHIELD_PLACE: u32 = 20;
/// Broken, full strength when it was saved, unused; strength, seconds until it recharges and until it comes back.
pub const CMD_SHIELD_RESTORE: u32 = 21;
pub const CMD_SHIELD_POWER: u32 = 22;
pub const CMD_SHIELD_TUNE: u32 = 23;
pub const CMD_SHIELD_REMOVE: u32 = 24;
/// Forgets every shield and helper. The blocks that are loaded place theirs again.
pub const CMD_SHIELDS_CLEAR: u32 = 25;
/// Id; space, block (3 words), bonus, aboard a ship.
pub const CMD_SHIELD_HELPER: u32 = 26;
/// Opens a shot: tag; kind of damage, damage, unit, share of the way after which something else stops it. The paths that
/// follow are the same flight as seen from each shield it may meet. The first shield it enters takes all of it.
pub const CMD_SHOT: u32 = 27;
/// Shield id, as seen from its block; or the number of a ship, as seen from the middle of the oval round her; from, to. Shields and
/// spaces share one row of numbers. Of the projectors of a ship the first that stands takes the hit.
pub const CMD_SHOT_PATH: u32 = 28;
/// Opens an explosion: tag; reach, damage in its middle, unit.
pub const CMD_BLAST: u32 = 29;
/// Shield id or number of a ship, as for a path; middle of the explosion.
pub const CMD_BLAST_AT: u32 = 30;
/// The paths after this one are only a part of the shot's flight: from this share of the way to that. A shield that turns
/// with its ship moves on an arc, which is sent as a few straight pieces.
pub const CMD_SHOT_PART: u32 = 31;
/// The last command of a batch: more paths of the open shot come in the next one, and only then does it land.
pub const CMD_SHOT_HOLD: u32 = 32;
/// Shield id; middle, half its length along each axis: a smooth oval. Without it a shield is the ball of its maker.
pub const CMD_SHIELD_OVAL: u32 = 33;
/// Shield id; whether it is a body with flat faces of the same half lengths instead of the smooth oval, see `shield_gem.rs`.
pub const CMD_SHIELD_GEM: u32 = 34;
// Whatever was fired and flies, see `flights.rs`. A batch first says how ships move, then what was found on each way, then
// what is launched. A place in the world is a block (3 words) and an offset from its corner, so it is exact everywhere.
/// Space; block, offset: the middle that the ship turns around. Its motion follows.
pub const CMD_SHIP_MIDDLE: u32 = 40;
/// Space; speed in blocks per second, turn in radians per second, both along the axes of the world.
pub const CMD_SHIP_MOTION: u32 = 41;
/// The caller's number for this launch; space of the gun, block of the muzzle, `gun | shell << 8`, number of the gun. A
/// missile has its own number instead of the gun's, no shell, [`IS_MISSILE`], and from bit 17 on how many blocks it stays
/// clear of its ship.
pub const CMD_LAUNCH: u32 = 42;
/// The target of a missile, for a shell 0; offset of the muzzle, direction of the bore. This one launches.
pub const CMD_LAUNCH_FROM: u32 = 43;
/// Slot of a round; generation, share of its way that was looked along, whether nothing is loaded beyond. What was found
/// there follows, in any order.
pub const CMD_LOOK: u32 = 44;
/// Space; block, `material | plate << 8 | it is the round's own gun << 16`, the side that is met (see `pack_normal`), share.
/// A material that is not in the table breaks for nothing.
pub const CMD_FOUND_BLOCK: u32 = 45;
/// The caller's number of a body; share.
pub const CMD_FOUND_BODY: u32 = 46;
/// The shields after this one see only a part of the way: from this share to that.
pub const CMD_FOUND_PART: u32 = 47;
/// Shield id or number of a ship, as for a path; the way from, to, counted from the middle of the block or oval.
pub const CMD_FOUND_SHIELD: u32 = 48;
/// The caller's number of a target; block, offset: where missiles aim. Its motion follows. Every target that something flies
/// at comes in every batch, before the looks.
pub const CMD_TARGET: u32 = 49;
/// The number; speed in blocks per second.
pub const CMD_TARGET_MOTION: u32 = 50;
pub const CMD_FLIGHT_FIRST: u32 = CMD_SHIP_MIDDLE;
pub const CMD_FLIGHT_LAST: u32 = CMD_TARGET_MOTION;
/// In [`CMD_LAUNCH`].
pub const IS_MISSILE: u32 = 1 << 16;
/// Most rounds in the air at once.
pub const MAX_FLIGHTS: usize = 1024;

/// Damage counts in Minecraft's half hearts instead of the simulation's own unit.
pub const IN_HALF_HEARTS: u32 = 1;

// --- Batched 32-byte Event Opcodes (Rust -> Java) ---
pub const EVT_HYDRATE_FLEET_ACTOR: u32 = 1;
pub const EVT_DEHYDRATE_FLEET_ACTOR: u32 = 2;
pub const EVT_MARKET_TRADE_RESULT: u32 = 3;
pub const EVT_SALVAGE_RESULT: u32 = 4;
pub const EVT_SHIP_DAMAGE_REPORT: u32 = 5;
pub const EVT_DRYDOCK_PROGRESS: u32 = 6;
pub const EVT_VFX_EMIT: u32 = 7;
pub const EVT_AUDIO_EMIT: u32 = 8;
pub const EVT_ARMOR_IMPACT_RESULT: u32 = 9;
pub const EVT_FIRE_CONTROL_SOLUTION: u32 = 11;
pub const EVT_TORPEDO_STATUS: u32 = 12;
pub const EVT_SHELL_FUSE_RESULT: u32 = 13;
pub const EVT_AA_ENGAGEMENT_RESULT: u32 = 14;
pub const EVT_STRIKE_WING_STATUS: u32 = 15;
pub const EVT_LAG_COMP_HIT_RESULT: u32 = 16;
/// Tag of the shot or blast; `flags << 32 | shield id` with bounced 1, reflected 2, broke 4, by a round of our
/// own 8, and then the tag is that round's, and how heavy it is, of 255, `<< 16`, and which part it took of what the shield had
/// left, of 255, `<< 24`, and which of the flat faces of a dwarven one was hit `<< 8`; where it was hit, from the shield's block; share of the shot's way.
pub const EVT_SHIELD_HIT: u32 = 17;
/// Shield id; its step of strength. The exact values are in the mirror.
pub const EVT_SHIELD_STATE: u32 = 18;
/// Id of a shield (`a` = 0) or helper (`a` = 1) there is no room for; how many there can be.
pub const EVT_SHIELD_REFUSED: u32 = 19;

/// Where a round is: slot; `generation << 32 | slot`; block (3 words), `gun | shell << 8 | still in its own gun << 16
/// | missile << 17 | its motor burns << 18`. A missile has its own number instead of the gun's.
pub const EVT_FLIGHT: u32 = 40;
/// Its way in the next tick: slot; offset x and y, z; the way. Comes right behind [`EVT_FLIGHT`], and in the order to look.
pub const EVT_FLIGHT_WAY: u32 = 41;
/// The caller's number; the round as in [`EVT_FLIGHT`], or all ones in the lower half if there is none; push on the gun in
/// newton seconds, speed of the round.
pub const EVT_LAUNCHED: u32 = 42;
/// Space; the round; block, share.
pub const EVT_BLOCK_BROKEN: u32 = 43;
/// The caller's number of the body; the round; damage, speed of the round.
pub const EVT_BODY_HIT: u32 = 44;
/// Slot; the round; its new speed, share.
pub const EVT_FLIGHT_BOUNCED: u32 = 45;
/// Slot; `generation << 32 | why`; how far it came from where the tick began, share.
pub const EVT_FLIGHT_OVER: u32 = 46;
/// Attitude of a missile right behind [`EVT_FLIGHT_WAY`]: slot; handle; packed nose normal, packed jet exhaust normal,
/// thrust share (`0..=1` as `f32::to_bits`), unused.
pub const EVT_FLIGHT_ATTITUDE: u32 = 47;
pub const OVER_STOPPED: u32 = 1;
pub const OVER_SHIELD: u32 = 2;
/// It left the world that is loaded.
pub const OVER_LOST: u32 = 3;
pub const OVER_OLD: u32 = 4;
/// A missile burst there.
pub const OVER_BURST: u32 = 5;

/// The exact state of every shield, sorted by id, behind a header with their number. The caller keeps it to save blocks.
pub const MIRROR_HEADER: usize = 8;
/// Id; strength; full strength; seconds until it recharges; seconds until it comes back; broken.
pub const MIRROR_ENTRY: usize = 24;

/// Fixed 32-byte command record placed sequentially after `StepInputHeader`.
/// Layout (all little-endian):
/// - `[0..4]`: `opcode: u32`
/// - `[4..8]`: `tag: u32` (caller correlation ID)
/// - `[8..12]`: `p0: u32`
/// - `[12..16]`: `p1: u32`
/// - `[16..20]`: `p2: u32` (or `f32::to_bits`)
/// - `[20..24]`: `p3: u32` (or `f32::to_bits`)
/// - `[24..28]`: `p4: u32` (or `f32::to_bits`)
/// - `[28..32]`: `p5: u32` (or `f32::to_bits`)
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct RawCommand {
    pub opcode: u32,
    pub tag: u32,
    pub p0: u32,
    pub p1: u32,
    pub p2: u32,
    pub p3: u32,
    pub p4: u32,
    pub p5: u32,
}

impl RawCommand {
    pub const SIZE: usize = 32;

    pub fn from_le_bytes(bytes: &[u8]) -> Option<Self> {
        if bytes.len() < Self::SIZE {
            return None;
        }
        Some(Self {
            opcode: u32::from_le_bytes(bytes[0..4].try_into().ok()?),
            tag: u32::from_le_bytes(bytes[4..8].try_into().ok()?),
            p0: u32::from_le_bytes(bytes[8..12].try_into().ok()?),
            p1: u32::from_le_bytes(bytes[12..16].try_into().ok()?),
            p2: u32::from_le_bytes(bytes[16..20].try_into().ok()?),
            p3: u32::from_le_bytes(bytes[20..24].try_into().ok()?),
            p4: u32::from_le_bytes(bytes[24..28].try_into().ok()?),
            p5: u32::from_le_bytes(bytes[28..32].try_into().ok()?),
        })
    }

    pub fn to_le_bytes(self) -> [u8; Self::SIZE] {
        let mut out = [0u8; Self::SIZE];
        out[0..4].copy_from_slice(&self.opcode.to_le_bytes());
        out[4..8].copy_from_slice(&self.tag.to_le_bytes());
        out[8..12].copy_from_slice(&self.p0.to_le_bytes());
        out[12..16].copy_from_slice(&self.p1.to_le_bytes());
        out[16..20].copy_from_slice(&self.p2.to_le_bytes());
        out[20..24].copy_from_slice(&self.p3.to_le_bytes());
        out[24..28].copy_from_slice(&self.p4.to_le_bytes());
        out[28..32].copy_from_slice(&self.p5.to_le_bytes());
        out
    }

    pub fn step_macro_hours(tag: u32, hours: u32) -> Self {
        Self {
            opcode: CMD_STEP_MACRO_HOURS,
            tag,
            p0: hours,
            p1: 0,
            p2: 0,
            p3: 0,
            p4: 0,
            p5: 0,
        }
    }

    pub fn player_bubble_pos(
        tag: u32,
        x: f32,
        y: f32,
        z: f32,
        hydrate_radius: f32,
        dehydrate_radius: f32,
    ) -> Self {
        Self {
            opcode: CMD_PLAYER_BUBBLE_POS,
            tag,
            p0: x.to_bits(),
            p1: y.to_bits(),
            p2: z.to_bits(),
            p3: hydrate_radius.to_bits(),
            p4: dehydrate_radius.to_bits(),
            p5: 0,
        }
    }

    pub fn market_trade(
        tag: u32,
        city_idx: u32,
        commodity_id: u32,
        qty: u32,
        player_standing: i32,
        is_sell: bool,
    ) -> Self {
        Self {
            opcode: CMD_MARKET_TRADE,
            tag,
            p0: city_idx,
            p1: commodity_id,
            p2: qty,
            p3: player_standing as u32,
            p4: u32::from(is_sell),
            p5: 0,
        }
    }

    pub fn eval_salvage(
        tag: u32,
        base_ship_value: u64,
        hull_fraction: f32,
        emp_disabled: bool,
    ) -> Self {
        Self {
            opcode: CMD_EVAL_SALVAGE,
            tag,
            p0: base_ship_value as u32,
            p1: (base_ship_value >> 32) as u32,
            p2: hull_fraction.to_bits(),
            p3: u32::from(emp_disabled),
            p4: 0,
            p5: 0,
        }
    }

    pub fn register_canonical_ship(tag: u32, sub_level_id: u64, empire_style: u32) -> Self {
        Self {
            opcode: CMD_REGISTER_CANONICAL_SHIP,
            tag,
            p0: sub_level_id as u32,
            p1: (sub_level_id >> 32) as u32,
            p2: empire_style,
            p3: 0,
            p4: 0,
            p5: 0,
        }
    }

    pub fn ship_localized_hit(
        tag: u32,
        ship_idx: u32,
        x: f32,
        y: f32,
        z: f32,
        radius: f32,
        damage: f32,
    ) -> Self {
        Self {
            opcode: CMD_SHIP_LOCALIZED_HIT,
            tag,
            p0: ship_idx,
            p1: x.to_bits(),
            p2: y.to_bits(),
            p3: z.to_bits(),
            p4: radius.to_bits(),
            p5: damage.to_bits(),
        }
    }

    pub fn ship_toggle_valve(tag: u32, ship_idx: u32, node_idx: u32, closed: bool) -> Self {
        Self {
            opcode: CMD_SHIP_TOGGLE_VALVE,
            tag,
            p0: ship_idx,
            p1: node_idx,
            p2: u32::from(closed),
            p3: 0,
            p4: 0,
            p5: 0,
        }
    }

    pub fn drydock_repair_step(tag: u32, ship_idx: u32, max_ops: u32) -> Self {
        Self {
            opcode: CMD_DRYDOCK_REPAIR_STEP,
            tag,
            p0: ship_idx,
            p1: max_ops,
            p2: 0,
            p3: 0,
            p4: 0,
            p5: 0,
        }
    }

    #[allow(clippy::too_many_arguments)]
    pub fn emit_audio_cue(
        sound_id: u8,
        priority: u8,
        empire_style: u8,
        sub_level_id: u64,
        x: f32,
        y: f32,
        z: f32,
        packed_params: u32,
    ) -> Self {
        Self {
            opcode: CMD_EMIT_AUDIO_CUE,
            tag: ((priority as u32) << 16) | ((empire_style as u32) << 8) | (sound_id as u32),
            p0: sub_level_id as u32,
            p1: (sub_level_id >> 32) as u32,
            p2: x.to_bits(),
            p3: y.to_bits(),
            p4: z.to_bits(),
            p5: packed_params,
        }
    }

    pub fn set_effect_origin(sub_level_id: u64, x: f32, y: f32, z: f32) -> Self {
        Self {
            opcode: CMD_SET_EFFECT_ORIGIN,
            tag: 0,
            p0: sub_level_id as u32,
            p1: (sub_level_id >> 32) as u32,
            p2: x.to_bits(),
            p3: y.to_bits(),
            p4: z.to_bits(),
            p5: 0,
        }
    }

    #[allow(clippy::too_many_arguments)]
    pub fn eval_armor_impact(
        tag: u32,
        material_id: u8,
        damage_kind: u8,
        empire_style: u8,
        thickness: u8,
        durability: u8,
        reactive_armed: bool,
        spall_liner: bool,
        is_tandem: bool,
        impact_angle_deg: f32,
        caliber_mm: f32,
        penetration: f32,
        raw_damage: f32,
        ship_idx: u32,
    ) -> Self {
        let p0 = (material_id as u32)
            | ((damage_kind as u32) << 8)
            | (((empire_style & 0x0F) as u32) << 16)
            | (((thickness & 0x03) as u32) << 20)
            | (((durability & 0x0F) as u32) << 22)
            | (u32::from(reactive_armed) << 26)
            | (u32::from(spall_liner) << 27)
            | (u32::from(is_tandem) << 28);
        Self {
            opcode: CMD_EVAL_ARMOR_IMPACT,
            tag,
            p0,
            p1: impact_angle_deg.to_bits(),
            p2: caliber_mm.to_bits(),
            p3: penetration.to_bits(),
            p4: raw_damage.to_bits(),
            p5: ship_idx,
        }
    }

    fn with(opcode: u32, tag: u32, [p0, p1, p2, p3, p4, p5]: [u32; 6]) -> Self {
        Self { opcode, tag, p0, p1, p2, p3, p4, p5 }
    }

    pub(crate) fn first_pos(&self) -> glam::Vec3 {
        glam::Vec3::from_array([self.p0, self.p1, self.p2].map(f32::from_bits))
    }

    pub(crate) fn last_pos(&self) -> glam::Vec3 {
        glam::Vec3::from_array([self.p3, self.p4, self.p5].map(f32::from_bits))
    }

    pub(crate) fn block(&self) -> [i32; 3] {
        [self.p1, self.p2, self.p3].map(|v| v as i32)
    }

    pub fn shield_place(id: u32, space: u32, aboard: bool, block: [i32; 3], shield_type: u32) -> Self {
        let [x, y, z] = block.map(|v| v as u32);
        Self::with(CMD_SHIELD_PLACE, id, [space, x, y, z, shield_type | u32::from(aboard) << 8, 0])
    }

    /// For a [`Self::shield_place`]: what makes this shield.
    pub fn made_by(self, maker: u32) -> Self {
        Self { p4: self.p4 | maker << 16, ..self }
    }

    /// By its share of the full strength.
    pub fn shield_restore(id: u32, share: f32, quiet_timer: f32, overload_timer: f32, broken: bool) -> Self {
        Self::shield_restore_exact(id, share, 1.0, quiet_timer, overload_timer, broken)
    }

    pub fn shield_restore_exact(id: u32, strength: f32, full: f32, quiet_timer: f32, overload_timer: f32, broken: bool) -> Self {
        Self::with(CMD_SHIELD_RESTORE, id, [u32::from(broken), full.to_bits(), 0, strength.to_bits(), quiet_timer.to_bits(), overload_timer.to_bits()])
    }

    pub fn shield_power(id: u32, power: f32) -> Self {
        Self::with(CMD_SHIELD_POWER, id, [power.to_bits(), 0, 0, 0, 0, 0])
    }

    pub fn shield_tune(id: u32, shield_type: u32) -> Self {
        Self::with(CMD_SHIELD_TUNE, id, [shield_type, 0, 0, 0, 0, 0])
    }

    pub fn shield_remove(id: u32) -> Self {
        Self::with(CMD_SHIELD_REMOVE, id, [0; 6])
    }

    pub fn shields_clear() -> Self {
        Self::with(CMD_SHIELDS_CLEAR, 0, [0; 6])
    }

    pub fn shield_helper(id: u32, space: u32, aboard: bool, block: [i32; 3], bonus: f32) -> Self {
        let [x, y, z] = block.map(|v| v as u32);
        Self::with(CMD_SHIELD_HELPER, id, [space, x, y, z, bonus.to_bits(), u32::from(aboard)])
    }

    pub fn shot(tag: u32, damage_kind: u32, damage: f32, unit: u32, limit: f32) -> Self {
        Self::with(CMD_SHOT, tag, [damage_kind, damage.to_bits(), unit, limit.to_bits(), 0, 0])
    }

    pub fn shot_path(id: u32, from: glam::Vec3, to: glam::Vec3) -> Self {
        let ([a, b, c], [d, e, f]) = (from.to_array().map(f32::to_bits), to.to_array().map(f32::to_bits));
        Self::with(CMD_SHOT_PATH, id, [a, b, c, d, e, f])
    }

    fn words(block: [i32; 3], v: glam::Vec3) -> [u32; 6] {
        let ([a, b, c], [d, e, f]) = (block.map(|v| v as u32), v.to_array().map(f32::to_bits));
        [a, b, c, d, e, f]
    }

    fn vectors(v: glam::Vec3, w: glam::Vec3) -> [u32; 6] {
        let ([a, b, c], [d, e, f]) = (v.to_array().map(f32::to_bits), w.to_array().map(f32::to_bits));
        [a, b, c, d, e, f]
    }

    pub fn ship_middle(space: u32, block: [i32; 3], offset: glam::Vec3) -> Self {
        Self::with(CMD_SHIP_MIDDLE, space, Self::words(block, offset))
    }

    pub fn ship_motion(space: u32, vel: glam::Vec3, spin: glam::Vec3) -> Self {
        Self::with(CMD_SHIP_MOTION, space, Self::vectors(vel, spin))
    }

    pub fn launch(tag: u32, space: u32, block: [i32; 3], gun: u8, shell: u8, owner: u32) -> Self {
        let [x, y, z] = block.map(|v| v as u32);
        Self::with(CMD_LAUNCH, tag, [space, x, y, z, u32::from(gun) | u32::from(shell) << 8, owner])
    }

    pub fn launch_from(offset: glam::Vec3, bore: glam::Vec3) -> Self {
        Self::with(CMD_LAUNCH_FROM, 0, Self::vectors(offset, bore))
    }

    /// The launch of a missile; [`Self::launch_from`] with its target follows.
    pub fn launch_missile(tag: u32, space: u32, block: [i32; 3], missile: u8, clear: u32, owner: u32) -> Self {
        let [x, y, z] = block.map(|v| v as u32);
        Self::with(CMD_LAUNCH, tag, [space, x, y, z, u32::from(missile) | IS_MISSILE | clear.min(crate::homing::MOST_CLEAR) << 17, owner])
    }

    pub fn launch_at(target: u32, offset: glam::Vec3, bore: glam::Vec3) -> Self {
        Self::with(CMD_LAUNCH_FROM, target, Self::vectors(offset, bore))
    }

    pub fn target(id: u32, block: [i32; 3], offset: glam::Vec3) -> Self {
        Self::with(CMD_TARGET, id, Self::words(block, offset))
    }

    pub fn target_motion(id: u32, vel: glam::Vec3) -> Self {
        Self::with(CMD_TARGET_MOTION, id, Self::vectors(vel, glam::Vec3::ZERO))
    }

    pub fn look(round: crate::handles::SlotHandle, seen_to: f32, ends: bool) -> Self {
        Self::with(CMD_LOOK, round.index, [round.generation, seen_to.to_bits(), u32::from(ends), 0, 0, 0])
    }

    pub fn found_block(space: u32, block: [i32; 3], material: u8, plate: u8, own: bool, normal: glam::Vec3, share: f32) -> Self {
        let [x, y, z] = block.map(|v| v as u32);
        let what = u32::from_le_bytes([material, plate, u8::from(own), 0]);
        Self::with(CMD_FOUND_BLOCK, space, [x, y, z, what, crate::flights::pack_normal(normal), share.to_bits()])
    }

    pub fn found_body(id: u32, share: f32) -> Self {
        Self::with(CMD_FOUND_BODY, id, [share.to_bits(), 0, 0, 0, 0, 0])
    }

    pub fn found_part(from: f32, to: f32) -> Self {
        Self::with(CMD_FOUND_PART, 0, [from.to_bits(), to.to_bits(), 0, 0, 0, 0])
    }

    pub fn found_shield(id: u32, from: glam::Vec3, to: glam::Vec3) -> Self {
        Self::with(CMD_FOUND_SHIELD, id, Self::vectors(from, to))
    }

    pub fn shield_oval(id: u32, middle: glam::Vec3, half: glam::Vec3) -> Self {
        Self::with(CMD_SHIELD_OVAL, id, Self::vectors(middle, half))
    }

    pub fn shield_gem(id: u32, gem: bool) -> Self {
        Self::with(CMD_SHIELD_GEM, id, [u32::from(gem), 0, 0, 0, 0, 0])
    }

    pub fn shot_part(from: f32, to: f32) -> Self {
        Self::with(CMD_SHOT_PART, 0, [from.to_bits(), to.to_bits(), 0, 0, 0, 0])
    }

    pub fn shot_hold() -> Self {
        Self::with(CMD_SHOT_HOLD, 0, [0; 6])
    }

    pub fn blast(tag: u32, reach: f32, damage: f32, unit: u32) -> Self {
        Self::with(CMD_BLAST, tag, [reach.to_bits(), damage.to_bits(), unit, 0, 0, 0])
    }

    pub fn blast_at(id: u32, middle: glam::Vec3) -> Self {
        let [a, b, c] = middle.to_array().map(f32::to_bits);
        Self::with(CMD_BLAST_AT, id, [a, b, c, 0, 0, 0])
    }

    #[allow(clippy::too_many_arguments)]
    pub fn solve_fire_control(
        tag: u32,
        rel_x: f32,
        rel_y: f32,
        rel_z: f32,
        rel_vx: f32,
        rel_vy: f32,
        rel_vz: f32,
        muzzle_speed_mps: f32,
        gravity_mps2: f32,
        high_arc: bool,
    ) -> Self {
        let q10 = |v: f32| -> u16 {
            if v.is_finite() {
                (v * 10.0).round().clamp(-32768.0, 32767.0) as i16 as u16
            } else {
                0
            }
        };
        let g_cm = if gravity_mps2.is_finite() {
            (gravity_mps2 * 100.0).round().clamp(0.0, 32767.0) as u32
        } else {
            981
        };
        let p3 = ((q10(rel_vx) as u32) << 16) | (q10(rel_vy) as u32);
        let p4 = (u32::from(high_arc) << 31) | ((g_cm & 0x7FFF) << 16) | (q10(rel_vz) as u32);
        Self {
            opcode: CMD_SOLVE_FIRE_CONTROL,
            tag,
            p0: rel_x.to_bits(),
            p1: rel_y.to_bits(),
            p2: rel_z.to_bits(),
            p3,
            p4,
            p5: muzzle_speed_mps.to_bits(),
        }
    }

    pub fn eval_torpedo_intercept(
        tag: u32,
        torpedo_id: u8,
        current_hp: f32,
        pd_damage: f32,
        pd_pen: f32,
        distance_to_target_m: f32,
        ship_idx: u32,
    ) -> Self {
        Self {
            opcode: CMD_EVAL_TORPEDO_INTERCEPT,
            tag,
            p0: torpedo_id as u32,
            p1: current_hp.to_bits(),
            p2: pd_damage.to_bits(),
            p3: pd_pen.to_bits(),
            p4: distance_to_target_m.to_bits(),
            p5: ship_idx,
        }
    }

    pub fn eval_shell_fuse(
        tag: u32,
        shell_id: u8,
        base_damage: f32,
        struck_thickness_mm: f32,
        closest_approach_m: f32,
        elapsed_flight_sec: f32,
        programmed_fuse_sec: f32,
    ) -> Self {
        Self {
            opcode: CMD_EVAL_SHELL_FUSE,
            tag,
            p0: shell_id as u32,
            p1: base_damage.to_bits(),
            p2: struck_thickness_mm.to_bits(),
            p3: closest_approach_m.to_bits(),
            p4: elapsed_flight_sec.to_bits(),
            p5: programmed_fuse_sec.to_bits(),
        }
    }

    /// Evaluate AA engagement against an incoming carrier strike squadron (`CMD_EVAL_AA_ENGAGEMENT`).
    /// `p0`: `(craft_count << 16) | (aa_kind << 8) | craft_kind`
    #[allow(clippy::too_many_arguments)]
    pub fn eval_aa_engagement(
        tag: u32,
        craft_kind: u8,
        aa_kind: u8,
        craft_count: u16,
        range_m: f32,
        exposure_seconds: f32,
        ecm_jamming: f32,
        defender_radar_range_m: f32,
        ship_idx: u32,
    ) -> Self {
        Self {
            opcode: CMD_EVAL_AA_ENGAGEMENT,
            tag,
            p0: ((craft_count as u32) << 16) | ((aa_kind as u32) << 8) | (craft_kind as u32),
            p1: range_m.to_bits(),
            p2: exposure_seconds.to_bits(),
            p3: ecm_jamming.to_bits(),
            p4: defender_radar_range_m.to_bits(),
            p5: ship_idx,
        }
    }

    /// Launch a zero-GC Carrier Strike Wing (`CMD_LAUNCH_STRIKE_WING`).
    /// `p0`: `(craft_count << 16) | (empire_style << 8) | craft_kind`
    #[allow(clippy::too_many_arguments)]
    pub fn launch_strike_wing(
        tag: u32,
        craft_kind: u8,
        empire_style: u8,
        craft_count: u16,
        ship_idx: u32,
        target_dx: f32,
        target_dy: f32,
        target_dz: f32,
    ) -> Self {
        Self {
            opcode: CMD_LAUNCH_STRIKE_WING,
            tag,
            p0: ((craft_count as u32) << 16) | ((empire_style as u32) << 8) | (craft_kind as u32),
            p1: ship_idx,
            p2: target_dx.to_bits(),
            p3: target_dy.to_bits(),
            p4: target_dz.to_bits(),
            p5: 0,
        }
    }

    /// Record authoritative ship pose for tick-indexed lag compensation (`CMD_RECORD_SHIP_POSE`).
    pub fn record_ship_pose(
        tag: u32,
        ship_idx: u32,
        x: f32,
        y: f32,
        z: f32,
        radius: f32,
    ) -> Self {
        Self {
            opcode: CMD_RECORD_SHIP_POSE,
            tag,
            p0: ship_idx,
            p1: x.to_bits(),
            p2: y.to_bits(),
            p3: z.to_bits(),
            p4: radius.to_bits(),
            p5: 0,
        }
    }

    /// Perform bounded (`<= 200 ms`) server-side lag-compensated raycast (`CMD_LAG_COMP_RAYCAST`).
    #[allow(clippy::too_many_arguments)]
    pub fn lag_comp_raycast(
        tag: u32,
        ship_idx: u16,
        requested_rewind_ticks: u16,
        origin_x: f32,
        origin_y: f32,
        origin_z: f32,
        yaw_rad: f32,
        pitch_rad: f32,
        max_range: f32,
    ) -> Self {
        let wrapped_yaw = if yaw_rad.is_finite() {
            (yaw_rad + std::f32::consts::PI).rem_euclid(std::f32::consts::TAU)
                - std::f32::consts::PI
        } else {
            0.0
        };
        let safe_pitch = if pitch_rad.is_finite() { pitch_rad } else { 0.0 };
        let q_yaw = ((wrapped_yaw / std::f32::consts::PI).clamp(-1.0, 1.0) * 32767.0).round() as i16;
        let q_pitch =
            ((safe_pitch / std::f32::consts::FRAC_PI_2).clamp(-1.0, 1.0) * 32767.0).round() as i16;
        Self {
            opcode: CMD_LAG_COMP_RAYCAST,
            tag,
            p0: ((requested_rewind_ticks as u32) << 16) | (ship_idx as u32),
            p1: origin_x.to_bits(),
            p2: origin_y.to_bits(),
            p3: origin_z.to_bits(),
            p4: (((q_yaw as u16) as u32) << 16) | ((q_pitch as u16) as u32),
            p5: max_range.to_bits(),
        }
    }
}

/// Fixed 32-byte event record written sequentially after `StepOutputHeader`.
/// Layout (all little-endian):
/// - `[0..4]`: `opcode: u32`
/// - `[4..8]`: `tag_or_bloc: u32` (`tag`, `owner_bloc`, `(empire_style << 8) | vfx_kind`, or `(priority << 16) | (empire_style << 8) | sound_id` for `EVT_AUDIO_EMIT`)
/// - `[8..16]`: `primary_u64: u64` (`convoy_id`, `sub_level_id`, `total_credits`, `payout_credits`, `(era << 48) | (dur_loss << 40) | (outcome << 32) | mat_id`, `solvable` for `EVT_FIRE_CONTROL_SOLUTION`, `(troops << 40) | (status << 32) | torp_id` for `EVT_TORPEDO_STATUS`, or `(outcome << 32) | shell_id` for `EVT_SHELL_FUSE_RESULT`)
/// - `[16..20]`: `a: u32` (`x` bits; `hull_damage`; `damage_applied`; `yaw_rad` for `EVT_FIRE_CONTROL_SOLUTION`; `remaining_hp` for `EVT_TORPEDO_STATUS`; `total_damage` for `EVT_SHELL_FUSE_RESULT`)
/// - `[20..24]`: `b: u32` (`y` bits; `penetrating_damage`; `pitch_rad` for `EVT_FIRE_CONTROL_SOLUTION`; `payload_damage` for `EVT_TORPEDO_STATUS`; `internal_blast` for `EVT_SHELL_FUSE_RESULT`)
/// - `[24..28]`: `c: u32` (`z` bits; `spall_damage`; `flight_time_sec` for `EVT_FIRE_CONTROL_SOLUTION`; `shield_drain_aura` for `EVT_TORPEDO_STATUS`)
/// - `[28..32]`: `d: u32` (`intensity` bits; packed audio params; `effective_thickness_mm`; `burrow_blocks` for `EVT_TORPEDO_STATUS`; `became_derelict`; `repair_completed`)
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct RawEvent {
    pub opcode: u32,
    pub tag_or_bloc: u32,
    pub primary_u64: u64,
    pub a: u32,
    pub b: u32,
    pub c: u32,
    pub d: u32,
}

impl RawEvent {
    pub const SIZE: usize = 32;

    pub fn to_le_bytes(self) -> [u8; Self::SIZE] {
        let mut out = [0u8; Self::SIZE];
        out[0..4].copy_from_slice(&self.opcode.to_le_bytes());
        out[4..8].copy_from_slice(&self.tag_or_bloc.to_le_bytes());
        out[8..16].copy_from_slice(&self.primary_u64.to_le_bytes());
        out[16..20].copy_from_slice(&self.a.to_le_bytes());
        out[20..24].copy_from_slice(&self.b.to_le_bytes());
        out[24..28].copy_from_slice(&self.c.to_le_bytes());
        out[28..32].copy_from_slice(&self.d.to_le_bytes());
        out
    }

    pub fn from_le_bytes(bytes: &[u8]) -> Option<Self> {
        if bytes.len() < Self::SIZE {
            return None;
        }
        Some(Self {
            opcode: u32::from_le_bytes(bytes[0..4].try_into().ok()?),
            tag_or_bloc: u32::from_le_bytes(bytes[4..8].try_into().ok()?),
            primary_u64: u64::from_le_bytes(bytes[8..16].try_into().ok()?),
            a: u32::from_le_bytes(bytes[16..20].try_into().ok()?),
            b: u32::from_le_bytes(bytes[20..24].try_into().ok()?),
            c: u32::from_le_bytes(bytes[24..28].try_into().ok()?),
            d: u32::from_le_bytes(bytes[28..32].try_into().ok()?),
        })
    }
}

impl StepInputHeader {
    pub const SIZE: usize = 32;

    pub fn from_le_bytes(bytes: &[u8]) -> Option<Self> {
        if bytes.len() < Self::SIZE {
            return None;
        }
        Some(Self {
            abi_version: u32::from_le_bytes(bytes[0..4].try_into().ok()?),
            _pad0: 0,
            tick: u64::from_le_bytes(bytes[8..16].try_into().ok()?),
            dt_seconds: f32::from_le_bytes(bytes[16..20].try_into().ok()?),
            command_count: u32::from_le_bytes(bytes[20..24].try_into().ok()?),
            flags: u32::from_le_bytes(bytes[24..28].try_into().ok()?),
            _reserved: 0,
        })
    }

    pub fn to_le_bytes(self) -> [u8; Self::SIZE] {
        let mut out = [0u8; Self::SIZE];
        out[0..4].copy_from_slice(&self.abi_version.to_le_bytes());
        out[8..16].copy_from_slice(&self.tick.to_le_bytes());
        out[16..20].copy_from_slice(&self.dt_seconds.to_le_bytes());
        out[20..24].copy_from_slice(&self.command_count.to_le_bytes());
        out[24..28].copy_from_slice(&self.flags.to_le_bytes());
        out
    }
}

impl StepOutputHeader {
    pub const SIZE: usize = 40;

    pub fn to_le_bytes(self) -> [u8; Self::SIZE] {
        let mut out = [0u8; Self::SIZE];
        out[0..4].copy_from_slice(&self.abi_version.to_le_bytes());
        out[4..8].copy_from_slice(&self.status_code.to_le_bytes());
        out[8..12].copy_from_slice(&self.step_micros.to_le_bytes());
        out[12..16].copy_from_slice(&self.active_missiles.to_le_bytes());
        out[16..20].copy_from_slice(&self.active_shields.to_le_bytes());
        out[20..24].copy_from_slice(&self.active_fluid_vessels.to_le_bytes());
        out[24..28].copy_from_slice(&self.event_count.to_le_bytes());
        out[28..32].copy_from_slice(&self.nan_sanitized_count.to_le_bytes());
        out[32..40].copy_from_slice(&self.state_hash.to_le_bytes());
        out
    }

    pub fn from_le_bytes(bytes: &[u8]) -> Option<Self> {
        if bytes.len() < Self::SIZE {
            return None;
        }
        Some(Self {
            abi_version: u32::from_le_bytes(bytes[0..4].try_into().ok()?),
            status_code: u32::from_le_bytes(bytes[4..8].try_into().ok()?),
            step_micros: u32::from_le_bytes(bytes[8..12].try_into().ok()?),
            active_missiles: u32::from_le_bytes(bytes[12..16].try_into().ok()?),
            active_shields: u32::from_le_bytes(bytes[16..20].try_into().ok()?),
            active_fluid_vessels: u32::from_le_bytes(bytes[20..24].try_into().ok()?),
            event_count: u32::from_le_bytes(bytes[24..28].try_into().ok()?),
            nan_sanitized_count: u32::from_le_bytes(bytes[28..32].try_into().ok()?),
            state_hash: u64::from_le_bytes(bytes[32..40].try_into().ok()?),
        })
    }
}
