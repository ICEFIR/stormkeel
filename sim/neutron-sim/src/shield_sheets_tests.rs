use super::*;

/// The body round the Mountainmover.
const BIG: Vec3 = Vec3::new(114.0, 29.625, 46.0);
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

/// The hexagon that the owner saw beside it: the same rule with other numbers.
const HEXAGON: Form = Form { corners: [(1.0, 0.0), (0.40, 1.0)], middle: 0.52, end: 0.46, split: 2 };

/// The same table is in `ShieldSheetsTest.java`: bodies, and all numbers of their sheets added up with weights.
#[test]
fn java_draws_the_same_sheets() {
    const BODIES: [([f32; 3], f64); 6] = [
        ([114.0, 29.625, 46.0], 122993.690017), ([119.25, 36.5, 40.75], 127494.373237), ([29.0, 9.625, 14.125], 33647.609031), ([46.0, 29.625, 114.0], 127125.817718), ([60.0, 60.0, 60.0], 112482.246144), ([100.0, 6.0, 9.0], 96367.062101),
    ];
    for (size, sum) in BODIES {
        let sheets = round(&FORM, size.into());
        let edges = |s: &Sheet| s.outline.edges().iter().map(|(out, reach)| out.extend(*reach)).collect::<Vec<_>>();
        let numbers = sheets.iter().flat_map(|s| [vec![s.middle, s.right, s.up, s.out], edges(s)].concat()).flat_map(|v| v.to_array());
        let found: f64 = numbers.enumerate().map(|(i, v)| (i % 97 + 1) as f64 * v).sum();
        assert!(sheets.len() == 26 && (found - sum).abs() < 1e-5, "{size:?}: {} sheets, {found:.9}", sheets.len());
    }
}

/// The corners of a sheet where they are in space.
fn corners_of(sheet: &Sheet) -> Vec<DVec3> {
    let edges = sheet.outline.edges();
    (0..edges.len()).map(|k| {
        let ((a, m), (b, n)) = (edges[k], edges[(k + 1) % edges.len()]);
        let at = DVec2::new(m * b.y - n * a.y, n * a.x - m * b.x) / a.perp_dot(b);
        sheet.middle + sheet.right * at.x + sheet.up * at.y
    }).collect()
}

fn between(a: (DVec3, DVec3), b: (DVec3, DVec3)) -> f64 {
    let points = |(p, q): (DVec3, DVec3)| (0..=60).map(move |i| p.lerp(q, f64::from(i) / 60.0));
    points(a).map(|p| points(b).map(|q| p.distance(q)).fold(f64::INFINITY, f64::min)).fold(f64::INFINITY, f64::min)
}

/// Both forms, round a large ship: as many sheets as drawn, each looks out, and the gap is the same everywhere.
#[test]
fn the_sheets_are_as_they_were_drawn() {
    for (form, size) in [(&FORM, BIG), (&HEXAGON, Vec3::new(120.0, 29.75, 60.0))] {
        let sheets = round(form, size);
        assert_eq!(sheets.len(), 26);
        for (i, sheet) in sheets.iter().enumerate() {
            assert!(sheet.before(DVec3::ZERO) < 0.0 && (sheet.right.cross(sheet.up) - sheet.out).length() < 1e-9);
            let sides = |s: &Sheet| { let c = corners_of(s); (0..c.len()).map(|k| (c[k], c[(k + 1) % c.len()])).collect::<Vec<_>>() };
            for side in sides(sheet) {
                let others = sheets.iter().enumerate().filter(|(n, _)| *n != i).flat_map(|(_, s)| sides(s));
                let least = others.map(|other| between(side, other)).fold(f64::INFINITY, f64::min);
                assert!((least - 4.0).abs() < 0.05, "sheet {i} has a gap of {least}");
            }
        }
    }
}

/// Whatever the size: every sheet is there, whole, and larger than the gaps between them.
#[test]
fn every_body_has_all_its_sheets() {
    let mut r = numbers();
    for n in 0..20_000 {
        let size = Vec3::from_array(std::array::from_fn(|_| (0.5 * 4096f64.powf(r())) as f32));
        for form in [&FORM, &HEXAGON] {
            let sheets = round(form, size);
            assert!(sheets.len() == 26 && sheets.len() <= MOST_SHEETS);
            for sheet in &sheets {
                assert!(sheet.outline.edges().iter().all(|(out, reach)| out.is_finite() && *reach > 0.0) && sheet.outline.holds(DVec2::ZERO), "{n}: {size} has {sheet:?}");
                let corners = corners_of(sheet);
                assert!(corners.iter().all(|c| sheet.outline.past(sheet.across(*c)) < 1e-6 * f64::from(size.max_element())), "{n}: {size}: an edge is turned over");
            }
        }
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
        let sheets = Sheets { size: BIG, pushes: vec![Push { sheet: 0, now: [2.0, -3.0], goal: [2.0, -3.0], waits: 5, told: REST }], places: vec![sheet] };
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
    sheets.pushes.push(Push { sheet: 25, now: [1.0, 0.0], goal: [2.0, 0.0], waits: 3, told: REST });
    assert_eq!(Sheets::from(Stored::from(sheets.clone())), sheets);
    for ship in [Vec3::splat(f32::INFINITY), Vec3::splat(f32::NAN), Vec3::splat(-3.0), Vec3::splat(9e9)] {
        assert!(Sheets::from(Stored { size: ship, pushes: vec![] }).fits().is_err());
    }
    sheets.pushes[0].sheet = 26;
    assert!(sheets.fits().is_err(), "there are only 26");
}

/// Slow and simple: it goes along the way in small steps and looks which sheet it has just gone through.
fn slowly(sheets: &Sheets, from: DVec3, to: DVec3) -> Option<f64> {
    const STEPS: u32 = 4000;
    let at = |i: u32| from.lerp(to, f64::from(i) / f64::from(STEPS));
    let all = &sheets.places;
    (1..=STEPS).find(|&i| {
        all.iter().enumerate().any(|(n, s)| {
            let push = sheets.now(n).as_dvec2();
            let place = s.across(at(i)) - push;
            let corners: Vec<DVec2> = corners_of(s).iter().map(|c| s.across(*c)).collect();
            s.before(at(i - 1)) > 0.0 && s.before(at(i)) <= 0.0 && (0..corners.len()).all(|k| (corners[(k + 1) % corners.len()] - corners[k]).perp_dot(place - corners[k]) >= 0.0)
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
        let mut place = |far: f64| DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5) * 2.0 * far * BIG.as_dvec3();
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

/// A place in the middle of the gap between the sheet along her side and the one before it.
const GAP_AT: DVec3 = DVec3::new(63.84, 2.0, 46.0);

#[test]
fn a_sheet_comes_to_a_shot_that_would_pass_beside_it() {
    let straight = DVec3::new(0.0, 0.0, -SHELL);
    let from = |ticks: f64| GAP_AT - straight * ticks;
    // Without anybody who calls, it goes through: nothing invisible stops it.
    assert_eq!(Sheets::new(BIG).entry(from(1.0), from(-1.0)), None);

    let mut sheets = Sheets::new(BIG);
    assert_eq!(fly(&mut sheets, BIG, &mut [(from(9.5), straight)], 30), [true]);
    // It has gone back softly, and is at rest again.
    let mut left: Vec<f32> = vec![];
    for _ in 0..200 {
        left.push(sheets.pushes.first().map_or(0.0, |p| Vec2::from(p.now).length()));
        sheets.step();
    }
    assert!(left.windows(2).all(|w| w[0] >= w[1] && w[0] - w[1] <= SOFT + 1e-5), "{left:?}");
    assert!(sheets.pushes.is_empty(), "{:?}", sheets.pushes);

    // From close by there is no time.
    assert_eq!(fly(&mut Sheets::new(BIG), BIG, &mut [(from(1.5), straight)], 30), [false]);
}

/// The gaps are narrow, so from far a sheet always comes in time, but for a few places where three of them meet.
#[test]
fn from_far_nearly_every_gap_is_closed_and_from_close_by_few() {
    let mut r = numbers();
    let (mut far, mut near, mut gaps) = (0, 0, 0);
    while gaps < 400 {
        // Somebody shoots at her hull from any direction to her side.
        let target = DVec3::new((r() - 0.5) * 160.0, (r() - 0.5) * 40.0, 0.0);
        let way = DVec3::new((r() - 0.5) * 0.8, (r() - 0.5) * 0.8, -1.0).normalize() * SHELL;
        if Sheets::new(BIG).entry(target - way * 30.0, target).is_some() {
            continue;
        }
        gaps += 1;
        let through = Sheets::new(BIG).places.iter().filter_map(|s| {
            let ticks = s.before(target - way * 30.0) / -way.dot(s.out);
            (0.0..30.0).contains(&ticks).then(|| (s.outline.way_to(s.across(target - way * (30.0 - ticks)), 0.0).length(), 30.0 - ticks))
        }).min_by(|a, b| a.0.total_cmp(&b.0)).unwrap().1;
        let fired = |before: f64| usize::from(fly(&mut Sheets::new(BIG), BIG, &mut [(target - way * (through + before), way)], 30) == [true]);
        far += fired(9.3);
        near += fired(1.3);
    }
    assert!(far >= 396, "only {far} of {gaps} are caught from far");
    assert!(near <= 20, "{near} of {gaps} are caught from close by");
}

#[test]
fn one_sheet_catches_one_shot_at_a_time() {
    let sheet = round(&FORM, BIG).into_iter().find(|s| s.out.z > 0.99).unwrap();
    let alone = || Sheets { size: BIG, pushes: vec![], places: vec![sheet] };
    let way = DVec3::new(0.0, 0.0, -4.0);
    let beside = |side: f64| sheet.middle + sheet.right * side * 64.0 - way * 8.0;
    for side in [-1.0, 1.0] {
        assert_eq!(fly(&mut alone(), BIG, &mut [(beside(side), way)], 30), [true]);
    }
    assert_eq!(fly(&mut alone(), BIG, &mut [(beside(-1.0), way), (beside(1.0), way)], 30), [true, false]);
}

#[test]
fn a_shot_that_misses_the_ship_moves_nothing() {
    let mut sheets = Sheets::new(BIG);
    let over = DVec3::new(0.0, 45.0, 80.0);
    assert_eq!(fly(&mut sheets, BIG, &mut [(over, DVec3::new(0.0, 0.0, -SHELL)), (GAP_AT, DVec3::Z * SHELL), (over, DVec3::ZERO)], 10), [false; 3]);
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
                sheets.call(BIG, to, to - from);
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
    let sheet = round(&FORM, BIG)[0];
    let (gap, place) = sheets.away(sheet.middle + sheet.out * 3.0).unwrap();
    assert!((gap - 3.0).abs() < 1e-9 && place.as_dvec3().distance(sheet.middle) < 1e-4);
    assert_eq!(sheets.away(GAP_AT + DVec3::Z * 3.0).map(|(gap, _)| gap > 20.0), None);
    assert_eq!(sheets.away(DVec3::ZERO), None);
}
