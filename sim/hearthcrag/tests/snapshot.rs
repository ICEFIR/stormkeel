//! A snapshot spread over many ticks equals the live blocks, whatever changes in between.

use std::collections::BTreeMap;

use hearthcrag::hull::{Block, Hull};
use hearthcrag::scenery::{palette, test_hull};
use hearthcrag::snapshot::{Cells, Snapshot};

/// A host world: every block by position.
type Live = BTreeMap<[i32; 3], u8>;

fn read(live: &Live, section: [i32; 3], cells: &mut Cells) {
    for (i, cell) in cells.iter_mut().enumerate() {
        let i = i as i32;
        let at = [i % 16, i / 16 % 16, i / 256];
        let at = [0, 1, 2].map(|a| section[a] * 16 + at[a]);
        *cell = live.get(&at).copied().unwrap_or(0);
    }
}

#[test]
fn a_slow_copy_of_changing_blocks_ends_up_exact() {
    // Off the section grid and partly below zero, as real ships are.
    let offset = [-37, 5, -9];
    let place = |b: Block| ([0, 1, 2].map(|a| b.at[a] + offset[a]), b.material);
    let mut live: Live = test_hull(90, 21, 30).into_iter().map(place).collect();
    let solid: Vec<[i32; 3]> = live.keys().copied().collect();
    let bounds = [offset, [0, 1, 2].map(|a| offset[a] + [90, 21, 30][a])];
    let mut snapshot = Snapshot::new(bounds).unwrap();
    let mut seed = 1u64;
    let mut random = |n: usize| {
        seed = seed
            .wrapping_mul(6_364_136_223_846_793_005)
            .wrapping_add(1_442_695_040_888_963_407);
        (seed >> 33) as usize % n
    };
    // Repaints, removals and additions; each block changed is reported once, like a host would.
    let mut change = |live: &mut Live, snapshot: &mut Snapshot| {
        for _ in 0..40 {
            let at = solid[random(solid.len())];
            let material = [0, 1, 2, 2][random(4)];
            // Additions far outside the ship's box must leave no trace.
            let outside = [at[0], at[1] + 500, at[2]];
            for (at, material) in [(at, material), (outside, 1)] {
                live.insert(at, material);
                snapshot.changed(Block { at, material });
            }
        }
    };
    let mut ticks = 0;
    loop {
        change(&mut live, &mut snapshot);
        assert!(snapshot.finish().is_none());
        ticks += 1;
        if snapshot.copy(3, |section, cells| read(&live, section, cells)) {
            break;
        }
    }
    assert!(ticks > 10, "the copy took {ticks} ticks");
    change(&mut live, &mut snapshot);

    // Removals above may have cut something loose; put everything back before the build so that it holds.
    for &at in &solid {
        live.insert(at, 1);
        snapshot.changed(Block { at, material: 1 });
    }
    let copied = snapshot.finish().unwrap();
    // The worker builds from its copy while the world moves on.
    change(&mut live, &mut snapshot);
    let hull = copied.build(palette()).unwrap();
    change(&mut live, &mut snapshot);
    let mut hull = snapshot.catch_up(hull).unwrap();

    let inside = |at: &[i32; 3]| (0..3).all(|a| at[a] >= bounds[0][a] && at[a] < bounds[1][a]);
    let expect: Live = live
        .into_iter()
        .filter(|(at, m)| *m != 0 && inside(at))
        .collect();
    let got: Live = hull
        .block_list()
        .into_iter()
        .map(|b| (b.at, b.material))
        .collect();
    assert_eq!(got, expect);
    assert_eq!(hull.mass(), hull.recount());
    // Everything derived from the blocks matches a hull built from them directly.
    hull.break_blocks(&[], 1);
    let fresh = Hull::build(&hull.block_list(), palette()).unwrap();
    assert_eq!(hull.surface_blocks(), fresh.surface_blocks());
    assert_eq!(
        hull.shape()
            .brick_count
            .iter()
            .map(|&n| n as u64)
            .sum::<u64>(),
        fresh.surface_blocks()
    );
}
