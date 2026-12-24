//! Ships that fly by their thrusters, through the bridge.

use neutron_ffi::ships::*;

mod ship_bytes;
use ship_bytes::*;

fn bytes<const N: usize, T: Copy>(of: &[T], to: fn(T) -> [u8; N]) -> Vec<u8> {
    of.iter().flat_map(|&v| to(v)).collect()
}

/// A box of 14 x 5 x 7 blocks of one tonne, at rest in empty air.
fn enter(world: i64, id: u64) {
    let mut ship = SHIP_ABI.to_le_bytes().to_vec();
    ship.extend([0; 4]);
    ship.extend(id.to_le_bytes());
    ship.extend([0; 8]);
    let mut at = [0.0; 13];
    (at[0], at[6]) = (id as f64 * 100.0, 1.0);
    ship.extend(bytes(&at, f64::to_le_bytes));
    ship.extend(bytes(
        &[SHIP_ABI, 0, 1, 14 * 5 * 7, 1000, 0],
        u32::to_le_bytes,
    ));
    ship.extend(1e6f64.to_le_bytes());
    ship.extend(1u64.to_le_bytes());
    for i in 0..14 * 5 * 7 {
        ship.extend(bytes(&[i % 14, i / 14 % 5, i / 70, 1], i32::to_le_bytes));
    }
    insert(world, &ship, &mut [0; INSERTED_BYTES]).unwrap();
}

/// Cell, make and way of a thruster.
type Named = ([i32; 3], i32, [i32; 3]);

const X: [i32; 3] = [1, 0, 0];
const Y: [i32; 3] = [0, 1, 0];
const Z: [i32; 3] = [0, 0, 1];

/// Two thrusters, eight lift cores, four jets and a fin, by the numbers in the table.
fn skiff() -> Vec<Named> {
    let mut all = vec![([0, 2, 1], 1, X), ([0, 2, 5], 1, X), ([1, 3, 3], 5, Z)];
    for x in [1, 5, 8, 12] {
        all.extend([1, 5].map(|z| ([x, 0, z], 2, Y)));
    }
    for x in [1, 12] {
        all.extend([0, 6].map(|z| ([x, 2, z], 3, Z)));
    }
    all
}

fn fit_bytes(id: u64, all: &[Named]) -> Vec<u8> {
    let mut input = bytes(&[SHIP_ABI, all.len() as u32], u32::to_le_bytes);
    input.extend(id.to_le_bytes());
    input.extend([0; 8]);
    for &(at, make, way) in all {
        input.extend(bytes(&at, i32::to_le_bytes));
        input.extend(make.to_le_bytes());
        input.extend(bytes(&way, i32::to_le_bytes));
        input.extend([0; 4]);
        input.extend(1f64.to_le_bytes());
    }
    input
}

fn fit_out(world: i64, id: u64, all: &[Named]) -> Result<Vec<u32>, Refusal> {
    let mut out = vec![0; 4 * all.len()];
    fit(world, &fit_bytes(id, all), &mut out)?;
    let groups = out.as_chunks().0.iter().map(|b| u32::from_le_bytes(*b));
    Ok(groups.collect())
}

#[derive(Clone, Copy)]
struct Asked([f64; 16]);

/// All levers at rest and no control.
const REST: Asked = {
    let mut numbers = [0.0; 16];
    numbers[3] = AMIDSHIPS;
    Asked(numbers)
};

impl Asked {
    fn with(mut self, at: usize, v: f64) -> Self {
        self.0[at] = v;
        self
    }
}

const AHEAD: usize = 6;
const GENERATION: usize = 10;

/// What the tick tells: velocity and turn of the bow of the first ship, and for each that has thrusters the numbers and groups.
struct Told {
    velocity: [f64; 3],
    flown: Vec<([f64; 13], u32, Vec<[f32; 8]>)>,
}

fn go_on(world: i64, asked: &[(u64, Asked)], changes: &[u8]) -> Result<Told, Refusal> {
    let mut input = bytes(&[SHIP_ABI, asked.len() as u32], u32::to_le_bytes);
    input.extend([0; 24]);
    for (id, asked) in asked {
        input.extend(id.to_le_bytes());
        input.extend(bytes(&[DRIVE, 0], u32::to_le_bytes));
        input.extend(bytes(&asked.0, f64::to_le_bytes));
    }
    let mut out = vec![0xaa; RESULT_BYTES];
    tick(world, &input, &[], changes, &mut out)?;
    let half = |at: usize| u32::from_le_bytes(out[at..at + 4].try_into().unwrap());
    let word = |at: usize| f64::from_le_bytes(out[at..at + 8].try_into().unwrap());
    let count = |at: usize| half(at) as usize;
    let mut at = TICKED_HEADER
        + count(4) * SHIP_BYTES
        + count(20) * REFUSED_BYTES
        + count(24) * SPLIT_BYTES
        + count(28) * ENDED_BYTES;
    let flown = (0..count(52)).map(|_| {
        let numbers = std::array::from_fn(|i| word(at + 8 + 8 * i));
        let (generation, groups) = (half(at + 112), count(at + 116));
        at += FLOWN_BYTES;
        let group = |i: usize| {
            std::array::from_fn(|k| match half(at + i * GROUP_BYTES + 4 * k) {
                number if k == 0 => number as f32,
                other => f32::from_bits(other),
            })
        };
        let groups: Vec<_> = (0..groups).map(group).collect();
        at += groups.len() * GROUP_BYTES;
        (numbers, generation, groups)
    });
    let flown = flown.collect();
    let velocity = std::array::from_fn(|i| word(TICKED_HEADER + 104 + 8 * i));
    Ok(Told { velocity, flown })
}

fn go(world: i64, asked: &[(u64, Asked)]) -> Told {
    go_on(world, asked, &[]).unwrap()
}

#[test]
fn a_skiff_flies_by_hand_and_by_control() {
    let world = create(1, 0, 0, false);
    enter(world, 1);
    let groups = fit_out(world, 1, &skiff()).unwrap();
    assert_eq!(
        groups.iter().max(),
        Some(&14),
        "all stand apart: {groups:?}"
    );
    let by_hand = REST.with(0, 1.0).with(1, 1.0);
    let mut told = go(world, &[(1, by_hand)]);
    (0..60).for_each(|_| told = go(world, &[(1, by_hand)]));
    let ([lift, push, .., brake, after, power], generation) = {
        let n = told.flown[0].0;
        ([n[0], n[1], n[4], n[5], n[6]], told.flown[0].1)
    };
    assert!(
        told.velocity[0] > 10.0 && told.velocity[1].abs() < 3.0,
        "{:?}",
        told.velocity
    );
    assert!(lift > 0.2 && push > 0.5 && generation == 0);
    assert!(
        brake > 1.0 && after > 0.0 && power > 1e5,
        "{brake} {after} {power}"
    );
    let pushes: f32 = told.flown[0].2.iter().map(|g| g[5]).sum();
    assert!(pushes > 1e6, "the groups push ahead with {pushes}");

    let control = REST.with(GENERATION, 2.0).with(AHEAD, 0.5);
    (0..200).for_each(|_| told = go(world, &[(1, control)]));
    assert_eq!(told.flown[0].1, 2);
    assert!(
        (9.0..11.0).contains(&told.velocity[0]),
        "half of 20: {:?}",
        told.velocity
    );
    // A level bound counts for it too, and so does the end of all asking.
    let bound = control.with(12, 1.0).with(14, 3.0);
    (0..100).for_each(|_| told = go(world, &[(1, bound)]));
    assert!(told.velocity[0] < 3.2, "{:?}", told.velocity);
    (0..200).for_each(|_| told = go(world, &[]));
    assert!(told.velocity[0].abs() < 0.2, "{:?}", told.velocity);
    close(world).unwrap();
}

/// The control holds the ship when a lift core breaks, and an engine without power gives nothing. New thrusters in flight
/// change nothing for those that stay.
#[test]
fn losses_power_and_other_thrusters() {
    let world = create(1, 0, 0, false);
    enter(world, 1);
    let all = skiff();
    let named = fit_out(world, 1, &all).unwrap();
    let hold = [(1, REST.with(GENERATION, 2.0))];
    (0..60).for_each(|_| drop(go(world, &hold)));
    let core = all.iter().position(|t| t.1 == 2).unwrap();
    let mut cut = 1u64.to_le_bytes().to_vec();
    cut.extend(bytes(
        &[DAMAGE, 1, SAME_HELM, 0, 0, 0, 0, 0],
        u32::to_le_bytes,
    ));
    cut.extend(bytes(&all[core].0, i32::to_le_bytes));
    cut.extend([0; 4]);
    let told = go_on(world, &hold, &cut).unwrap();
    assert_eq!(told.flown[0].2.len(), 14);
    let gone = told.flown[0].2.iter().all(|g| g[0] != named[core] as f32);
    assert!(gone, "its group is not named any more");
    let mut told = go(world, &hold);
    for _ in 0..100 {
        told = go(world, &hold);
        assert!(told.velocity[1].abs() < 0.5, "{:?}", told.velocity);
    }

    // The same again: the cell that is empty now is left out, and nothing jerks.
    let again = fit_out(world, 1, &all).unwrap();
    assert_eq!(again[core], u32::MAX);
    let before = told.velocity;
    told = go(world, &hold);
    assert!(
        (told.velocity[1] - before[1]).abs() < 0.01,
        "{:?}",
        told.velocity
    );
    let ahead = [(1, REST.with(0, 1.0).with(1, 1.0).with(3, 0.5))];
    let mut shares = vec![1.0; all.len()];
    shares[..2].fill(0.0);
    power(world, 1, &bytes(&shares, f64::to_le_bytes)).unwrap();
    (0..40).for_each(|_| told = go(world, &ahead));
    assert!(told.velocity[0].abs() < 0.5, "{:?}", told.velocity);
    // None at all: she has no helm for thrusters any more.
    fit_out(world, 1, &[]).unwrap();
    assert!(go(world, &[]).flown.is_empty());
    assert_eq!(
        go_on(world, &hold, &[]).err(),
        Some(Refusal(Status::Command, 0))
    );
    close(world).unwrap();
}

#[test]
fn what_cannot_be_is_refused_and_changes_nothing() {
    let world = create(1, 0, 0, false);
    enter(world, 1);
    let good = skiff();
    fit_out(world, 1, &good).unwrap();
    let with = |i: usize, t: Named| {
        let mut all = good.clone();
        all[i] = t;
        all
    };
    let place = good[0].0;
    for bad in [
        with(3, (place, 1, X)),
        with(3, ([3, 3, 3], 99, X)),
        with(3, ([3, 3, 3], 1, [1, 1, 0])),
    ] {
        let err = fit_out(world, 1, &bad).err();
        assert_eq!(err, Some(Refusal(Status::Thruster, 3)), "{:?}", bad[3]);
    }
    let many = vec![good[0]; MAX_THRUSTERS + 1];
    assert_eq!(
        fit_out(world, 1, &many).err(),
        Some(Refusal(Status::TooMany, 0))
    );
    assert_eq!(
        fit_out(world, 2, &good).err(),
        Some(Refusal(Status::UnknownShip, 0))
    );
    let short = &fit_bytes(1, &good)[1..];
    assert!(fit(world, short, &mut [0; 200]).is_err());
    let mut turned = fit_bytes(1, &good);
    turned[16] = 4;
    let err = fit(world, &turned, &mut [0; 200]).err();
    assert_eq!(err, Some(Refusal(Status::Number, 0)));
    let share = |v: f64| bytes(&[v; 15], f64::to_le_bytes);
    assert_eq!(
        power(world, 1, &share(1.5)),
        Err(Refusal(Status::Number, 0))
    );
    assert_eq!(
        power(world, 1, &share(f64::NAN)),
        Err(Refusal(Status::Number, 0))
    );
    assert_eq!(
        power(world, 1, &share(1.0)[8..]),
        Err(Refusal(Status::Size, 0))
    );

    let bad = [
        (0, 1.1),
        (3, -0.5),
        (5, f64::NAN),
        (AHEAD, -2.0),
        (GENERATION, 4.0),
        (GENERATION, 1.5),
        (11, 3.0),
        (12, 0.5),
        (14, -1.0),
        (15, 1.0),
    ];
    for (at, v) in bad {
        let err = go_on(world, &[(1, REST.with(at, v))], &[]).err();
        assert_eq!(err, Some(Refusal(Status::Number, 0)), "{at}: {v}");
    }
    let twice = [(1, REST), (1, REST)];
    assert_eq!(
        go_on(world, &twice, &[]).err(),
        Some(Refusal(Status::Command, 1))
    );
    assert_eq!(go(world, &[(1, REST)]).flown[0].2.len(), 15);

    // A ship that is taken out takes its thrusters along.
    remove(world, 1).unwrap();
    enter(world, 2);
    assert!(go(world, &[]).flown.is_empty());
    close(world).unwrap();
}
