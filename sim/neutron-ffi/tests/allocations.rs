//! A warm tick through the bridge takes no memory, with as many ships as may be and a helm for each. News about
//! the ground takes memory only for what is new in the world.

use std::alloc::{GlobalAlloc, Layout, System};
use std::cell::Cell;

use neutron_ffi::ships::*;
use neutron_ffi::{create_world_inner, destroy_world_inner, shield_batch_buffers, MIRROR_ROOM};
use neutron_sim::abi::{RawCommand, RawEvent};

mod ship_bytes;
use ship_bytes::*;

struct Counting;

thread_local! {
    /// By thread, because the tests run side by side. A world with one thread works on that of its caller.
    static COUNT: Cell<u64> = const { Cell::new(0) };
}

unsafe impl GlobalAlloc for Counting {
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        COUNT.set(COUNT.get() + 1);
        unsafe { System.alloc(layout) }
    }

    unsafe fn dealloc(&self, at: *mut u8, layout: Layout) {
        unsafe { System.dealloc(at, layout) }
    }
}

#[global_allocator]
static ALLOCATOR: Counting = Counting;

fn put(out: &mut Vec<u8>, numbers: &[f64]) {
    numbers
        .iter()
        .for_each(|v| out.extend_from_slice(&v.to_le_bytes()));
}

/// What makes a ship of one block.
fn one_block(id: u64, at: [f64; 3]) -> Vec<u8> {
    let mut ship = SHIP_ABI.to_le_bytes().to_vec();
    ship.extend_from_slice(&[0; 4]);
    ship.extend_from_slice(&id.to_le_bytes());
    ship.extend_from_slice(&[0; 8]);
    put(&mut ship, &at);
    put(&mut ship, &[0.0, 0.0, 0.0, 1.0]);
    put(&mut ship, &[0.0; 6]);
    ship.extend_from_slice(&SHIP_ABI.to_le_bytes());
    ship.extend_from_slice(&[0; 4]);
    ship.extend_from_slice(&1u32.to_le_bytes());
    ship.extend_from_slice(&1u32.to_le_bytes());
    ship.extend_from_slice(&900u32.to_le_bytes());
    ship.extend_from_slice(&[0; 4]);
    put(&mut ship, &[1e6]);
    ship.extend_from_slice(&[0; 8 + 12]);
    ship.extend_from_slice(&1u32.to_le_bytes());
    ship
}

/// The same for ships that fly by thrusters, whether somebody asks for something, something else steers them or nobody does.
#[test]
fn a_warm_tick_with_thrusters_allocates_nothing() {
    let world = create(1, 0, 0, false);
    for id in 0..3u64 {
        let ship = one_block(id, [id as f64 * 50.0, 0.0, 0.0]);
        insert(world, &ship, &mut [0; INSERTED_BYTES]).unwrap();
        let mut fits = SHIP_ABI.to_le_bytes().to_vec();
        fits.extend_from_slice(&1u32.to_le_bytes());
        fits.extend_from_slice(&id.to_le_bytes());
        fits.extend_from_slice(&[0; 8]);
        for number in [0, 0, 0, 2, 0, 1, 0, 0] {
            fits.extend_from_slice(&i32::to_le_bytes(number));
        }
        fits.extend_from_slice(&1f64.to_le_bytes());
        fit(world, &fits, &mut [0; 4]).unwrap();
    }
    let mut input = SHIP_ABI.to_le_bytes().to_vec();
    input.extend_from_slice(&2u32.to_le_bytes());
    input.extend_from_slice(&[0; 24]);
    let mut asked = [0.0; 16];
    (asked[10], asked[12], asked[14]) = (2.0, 1.0, 0.0);
    let mut held = [0.0; 16];
    (held[6], held[7], held[8], held[9]) = (1.0, 5.0, 0.5, 1.0);
    for (id, kind, numbers) in [(0u64, DRIVE, asked), (1, HELM, held)] {
        input.extend_from_slice(&id.to_le_bytes());
        input.extend_from_slice(&kind.to_le_bytes());
        input.extend_from_slice(&[0; 4]);
        put(&mut input, &numbers);
    }
    let mut out = vec![0; RESULT_BYTES];
    for _ in 0..50 {
        tick(world, &input, &[], &[], &mut out).unwrap();
    }
    let before = COUNT.get();
    for _ in 0..50 {
        tick(world, &input, &[], &[], &mut out).unwrap();
    }
    assert_eq!(COUNT.get() - before, 0);
    close(world).unwrap();
}

#[test]
fn a_warm_tick_through_the_bridge_allocates_nothing() {
    let world = create(1, 0, 0, false);
    let mut input = SHIP_ABI.to_le_bytes().to_vec();
    input.extend_from_slice(&(MAX_SHIPS as u32).to_le_bytes());
    input.extend_from_slice(&[0; 24]);
    for id in 0..MAX_SHIPS as u64 {
        let ship = one_block(id, [id as f64 * 50.0, 0.0, 0.0]);
        insert(world, &ship, &mut [0; INSERTED_BYTES]).unwrap();

        input.extend_from_slice(&id.to_le_bytes());
        input.extend_from_slice(&HELM.to_le_bytes());
        input.extend_from_slice(&[0; 4]);
        put(
            &mut input,
            &[3.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 5.0, 0.5, 1.0],
        );
        input.extend_from_slice(&[0; 48]);
    }
    let mut out = vec![0; RESULT_BYTES];
    for _ in 0..50 {
        tick(world, &input, &[], &[], &mut out).unwrap();
    }
    let before = COUNT.get();
    for _ in 0..50 {
        tick(world, &input, &[], &[], &mut out).unwrap();
    }
    assert_eq!(COUNT.get() - before, 0);
    close(world).unwrap();
}

/// Entries of the ground buffer.
#[derive(Default)]
struct News(Vec<u8>);

impl News {
    fn entry(mut self, at: [i32; 3], what: u32) -> Self {
        at.iter()
            .for_each(|v| self.0.extend_from_slice(&v.to_le_bytes()));
        self.0.extend_from_slice(&what.to_le_bytes());
        self
    }

    /// Some blocks well inside a section, so that nothing changes for its neighbours.
    fn rough(self, at: [i32; 3], row: u64) -> Self {
        let mut new = self.entry(at, ROUGH);
        for word in 0..64 {
            let bits = if word == 8 * 4 + 1 { row } else { 0 };
            new.0.extend_from_slice(&bits.to_le_bytes());
        }
        new
    }
}

/// What a tick takes, exactly: nothing for work, and a piece for each layer of a section that was the same
/// everywhere and is not any more. A section has a layer for its blocks, one for those that never break and
/// one for the cells near a block, its own or a neighbour's.
#[test]
fn news_about_the_ground_takes_memory_only_for_new_ground() {
    let world = create(1, 0, 8, false);
    let input = [&SHIP_ABI.to_le_bytes()[..], &[0; 28]].concat();
    let mut out = vec![0; RESULT_BYTES];
    let mut takes = |news: &News| {
        let before = COUNT.get();
        tick(world, &input, &news.0, &[], &mut out).unwrap();
        COUNT.get() - before
    };
    let new = News::default;
    let place = |i: i32| [i % 8 * 2, i / 8 % 4 * 2, i / 32 * 2];
    let all_rough = |row| (0..MAX_ROUGH as i32).fold(new(), |n, i| n.rough(place(i), row));
    // As much as fits into a tick, and gone again. After that there is room for everything below.
    let far = |i: i32| [100 + i % 32, i / 32 % 8, i / 256];
    let everything = |what| (0..MAX_PLAIN as i32).fold(all_rough(6), |n, i| n.entry(far(i), what));
    // 128 of them well inside each rough section.
    let cells = |what| {
        let within = |j: i32| [4 + j % 8, 4 + j / 8 % 4, 4 + j / 32];
        let at = |i: i32| [0, 1, 2].map(|a| place(i / 128)[a] * 16 + within(i % 128)[a]);
        (0..MAX_PLAIN as i32).fold(new(), |n, i| n.entry(at(i), what))
    };
    let nothing = (0..MAX_ROUGH as i32).fold(new(), |n, i| n.entry(place(i), FORGET));
    let gone = (0..MAX_PLAIN as i32).fold(new(), |n, i| n.entry(far(i), FORGET));
    for _ in 0..3 {
        takes(&everything(SECTION));
        takes(&cells(1));
        takes(&cells(0));
        takes(&gone);
        takes(&nothing);
    }

    assert_eq!(takes(&new()), 0, "no news");

    // New sections.
    assert_eq!(takes(&everything(SECTION)), 2 * MAX_ROUGH as u64, "new");
    assert_eq!(
        takes(&new().entry([40, 4, 40], SECTION)),
        0,
        "new and empty"
    );
    let solid = new().entry([50, 4, 50], SECTION + 1);
    assert_eq!(takes(&solid), 26, "what is near it, around it");

    // Sections that are there already.
    assert_eq!(takes(&everything(SECTION)), 0, "all the same again");
    assert_eq!(takes(&all_rough(12)), 0, "other blocks");
    assert_eq!(takes(&cells(1)), 0, "as many cells as may be");
    assert_eq!(takes(&all_rough(12)), 0, "and back");
    let cell = [5, 8, 5];
    for what in [1, 0, 1] {
        assert_eq!(takes(&new().entry(cell, what)), 0, "a cell of a rough one");
    }
    assert_eq!(
        takes(&new().entry(cell, 2)),
        1,
        "the first that never breaks"
    );
    let cell = [40 * 16 + 5, 4 * 16 + 5, 40 * 16 + 5];
    assert_eq!(takes(&new().entry(cell, 1)), 2, "an empty one turns rough");
    assert_eq!(takes(&new().entry(cell, 0)), 0, "and empty again");

    // Sections that go.
    assert_eq!(takes(&nothing), 0, "forgotten");
    assert_eq!(takes(&gone), 0, "forgotten");
    assert_eq!(takes(&new().entry([50, 4, 50], FORGET)), 0, "forgotten");
    close(world).unwrap();
}

/// Each ship has its own copy of the ground, which follows.
#[test]
fn news_beside_a_ship_at_rest_takes_no_memory() {
    let world = create(1, 0, 1, false);
    let input = [&SHIP_ABI.to_le_bytes()[..], &[0; 28]].concat();
    let mut out = vec![0; RESULT_BYTES];
    // A floor of four blocks, and the ship on it.
    let mut floor = News::default();
    for at in (-3..3).flat_map(|x| (-3..3).map(move |z| [x, 0, z])) {
        floor = floor.entry(at, ROUGH);
        for word in 0..64 {
            let bits = if word < 16 { u64::MAX } else { 0 };
            floor.0.extend_from_slice(&u64::to_le_bytes(bits));
        }
    }
    let ship = one_block(1, [8.0, 4.0, 8.0]);
    insert(world, &ship, &mut [0; INSERTED_BYTES]).unwrap();
    // A block that comes and goes, beside the ship and under it, and the whole floor again.
    let cell = |at, what| News::default().entry(at, what);
    let news = [
        cell([10, 4, 8], 1),
        cell([10, 4, 8], 0),
        cell([8, 3, 8], 0),
        cell([8, 3, 8], 1),
        floor,
    ];
    tick(world, &input, &news[4].0, &[], &mut out).unwrap();
    let mut round = || {
        let before = COUNT.get();
        for news in &news {
            tick(world, &input, &news.0, &[], &mut out).unwrap();
        }
        COUNT.get() - before
    };
    (0..20).for_each(|_| _ = round());
    assert_eq!((0..20).map(|_| round()).sum::<u64>(), 0);
    let waits = &out[TICKED_HEADER + 152..][..4];
    assert_eq!(waits, [0; 4], "it lies on the floor");
    close(world).unwrap();
}

/// D-062: explosions ask shields outside the one call per tick, so asking has to be next to free.
#[test]
fn an_explosion_at_shields_allocates_nothing() {
    let world = create_world_inner();
    let slab = |cmds: &[RawCommand]| cmds.iter().flat_map(|c| c.to_le_bytes()).collect::<Vec<u8>>();
    let (mut facts, mut mirror) = (vec![0; 64 * RawEvent::SIZE], vec![0; MIRROR_ROOM]);
    let place: Vec<_> = (1..=16).flat_map(|id| [RawCommand::shield_place(id, 1, false, [0; 3], 0), RawCommand::shield_restore(id, 1.0, 0.0, 0.0, false)]).collect();
    let mut blast = vec![RawCommand::blast(1, 8.0, 0.01, 0)];
    blast.extend((1..=16).map(|id| RawCommand::blast_at(id, glam::Vec3::new(9.5, 0.5, 0.5))));
    let (place, blast) = (slab(&place), slab(&blast));
    shield_batch_buffers(world, &place, &mut facts, &mut mirror);
    shield_batch_buffers(world, &blast, &mut facts, &mut mirror);
    let before = COUNT.get();
    for _ in 0..1000 {
        assert_eq!(shield_batch_buffers(world, &blast, &mut facts, &mut mirror), 16);
    }
    assert_eq!(COUNT.get(), before);
    destroy_world_inner(world);
}

/// A petal of 660 blocks that goes and comes takes no memory once that has happened before.
#[test]
fn a_petal_that_opens_and_closes_takes_no_memory() {
    let world = create(1, 0, 0, false);
    let deck = (0..60 * 30).map(|i| [i % 60, 0, i / 60]);
    let petal: Vec<_> = (0..660).map(|i| [10 + i % 33, 1 + i / 33, 15]).collect();
    let blocks: Vec<_> = deck.chain(petal.iter().copied()).collect();
    let mut ship = one_block(1, [0.0; 3]);
    ship.truncate(SHIP_HEADER + MATERIAL_BYTES);
    ship[SHIP_HEADER - 4..SHIP_HEADER].copy_from_slice(&(blocks.len() as u32).to_le_bytes());
    let sets = |cells: &[[i32; 3]], material: u32| -> Vec<u8> {
        let set = |c: &[i32; 3]| [c[0] as u32, c[1] as u32, c[2] as u32, material];
        cells
            .iter()
            .flat_map(set)
            .flat_map(u32::to_le_bytes)
            .collect()
    };
    ship.extend(sets(&blocks, 1));
    // Some of the deck are plates that hang on it.
    ship[JOIN_BYTES + 4..][..4].copy_from_slice(&2u32.to_le_bytes());
    for (key, first) in [(3u64, 0u32), (4, 1700)] {
        ship.extend_from_slice(&key.to_le_bytes());
        let numbers = [30, 0, 2, first, 49, 0];
        ship.extend(numbers.into_iter().flat_map(u32::to_le_bytes));
    }
    insert(world, &ship, &mut [0; INSERTED_BYTES]).unwrap();
    // While it is out it is a load, at three places one after the other.
    let batch = |petal: &[[i32; 3]], material, kg: f64, x: f64| {
        let head = [1, 0, BUILD, petal.len() as u32, SAME_HELM, 0, 0, 0, 1, 0];
        let head = head.into_iter().flat_map(u32::to_le_bytes);
        let mut out: Vec<u8> = head.chain(sets(petal, material)).collect();
        out.extend_from_slice(&5u64.to_le_bytes());
        put(&mut out, &[kg, x, 11.0, 15.5]);
        put(&mut out, &[kg, kg, kg, 0.0, 0.0, 0.0]);
        out.extend(sets(&[[10, 0, 15]], 0));
        out
    };
    let (open, closed) = (batch(&petal, 0, 5e5, 26.5), batch(&petal, 1, 0.0, 26.5));
    let moves = batch(&[], 0, 5e5, 30.0);
    let input = [&SHIP_ABI.to_le_bytes()[..], &[0; 28]].concat();
    let mut out = vec![0; RESULT_BYTES];
    let mut round = |world| {
        let before = COUNT.get();
        for (batch, blocks) in [(&open, 1800u64), (&moves, 1800), (&closed, 2460)] {
            tick(world, &input, &[], batch, &mut out).unwrap();
            assert_eq!(out[TICKED_HEADER + 8..][..8], blocks.to_le_bytes());
        }
        COUNT.get() - before
    };
    (0..5).for_each(|_| _ = round(world));
    assert_eq!((0..20).map(|_| round(world)).sum::<u64>(), 0);
    close(world).unwrap();
}
