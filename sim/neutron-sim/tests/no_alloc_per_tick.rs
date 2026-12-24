//! Verifies that stepping active missiles in `WorldSim` makes zero heap allocations per tick once warm.

use std::alloc::{GlobalAlloc, Layout, System};
use std::cell::Cell;

use glam::{DVec3, Vec3};
use neutron_sim::abi::{ABI_VERSION, EVT_FLIGHT, RawCommand, StepInputHeader};
use neutron_sim::handles::SlotHandle;
use neutron_sim::WorldSim;

struct CountingAlloc;

thread_local! {
    static COUNTING: Cell<bool> = const { Cell::new(false) };
    static ALLOCS: Cell<usize> = const { Cell::new(0) };
}

unsafe impl GlobalAlloc for CountingAlloc {
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        COUNTING.with(|on| {
            if on.get() {
                ALLOCS.with(|n| n.set(n.get() + 1));
            }
        });
        unsafe { System.alloc(layout) }
    }

    unsafe fn dealloc(&self, ptr: *mut u8, layout: Layout) {
        unsafe { System.dealloc(ptr, layout) }
    }

    unsafe fn realloc(&self, ptr: *mut u8, layout: Layout, new_size: usize) -> *mut u8 {
        COUNTING.with(|on| {
            if on.get() {
                ALLOCS.with(|n| n.set(n.get() + 1));
            }
        });
        unsafe { System.realloc(ptr, layout, new_size) }
    }
}

#[global_allocator]
static ALLOCATOR: CountingAlloc = CountingAlloc;

#[test]
fn steady_state_missile_ticks_do_not_allocate() {
    let mut world = WorldSim::new();
    let mut commands = Vec::with_capacity(512);
    let mut tick = 0u64;

    let mut step_once = |world: &mut WorldSim, commands: &mut Vec<RawCommand>, target_at: DVec3, launch_count: usize, break_block: bool| {
        tick += 1;
        commands.clear();
        let block = target_at.floor();
        commands.push(RawCommand::target(1, block.to_array().map(|v| v as i32), (target_at - block).as_vec3()));
        commands.push(RawCommand::target_motion(1, Vec3::new(5.0, 0.0, 0.0)));
        commands.push(RawCommand::target(2, [400, 120, 40], Vec3::ZERO));
        commands.push(RawCommand::target_motion(2, Vec3::ZERO));
        commands.push(RawCommand::ship_middle(7, [0, 80, 0], Vec3::ZERO));
        commands.push(RawCommand::ship_motion(7, Vec3::new(3.0, 0.0, 0.0), Vec3::ZERO));

        for ev in world.last_events() {
            if ev.opcode == EVT_FLIGHT {
                let handle = SlotHandle::unpack(ev.primary_u64);
                commands.push(RawCommand::look(handle, 1.0, false));
                if break_block && handle.index == 0 {
                    commands.push(RawCommand::found_block(0, [10, 90, 0], 1, 2, false, Vec3::NEG_X, 0.2));
                }
            }
        }
        for i in 0..launch_count {
            let kind = 1 + (i % 2) as u8;
            let target = 1 + (i % 2) as u32;
            commands.push(RawCommand::launch_missile(i as u32, 0, [i as i32 * 2, 90, 0], kind, 10, 1));
            commands.push(RawCommand::launch_at(target, Vec3::splat(0.5), Vec3::Y));
        }

        let header = StepInputHeader {
            abi_version: ABI_VERSION,
            _pad0: 0,
            tick,
            dt_seconds: 0.05,
            command_count: commands.len() as u32,
            flags: 0,
            _reserved: 0,
        };
        world.step_with_commands(header, commands)
    };

    // Warm up slots, scratch buffers, targets, moving ships, and broken-block buffer.
    let mut target = DVec3::new(260.0, 110.0, 60.0);
    step_once(&mut world, &mut commands, target, 32, false);
    for t in 0..20 {
        target.x += 0.25;
        step_once(&mut world, &mut commands, target, 0, t == 15);
    }
    assert!(world.flights.missiles() >= 30, "expected active missiles after warmup, got {}", world.flights.missiles());

    // Measure 60 ticks of active homing, target updates, looks, and bursts with zero heap allocations.
    ALLOCS.with(|n| n.set(0));
    COUNTING.with(|on| on.set(true));
    for _ in 0..60 {
        target.x += 0.25;
        // Build commands outside the allocation counter, then measure strictly `step_with_commands`.
        COUNTING.with(|on| on.set(false));
        tick += 1;
        commands.clear();
        let block = target.floor();
        commands.push(RawCommand::target(1, block.to_array().map(|v| v as i32), (target - block).as_vec3()));
        commands.push(RawCommand::target_motion(1, Vec3::new(5.0, 0.0, 0.0)));
        commands.push(RawCommand::target(2, [400, 120, 40], Vec3::ZERO));
        commands.push(RawCommand::target_motion(2, Vec3::ZERO));
        commands.push(RawCommand::ship_middle(7, [0, 80, 0], Vec3::ZERO));
        commands.push(RawCommand::ship_motion(7, Vec3::new(3.0, 0.0, 0.0), Vec3::ZERO));
        for ev in world.last_events() {
            if ev.opcode == EVT_FLIGHT {
                commands.push(RawCommand::look(SlotHandle::unpack(ev.primary_u64), 1.0, false));
            }
        }
        let header = StepInputHeader {
            abi_version: ABI_VERSION,
            _pad0: 0,
            tick,
            dt_seconds: 0.05,
            command_count: commands.len() as u32,
            flags: 0,
            _reserved: 0,
        };
        COUNTING.with(|on| on.set(true));
        let out = world.step_with_commands(header, &commands);
        COUNTING.with(|on| on.set(false));
        assert_eq!(out.nan_sanitized_count, 0);
    }

    let allocs = ALLOCS.with(|n| n.get());
    assert_eq!(allocs, 0, "expected 0 heap allocations per tick for steady-state missiles, saw {allocs}");
}
