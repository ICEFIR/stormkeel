use super::*;

/// The body round the Mountainmover.
const BIG: Vec3 = Vec3::new(112.0, 35.25, 43.5);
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

/// The same table is in `ShieldSheetsTest.java`: bodies, and all numbers of their sheets added up with weights.
#[test]
fn java_draws_the_same_sheets() {
    const BODIES: [([f32; 3], f64); 8] = [
        ([112.0, 35.25, 43.5], 174192.574140), ([108.0, 40.75, 42.75], 176129.328742), ([28.0, 11.0, 13.5], 48843.568956), ([43.5, 35.25, 112.0], 177778.646915), ([60.0, 60.0, 60.0], 172268.694302), ([100.0, 6.0, 9.0], 133157.270834),
        ([12.0, 70.0, 15.0], 91883.062371), ([5.0, 4.5, 4.25], 13191.620693),
    ];
    for (size, sum) in BODIES {
        let sheets = round(size.into());
        let edges = |s: &Sheet| s.outline.edges().iter().map(|(out, reach)| out.extend(*reach)).collect::<Vec<_>>();
        let numbers = sheets.iter().flat_map(|s| [vec![s.middle, s.right, s.up, s.out], edges(s)].concat()).flat_map(|v| v.to_array());
        let found: f64 = numbers.enumerate().map(|(i, v)| (i % 97 + 1) as f64 * v).sum();
        assert!((found - sum).abs() < 1e-5, "{size:?}: {found:.9}");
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

fn sides(sheet: &Sheet) -> Vec<(DVec3, DVec3)> {
    let c = corners_of(sheet);
    (0..c.len()).map(|k| (c[k], c[(k + 1) % c.len()])).collect()
}

fn between(a: (DVec3, DVec3), b: (DVec3, DVec3)) -> f64 {
    let points = |(p, q): (DVec3, DVec3)| (0..=30).map(move |i| p.lerp(q, f64::from(i) / 30.0));
    points(a).map(|p| points(b).map(|q| p.distance(q)).fold(f64::INFINITY, f64::min)).fold(f64::INFINITY, f64::min)
}

/// Sizes of ships as players may build them, along any axis: what is asked for, and how it is made in Java.
fn any_size(r: &mut impl FnMut() -> f64) -> Vec3 {
    Vec3::from_array(std::array::from_fn(|_| (4.0 * 256f64.powf(r())) as f32))
}

/// Whatever the ship, long and thin, flat, tall, a cube, tiny or huge: every sheet is there, whole, wide enough to be seen, and turned
/// the right way, 20 with six corners and 12 with five.
#[test]
fn every_ship_has_all_sheets() {
    let mut r = numbers();
    for n in 0..2500 {
        let size = any_size(&mut r);
        let sheets = round(size);
        assert_eq!(sheets.len(), SHEETS);
        let mut six = 0;
        for sheet in &sheets {
            let corners = corners_of(sheet);
            assert!((5..=6).contains(&corners.len()), "{n}: {size} has a sheet with {} corners", corners.len());
            six += usize::from(corners.len() == 6);
            assert!((sheet.right.cross(sheet.up) - sheet.out).length() < 1e-9 && sheet.before(DVec3::ZERO) < 0.0);
            assert!(sheet.outline.edges().iter().all(|(out, reach)| out.is_finite() && *reach > 0.0), "{n}: {size} has {sheet:?}");
            let across: Vec<DVec2> = corners.iter().map(|c| sheet.across(*c)).collect();
            assert!((0..across.len()).all(|k| (across[(k + 1) % across.len()] - across[k]).perp_dot(across[(k + 2) % across.len()] - across[k]) > 0.0), "{n}: {size}: a sheet is turned over");
            let narrowest = (0..36).map(|a| { let d = DVec2::from_angle(f64::from(a) * std::f64::consts::PI / 36.0); let w = across.iter().map(|c| c.dot(d)); w.clone().fold(f64::NEG_INFINITY, f64::max) - w.fold(f64::INFINITY, f64::min) }).fold(f64::INFINITY, f64::min);
            assert!(narrowest > 1.9, "{n}: {size} has a sheet only {narrowest} wide");
        }
        assert_eq!(six, 20, "{n}: {size}");
    }
}

/// The gap is the same all round every sheet, and no sheet lies in the gap of another. Smaller ships have a finer one.
#[test]
fn gaps_are_even() {
    let mut r = numbers();
    for n in 0..9 {
        let size = if n == 0 { BIG } else { any_size(&mut r) };
        let sheets = round(size);
        let half = body(size);
        let gap = GAP * fineness(half);
        assert!(n > 0 || gap == 4.0);
        for (i, sheet) in sheets.iter().enumerate() {
            for side in sides(sheet) {
                let others = sheets.iter().enumerate().filter(|(k, s)| *k != i && s.middle.distance(sheet.middle) < 1.7 * half.max_element()).flat_map(|(_, s)| sides(s));
                let least = others.map(|other| between(side, other)).fold(f64::INFINITY, f64::min);
                assert!(least > gap * 0.97 && least < gap * 1.06 + 0.02 * half.max_element(), "{n}: {size}: sheet {i} has a gap of {least}, not {gap}");
            }
        }
    }
}

/// From the side, from ahead and from above most of any ship lies behind a sheet, and nearly every heavy shot at a gap is caught that
/// comes from far, for one ship among many sizes.
#[test]
fn every_ship_is_covered() {
    let mut r = numbers();
    let (mut far, mut near, mut gaps, mut least) = (0, 0, 0, 1.0f64);
    for n in 0..200 {
        let size = any_size(&mut r);
        let sheets = Sheets::new(size);
        let half = body(size);
        for axis in [DVec3::X, DVec3::Y, DVec3::Z] {
            let (mut shots, mut open) = (0, 0);
            for _ in 0..200 {
                // Somewhere in the ship, which fills at most this much of the body.
                let at = DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5) * 1.3 * half;
                let slant = DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5) * 0.6;
                let way = -(axis + slant).normalize() * SHELL;
                let start = at - way * (2.0 * half.length() / SHELL + 12.0);
                shots += 1;
                if sheets.entry(start, at).is_some() {
                    continue;
                }
                open += 1;
                if gaps < 4000 && r() < 0.3 {
                    let ticks = (at - start).length() / SHELL;
                    let through = sheets.places.iter().filter_map(|s| {
                        let t = s.before(start) / -way.dot(s.out);
                        (0.0..ticks).contains(&t).then(|| (s.outline.way_to(s.across(start + way * t), 0.0).length(), t))
                    }).min_by(|a, b| a.0.total_cmp(&b.0)).unwrap().1;
                    let fired = |before: f64| usize::from(fly(&mut sheets.clone(), &mut [(start + way * (through - before), way)], (ticks - through + before) as usize) == [true]);
                    gaps += 1;
                    far += fired(9.3);
                    near += fired(0.6);
                }
            }
            let covered = 1.0 - open as f64 / shots as f64;
            least = least.min(covered);
            assert!(covered >= 0.68, "{n}: only {covered:.2} of {size} is covered along {axis}");
        }
    }
    assert!(far * 100 >= gaps * 95 && near * 100 <= gaps * 5, "of {gaps} at gaps {far} are caught from far and {near} from close by; {least:.2} is covered at least");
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
        let sheets = Sheets { size: BIG, pushes: vec![Push { sheet: 0, now: [2.0, -3.0], goal: [2.0, -3.0], waits: 5, told: REST, told_hurries: false }], places: vec![sheet] };
        let mut stopped = 0;
        for _ in 0..2000 {
            let over = DVec2::new(r() - 0.5, r() - 0.5) * 80.0;
            let through = sheet.middle + sheet.right * (over.x + 2.0) + sheet.up * (over.y - 3.0);
            let way = turn * DVec3::new((r() - 0.5) * 3.0, (r() - 0.5) * 3.0, -1.0) * 20.0;
            let within = (0..shape.len()).all(|i| (shape[(i + 1) % shape.len()] - shape[i]).perp_dot(over - shape[i]) >= 0.0);
            let found = sheets.entry(through - way * 0.5, through + way * 0.5);
            assert_eq!(found.map(|(share, ..)| (share - 0.5).abs() < 1e-9), within.then_some(true), "at {over}");
            assert_eq!(sheets.entry(through + way * 0.5, through - way * 0.5), None, "from inside everything goes out");
            assert_eq!(sheets.away(through + sheet.out * 4.0).is_some_and(|(gap, ..)| (gap - 4.0).abs() < 1e-9), within);
            stopped += usize::from(within);
        }
        assert!(stopped > 200, "{stopped} prove little");
    }
}

/// What was read from a save knows its places again, and a ship that cannot be is refused instead of being worked out.
#[test]
fn a_saved_shield_knows_its_places_again() {
    let mut sheets = Sheets::new(BIG);
    sheets.pushes.push(Push { sheet: 31, now: [1.0, 0.0], goal: [2.0, 0.0], waits: 3, told: REST, told_hurries: false });
    assert_eq!(Sheets::from(Stored::from(sheets.clone())), sheets);
    for ship in [Vec3::splat(f32::INFINITY), Vec3::splat(f32::NAN), Vec3::splat(-3.0), Vec3::splat(9e9)] {
        assert!(Sheets::from(Stored { size: ship, pushes: vec![] }).fits().is_err());
    }
    sheets.pushes[0].sheet = 32;
    assert!(sheets.fits().is_err(), "there are only 32");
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
    sheets.pushes = vec![Push { sheet: 1, now: [3.0, -2.0], goal: [3.0, -2.0], waits: 9, told: REST, told_hurries: false }, Push { sheet: 9, now: [-4.0, 1.0], goal: REST, waits: 0, told: REST, told_hurries: false }];
    let (mut stopped, mut through, mut close) = (0, 0, 0);
    for _ in 0..1500 {
        let mut place = |far: f64| DVec3::new(r() - 0.5, r() - 0.5, r() - 0.5) * 2.0 * far * BIG.as_dvec3();
        let (from, to) = (place(2.0), place(0.8));
        match (sheets.entry(from, to).map(|(share, ..)| share), slowly(&sheets, from, to)) {
            (Some(a), Some(b)) if (a - b).abs() < 1e-3 => stopped += 1,
            (None, None) => through += 1,
            _ => close += 1, // it passes right at an edge, where the slow steps are too coarse
        }
    }
    assert!(stopped > 600 && through > 200 && close <= 4, "{stopped} stopped, {through} through, {close} differ");
}

/// Flies in from this place with this way in each tick, a little lower each time, and says where it was stopped. Each tick is worked off as in the bank.
fn fly(sheets: &mut Sheets, shots: &mut [(DVec3, DVec3)], ticks: usize) -> Vec<bool> {
    let mut caught = vec![false; shots.len()];
    for _ in 0..ticks {
        for (n, (at, way)) in shots.iter_mut().enumerate().filter(|(n, _)| !caught[*n]).collect::<Vec<_>>() {
            let next = *at + *way;
            caught[n] = sheets.entry(*at, next).is_some();
            if !caught[n] {
                sheets.call(next, *way);
            }
            *at = next;
            way.y -= 0.01;
        }
        sheets.step();
    }
    caught
}

/// A place in the middle of the gap between the sheet along her side and the one before it.
const GAP_AT: DVec3 = DVec3::new(50.0, 0.0, 43.5);

#[test]
fn a_sheet_comes_to_a_shot_that_would_pass_beside_it() {
    let straight = DVec3::new(0.0, 0.0, -SHELL);
    let from = |ticks: f64| GAP_AT - straight * ticks;
    // Without anybody who calls, it goes through: nothing invisible stops it.
    assert_eq!(Sheets::new(BIG).entry(from(1.0), from(-1.0)), None);

    let mut sheets = Sheets::new(BIG);
    assert_eq!(fly(&mut sheets, &mut [(from(9.5), straight)], 30), [true]);
    // It has gone back softly, and is at rest again.
    let mut left: Vec<f32> = vec![];
    for _ in 0..200 {
        left.push(sheets.pushes.first().map_or(0.0, |p| Vec2::from(p.now).length()));
        sheets.step();
    }
    assert!(left.windows(2).all(|w| w[0] >= w[1] && w[0] - w[1] <= SOFT + 1e-5), "{left:?}");
    assert!(sheets.pushes.is_empty(), "{:?}", sheets.pushes);

    // From close by there is no time.
    assert_eq!(fly(&mut Sheets::new(BIG), &mut [(from(1.5), straight)], 30), [false]);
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
        let fired = |before: f64| usize::from(fly(&mut Sheets::new(BIG), &mut [(target - way * (through + before), way)], 30) == [true]);
        far += fired(9.3);
        near += fired(1.3);
    }
    assert!(far >= 396, "only {far} of {gaps} are caught from far");
    assert!(near <= 20, "{near} of {gaps} are caught from close by");
}

#[test]
fn one_sheet_catches_one_shot_at_a_time() {
    let sheet = round(BIG).into_iter().find(|s| s.out.z > 0.99).unwrap();
    let alone = || Sheets { size: BIG, pushes: vec![], places: vec![sheet] };
    let way = DVec3::new(0.0, 0.0, -4.0);
    let beside = |side: f64| sheet.middle + sheet.right * side * (corners_of(&sheet).iter().map(|c| sheet.across(*c).x).fold(0.0, f64::max) + 1.0) - way * 8.0;
    for side in [-1.0, 1.0] {
        assert_eq!(fly(&mut alone(), &mut [(beside(side), way)], 30), [true]);
    }
    assert_eq!(fly(&mut alone(), &mut [(beside(-1.0), way), (beside(1.0), way)], 30), [true, false]);
}

/// It goes back slowly, so what it covers at rest may still be open when the next shot arrives.
#[test]
fn a_sheet_on_its_way_home_comes_quickly_if_it_is_needed() {
    let straight = DVec3::new(0.0, 0.0, -SHELL);
    let from = |x: f64, ticks: f64| DVec3::new(x, 0.0, f64::from(BIG.z)) - straight * ticks;
    let mut r = numbers();
    let mut open = 0;
    for _ in 0..3000 {
        let mut sheets = Sheets::new(BIG);
        fly(&mut sheets, &mut [(from((r() - 0.5) * 190.0, 9.5), straight)], 10);
        while sheets.pushes.iter().any(|p| p.waits > 0) {
            sheets.step();
        }
        if sheets.pushes.is_empty() {
            continue; // the first one needed nobody
        }
        (0..(r() * 4.0) as u32).for_each(|_| sheets.step());
        // The next shot comes at a place that is covered as soon as all are at home, but not yet.
        let through = |sheets: &Sheets, at: DVec3| sheets.entry(at, at + straight * 20.0).is_some();
        let Some(next) = (0..300).map(|_| from((r() - 0.5) * 190.0, 9.5)).find(|&at| through(&Sheets::new(BIG), at) && !through(&sheets, at)) else { continue };
        open += 1;
        assert_eq!(fly(&mut sheets, &mut [(next, straight)], 30), [true], "at {next}: {:?}", sheets.pushes);
    }
    assert!(open > 20, "only {open} of 3000 left one open");
}

/// Players see the sheets move by themselves between the news, also those that hurry home.
#[test]
fn who_hears_only_the_news_knows_where_every_sheet_is() {
    let mut r = numbers();
    let (mut hurried_home, mut news, mut side) = (0, 0, 1.0);
    let mut sheets = Sheets::new(BIG);
    let mut heard = vec![(REST, REST, false); sheets.places.len()];
    for tick in 0..200_000 {
        if r() < 0.05 {
            // Beside one end of a sheet and then beside the other: it is needed at its place again while it still glides back.
            let straight = DVec3::new(0.0, 0.0, -SHELL);
            side = -side;
            sheets.call(DVec3::new(side * (45.5 + 5.0 * r()), 0.0, f64::from(BIG.z)) - straight * 4.0, straight);
        }
        sheets.step();
        for (now, goal, hurries) in &mut heard {
            *now = if *hurries { towards(*now, *goal, FAST) } else { homewards(*now) };
        }
        for push in sheets.pushes.iter_mut().filter(|p| p.is_news()) {
            (push.told, push.told_hurries) = (push.goal, push.hurries());
            heard[usize::from(push.sheet)] = (push.now, push.goal, push.hurries());
            news += 1;
            hurried_home += usize::from(push.hurries() && push.goal == REST && push.now != REST);
        }
        for (sheet, (now, ..)) in heard.iter().enumerate() {
            assert_eq!(Vec2::from(*now), sheets.now(sheet), "sheet {sheet} in tick {tick}");
        }
    }
    assert!(hurried_home > 5 && news < 200_000 / 4, "{hurried_home} of {news}");
}

#[test]
fn a_shot_that_misses_the_ship_moves_nothing() {
    let mut sheets = Sheets::new(BIG);
    let over = DVec3::new(0.0, 45.0, 80.0);
    assert_eq!(fly(&mut sheets, &mut [(over, DVec3::new(0.0, 0.0, -SHELL)), (GAP_AT, DVec3::Z * SHELL), (over, DVec3::ZERO)], 10), [false; 3]);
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
                sheets.call(to, to - from);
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
    let (gap, place, _) = sheets.away(sheet.middle + sheet.out * 3.0).unwrap();
    assert!((gap - 3.0).abs() < 1e-9 && place.as_dvec3().distance(sheet.middle) < 1e-4);
    assert_eq!(sheets.away(GAP_AT + DVec3::Z * 3.0).map(|(gap, ..)| gap > 20.0), None);
    assert_eq!(sheets.away(DVec3::ZERO), None);
}
