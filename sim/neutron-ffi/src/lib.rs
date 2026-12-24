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
    CMD_SHIELD_PLACE, CMD_FLIGHT_FIRST, CMD_FLIGHT_LAST, CMD_SHIELD_GEM, MIRROR_ENTRY, MIRROR_HEADER,
    RawCommand, RawEvent, StepInputHeader, StepOutputHeader, ABI_VERSION, MAX_COMMANDS_PER_TICK, MAX_SNAPSHOT_BYTES,
    STATUS_ABI_MISMATCH, STATUS_BUFFER_TOO_SMALL, STATUS_EVENT_OVERFLOW,
    STATUS_INVALID_WORLD, STATUS_PANIC_RECOVERED,
};
use neutron_sim::shield_bank::MAX_SHIELDS;
use neutron_sim::WorldSim;

/// A mirror has room for every shield there can be, so it never has to grow.
pub const MIRROR_ROOM: usize = MIRROR_HEADER + MAX_SHIELDS * MIRROR_ENTRY;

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

/// The commands in a slab that holds nothing else.
fn commands(slab: &[u8]) -> impl ExactSizeIterator<Item = RawCommand> + '_ {
    slab.as_chunks::<{ RawCommand::SIZE }>().0.iter().map(|bytes| RawCommand::from_le_bytes(bytes).expect("it is as long as a command"))
}

fn write_events(events: &[RawEvent], out: &mut [u8]) {
    for (out, ev) in out.as_chunks_mut::<{ RawEvent::SIZE }>().0.iter_mut().zip(events) {
        *out = ev.to_le_bytes();
    }
}

/// Shields come out of a batch as at most one fact for each command. With less room than that nothing is done at all,
/// so what was decided always arrives.
fn facts_fit(cmds: impl Iterator<Item = RawCommand>, room: usize) -> bool {
    let tells = |c: &RawCommand| (CMD_SHIELD_PLACE..=CMD_SHIELD_GEM).contains(&c.opcode) || (CMD_FLIGHT_FIRST..=CMD_FLIGHT_LAST).contains(&c.opcode);
    cmds.filter(tells).count() <= room
}

/// The narrow way for explosions: `input` holds only commands about shields. Writes their facts and what these changed in
/// the mirror. Returns the number of facts, or less than 0 if nothing was done.
pub fn shield_batch_buffers(world_handle: i64, input: &[u8], output: &mut [u8], mirror: &mut [u8]) -> i32 {
    catch_unwind(AssertUnwindSafe(|| {
        let mut guard = worlds().lock().unwrap_or_else(|poisoned| poisoned.into_inner());
        let Some(entry) = guard.get_mut(&world_handle) else { return -(STATUS_INVALID_WORLD as i32) };
        if !facts_fit(commands(input), output.len() / RawEvent::SIZE) || mirror.len() < MIRROR_ROOM {
            return -(STATUS_BUFFER_TOO_SMALL as i32);
        }
        let moved = entry.sim.shield_batch(commands(input));
        let facts = entry.sim.last_facts();
        write_events(facts, output);
        if moved {
            entry.sim.shields.mirror(mirror);
        } else {
            entry.sim.shields.mirror_hits(facts, mirror);
        }
        facts.len() as i32
    }))
    .unwrap_or(-(STATUS_PANIC_RECOVERED as i32))
}

/// Pure-Rust entry point shared by JNI and unit tests. `mirror` gets the exact state of every shield, if there is one.
pub fn step_world_buffers(world_handle: i64, input: &[u8], output: &mut [u8], mirror: Option<&mut [u8]>) -> u32 {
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

        let max_events = (output.len() - StepOutputHeader::SIZE) / RawEvent::SIZE;
        if !facts_fit(entry.cmd_scratch.iter().copied(), max_events) || mirror.as_ref().is_some_and(|m| m.len() < MIRROR_ROOM) {
            return write_error(output, STATUS_BUFFER_TOO_SMALL);
        }
        entry.sim.set_event_room(max_events);
        let mut out_header = entry.sim.step_with_commands(header, &entry.cmd_scratch);
        let (facts, events) = (entry.sim.last_facts(), entry.sim.last_events());
        let (first, rest) = output[StepOutputHeader::SIZE..].split_at_mut(facts.len() * RawEvent::SIZE);
        write_events(facts, first);
        write_events(events, rest);
        out_header.event_count = (facts.len() + events.len()).min(max_events) as u32;
        if facts.len() + events.len() > max_events {
            out_header.status_code = STATUS_EVENT_OVERFLOW;
        }
        if let Some(mirror) = mirror {
            entry.sim.shields.mirror(mirror);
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

/// Three direct buffers of Java's as slices, if they are what they should be and none overlaps another.
///
/// # Safety
/// The slices must not outlive the call Java made, which keeps the buffers alive, and Java must not use them meanwhile.
unsafe fn slabs<'a>(env: &JNIEnv, [(input, input_len), (output, output_cap), (mirror, mirror_cap)]: [(&JByteBuffer, jint); 3]) -> Option<(&'a [u8], &'a mut [u8], &'a mut [u8])> {
    let slab = |buffer: &JByteBuffer, len: jint| {
        let (address, room) = (env.get_direct_buffer_address(buffer).ok()?, env.get_direct_buffer_capacity(buffer).ok()?);
        Some((address, usize::try_from(len).ok()?.min(room)))
    };
    let (a, b, c) = (slab(input, input_len)?, slab(output, output_cap)?, slab(mirror, mirror_cap)?);
    let apart = |x: (*mut u8, usize), y: (*mut u8, usize)| ranges_disjoint(x.0 as usize, x.1, y.0 as usize, y.1);
    // Overlapping slices of which one can be written would be undefined behaviour.
    (apart(a, b) && apart(a, c) && apart(b, c)).then(|| unsafe {
        (std::slice::from_raw_parts(a.0, a.1), std::slice::from_raw_parts_mut(b.0, b.1), std::slice::from_raw_parts_mut(c.0, c.1))
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_sim_NativeSimBridge_nativeStepWorld(
    env: JNIEnv,
    _class: JClass,
    world_handle: jlong,
    input: JByteBuffer,
    input_len: jint,
    output: JByteBuffer,
    output_cap: jint,
    mirror: JByteBuffer,
    mirror_cap: jint,
) -> jint {
    catch_unwind(AssertUnwindSafe(|| {
        // SAFETY: they are used only within this call.
        match unsafe { slabs(&env, [(&input, input_len), (&output, output_cap), (&mirror, mirror_cap)]) } {
            Some((input, output, mirror)) => step_world_buffers(world_handle, input, output, Some(mirror)),
            None => STATUS_BUFFER_TOO_SMALL,
        }
    }))
    .unwrap_or(STATUS_PANIC_RECOVERED) as jint
}

/// The exception to one call per tick, for explosions: see [`shield_batch_buffers`].
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_sim_NativeSimBridge_nativeShieldBatch(
    env: JNIEnv,
    _class: JClass,
    world_handle: jlong,
    input: JByteBuffer,
    input_len: jint,
    output: JByteBuffer,
    output_cap: jint,
    mirror: JByteBuffer,
    mirror_cap: jint,
) -> jint {
    catch_unwind(AssertUnwindSafe(|| {
        // SAFETY: they are used only within this call.
        match unsafe { slabs(&env, [(&input, input_len), (&output, output_cap), (&mirror, mirror_cap)]) } {
            Some((input, output, mirror)) => shield_batch_buffers(world_handle, input, output, mirror),
            None => -(STATUS_BUFFER_TOO_SMALL as jint),
        }
    }))
    .unwrap_or(-(STATUS_PANIC_RECOVERED as jint))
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

        let status = step_world_buffers(handle, &input, &mut output, None);
        assert_eq!(status, STATUS_OK);
        let out_header = StepOutputHeader::from_le_bytes(&output).unwrap();
        assert_eq!(out_header.abi_version, ABI_VERSION);
        assert_eq!(out_header.status_code, STATUS_OK);

        assert!(destroy_world_inner(handle));
        assert_eq!(
            step_world_buffers(handle, &input, &mut output, None),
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
        assert_eq!(step_world_buffers(h1, &in_buf, &mut out_buf, None), STATUS_OK);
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
        assert_eq!(step_world_buffers(h1, &empty_step, &mut o1, None), STATUS_OK);
        assert_eq!(step_world_buffers(h2, &empty_step, &mut o2, None), STATUS_OK);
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
            step_world_buffers(handle, &bad_input, &mut output, None),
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
            step_world_buffers(handle, &in_buf, &mut tiny_out, None),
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

    /// What was decided about shields arrives whole or nothing happens, on both ways, however small the buffer is.
    #[test]
    fn facts_about_shields_are_never_cut() {
        let handle = create_world_inner();
        let count = MAX_SHIELDS as u32;
        let slab = |cmds: &[RawCommand]| cmds.iter().flat_map(|c| c.to_le_bytes()).collect::<Vec<u8>>();
        let mut mirror = vec![0; MIRROR_ROOM];
        let mut out = vec![0; (count as usize + 1) * RawEvent::SIZE];
        for ids in [1..=count / 2, count / 2 + 1..=count] {
            let place = slab(&ids.flat_map(|id| [RawCommand::shield_place(id, 1, false, [id as i32, 0, 0], 0), RawCommand::shield_restore(id, 1.0, 0.0, 0.0, false)]).collect::<Vec<_>>());
            assert_eq!(shield_batch_buffers(handle, &place, &mut out, &mut mirror), 0);
        }
        assert_eq!(mirror[..4], count.to_le_bytes());
        let mut blast = vec![RawCommand::blast(1, 8.0, 5.0, 0)];
        blast.extend((1..=count).map(|id| RawCommand::blast_at(id, neutron_sim_vec(9.0))));
        let blast = slab(&blast);
        let before = mirror.clone();
        let little = out.len() - RawEvent::SIZE;
        assert_eq!(shield_batch_buffers(handle, &blast, &mut out[..little], &mut mirror), -(STATUS_BUFFER_TOO_SMALL as i32));
        assert_eq!(mirror, before, "nothing happened");
        assert_eq!(shield_batch_buffers(handle, &blast, &mut out, &mut mirror), count as i32);
        assert_eq!(shield_batch_buffers(handle, &blast, &mut out, &mut mirror[..100]), -(STATUS_BUFFER_TOO_SMALL as i32));
        assert_eq!(shield_batch_buffers(-1, &blast, &mut out, &mut mirror), -(STATUS_INVALID_WORLD as i32));

        // A shot that was held lands with the next command, whichever that is.
        let one = |cmd: RawCommand| slab(&[cmd]);
        let held = slab(&[RawCommand::shot(7, 0, 1.0, 0, 1.0), RawCommand::shot_path(1, neutron_sim_vec(20.0), neutron_sim_vec(0.5)), RawCommand::shot_hold()]);
        for next in [RawCommand::shield_oval(1, neutron_sim_vec(0.0), glam::Vec3::splat(7.5)), RawCommand::shield_gem(1, false)] {
            assert_eq!(shield_batch_buffers(handle, &held, &mut out, &mut mirror), 0);
            assert_eq!(shield_batch_buffers(handle, &one(next), &mut [], &mut mirror), -(STATUS_BUFFER_TOO_SMALL as i32));
            assert_eq!(shield_batch_buffers(handle, &one(next), &mut out, &mut mirror), 1);
        }

        // In a tick the facts come first, and news take what room is left.
        let cmds = 1000;
        let mut input = StepInputHeader { abi_version: ABI_VERSION, _pad0: 0, tick: 1, dt_seconds: 0.05, command_count: cmds, flags: 0, _reserved: 0 }.to_le_bytes().to_vec();
        input.extend_from_slice(&blast[..cmds as usize * RawCommand::SIZE]);
        let mut small = vec![0; StepOutputHeader::SIZE + 1100 * RawEvent::SIZE];
        let short = StepOutputHeader::SIZE + 999 * RawEvent::SIZE;
        assert_eq!(step_world_buffers(handle, &input, &mut small[..short], Some(&mut mirror)), STATUS_BUFFER_TOO_SMALL);
        assert_eq!(step_world_buffers(handle, &input, &mut small, Some(&mut mirror)), STATUS_OK);
        let opcodes: Vec<_> = small[StepOutputHeader::SIZE..].as_chunks::<{ RawEvent::SIZE }>().0.iter().map(|e| RawEvent::from_le_bytes(e).unwrap().opcode).collect();
        assert!(opcodes[..999].iter().all(|o| *o == neutron_sim::abi::EVT_SHIELD_HIT));
        assert!(opcodes[999..].iter().all(|o| *o == neutron_sim::abi::EVT_SHIELD_STATE), "101 of the news fit, the rest wait");
        destroy_world_inner(handle);
    }

    fn neutron_sim_vec(x: f32) -> glam::Vec3 {
        glam::Vec3::new(x + 0.5, 0.5, 0.5)
    }

    /// Birds launch, steer, burst, and survive snapshot roundtrips over the FFI boundary; bad inputs never panic.
    #[test]
    fn ffi_birds_roundtrip_and_bad_inputs_never_panic() {
        use neutron_sim::abi::{EVT_FLIGHT, EVT_FLIGHT_OVER, OVER_BURST, STATUS_OK};
        use neutron_sim::handles::SlotHandle;

        let handle = create_world_inner();
        let mut out_buf = vec![0u8; StepOutputHeader::SIZE + 256 * RawEvent::SIZE];
        let mut mirror = vec![0u8; MIRROR_ROOM];
        let mut tick = 0u64;

        let run_batch = |world: i64, cmds: &[RawCommand], out: &mut [u8], mir: &mut [u8], tick: &mut u64| -> (u32, StepOutputHeader, Vec<RawEvent>) {
            *tick += 1;
            let mut in_buf = vec![0u8; StepInputHeader::SIZE + cmds.len() * RawCommand::SIZE];
            let hdr = StepInputHeader {
                abi_version: ABI_VERSION,
                _pad0: 0,
                tick: *tick,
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
            let status = step_world_buffers(world, &in_buf, out, Some(mir));
            let out_hdr = StepOutputHeader::from_le_bytes(out).unwrap();
            let mut events = Vec::new();
            for i in 0..(out_hdr.event_count as usize) {
                let off = StepOutputHeader::SIZE + i * RawEvent::SIZE;
                events.push(RawEvent::from_le_bytes(&out[off..off + RawEvent::SIZE]).unwrap());
            }
            (status, out_hdr, events)
        };

        // Launch a Starling at a stationary target 90 blocks away.
        let launch_cmds = [
            RawCommand::target(1, [90, 20, 0], glam::Vec3::ZERO),
            RawCommand::target_motion(1, glam::Vec3::ZERO),
            RawCommand::launch_missile(7, 0, [0, 20, 0], 2, 10, 1),
            RawCommand::launch_at(1, glam::Vec3::splat(0.5), glam::Vec3::Y),
        ];
        let (status, hdr, mut events) = run_batch(handle, &launch_cmds, &mut out_buf, &mut mirror, &mut tick);
        assert_eq!((status, hdr.active_missiles), (STATUS_OK, 1));

        // Feed garbage/NaN/Inf missile commands on a live world alongside the live bird's look: must never panic or poison the bird.
        let mut bad_cmds = vec![
            RawCommand::target(1, [90, 20, 0], glam::Vec3::ZERO),
            RawCommand::target_motion(1, glam::Vec3::ZERO),
            RawCommand::target(99, [i32::MAX, 0, 0], glam::Vec3::splat(f32::NAN)),
            RawCommand::target_motion(99, glam::Vec3::splat(f32::INFINITY)),
            RawCommand::launch_missile(8, 0, [0, 0, 0], 255, u32::MAX, 0),
            RawCommand::launch_at(99, glam::Vec3::splat(f32::NAN), glam::Vec3::ZERO),
            RawCommand::look(SlotHandle { index: 9999, generation: 9999 }, f32::NAN, false),
        ];
        for ev in &events {
            if ev.opcode == EVT_FLIGHT {
                bad_cmds.push(RawCommand::look(SlotHandle::unpack(ev.primary_u64), 1.0, false));
            }
        }
        let (status, bad_hdr, next_events) = run_batch(handle, &bad_cmds, &mut out_buf, &mut mirror, &mut tick);
        events = next_events;
        assert_eq!(status, STATUS_OK);
        assert!(bad_hdr.nan_sanitized_count >= 3);
        assert_eq!(bad_hdr.active_missiles, 1);

        // Save and restore mid-flight into a second FFI world and fly it to burst.
        let snap = export_snapshot_inner(handle).expect("export bird snapshot");
        let twin = create_world_inner();
        assert_eq!(import_snapshot_inner(twin, &snap), Ok(()));

        let mut bursted = false;
        let mut twin_tick = tick;
        for _ in 0..160 {
            let mut cmds = vec![
                RawCommand::target(1, [90, 20, 0], glam::Vec3::ZERO),
                RawCommand::target_motion(1, glam::Vec3::ZERO),
            ];
            for ev in &events {
                if ev.opcode == EVT_FLIGHT {
                    cmds.push(RawCommand::look(SlotHandle::unpack(ev.primary_u64), 1.0, false));
                }
            }
            let (st_a, hdr_a, ev_a) = run_batch(handle, &cmds, &mut out_buf, &mut mirror, &mut tick);
            let (st_b, hdr_b, ev_b) = run_batch(twin, &cmds, &mut out_buf, &mut mirror, &mut twin_tick);
            assert_eq!((st_a, st_b, hdr_a.state_hash), (STATUS_OK, STATUS_OK, hdr_b.state_hash));
            assert_eq!(ev_a, ev_b);
            if ev_a.iter().any(|e| e.opcode == EVT_FLIGHT_OVER && e.primary_u64 as u32 == OVER_BURST) {
                bursted = true;
                break;
            }
            events = ev_a;
        }
        assert!(bursted, "bird over FFI should reach target and burst");

        // Tiny output buffer for flight commands is rejected cleanly without panicking.
        let mut tiny = [0u8; StepOutputHeader::SIZE];
        let in_hdr = StepInputHeader {
            abi_version: ABI_VERSION, _pad0: 0, tick: tick + 1, dt_seconds: 0.05, command_count: 1, flags: 0, _reserved: 0,
        };
        let mut one_cmd = Vec::with_capacity(StepInputHeader::SIZE + RawCommand::SIZE);
        one_cmd.extend_from_slice(&in_hdr.to_le_bytes());
        one_cmd.extend_from_slice(&RawCommand::target(1, [0; 3], glam::Vec3::ZERO).to_le_bytes());
        assert_eq!(step_world_buffers(handle, &one_cmd, &mut tiny, Some(&mut mirror)), STATUS_BUFFER_TOO_SMALL);

        destroy_world_inner(handle);
        destroy_world_inner(twin);
    }
}
