//! Zero-copy batched `ByteBuffer` JNI bridge for Stormkeel (D-002, D-008).
//!
//! Every exported FFI symbol wraps in `std::panic::catch_unwind` so a Rust fault never aborts the JVM.

use std::collections::HashMap;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Mutex, OnceLock};

use jni::objects::{JByteBuffer, JClass};
use jni::sys::{jint, jlong};
use jni::JNIEnv;

use neutron_sim::abi::{
    StepInputHeader, StepOutputHeader, ABI_VERSION, STATUS_ABI_MISMATCH, STATUS_BUFFER_TOO_SMALL,
    STATUS_INVALID_WORLD, STATUS_PANIC_RECOVERED,
};
use neutron_sim::WorldSim;

static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);
static WORLDS: OnceLock<Mutex<HashMap<i64, WorldSim>>> = OnceLock::new();

fn worlds() -> &'static Mutex<HashMap<i64, WorldSim>> {
    WORLDS.get_or_init(|| Mutex::new(HashMap::new()))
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

        let mut guard = match worlds().lock() {
            Ok(g) => g,
            Err(poisoned) => poisoned.into_inner(),
        };
        let Some(world) = guard.get_mut(&world_handle) else {
            return write_error(output, STATUS_INVALID_WORLD);
        };

        let out_header = world.step_with_header(header);
        output[..StepOutputHeader::SIZE].copy_from_slice(&out_header.to_le_bytes());
        out_header.status_code
    }));

    match result {
        Ok(status) => status,
        Err(_) => write_error(output, STATUS_PANIC_RECOVERED),
    }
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
    guard.insert(id, WorldSim::new());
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

        // SAFETY: Direct ByteBuffers stay pinned for the duration of the synchronous JNI call.
        let in_slice = unsafe { std::slice::from_raw_parts(in_ptr, in_len) };
        let out_slice = unsafe { std::slice::from_raw_parts_mut(out_ptr, out_len) };
        step_world_buffers(world_handle, in_slice, out_slice)
    }))
    .unwrap_or(STATUS_PANIC_RECOVERED);

    status as jint
}

#[cfg(test)]
mod tests {
    use super::*;
    use neutron_sim::abi::STATUS_OK;

    #[test]
    fn ffi_world_lifecycle_and_step_roundtrip() {
        let handle = create_world_inner();
        let input = StepInputHeader {
            abi_version: ABI_VERSION,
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
    fn ffi_rejects_mismatched_abi_cleanly() {
        let handle = create_world_inner();
        let bad_input = StepInputHeader {
            abi_version: ABI_VERSION + 99,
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
        destroy_world_inner(handle);
    }
}
