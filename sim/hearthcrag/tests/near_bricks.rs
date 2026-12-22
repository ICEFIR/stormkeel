//! The search for near bricks skips whole boxes of them. It must list the same ones as a look at each.

use glam::{DMat3, DQuat, DVec3};
use hearthcrag::contact::{Rigid, Sample, near_bricks};
use hearthcrag::grid::{BitGrid, Shape};
use hearthcrag::scenery::test_hull;

fn dice(seed: u64) -> impl FnMut() -> f64 {
    let mut state = seed;
    move || {
        state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
        let x = (state ^ state >> 30).wrapping_mul(0xbf58_476d_1ce4_e5b9);
        let x = (x ^ x >> 27).wrapping_mul(0x94d0_49bb_1331_11eb);
        (x ^ x >> 31) as f64 / u64::MAX as f64
    }
}

fn shape(dims: [i32; 3], cells: impl Iterator<Item = [i32; 3]>) -> Shape {
    let mut grid = BitGrid::new(dims.map(|d| (d + 23) / 8 * 8));
    cells.for_each(|c| grid.set(c.map(|v| v + 8), true));
    Shape::new(grid)
}

fn full(dims: [i32; 3]) -> Shape {
    let [nx, ny, nz] = dims;
    let cells = (0..nx * ny * nz).map(|i| [i % nx, i / nx % ny, i / (nx * ny)]);
    shape(dims, cells)
}

#[test]
fn boxes_of_bricks_lose_none() {
    let mut roll = dice(7);
    let hull = test_hull(150, 40, 40);
    let lo = [0, 1, 2].map(|a| hull.iter().map(|b| b.at[a]).min().unwrap());
    let hi = [0, 1, 2].map(|a| hull.iter().map(|b| b.at[a]).max().unwrap());
    let dims = [0, 1, 2].map(|a| hi[a] - lo[a] + 1);
    let cells = hull.iter().map(|b| [0, 1, 2].map(|a| b.at[a] - lo[a]));
    let dust: Vec<_> = (0..60)
        .map(|_| [90.0, 70.0, 50.0].map(|n| (roll() * n) as i32))
        .collect();
    let shapes = [
        shape(dims, cells),
        shape([90, 70, 50], dust.into_iter()),
        full([1, 1, 1]),
        full([33, 31, 17]),
        // Too long for one mask of boxes of the usual size, along x and along y.
        full([2300, 9, 9]),
        full([9, 4200, 3]),
    ];
    let (mut some, mut none, mut listed) = (0, 0, 0);
    let (mut all, mut each) = (Vec::new(), Vec::new());
    for n in 0..6000 {
        let mut pick = || &shapes[(roll() * 5.999) as usize];
        let (balls, target) = (pick(), pick());
        // Every other time on the grid, where the sides of boxes and bricks fall together.
        let even = n % 2 == 0;
        let turn = if even {
            let quarter = |x: f64| (x * 4.0).floor() * std::f64::consts::FRAC_PI_2;
            DQuat::from_rotation_y(quarter(roll())) * DQuat::from_rotation_x(quarter(roll()))
        } else {
            DQuat::from_xyzw(roll() - 0.5, roll() - 0.5, roll() - 0.5, roll() - 0.5).normalize()
        };
        let rot = DMat3::from_quat(turn);
        let mut inside = |s: &Shape| DVec3::from_array(s.solid.dims.map(|d| f64::from(d) * roll()));
        let (from, to) = (inside(balls), inside(target));
        let away = DVec3::new(roll() - 0.5, roll() - 0.5, roll() - 0.5) * 80.0;
        let mut shift = to + away - rot * from;
        let mut travel = roll() * roll() * 20.0;
        if even {
            (shift, travel) = ((shift * 2.0).round() / 2.0, (travel * 2.0).round() / 2.0);
        }
        let map = Rigid { rot, shift };
        let every: Vec<u32> = (0..balls.brick_count.len() as u32).collect();
        let one_by_one = Some((&every[..], Sample::ALL));
        near_bricks(balls, target, &map, travel, one_by_one, &mut each);
        near_bricks(balls, target, &map, travel, None, &mut all);
        assert_eq!(all, each, "case {n}");
        listed += each.len();
        *if each.is_empty() {
            &mut none
        } else {
            &mut some
        } += 1;
    }
    assert!(some > 1000 && none > 500, "{some} {none} {listed}");
}

/// The outermost corner of a box of bricks is that of a brick too. Where it just reaches a cell of the
/// target, rounding may say yes for the brick and no for the box.
#[test]
fn rounding_at_the_corner_of_a_box_loses_none() {
    let mut roll = dice(11);
    // One block in every brick, and a wall whose first cells of four blocks begin at 4.
    let balls = shape(
        [48; 3],
        (0..216).map(|i| [i % 6, i / 6 % 6, i / 36].map(|v| v * 8 + 4)),
    );
    let wall = full([33, 31, 17]);
    let every: Vec<u32> = (0..balls.brick_count.len() as u32).collect();
    let (mut all, mut each) = (Vec::new(), Vec::new());
    let mut reached = 0;
    for n in 0..4000 {
        let turn = DQuat::from_xyzw(roll() - 0.5, roll() - 0.5, roll() - 0.5, roll() - 0.5);
        let rot = DMat3::from_quat(turn.normalize());
        let ahead = rot.row(0);
        let brick = [0, 1, 2].map(|a| if ahead[a] > 0.0 { 3 } else { 4 });
        let centre = DVec3::from_array(brick.map(|v| f64::from(v * 8 + 4)));
        let travel = roll() * 3.0;
        let reach = ahead.abs().element_sum() * 3.5 + travel;
        let shift = DVec3::new(4.0 - reach, 20.0, 16.0) - rot * centre;
        let map = Rigid { rot, shift };
        let one_by_one = Some((&every[..], Sample::ALL));
        near_bricks(&balls, &wall, &map, travel, one_by_one, &mut each);
        near_bricks(&balls, &wall, &map, travel, None, &mut all);
        assert_eq!(all, each, "case {n}");
        reached += each.contains(&(balls.brick_index(brick) as u32)) as u32;
    }
    assert!(reached > 500 && reached < 3500, "{reached}");
}
