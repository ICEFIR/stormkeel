//! Versioned binary wire layout shared between Rust (`neutron-ffi`) and Java (`NativeSimBridge`).

pub const ABI_VERSION: u32 = 1;

/// Fixed 32-byte input header placed at the start of the reusable direct `ByteBuffer` each tick.
#[derive(Debug, Clone, Copy, PartialEq)]
#[repr(C)]
pub struct StepInputHeader {
    pub abi_version: u32,
    pub tick: u64,
    pub dt_seconds: f32,
    pub command_count: u32,
    pub flags: u32,
    pub _reserved: u64,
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

impl StepInputHeader {
    pub const SIZE: usize = 32;

    pub fn from_le_bytes(bytes: &[u8]) -> Option<Self> {
        if bytes.len() < Self::SIZE {
            return None;
        }
        Some(Self {
            abi_version: u32::from_le_bytes(bytes[0..4].try_into().ok()?),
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
