use super::*;

/// The Mountainmover; her sheets were drawn by hand, 28 of 44 by 52.
const BIG: Vec3 = Vec3::new(84.5, 23.5, 36.0);
const BIG_OVAL: Vec3 = Vec3::new(118.5, 37.4, 46.0);
/// She has one sheet to each side.
const BOAT: Vec3 = Vec3::new(6.0, 2.0, 2.5);
const BOAT_OVAL: Vec3 = Vec3::new(12.0, 7.0, 7.5);
/// A shell of the 100 mm gun flies so far in a tick.
const SHELL: f64 = 6.83;

/// Numbers from 0 to 1 that are the same every time.
fn numbers() -> impl FnMut() -> f64 {
    let mut x = 88172645463325252u64;
    move || {
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        (x >> 11) as f64 / (1u64 << 53) as f64
    }
}

/// Half the width and height of a rectangle without corners, and how much was cut off.
fn measures(sheet: &Sheet) -> DVec3 {
    let [wide, slanted, high] = [0, 1, 2].map(|i| sheet.outline.edges[i].1);
    DVec3::new(wide, high, wide + high - slanted * 2f64.sqrt())
}

/// The same table is in `ShieldSheetsTest.java`: ships, how many sheets each has, and all numbers of these added up with weights.
#[test]
fn java_draws_the_same_sheets() {
    const SHIPS: [([f32; 3], usize, f64); 9] = [
        ([84.5, 23.5, 36.0], 28, 78934.654558), ([165.0, 55.0, 60.0], 28, 139723.188649), ([210.0, 60.0, 75.0], 20, 137662.783681), ([60.0, 15.0, 17.0], 14, 35669.385221), ([12.0, 3.5, 4.0], 6, 8408.994277),
        ([6.0, 2.0, 2.5], 6, 5586.221384), ([36.0, 23.5, 84.5], 28, 64535.297572), ([84.5, 84.5, 84.5], 24, 141275.645230), ([20.0, 150.0, 20.0], 22, 69639.907848),
    ];
    for (ship, count, sum) in SHIPS {
        let sheets = round(ship.into());
        let numbers = sheets.iter().flat_map(|s| [s.middle, s.right, s.up, s.out, measures(s)]).flat_map(|v| v.to_array());
        let found: f64 = numbers.enumerate().map(|(i, v)| (i % 97 + 1) as f64 * v).sum();
        assert!(sheets.len() == count && (found - sum).abs() < 1e-5, "{ship:?}: {} sheets, {found:.9}", sheets.len());
    }
}

/// A rectangle without corners, and faces of a body with slanted sides: a trapezoid, one that leans, a six-cornered end, a triangle.
fn shapes() -> Vec<Vec<DVec2>> {
    let cut = [(22.0, -19.0), (22.0, 19.0), (15.0, 26.0), (-15.0, 26.0), (-22.0, 19.0), (-22.0, -19.0), (-15.0, -26.0), (15.0, -26.0)];
    let faces: [&[(f64, f64)]; 5] = [
        &cut, &[(34.0, -10.0), (34.0, 9.0), (-34.0, 19.0), (-34.0, -19.0)], &[(30.0, 2.0), (22.0, 18.0), (-31.0, 11.0), (-25.0, -20.0)],
        &[(23.0, 0.0), (9.0, 11.0), (-9.0, 11.0), (-23.0, 0.0), (-9.0, -11.0), (9.0, -11.0)], &[(20.0, -12.0), (0.0, 24.0), (-20.0, -12.0)],
    ];
    faces.iter().map(|face| face.iter().map(|&corner| corner.into()).collect()).collect()
}

/// The shape with every edge moved in by so much, found by cutting it along each of them.
fn moved_in(shape: &[DVec2], room: f64) -> Vec<DVec2> {
    let mut all = shape.to_vec();
    for i in 0..shape.len() {
        let (a, b) = (shape[i], shape[(i + 1) % shape.len()]);
        let inside = |p: DVec2| (b - a).normalize().perp_dot(p - a) - room;
        all = (0..all.len()).flat_map(|i| {
            let (p, q) = (all[i], all[(i + 1) % all.len()]);
            let (ip, iq) = (inside(p), inside(q));
            let crossing = ((ip < 0.0) != (iq < 0.0)).then(|| p.lerp(q, ip / (ip - iq)));
            [(ip >= 0.0).then_some(p), crossing].into_iter().flatten()
        }).collect();
    }
    all
}

/// Whatever its shape: a place is caught only where the sheet is seen, and the way it is pushed is the shortest there is.
#[test]
fn a_sheet_has_its_real_outline_and_takes_the_shortest_way() {
    let mut r = numbers();
    for (n, shape) in shapes().iter().enumerate() {
        let outline = Outline::new(shape);
        for room in [0.0, 0.5, 1.5] {
            let corners = moved_in(shape, room);
            let edges = || (0..corners.len()).map(|i| (corners[i], corners[(i + 1) % corners.len()])).filter(|(a, b)| a.distance(*b) > 1e-9);
            let (mut inside, mut beside) = (0, 0);
            for _ in 0..3000 {
                let at = DVec2::new(r() - 0.5, r() - 0.5) * 80.0;
                let within = edges().all(|(a, b)| (b - a).perp_dot(at - a) >= -1e-9);
                let way = outline.way_to(at, room);
                if room == 0.0 {
                    assert_eq!(outline.holds(at), within, "shape {n}: {at}");
                }
                if within {
                    inside += 1;
                    assert!(way.length() < 1e-9, "shape {n}, room {room}: {at} is inside, but it would go {way}");
                    continue;
                }
                beside += 1;
                let nearest = edges().map(|(a, b)| at.distance(a + (b - a) * ((at - a).dot(b - a) / (b - a).length_squared()).clamp(0.0, 1.0))).fold(f64::INFINITY, f64::min);
                assert!((way.length() - nearest).abs() < 1e-6, "shape {n}, room {room}: from {at} it goes {way}, but {nearest} is enough");
                assert!(edges().all(|(a, b)| (b - a).normalize().perp_dot(at - way - a) >= -1e-6), "shape {n}, room {room}: {at} is not caught after {way}");
            }
            assert!(inside > 200 && beside > 500, "shape {n}: {inside} and {beside} prove little");
        }
    }
}

/// The same with sheets that stand in space in any direction: only what goes through the shape from outside is stopped.
#[test]
fn a_slanted_sheet_stops_what_goes_through_it() {
    let mut r = numbers();
    for shape in shapes() {
        let turn = glam::DQuat::from_euler(glam::EulerRot::YXZ, r() * 6.0, r() * 6.0, r() * 6.0);
        let sheet = Sheet { middle: DVec3::new(3.0, -8.0, 40.0), right: turn * DVec3::X, up: turn * DVec3::Y, out: turn * DVec3::Z, outline: Outline::new(&shape) };
        let sheets = Sheets { ship: BIG, pushes: vec![Push { sheet: 0, now: [2.0, -3.0], goal: [2.0, -3.0], waits: 5, told: REST }], places: vec![sheet] };
        let mut stopped = 0;
        for _ in 0..2000 {
            let over = DVec2::new(r() - 0.5, r() - 0.5) * 80.0;
            let through = sheet.middle + sheet.right * (over.x + 2.0) + sheet.up * (over.y - 3.0);
            let way = turn * DVec3::new((r() - 0.5) * 3.0, (r() - 0.5) * 3.0, -1.0) * 20.0;
            let within = (0..shape.len()).all(|i| (shape[(i + 1) % shape.len()] - shape[i]).perp_dot(over - shape[i]) >= 0.0);
            let found = sheets.entry(through - way * 0.5, through + way * 0.5);
            assert_eq!(found.map(|(share, _)| (share - 0.5).abs() < 1e-9), within.then_some(true), "at {over}");
            assert_eq!(sheets.entry(through + way * 0.5, through - way * 0.5), None, "from inside everything goes out");
            assert_eq!(sheets.away(through + sheet.out * 4.0).is_some_and(|(gap, _)| (gap - 4.0).abs() < 1e-9), within);
            stopped += usize::from(within);
        }
        assert!(stopped > 200, "{stopped} prove little");
    }
}

/// What was read from a save knows its places again, and a ship that cannot be is refused instead of being worked out.
#[test]
fn a_saved_shield_knows_its_places_again() {
    let mut sheets = Sheets::new(BIG);
    sheets.pushes.push(Push { sheet: 27, now: [1.0, 0.0], goal: [2.0, 0.0], waits: 3, told: REST });
    assert_eq!(Sheets::from(Stored::from(sheets.clone())), sheets);
    for ship in [Vec3::splat(f32::INFINITY), Vec3::splat(f32::NAN), Vec3::splat(-3.0), Vec3::splat(9e9)] {
        assert!(Sheets::from(Stored { ship, pushes: vec![] }).fits().is_err());
    }
    sheets.pushes[0].sheet = 28;
    assert!(sheets.fits().is_err(), "she has only 28");
}

/// Where a corner is cut off nobody sees a sheet, so nothing is stopped there, and a light shot goes through.
#[test]
fn a_cut_corner_stops_nothing() {
    let sheets = Sheets::new(BIG);
    let sheet = round(BIG)[1];
    let through = |x: f64, y: f64| {
        let at = sheet.middle + sheet.right * x + sheet.up * y;
        (sheets.entry(at + sheet.out * 5.0, at - sheet.out * 5.0).is_some(), sheets.away(at + sheet.out * 5.0).is_some())
    };
    assert_eq!(through(21.0, 25.0), (false, false));
    assert_eq!(through(21.0, 18.0), (true, true));
    assert_eq!(through(14.0, 25.0), (true, true));
}

#[test]
fn no_ship_has_too_many() {
    let mut r = numbers();
    for _ in 0..20_000 {
        let ship = Vec3::from_array(std::array::from_fn(|_| (0.5 * 4096f64.powf(r())) as f32));
        let count = round(ship).len();
        assert!((6..=MOST_SHEETS).contains(&count), "{ship} has {count}");
    }
}

/// Slow and simple: it goes along the way in small steps and looks which sheet it has just gone through.
fn slowly(sheets: &Sheets, from: DVec3, to: DVec3) -> Option<f64> {
    const STEPS: u32 = 4000;
    let at = |i: u32| from.lerp(to, f64::from(i) / f64::from(STEPS));
    let all = round(sheets.ship);
    (1..=STEPS).find(|&i| {
        all.iter().enumerate().any(|(n, s)| {
            let push = sheets.now(n).as_dvec2();
            let flat = (at(i) - s.middle).dot(s.right) - push.x;
            let high = (at(i) - s.middle).dot(s.up) - push.y;
            let DVec3 { x: wide, y: tall, z: cut } = measures(s);
            s.before(at(i - 1)) > 0.0 && s.before(at(i)) <= 0.0 && flat.abs() <= wide && high.abs() <= tall && flat.abs() + high.abs() <= wide + tall - cut
        })
    }).map(|i| (f64::from(i) - 0.5) / f64::from(STEPS))
}

#[test]
fn a_way_is_stopped_where_a_sheet_is_and_nowhere_else() {
    let mut r = numbers();
    let mut sheets = Sheets::new(BIG);
    sheets.pushes = vec![Push { sheet: 1, now: [3.0, -2.0], goal: [3.0, -2.0], waits: 9, told: REST }, Push { sheet: 9, now: [-4.0, 1.0], goal: REST, waits: 0, told: REST }];
    let (mut stopped, mut through, mut close) = (0, 0, 0);
    for _ in 0..1500 {
        let mut place = |far: f64| DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5) * 2.0 * far * BIG_OVAL.as_dvec3();
        let (from, to) = (place(2.0), place(0.8));
        match (sheets.entry(from, to).map(|(share, _)| share), slowly(&sheets, from, to)) {
            (Some(a), Some(b)) if (a - b).abs() < 1e-3 => stopped += 1,
            (None, None) => through += 1,
            _ => close += 1, // it passes right at an edge, where the slow steps are too coarse
        }
    }
    assert!(stopped > 600 && through > 200 && close <= 4, "{stopped} stopped, {through} through, {close} differ");
}

/// Flies in from this place with this way in each tick, a little lower each time, and says where it was stopped. Each tick is worked off as in the bank.
fn fly(sheets: &mut Sheets, oval: Vec3, shots: &mut [(DVec3, DVec3)], ticks: usize) -> Vec<bool> {
    let mut caught = vec![false; shots.len()];
    for _ in 0..ticks {
        for (n, (at, way)) in shots.iter_mut().enumerate().filter(|(n, _)| !caught[*n]).collect::<Vec<_>>() {
            let next = *at + *way;
            caught[n] = sheets.entry(*at, next).is_some();
            if !caught[n] {
                sheets.call(oval, next, *way);
            }
            *at = next;
            way.y -= 0.01;
        }
        sheets.step();
    }
    caught
}

/// A place in the middle of the gap between two sheets that stand along the side.
const GAP_AT: DVec3 = DVec3::new(0.0, 5.0, 49.0);

#[test]
fn a_sheet_comes_to_a_shot_that_would_pass_beside_it() {
    let straight = DVec3::new(0.0, 0.0, -SHELL);
    let from = |ticks: f64| GAP_AT - straight * ticks;
    // Without anybody who calls, it goes through: nothing invisible stops it.
    assert_eq!(Sheets::new(BIG).entry(from(1.0), DVec3::ZERO), None);

    let mut sheets = Sheets::new(BIG);
    assert_eq!(fly(&mut sheets, BIG_OVAL, &mut [(from(9.5), straight)], 30), [true]);
    // It has gone back softly, and is at rest again.
    let mut left: Vec<f32> = vec![];
    for _ in 0..200 {
        left.push(sheets.pushes.first().map_or(0.0, |p| Vec2::from(p.now).length()));
        sheets.step();
    }
    assert!(left.windows(2).all(|w| w[0] >= w[1] && w[0] - w[1] <= SOFT + 1e-5), "{left:?}");
    assert!(sheets.pushes.is_empty(), "{:?}", sheets.pushes);

    // From close by there is no time.
    assert_eq!(fly(&mut Sheets::new(BIG), BIG_OVAL, &mut [(from(1.5), straight)], 30), [false]);
}

#[test]
fn from_far_most_gaps_are_closed_and_from_close_by_few() {
    let mut r = numbers();
    let (mut far, mut near, mut gaps) = (0, 0, 0);
    while gaps < 400 {
        // Somebody shoots at her side from any direction.
        let target = DVec3::new((r() - 0.5) * 150.0, (r() - 0.5) * 60.0, 30.0);
        let way = DVec3::new((r() - 0.5) * 0.8, (r() - 0.5) * 0.4, -1.0).normalize() * SHELL;
        if Sheets::new(BIG).entry(target - way * 20.0, target).is_some() {
            continue;
        }
        gaps += 1;
        far += usize::from(fly(&mut Sheets::new(BIG), BIG_OVAL, &mut [(target - way * 14.0, way)], 30) == [true]);
        near += usize::from(fly(&mut Sheets::new(BIG), BIG_OVAL, &mut [(target - way * 3.8, way)], 30) == [true]);
    }
    // The rest would pass near a corner or over the upper edge, where a sheet would have to go farther than it may.
    assert!(far >= 360, "only {far} of {gaps} are caught from far");
    assert!(near <= 60, "{near} of {gaps} are caught from close by");
}

#[test]
fn one_sheet_catches_one_shot_at_a_time() {
    let sheet = round(BOAT).into_iter().find(|s| s.out.z > 0.9).unwrap();
    let way = DVec3::new(0.0, 0.0, -2.0);
    let beside = |side: f64| sheet.middle + sheet.right * side * (measures(&sheet).x + 1.0) - way * 8.0;
    for side in [-1.0, 1.0] {
        assert_eq!(fly(&mut Sheets::new(BOAT), BOAT_OVAL, &mut [(beside(side), way)], 30), [true]);
    }
    assert_eq!(fly(&mut Sheets::new(BOAT), BOAT_OVAL, &mut [(beside(-1.0), way), (beside(1.0), way)], 30), [true, false]);
}

#[test]
fn a_shot_that_misses_the_ship_moves_nothing() {
    let mut sheets = Sheets::new(BIG);
    let over = DVec3::new(0.0, 60.0, 80.0);
    assert_eq!(fly(&mut sheets, BIG_OVAL, &mut [(over, DVec3::new(0.0, 0.0, -SHELL)), (GAP_AT, DVec3::Z * SHELL), (over, DVec3::ZERO)], 10), [false; 3]);
    assert!(sheets.pushes.is_empty());
}

/// She turns while the shell flies, so its way bends in her eyes.
#[test]
fn a_sheet_follows_when_the_ship_turns() {
    let turn = |tick: f64, at: DVec3| glam::DQuat::from_rotation_y(-0.004 * tick) * at;
    let mut sheets = Sheets::new(BIG);
    let way = DVec3::new(0.0, 0.0, -SHELL);
    let mut caught = 0;
    for aim in -30..30 {
        let start = DVec3::new(f64::from(aim) * 2.0, 5.0, 49.0 + 15.0 * SHELL);
        caught += (0..30).any(|n| {
            let at = |tick: f64| turn(tick, start + way * tick);
            let (from, to) = (at(f64::from(n)), at(f64::from(n + 1)));
            let stopped = sheets.entry(from, to).is_some();
            if !stopped {
                sheets.call(BIG_OVAL, to, to - from);
            }
            sheets.step();
            stopped
        }) as usize;
        (0..200).for_each(|_| sheets.step());
    }
    assert_eq!(caught, 60);
}

#[test]
fn an_explosion_is_held_only_right_before_a_sheet() {
    let sheets = Sheets::new(BIG);
    let sheet = round(BIG)[0];
    let (gap, place) = sheets.away(sheet.middle + sheet.out * 3.0).unwrap();
    assert!((gap - 3.0).abs() < 1e-9 && place.as_dvec3().distance(sheet.middle) < 1e-4);
    assert_eq!(sheets.away(GAP_AT + DVec3::Z * 3.0).map(|(gap, _)| gap > 20.0), None);
    assert_eq!(sheets.away(DVec3::ZERO), None);
}
