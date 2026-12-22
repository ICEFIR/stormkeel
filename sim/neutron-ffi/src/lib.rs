//! Zero-copy batched `ByteBuffer` JNI bridge for Stormkeel (D-002, D-008).
//!
//! Every exported FFI symbol wraps in `std::panic::catch_unwind` so a Rust fault never aborts the JVM.
//! It decodes batched 32-byte `RawCommand` records after `StepInputHeader`, writes batched
//! 32-byte `RawEvent` records after `StepOutputHeader` (macro world, markets, ship subsystem damage,
//! drydock repair, sub-block ERA/durability armor, typed shields, armored sky-torpedoes, APHE/Close fuses,
//! ballistic fire-control, GPU VFX, priority-budgeted spatial audio), and exposes atomic `SavedData` snapshot FFI.

pub mod ships;

use std::collections::HashMap;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Mutex, OnceLock};

use jni::objects::{JByteArray, JByteBuffer, JClass};
use jni::sys::{jbyteArray, jint, jlong, jlongArray};
use jni::JNIEnv;

use neutron_sim::abi::{
    RawCommand, RawEvent, StepInputHeader, StepOutputHeader, ABI_VERSION, MAX_COMMANDS_PER_TICK, MAX_SNAPSHOT_BYTES,
    STATUS_ABI_MISMATCH, STATUS_BUFFER_TOO_SMALL, STATUS_EVENT_OVERFLOW,
    STATUS_INVALID_WORLD, STATUS_PANIC_RECOVERED,
};
use neutron_sim::WorldSim;

struct FfiWorldEntry {
    sim: WorldSim,
    cmd_scratch: Vec<RawCommand>,
}

static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);
static WORLDS: OnceLock<Mutex<HashMap<i64, FfiWorldEntry>>> = OnceLock::new();

fn worlds() -> &'static Mutex<HashMap<i64, FfiWorldEntry>> {
    WORLDS.get_or_init(|| Mutex::new(HashMap::new()))
}

/// Pure-Rust disjointness check preventing aliasing UB across raw JNI direct ByteBuffers.
pub fn ranges_disjoint(a_ptr: usize, a_len: usize, b_ptr: usize, b_len: usize) -> bool {
    if a_len == 0 || b_len == 0 {
        return true;
    }
    let Some(a_end) = a_ptr.checked_add(a_len) else {
        return false;
    };
    let Some(b_end) = b_ptr.checked_add(b_len) else {
        return false;
    };
    a_end <= b_ptr || b_end <= a_ptr
}

/// Pure-Rust entry point shared by JNI and unit tests.
pub fn step_world_buffers(world_handle: i64, input: &[u8], output: &mut [u8]) -> u32 {
    if output.len() < StepOutputHeader::SIZE {
        return STATUS_BUFFER_TOO_SMALL;
    }

    let result = catch_unwind(AssertUnwindSafe(|| {
        let Some(header) = StepInputHeader::from_le_bytes(input) else {
            return write_error(output, STATUS_BUFFER_TOO_SMALL);
        };
        if header.abi_version != ABI_VERSION {
            return write_error(output, STATUS_ABI_MISMATCH);
        }

        let cmd_count = header.command_count as usize;
        if cmd_count > MAX_COMMANDS_PER_TICK {
            return write_error(output, STATUS_BUFFER_TOO_SMALL);
        }
        let required_in =
            StepInputHeader::SIZE.saturating_add(cmd_count.saturating_mul(RawCommand::SIZE));
        if input.len() < required_in {
            return write_error(output, STATUS_BUFFER_TOO_SMALL);
        }

        let mut guard = match worlds().lock() {
            Ok(g) => g,
            Err(poisoned) => poisoned.into_inner(),
        };
        let Some(entry) = guard.get_mut(&world_handle) else {
            return write_error(output, STATUS_INVALID_WORLD);
        };

        entry.cmd_scratch.clear();
        for i in 0..cmd_count {
            let off = StepInputHeader::SIZE + i * RawCommand::SIZE;
            if let Some(cmd) = RawCommand::from_le_bytes(&input[off..off + RawCommand::SIZE]) {
                entry.cmd_scratch.push(cmd);
            }
        }

        let mut out_header = entry.sim.step_with_commands(header, &entry.cmd_scratch);
        let events = entry.sim.last_events();
        let max_events = (output.len() - StepOutputHeader::SIZE) / RawEvent::SIZE;
        let written_events = events.len().min(max_events);
        for (i, ev) in events.iter().take(written_events).enumerate() {
            let off = StepOutputHeader::SIZE + i * RawEvent::SIZE;
            output[off..off + RawEvent::SIZE].copy_from_slice(&ev.to_le_bytes());
        }
        out_header.event_count = written_events as u32;
        if events.len() > max_events {
            out_header.status_code = STATUS_EVENT_OVERFLOW;
        }
        output[..StepOutputHeader::SIZE].copy_from_slice(&out_header.to_le_bytes());
        out_header.status_code
    }));

    match result {
        Ok(status) => status,
        Err(_) => write_error(output, STATUS_PANIC_RECOVERED),
    }
}

fn with_world<T>(world_handle: i64, read: impl FnOnce(&WorldSim) -> T) -> Option<T> {
    let guard = match worlds().lock() {
        Ok(g) => g,
        Err(poisoned) => poisoned.into_inner(),
    };
    guard.get(&world_handle).map(|entry| read(&entry.sim))
}

pub fn export_snapshot_inner(world_handle: i64) -> Result<Vec<u8>, String> {
    with_world(world_handle, WorldSim::to_snapshot)
        .ok_or("no such world")?
        .map_err(|refused| refused.0)
}

/// Puts the stored world in place of the one behind the handle, or changes nothing and says why.
pub fn import_snapshot_inner(world_handle: i64, snapshot: &[u8]) -> Result<(), String> {
    let restored = WorldSim::from_snapshot(snapshot).map_err(|refused| refused.0)?;
    let mut guard = match worlds().lock() {
        Ok(g) => g,
        Err(poisoned) => poisoned.into_inner(),
    };
    let entry = guard.get_mut(&world_handle).ok_or("no such world")?;
    entry.cmd_scratch.clear();
    entry.sim = restored;
    Ok(())
}

fn write_error(output: &mut [u8], status_code: u32) -> u32 {
    let err = StepOutputHeader {
        abi_version: ABI_VERSION,
        status_code,
        step_micros: 0,
        active_missiles: 0,
        active_shields: 0,
        active_fluid_vessels: 0,
        event_count: 0,
        nan_sanitized_count: 0,
        state_hash: 0,
    };
    if output.len() >= StepOutputHeader::SIZE {
        output[..StepOutputHeader::SIZE].copy_from_slice(&err.to_le_bytes());
    }
    status_code
}

pub fn create_world_inner() -> i64 {
    let id = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
    let mut guard = match worlds().lock() {
        Ok(g) => g,
        Err(poisoned) => poisoned.into_inner(),
    };
    guard.insert(
        id,
        FfiWorldEntry {
            sim: WorldSim::new(),
            cmd_scratch: Vec::with_capacity(64),
        },
    );
    id
}

pub fn destroy_world_inner(world_handle: i64) -> bool {
    let mut guard = match worlds().lock() {
        Ok(g) => g,
        Err(poisoned) => poisoned.into_inner(),
    };
    guard.remove(&world_handle).is_some()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_sim_NativeSimBridge_nativeAbiVersion(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    ABI_VERSION as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_sim_NativeSimBridge_nativeCreateWorld(
    _env: JNIEnv,
    _class: JClass,
) -> jlong {
    catch_unwind(create_world_inner).unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_sim_NativeSimBridge_nativeDestroyWorld(
    _env: JNIEnv,
    _class: JClass,
    world_handle: jlong,
) {
    let _ = catch_unwind(|| destroy_world_inner(world_handle));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_sim_NativeSimBridge_nativeStepWorld(
    env: JNIEnv,
    _class: JClass,
    world_handle: jlong,
    input_buf: JByteBuffer,
    input_len: jint,
    output_buf: JByteBuffer,
    output_cap: jint,
) -> jint {
    let status = catch_unwind(AssertUnwindSafe(|| {
        if input_len < 0 || output_cap < 0 {
            return STATUS_BUFFER_TOO_SMALL;
        }
        let Ok(in_ptr) = env.get_direct_buffer_address(&input_buf) else {
            return STATUS_BUFFER_TOO_SMALL;
        };
        let Ok(out_ptr) = env.get_direct_buffer_address(&output_buf) else {
            return STATUS_BUFFER_TOO_SMALL;
        };
        let Ok(in_cap) = env.get_direct_buffer_capacity(&input_buf) else {
            return STATUS_BUFFER_TOO_SMALL;
        };
        let Ok(out_real_cap) = env.get_direct_buffer_capacity(&output_buf) else {
            return STATUS_BUFFER_TOO_SMALL;
        };

        let in_len = (input_len as usize).min(in_cap);
        let out_len = (output_cap as usize).min(out_real_cap);

        // Guard against aliasing UB if Java passed overlapping or identical direct ByteBuffers.
        if !ranges_disjoint(in_ptr as usize, in_len, out_ptr as usize, out_len) {
            return STATUS_BUFFER_TOO_SMALL;
        }

        // SAFETY: Direct ByteBuffers are verified disjoint and stay pinned for the JNI call.
        let in_slice = unsafe { std::slice::from_raw_parts(in_ptr, in_len) };
        let out_slice = unsafe { std::slice::from_raw_parts_mut(out_ptr, out_len) };
        step_world_buffers(world_handle, in_slice, out_slice)
    }))
    .unwrap_or(STATUS_PANIC_RECOVERED);

    status as jint
}

/// Throws an `IllegalStateException` that says what went wrong.
fn throw(env: &mut JNIEnv, what: &str) {
    let _ = env.throw_new("java/lang/IllegalStateException", what);
}

/// The snapshot of a world. Throws if there is none.
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_sim_NativeSimBridge_nativeExportSnapshot(
    mut env: JNIEnv,
    _class: JClass,
    world_handle: jlong,
) -> jbyteArray {
    let snapshot = catch_unwind(AssertUnwindSafe(|| export_snapshot_inner(world_handle)))
        .unwrap_or_else(|_| Err("the simulation panicked".into()))
        .and_then(|bytes| env.byte_array_from_slice(&bytes).map_err(|e| e.to_string()));
    match snapshot {
        Ok(array) => array.into_raw(),
        Err(why) => {
            throw(&mut env, &why);
            std::ptr::null_mut()
        }
    }
}

/// Puts a stored world in place of this one. Throws and changes nothing if it is refused.
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_sim_NativeSimBridge_nativeImportSnapshot(
    mut env: JNIEnv,
    _class: JClass,
    world_handle: jlong,
    snapshot: JByteArray,
) {
    if snapshot.is_null() {
        return throw(&mut env, "there is no snapshot");
    }
    match env.get_array_length(&snapshot) {
        Ok(length) if length as usize <= MAX_SNAPSHOT_BYTES => {} // before any of it is copied
        Ok(length) => return throw(&mut env, &format!("{length} bytes are more than the {MAX_SNAPSHOT_BYTES} allowed")),
        Err(e) => return throw(&mut env, &e.to_string()),
    }
    let done = env.convert_byte_array(&snapshot).map_err(|e| e.to_string()).and_then(|bytes| {
        catch_unwind(AssertUnwindSafe(|| import_snapshot_inner(world_handle, &bytes)))
            .unwrap_or_else(|_| Err("damaged: reading it panicked".into()))
    });
    if let Err(why) = done {
        throw(&mut env, &why);
    }
}

/// Tick, number of ships and state hash of a world; `null` if there is none.
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_sim_NativeSimBridge_nativeWorldState(
    env: JNIEnv,
    _class: JClass,
    world_handle: jlong,
) -> jlongArray {
    let state = catch_unwind(AssertUnwindSafe(|| {
        with_world(world_handle, |sim| [sim.tick as i64, sim.ships.len() as i64, sim.state_hash() as i64])
    }));
    let Ok(Some(state)) = state else { return std::ptr::null_mut() };
    let array = env.new_long_array(3).and_then(|array| env.set_long_array_region(&array, 0, &state).map(|()| array));
    array.map_or(std::ptr::null_mut(), |array| array.into_raw())
}

#[cfg(test)]
mod tests {
    use super::*;
    use neutron_sim::abi::{
        EVT_HYDRATE_FLEET_ACTOR, EVT_MARKET_TRADE_RESULT, EVT_SALVAGE_RESULT, STATUS_OK,
    };

    #[test]
    fn ffi_world_lifecycle_and_step_roundtrip() {
        let handle = create_world_inner();
        let input = StepInputHeader {
            abi_version: ABI_VERSION,
            _pad0: 0,
            tick: 1,
            dt_seconds: 0.05,
            command_count: 0,
            flags: 0,
            _reserved: 0,
        }
        .to_le_bytes();
        let mut output = [0u8; StepOutputHeader::SIZE];

        let status = step_world_buffers(handle, &input, &mut output);
        assert_eq!(status, STATUS_OK);
        let out_header = StepOutputHeader::from_le_bytes(&output).unwrap();
        assert_eq!(out_header.abi_version, ABI_VERSION);
        assert_eq!(out_header.status_code, STATUS_OK);

        assert!(destroy_world_inner(handle));
        assert_eq!(
            step_world_buffers(handle, &input, &mut output),
            STATUS_INVALID_WORLD
        );
    }

    #[test]
    fn ffi_batched_commands_market_salvage_bubbles_and_snapshots() {
        let h1 = create_world_inner();
        let h2 = create_world_inner();

        let cmds = [
            RawCommand::step_macro_hours(1, 3),
            RawCommand::market_trade(10, 0, 1, 20, 900, false),
            RawCommand::market_trade(11, 0, 1, 20, 900, true),
            RawCommand::eval_salvage(20, 65_000, 0.80, true),
            RawCommand::eval_salvage(21, 65_000, 0.15, false),
            RawCommand::player_bubble_pos(30, 0.0, 72.0, 0.0, 4000.0, 4500.0),
        ];

        let mut in_buf = vec![0u8; StepInputHeader::SIZE + cmds.len() * RawCommand::SIZE];
        let hdr = StepInputHeader {
            abi_version: ABI_VERSION,
            _pad0: 0,
            tick: 1,
            dt_seconds: 0.05,
            command_count: cmds.len() as u32,
            flags: 0,
            _reserved: 0,
        };
        in_buf[..StepInputHeader::SIZE].copy_from_slice(&hdr.to_le_bytes());
        for (i, c) in cmds.iter().enumerate() {
            let off = StepInputHeader::SIZE + i * RawCommand::SIZE;
            in_buf[off..off + RawCommand::SIZE].copy_from_slice(&c.to_le_bytes());
        }

        let mut out_buf = vec![0u8; 4096];
        assert_eq!(step_world_buffers(h1, &in_buf, &mut out_buf), STATUS_OK);
        let out_hdr = StepOutputHeader::from_le_bytes(&out_buf).unwrap();
        assert!(out_hdr.event_count >= 5);

        let mut events = Vec::new();
        for i in 0..(out_hdr.event_count as usize) {
            let off = StepOutputHeader::SIZE + i * RawEvent::SIZE;
            events.push(RawEvent::from_le_bytes(&out_buf[off..off + RawEvent::SIZE]).unwrap());
        }

        let buy_ev = events
            .iter()
            .find(|e| e.opcode == EVT_MARKET_TRADE_RESULT && e.tag_or_bloc == 10)
            .unwrap();
        let sell_ev = events
            .iter()
            .find(|e| e.opcode == EVT_MARKET_TRADE_RESULT && e.tag_or_bloc == 11)
            .unwrap();
        assert_eq!(buy_ev.a, 1);
        assert_eq!(sell_ev.a, 1);
        assert!(sell_ev.primary_u64 < buy_ev.primary_u64, "zero same-station arbitrage over FFI");

        let emp_ev = events
            .iter()
            .find(|e| e.opcode == EVT_SALVAGE_RESULT && e.tag_or_bloc == 20)
            .unwrap();
        let vap_ev = events
            .iter()
            .find(|e| e.opcode == EVT_SALVAGE_RESULT && e.tag_or_bloc == 21)
            .unwrap();
        assert!(emp_ev.primary_u64 > vap_ev.primary_u64 * 8);
        assert!(events.iter().any(|e| e.opcode == EVT_HYDRATE_FLEET_ACTOR));

        // Atomic snapshot export -> import into h2 -> verify identical post-restore state hash!
        let snap = export_snapshot_inner(h1).expect("export snapshot");
        assert_eq!(import_snapshot_inner(h2, &snap), Ok(()));

        let empty_step = StepInputHeader {
            abi_version: ABI_VERSION,
            _pad0: 0,
            tick: 2,
            dt_seconds: 0.05,
            command_count: 0,
            flags: 0,
            _reserved: 0,
        }
        .to_le_bytes();
        let mut o1 = [0u8; StepOutputHeader::SIZE];
        let mut o2 = [0u8; StepOutputHeader::SIZE];
        assert_eq!(step_world_buffers(h1, &empty_step, &mut o1), STATUS_OK);
        assert_eq!(step_world_buffers(h2, &empty_step, &mut o2), STATUS_OK);
        assert_eq!(
            StepOutputHeader::from_le_bytes(&o1).unwrap().state_hash,
            StepOutputHeader::from_le_bytes(&o2).unwrap().state_hash
        );

        destroy_world_inner(h1);
        destroy_world_inner(h2);
    }

    #[test]
    fn ffi_rejects_overlap_overflow_bad_snapshots_and_mismatched_abi() {
        assert!(!ranges_disjoint(100, 32, 116, 40));
        assert!(ranges_disjoint(100, 32, 132, 40));

        let handle = create_world_inner();
        let bad_input = StepInputHeader {
            abi_version: ABI_VERSION + 99,
            _pad0: 0,
            tick: 1,
            dt_seconds: 0.05,
            command_count: 0,
            flags: 0,
            _reserved: 0,
        }
        .to_le_bytes();
        let mut output = [0u8; StepOutputHeader::SIZE];
        assert_eq!(
            step_world_buffers(handle, &bad_input, &mut output),
            STATUS_ABI_MISMATCH
        );

        // Event buffer overflow returns STATUS_EVENT_OVERFLOW explicitly instead of silently dropping events.
        let cmds = [
            RawCommand::eval_salvage(1, 10_000, 0.8, true),
            RawCommand::eval_salvage(2, 10_000, 0.8, true),
        ];
        let mut in_buf = vec![0u8; StepInputHeader::SIZE + cmds.len() * RawCommand::SIZE];
        let hdr = StepInputHeader {
            abi_version: ABI_VERSION,
            _pad0: 0,
            tick: 1,
            dt_seconds: 0.05,
            command_count: cmds.len() as u32,
            flags: 0,
            _reserved: 0,
        };
        in_buf[..StepInputHeader::SIZE].copy_from_slice(&hdr.to_le_bytes());
        for (i, c) in cmds.iter().enumerate() {
            let off = StepInputHeader::SIZE + i * RawCommand::SIZE;
            in_buf[off..off + RawCommand::SIZE].copy_from_slice(&c.to_le_bytes());
        }
        // Only room for 1 event (40 + 32 = 72 bytes), while 2 events are emitted.
        let mut tiny_out = [0u8; StepOutputHeader::SIZE + RawEvent::SIZE];
        assert_eq!(
            step_world_buffers(handle, &in_buf, &mut tiny_out),
            STATUS_EVENT_OVERFLOW
        );
        assert_eq!(StepOutputHeader::from_le_bytes(&tiny_out).unwrap().event_count, 1);

        // A refused snapshot says why and leaves the world as it was.
        let snapshot = export_snapshot_inner(handle).unwrap();
        assert!(export_snapshot_inner(999_999).is_err());
        assert_eq!(import_snapshot_inner(999_999, &snapshot), Err("no such world".into()));
        for bad in [&b"not a snapshot at all"[..], &snapshot[..snapshot.len() / 2], &vec![0; MAX_SNAPSHOT_BYTES + 1]] {
            assert!(import_snapshot_inner(handle, bad).is_err());
        }
        assert_eq!(export_snapshot_inner(handle).unwrap(), snapshot);

        destroy_world_inner(handle);
    }
}
