//! A warm tick through the bridge takes no memory, with as many ships as may be and a helm for each.

use std::alloc::{GlobalAlloc, Layout, System};
use std::sync::atomic::{AtomicU64, Ordering};

use neutron_ffi::ships::*;

struct Counting;

static COUNT: AtomicU64 = AtomicU64::new(0);

unsafe impl GlobalAlloc for Counting {
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        COUNT.fetch_add(1, Ordering::Relaxed);
        unsafe { System.alloc(layout) }
    }

    unsafe fn dealloc(&self, at: *mut u8, layout: Layout) {
        unsafe { System.dealloc(at, layout) }
    }
}

#[global_allocator]
static ALLOCATOR: Counting = Counting;

#[test]
fn a_warm_tick_through_the_bridge_allocates_nothing() {
    let put = |out: &mut Vec<u8>, numbers: &[f64]| {
        numbers
            .iter()
            .for_each(|v| out.extend_from_slice(&v.to_le_bytes()));
    };
    let world = create(1, 0, 0);
    let mut input = SHIP_ABI.to_le_bytes().to_vec();
    input.extend_from_slice(&(MAX_SHIPS as u32).to_le_bytes());
    input.extend_from_slice(&[0; 24]);
    for id in 0..MAX_SHIPS as u64 {
        let mut ship = SHIP_ABI.to_le_bytes().to_vec();
        ship.extend_from_slice(&[0; 4]);
        ship.extend_from_slice(&id.to_le_bytes());
        put(&mut ship, &[id as f64 * 50.0, 0.0, 0.0]);
        put(&mut ship, &[0.0, 0.0, 0.0, 1.0]);
        put(&mut ship, &[0.0; 6]);
        ship.extend_from_slice(&1u32.to_le_bytes());
        ship.extend_from_slice(&1u32.to_le_bytes());
        ship.extend_from_slice(&900u32.to_le_bytes());
        ship.extend_from_slice(&[0; 4]);
        put(&mut ship, &[1e6]);
        ship.extend_from_slice(&[0; 8 + 12]);
        ship.extend_from_slice(&1u32.to_le_bytes());
        insert(world, &ship, &mut [0; INSERTED_BYTES]).unwrap();

        input.extend_from_slice(&id.to_le_bytes());
        input.extend_from_slice(&HELM.to_le_bytes());
        input.extend_from_slice(&[0; 4]);
        put(
            &mut input,
            &[3.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 5.0, 0.5, 1.0],
        );
    }
    let mut out = vec![0; TICK_HEADER + MAX_SHIPS * SHIP_BYTES];
    for _ in 0..50 {
        tick(world, &input, &[], &mut out).unwrap();
    }
    let before = COUNT.load(Ordering::Relaxed);
    for _ in 0..50 {
        tick(world, &input, &[], &mut out).unwrap();
    }
    assert_eq!(COUNT.load(Ordering::Relaxed) - before, 0);
    close(world).unwrap();
}
