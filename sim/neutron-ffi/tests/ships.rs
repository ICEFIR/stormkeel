//! The bridge to the ship engine, as Java sees it: bytes in, bytes out, and a status.

use std::collections::{BTreeMap, BTreeSet};

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Env};
use hearthcrag::helm::Helm;
use hearthcrag::hull::Hull;
use hearthcrag::record::Record;
use hearthcrag::scenery::{empty_sky, palette, solid_box};
use hearthcrag::world::World;
use neutron_ffi::ships::*;

mod ship_bytes;
use ship_bytes::*;

/// A ship to insert, as Java would write it.
#[derive(Clone)]
struct Plan {
    abi: u32,
    id: u64,
    position: [f64; 3],
    attitude: [f64; 4],
    velocity: [f64; 3],
    spin: [f64; 3],
    materials: Vec<(u32, f64, u64)>,
    blocks: Vec<([i32; 3], u32)>,
}

fn plan(id: u64, size: [i32; 3]) -> Plan {
    let p = palette();
    let blocks = solid_box(size);
    let most = blocks.iter().map(|b| b.material).max().unwrap() as usize;
    Plan {
        abi: SHIP_ABI,
        id,
        position: [100.0 * id as f64, 80.0, 0.0],
        attitude: [0.0, 0.0, 0.0, 1.0],
        velocity: [0.0; 3],
        spin: [0.0; 3],
        materials: (1..=most)
            .map(|m| (p.kg[m], p.strength[m], p.key[m]))
            .collect(),
        blocks: blocks.iter().map(|b| (b.at, b.material.into())).collect(),
    }
}

fn put(out: &mut Vec<u8>, numbers: &[f64]) {
    numbers
        .iter()
        .for_each(|v| out.extend_from_slice(&v.to_le_bytes()));
}

impl Plan {
    fn bytes(&self) -> Vec<u8> {
        let mut out = Vec::new();
        out.extend_from_slice(&self.abi.to_le_bytes());
        out.extend_from_slice(&[0; 4]);
        out.extend_from_slice(&self.id.to_le_bytes());
        out.extend_from_slice(&[0; 8]);
        put(&mut out, &self.position);
        put(&mut out, &self.attitude);
        put(&mut out, &self.velocity);
        put(&mut out, &self.spin);
        assert_eq!(out.len(), JOIN_BYTES);
        out.extend_from_slice(&self.abi.to_le_bytes());
        out.extend_from_slice(&[0; 4]);
        out.extend_from_slice(&(self.materials.len() as u32).to_le_bytes());
        out.extend_from_slice(&(self.blocks.len() as u32).to_le_bytes());
        assert_eq!(out.len(), SHIP_HEADER);
        for (kg, strength, key) in &self.materials {
            out.extend_from_slice(&kg.to_le_bytes());
            out.extend_from_slice(&[0; 4]);
            put(&mut out, &[*strength]);
            out.extend_from_slice(&key.to_le_bytes());
        }
        for (at, material) in &self.blocks {
            at.iter()
                .for_each(|v| out.extend_from_slice(&v.to_le_bytes()));
            out.extend_from_slice(&material.to_le_bytes());
        }
        out
    }
}

type Command = (u64, u32, [f64; 16]);

fn tick_bytes(commands: &[Command]) -> Vec<u8> {
    let mut out = Vec::new();
    out.extend_from_slice(&SHIP_ABI.to_le_bytes());
    out.extend_from_slice(&(commands.len() as u32).to_le_bytes());
    out.extend_from_slice(&[0; 24]);
    for (ship, kind, numbers) in commands {
        out.extend_from_slice(&ship.to_le_bytes());
        out.extend_from_slice(&kind.to_le_bytes());
        out.extend_from_slice(&[0; 4]);
        put(&mut out, numbers);
    }
    out
}

fn helm(ship: u64, velocity: [f64; 3]) -> Command {
    let [x, y, z] = velocity;
    let mut numbers = [0.0; 16];
    numbers[..10].copy_from_slice(&[x, y, z, 0.0, 0.0, 0.0, 1.0, 6.0, 0.5, 1.0]);
    (ship, HELM, numbers)
}

fn push(ship: u64, point: [f64; 3], impulse: [f64; 3]) -> Command {
    let mut numbers = [0.0; 16];
    numbers[..3].copy_from_slice(&point);
    numbers[3..6].copy_from_slice(&impulse);
    (ship, PUSH, numbers)
}

#[derive(Debug, PartialEq)]
struct Seen {
    id: u64,
    blocks: u64,
    mass: f64,
    position: [f64; 3],
    attitude: [f64; 4],
    centre: [f64; 3],
    velocity: [f64; 3],
    spin: [f64; 3],
    waits: (u32, [i32; 3]),
}

const ROOM: usize = RESULT_BYTES;

/// Ticks a world and reads what comes back.
fn go(world: i64, commands: &[Command]) -> Result<(u64, Vec<Seen>), Refusal> {
    go_on(world, commands, &[])
}

fn go_on(world: i64, commands: &[Command], ground: &[u8]) -> Result<(u64, Vec<Seen>), Refusal> {
    let mut out = vec![0xaa; ROOM];
    tick(world, &tick_bytes(commands), ground, &[], &mut out)?;
    let word = |at: usize| u64::from_le_bytes(out[at..at + 8].try_into().unwrap());
    let half = |at: usize| u32::from_le_bytes(out[at..at + 4].try_into().unwrap());
    assert_eq!(half(0), SHIP_ABI);
    let ships = (0..half(4) as usize).map(|i| {
        let at = TICKED_HEADER + i * SHIP_BYTES;
        let f = |k: usize| f64::from_bits(word(at + 8 * k));
        Seen {
            id: word(at),
            blocks: word(at + 8),
            mass: f(2),
            position: [f(3), f(4), f(5)],
            attitude: [f(6), f(7), f(8), f(9)],
            centre: [f(10), f(11), f(12)],
            velocity: [f(13), f(14), f(15)],
            spin: [f(16), f(17), f(18)],
            waits: (half(at + 152), [156, 160, 164].map(|k| half(at + k) as i32)),
        }
    });
    Ok((word(8), ships.collect()))
}

fn enter(world: i64, plan: &Plan) -> Result<[u64; 2], Refusal> {
    let mut out = [0; INSERTED_BYTES];
    insert(world, &plan.bytes(), &mut out)?;
    let half = |at: usize| u64::from_le_bytes(out[at..at + 8].try_into().unwrap());
    Ok([half(0), half(8)])
}

fn no(status: Status, detail: u32) -> Option<Refusal> {
    Some(Refusal(status, detail))
}

#[test]
fn a_ship_flies_as_it_does_in_the_engine() {
    let world = create(1, 0, 0, false);
    let mut p = plan(7, [12, 3, 6]);
    p.attitude = DQuat::from_rotation_y(0.4).to_array();
    let hull = Hull::build(&solid_box([12, 3, 6]), palette()).unwrap();
    assert_eq!(enter(world, &p), Ok([hull.blocks(), hull.fingerprint()]));

    let env = Env {
        crushing: false,
        ..Env::default()
    };
    let mut twin = World::new(empty_sky(), env, 1);
    let body = Body::new(
        hull,
        DVec3::from_array(p.position),
        DQuat::from_array(p.attitude),
    );
    let h = twin.insert(7, Box::new(body)).unwrap();
    for i in 1..=300 {
        let (tick, ships) = go(world, &[helm(7, [15.0, 2.0, 0.0])]).unwrap();
        let steer = Helm {
            velocity: DVec3::new(15.0, 2.0, 0.0),
            facing: DQuat::IDENTITY,
            max_accel: 6.0,
            max_turn: 0.5,
        };
        steer.steer(twin.get_mut(h).unwrap(), &env, 1.0);
        twin.step().unwrap();
        let b = twin.get(h).unwrap();
        let same = Seen {
            id: 7,
            blocks: 12 * 3 * 6,
            mass: b.mass(),
            position: b.host_to_world(DVec3::ZERO).to_array(),
            attitude: b.rot.to_array(),
            centre: b.centre().to_array(),
            velocity: b.vel.to_array(),
            spin: b.spin.to_array(),
            waits: (0, [0; 3]),
        };
        assert_eq!((tick, &ships[..]), (i, &[same][..]));
    }
    let (_, ships) = go(world, &[helm(7, [15.0, 2.0, 0.0])]).unwrap();
    let ship = &ships[0];
    // Drag takes a little of it.
    assert!((14.0..15.1).contains(&ship.velocity[0]), "{ship:?}");
    assert!(ship.position[0] > p.position[0] + 150.0 && ship.position[1] > p.position[1]);
    assert!(ship.attitude[3].abs() > 0.99, "it turned to the helm");
    assert_eq!(close(world), Ok(()));
}

#[test]
fn pushes_add_up_and_a_ship_without_a_helm_falls() {
    let world = create(1, 0, 0, false);
    enter(world, &plan(1, [4, 4, 4])).unwrap();
    enter(world, &plan(2, [4, 4, 4])).unwrap();
    let (_, before) = go(world, &[]).unwrap();
    assert!(before.iter().all(|s| s.velocity[1] < -0.4));
    let one = before[0].mass;
    let along = push(2, before[1].centre, [one, 0.0, 0.0]);
    let (_, after) = go(world, &[along, along]).unwrap();
    assert_eq!(after[0].velocity[0], 0.0);
    // Two pushes of one newton second for each kilogram, less a trace of drag.
    let gained = after[1].velocity[0];
    assert!((1.9..=2.0).contains(&gained), "{gained}");
    assert!(after[1].spin.iter().all(|s| s.abs() < 1e-9));
    // Off the centre it turns the ship as well.
    let (_, turned) = go(world, &[push(2, [0.0, 0.0, 4.0], [one, 0.0, 0.0])]).unwrap();
    assert!(turned[1].spin[1] > 0.01);
    // As many of the largest as fit are still a push and not a mistake.
    let most = vec![push(1, [4096.0; 3], [1e9, -1e9, 1e9]); MAX_COMMANDS];
    let (_, thrown) = go(world, &most).unwrap();
    assert!(thrown[0].velocity[0] > 100.0, "{:?}", thrown[0]);
    close(world).unwrap();
}

#[test]
fn a_refused_tick_changes_nothing() {
    let (world, twin) = (create(1, 0, 0, false), create(1, 0, 0, false));
    for w in [world, twin] {
        enter(w, &plan(3, [6, 3, 4])).unwrap();
        enter(w, &plan(5, [4, 4, 4])).unwrap();
    }
    let good = helm(3, [5.0, 0.0, 1.0]);
    let with = |at: usize, v: f64| {
        let mut c = good;
        c.2[at] = v;
        c
    };
    let mut short = push(5, [0.0; 3], [1.0; 3]);
    short.2[9] = 1.0;
    let mut bad: Vec<(Vec<u8>, Status, u32)> = [
        (vec![good, helm(4, [0.0; 3])], Status::UnknownShip, 1),
        (vec![good, good], Status::Command, 1),
        (vec![good, (5, 0, [0.0; 16])], Status::Command, 1),
        (vec![good, (5, 4, [0.0; 16])], Status::Command, 1),
        // It has no thrusters.
        (vec![good, (5, DRIVE, [0.0; 16])], Status::Command, 1),
        (vec![good, short], Status::Number, 1),
        (vec![with(0, 1001.0)], Status::Number, 0),
        (vec![with(6, 0.9)], Status::Number, 0),
        (vec![with(7, -0.1)], Status::Number, 0),
        (vec![with(9, 1.1)], Status::Number, 0),
        (
            vec![push(5, [5000.0, 0.0, 0.0], [0.0; 3])],
            Status::Number,
            0,
        ),
        (vec![push(5, [0.0; 3], [0.0, 2e9, 0.0])], Status::Number, 0),
        (
            vec![push(5, [0.0; 3], [1.0; 3]); MAX_COMMANDS + 1],
            Status::TooMany,
            0,
        ),
    ]
    .into_iter()
    .map(|(c, s, d)| (tick_bytes(&c), s, d))
    .collect();
    for at in 0..10 {
        for v in [f64::NAN, f64::INFINITY, f64::NEG_INFINITY] {
            bad.push((tick_bytes(&[good, with(at, v)]), Status::Number, 1));
            bad.last_mut().unwrap().0[TICK_HEADER + COMMAND_BYTES] = 5;
        }
    }
    let fine = tick_bytes(&[good]);
    for len in [0, 4, TICK_HEADER - 1, TICK_HEADER, fine.len() - 1] {
        bad.push((fine[..len].to_vec(), Status::Size, 0));
    }
    bad.push(([&fine[..], &[0]].concat(), Status::Size, 0));
    let with_byte = |at: usize| {
        let mut b = fine.clone();
        b[at] ^= 1;
        b
    };
    bad.push((with_byte(0), Status::Abi, 0));
    // The counts of what is still to come, and the gap in a command.
    bad.push((with_byte(8), Status::Number, 0));
    bad.push((with_byte(31), Status::Number, 0));
    bad.push((with_byte(TICK_HEADER + 12), Status::Number, 0));
    let mut out = vec![0; ROOM];
    for (i, (bytes, status, detail)) in bad.iter().enumerate() {
        assert_eq!(
            tick(world, bytes, &[], &[], &mut out).err(),
            no(*status, *detail),
            "case {i}"
        );
    }
    // Room for one ship of two.
    let small = &mut out[..RESULT_BYTES - 1];
    assert_eq!(
        tick(world, &fine, &[], &[], small).err(),
        no(Status::Size, 0)
    );
    assert_eq!(
        tick(world, &fine, &[], &[], &mut []).err(),
        no(Status::Size, 0)
    );
    for _ in 0..5 {
        assert_eq!(go(world, &[good]), go(twin, &[good]));
    }
    close(world).unwrap();
    close(twin).unwrap();
}

#[test]
fn a_refused_ship_leaves_no_trace() {
    let world = create(1, 0, 0, false);
    let good = plan(1, [4, 2, 3]);
    let last = good.materials.len();
    let change = |f: &dyn Fn(&mut Plan)| {
        let mut p = good.clone();
        f(&mut p);
        p
    };
    let nan = f64::NAN;
    let cases = [
        (change(&|p| p.abi ^= 1), Status::Abi, 0),
        (change(&|p| p.id = u64::MAX), Status::IdTaken, 0),
        (change(&|p| p.position[1] = nan), Status::Number, 0),
        (change(&|p| p.position[1] = 2e8), Status::Place, 0),
        (change(&|p| p.attitude[0] = nan), Status::Place, 0),
        (change(&|p| p.attitude[3] = 0.5), Status::Place, 0),
        (change(&|p| p.velocity[2] = 1e4), Status::Number, 0),
        (change(&|p| p.spin[2] = nan), Status::Number, 0),
        (change(&|p| p.blocks.clear()), Status::NoBlocks, 0),
        (change(&|p| p.blocks[2].1 = 0), Status::Material, 0),
        (change(&|p| p.blocks[2].1 = 200), Status::Material, 200),
        (change(&|p| p.materials[0].0 = 0), Status::Material, 1),
        // A weight of -1 as Java writes it.
        (
            change(&|p| p.materials[0].0 = u32::MAX),
            Status::Material,
            1,
        ),
        (change(&|p| p.materials[0].1 = nan), Status::Material, 1),
        (change(&|p| p.materials[0].1 = 0.0), Status::Material, 1),
        (
            change(&|p| p.materials.resize(256, (1, 1.0, 1))),
            Status::TooMany,
            0,
        ),
        (
            change(&|p| p.blocks[0].0 = p.blocks[1].0),
            Status::CellTwice,
            0,
        ),
        (
            change(&|p| p.blocks.push(([9, 9, 9], last as u32))),
            Status::InPieces,
            0,
        ),
        (
            change(&|p| p.blocks.push(([i32::MAX, 0, 0], 1))),
            Status::TooLarge,
            0,
        ),
        (
            change(&|p| p.blocks.push(([i32::MIN, 0, 0], 1))),
            Status::TooLarge,
            0,
        ),
    ];
    for (i, (p, status, detail)) in cases.iter().enumerate() {
        assert_eq!(enter(world, p).err(), no(*status, *detail), "case {i}");
    }
    let bytes = good.bytes();
    let mut out = [0; INSERTED_BYTES];
    for len in [0, JOIN_BYTES - 1, JOIN_BYTES, SHIP_HEADER - 1, SHIP_HEADER, bytes.len() - 1] {
        assert_eq!(
            insert(world, &bytes[..len], &mut out).err(),
            no(Status::Size, 0)
        );
    }
    assert_eq!(
        build(&bytes[JOIN_BYTES..], &mut [0; BUILT_BYTES - 1]).err(),
        no(Status::Size, 0)
    );
    // A count that no buffer could hold is refused before it is multiplied.
    let mut huge = bytes.clone();
    huge[SHIP_HEADER - 4..SHIP_HEADER].fill(0xff);
    assert_eq!(insert(world, &huge, &mut out).err(), no(Status::TooMany, 0));

    assert_eq!(go(world, &[]), Ok((1, vec![])));
    enter(world, &good).unwrap();
    assert_eq!(enter(world, &good).err(), no(Status::IdTaken, 0));
    assert_eq!(remove(world, 2).err(), no(Status::UnknownShip, 0));
    assert_eq!(remove(world, 1), Ok(()));
    assert_eq!(remove(world, 1).err(), no(Status::UnknownShip, 0));
    assert_eq!(go(world, &[]), Ok((2, vec![])));

    for id in (0..MAX_SHIPS as u64).rev() {
        enter(world, &plan(id, [2, 2, 2])).unwrap();
    }
    assert_eq!(
        enter(world, &plan(900, [2, 2, 2])).err(),
        no(Status::TooMany, 0)
    );
    let ids: Vec<u64> = go(world, &[]).unwrap().1.iter().map(|s| s.id).collect();
    assert_eq!(ids, (0..MAX_SHIPS as u64).collect::<Vec<_>>());
    close(world).unwrap();
}

#[test]
fn handles_name_one_world_and_one_thread() {
    assert_eq!(
        [
            create(0, 0, 0, false),
            create(-3, 0, 0, false),
            create(MAX_THREADS + 1, 0, 0, false)
        ],
        [0; 3]
    );
    let world = create(1, 0, 0, false);
    assert!(world > 0);
    enter(world, &plan(1, [3, 3, 3])).unwrap();
    let elsewhere = std::thread::spawn(move || {
        let mut out = vec![0; ROOM];
        [
            tick(world, &tick_bytes(&[]), &[], &[], &mut out),
            insert(world, &plan(2, [3, 3, 3]).bytes(), &mut out),
            remove(world, 1),
            records(world, &mut out),
            fail_next_tick(world),
            close(world),
        ]
    });
    for outcome in elsewhere.join().unwrap() {
        assert_eq!(outcome.err(), no(Status::WrongThread, 0));
    }
    assert_eq!(go(world, &[]).unwrap().0, 1);
    close(world).unwrap();
    // The next world may take its place, but not its name.
    let next = create(1, 0, 0, false);
    assert_ne!(world, next);
    for handle in [world, 0, -1, 1, i64::MAX, i64::MIN, next | 0xffff] {
        assert_eq!(go(handle, &[]).err(), no(Status::Closed, 0), "{handle}");
        assert_eq!(close(handle).err(), no(Status::Closed, 0));
    }
    assert_eq!(go(next, &[]), Ok((1, vec![])));
    close(next).unwrap();
}

#[test]
fn a_panic_spends_its_own_world_only() {
    let (world, other) = (create(1, 0, 0, false), create(1, 0, 0, false));
    enter(world, &plan(1, [3, 3, 3])).unwrap();
    enter(other, &plan(1, [3, 3, 3])).unwrap();
    go(world, &[]).unwrap();
    fail_next_tick(world).unwrap();
    let mut out = vec![0xaa; ROOM];
    let fault = no(Status::Fault, 0);
    assert_eq!(
        tick(world, &tick_bytes(&[]), &[], &[], &mut out).err(),
        fault
    );
    // No ship is named, not even one from an older buffer.
    assert_eq!(out[4..8], [0; 4]);
    assert_eq!(go(world, &[]).err(), fault);
    assert_eq!(enter(world, &plan(2, [3, 3, 3])).err(), fault);
    assert_eq!(records(world, &mut out).err(), fault);
    assert_eq!(remove(world, 1).err(), fault);
    assert_eq!(close(world), Ok(()));
    assert_eq!(close(world).err(), no(Status::Closed, 0));
    assert_eq!(go(other, &[]).unwrap().1.len(), 1);
    close(other).unwrap();
}

#[test]
fn what_was_read_puts_a_ship_back() {
    let (world, again) = (create(1, 0, 0, false), create(1, 0, 0, false));
    let p = plan(4, [9, 3, 5]);
    enter(world, &p).unwrap();
    let mut course = helm(4, [9.0, 1.0, -3.0]);
    course.2[3..7].copy_from_slice(&DQuat::from_rotation_y(1.0).to_array());
    let mut seen = go(world, &[course]).unwrap().1;
    for _ in 0..30 {
        seen = go(world, &[course]).unwrap().1;
    }
    let mut out = vec![0; RECORDS_HEADER + STORED_BYTES];
    assert_eq!(
        records(world, &mut out[..RECORDS_HEADER]).err(),
        no(Status::Size, 0)
    );
    records(world, &mut out).unwrap();
    assert_eq!(
        out[4..16],
        [&1u32.to_le_bytes()[..], &31u64.to_le_bytes()].concat()
    );
    assert_eq!(out[16..24], 4u64.to_le_bytes());
    let record = Record::from_bytes(&out[24..]).unwrap();
    let hull = Hull::build_in(record.room, &solid_box([9, 3, 5]), palette()).unwrap();
    let body = record.restore(hull, &[]).unwrap();
    assert_eq!((record.id, record.tick), (4, 31));
    assert_eq!(body.host_to_world(DVec3::ZERO).to_array(), seen[0].position);

    let back = Plan {
        position: seen[0].position,
        attitude: seen[0].attitude,
        velocity: seen[0].velocity,
        spin: seen[0].spin,
        ..p
    };
    enter(again, &back).unwrap();
    for _ in 0..40 {
        let (a, b) = (go(world, &[course]).unwrap(), go(again, &[course]).unwrap());
        for k in 0..3 {
            assert!((a.1[0].position[k] - b.1[0].position[k]).abs() < 1e-9);
        }
    }
    close(world).unwrap();
    close(again).unwrap();
}

/// Whatever bytes come in, a world is never spent by them, and refuses or goes on.
#[test]
fn no_input_can_cause_a_fault() {
    let world = create(1, 0, 0, false);
    enter(world, &plan(1, [5, 3, 4])).unwrap();
    enter(world, &plan(2, [5, 3, 4])).unwrap();
    let mut state = 5u64;
    let mut roll = |n: usize| {
        state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
        let x = (state ^ state >> 30).wrapping_mul(0xbf58_476d_1ce4_e5b9);
        ((x ^ x >> 27) % n as u64) as usize
    };
    let tick_in = tick_bytes(&[
        helm(1, [5.0, 0.0, 0.0]),
        push(2, [1.0; 3], [500.0; 3]),
        helm(2, [0.0, 3.0, 0.0]),
    ]);
    let ship_in = plan(9, [3, 2, 2]).bytes();
    let mut out = vec![0; ROOM];
    let (mut good, mut bad) = (0, 0);
    for n in 0..20_000 {
        let mut bytes = if n % 2 == 0 { &tick_in } else { &ship_in }.clone();
        for _ in 0..=roll(3) {
            let at = roll(bytes.len());
            bytes[at] = [0, 0xff, 0x7f, 0x80, roll(256) as u8][roll(5)];
        }
        if roll(8) == 0 {
            bytes.truncate(roll(bytes.len()));
        }
        let outcome = if n % 2 == 0 {
            tick(world, &bytes, &[], &[], &mut out)
        } else {
            let entered = insert(world, &bytes, &mut out);
            if entered.is_ok() {
                let id = u64::from_le_bytes(bytes[8..16].try_into().unwrap());
                go(world, &[]).unwrap();
                remove(world, id).unwrap();
            }
            entered
        };
        assert_ne!(outcome.err(), no(Status::Fault, 0), "case {n}");
        *if outcome.is_ok() { &mut good } else { &mut bad } += 1;
    }
    assert!(good > 1000 && bad > 1000, "{good} {bad}");
    close(world).unwrap();
}

#[test]
fn worlds_on_threads_of_their_own_run_side_by_side() {
    let fly = |threads| {
        let world = create(threads, 0, 0, false);
        for id in 1..=6 {
            enter(world, &plan(id, [6, 3, 4])).unwrap();
        }
        let mut last = None;
        for _ in 0..100 {
            last = Some(go(world, &[helm(2, [8.0, 0.0, 2.0]), helm(5, [0.0, 4.0, 0.0])]).unwrap());
        }
        close(world).unwrap();
        last.unwrap()
    };
    let alone = fly(1);
    std::thread::scope(|s| {
        let all: Vec<_> = (1..=4).map(|n| s.spawn(move || fly(n))).collect();
        all.into_iter()
            .for_each(|t| assert_eq!(t.join().unwrap(), alone));
    });
}

/// Instead of how many cells: the tie ends.
const ENDS: u32 = u32::MAX;

/// Ties behind a batch or a ship: name, carrier, first cell and how many.
fn tied(mut bytes: Vec<u8>, count_at: usize, ties: &[(u64, [i32; 3], u32, u32)]) -> Vec<u8> {
    bytes[count_at..count_at + 4].copy_from_slice(&(ties.len() as u32).to_le_bytes());
    for (key, to, first, count) in ties {
        bytes.extend_from_slice(&key.to_le_bytes());
        bytes.extend_from_slice(&entry(*to, *first));
        let (count, ends) = if *count == ENDS {
            (0, 1u32)
        } else {
            (*count, 0)
        };
        bytes.extend_from_slice(&count.to_le_bytes());
        bytes.extend_from_slice(&ends.to_le_bytes());
    }
    bytes
}

/// Ties that fell in the newest tick, and how many of them it said.
fn fell(world: i64) -> Vec<(u64, u64)> {
    let mut out = vec![0; 100 * FALLEN_BYTES];
    fallen(world, &mut out).unwrap();
    let word = |b: &[u8]| u64::from_le_bytes(b.try_into().unwrap());
    let all = out
        .chunks(FALLEN_BYTES)
        .map(|f| (word(&f[..8]), word(&f[8..])));
    all.take_while(|f| f.0 != 0).collect()
}

/// A plate comes with its ship, falls when its block is shot in the same tick, and is told by its name.
#[test]
fn a_plate_falls_and_is_named() {
    let world = create(1, 0, 0, false);
    let on = |x: i32| [x, 0, 1];
    let mut ship = plan(1, [9, 3, 3]);
    let hull = ship.blocks.len() as u32;
    let plate: Vec<_> = (0..9).map(|i| ([i % 9, 3, 1], 1)).collect();
    ship.blocks.extend(&plate);
    let bytes_of = |ties: &[_]| tied(ship.bytes(), JOIN_BYTES + 4, ties);
    let mut out = [0; INSERTED_BYTES];
    // Each half hangs on a block of its own. The number of a tie at fault is told.
    let good = [(5, on(1), hull, 4), (u64::MAX, on(8), hull + 4, 5)];
    for (bad, status, detail) in [
        ((6, [0, 9, 0], hull, 4), Status::Tie, 1),
        ((6, [1, 3, 1], hull, 4), Status::Tie, 1),
        ((6, on(2), hull, 10), Status::Tie, 1),
        ((6, on(2), u32::MAX, u32::MAX - 1), Status::Tie, 1),
    ] {
        let input = bytes_of(&[good[1], bad]);
        assert_eq!(
            insert(world, &input, &mut out).err(),
            no(status, detail),
            "{bad:?}"
        );
    }
    let mut odd = bytes_of(&good);
    *odd.last_mut().unwrap() = 1;
    assert_eq!(insert(world, &odd, &mut out).err(), no(Status::Tie, 1));
    let short = &odd[..odd.len() - 1];
    assert_eq!(insert(world, short, &mut out).err(), no(Status::Size, 0));
    insert(world, &bytes_of(&good), &mut out).unwrap();

    let shot = |x| bytes(&[Batch(1, DAMAGE, SAME, vec![(on(x), 0)])]);
    let all = u64::from(hull) + 9;
    let came = change(world, &[], &shot(8)).unwrap();
    assert_eq!((came.ships, came.lost), (vec![(1, all - 6)], 0));
    assert_eq!(fell(world), [(1, u64::MAX)]);
    assert_eq!(fallen(world, &mut [0; 15]).err(), no(Status::Size, 0));

    // It comes back in one batch, on another block, and both are gone from the list.
    let half = Batch(1, BUILD, SAME, plate[4..].to_vec());
    let back = |ties: &[_]| tied(bytes(std::slice::from_ref(&half)), 36, ties);
    let refused = |changes: &[u8]| change(world, &[], changes).unwrap().refused;
    let bad = [(9, on(8), 0, 5)];
    assert_eq!(refused(&back(&bad)), [(0, Status::Tie as u32, 1, on(8))]);
    let bad = [(9, on(7), 3, 3)];
    assert_eq!(refused(&back(&bad)), [(0, Status::Tie as u32, 1, [0; 3])]);
    let came = change(world, &[], &back(&[(9, on(7), 0, 5)])).unwrap();
    assert_eq!((came.ships, came.refused), (vec![(1, all - 1)], vec![]));
    assert_eq!(fell(world), []);
    // An end to a tie, and to one that never was.
    let ends = [(9, [0; 3], 0, ENDS), (77, [i32::MIN; 3], 0, ENDS)];
    let nothing = bytes(&[Batch(1, BUILD, SAME, vec![])]);
    let came = change(world, &[], &tied(nothing.clone(), 36, &ends)).unwrap();
    assert_eq!(came.refused, []);
    let came = change(world, &[], &shot(7)).unwrap();
    assert_eq!((came.ships, fell(world)), (vec![(1, all - 2)], vec![]));

    // A plate without blocks hangs on its block like any other.
    let bare = tied(nothing.clone(), 36, &[(50, on(5), 0, 0)]);
    assert_eq!(change(world, &[], &bare).unwrap().refused, []);
    let came = change(world, &[], &shot(5)).unwrap();
    assert_eq!(
        (came.ships, fell(world)),
        (vec![(1, all - 3)], vec![(1, 50)])
    );
    change(world, &[], &[]).unwrap();
    assert_eq!(fell(world), []);

    let many = vec![ends[0]; MAX_TIES + 1];
    let too_many = tied(nothing.clone(), 36, &many);
    assert_eq!(change(world, &[], &too_many).err(), no(Status::TooMany, 0));
    let most = tied(nothing, 36, &many[1..]);
    assert_eq!(change(world, &[], &most).unwrap().refused, []);
    close(world).unwrap();
}

type Cells = BTreeSet<[i32; 3]>;

/// What a host knows of a ship from what it was told: its cells, and its ties with their carriers and cells.
#[derive(Clone, Default)]
struct Books {
    cells: Cells,
    ties: BTreeMap<u64, ([i32; 3], Cells)>,
}

/// Writes a plan over the bytes of a ship with ties, which it keeps.
fn same_ties(bytes: &mut [u8], ship: &Plan) {
    let ties = bytes[JOIN_BYTES + 4..][..4].to_vec();
    let plan = ship.bytes();
    bytes[..plan.len()].copy_from_slice(&plan);
    bytes[JOIN_BYTES + 4..][..4].copy_from_slice(&ties);
}

/// Two boxes with a narrow waist between them, a plate over each end that hangs on one block, and one tie without
/// blocks.
fn plated(id: u64, size: [i32; 3]) -> (Vec<u8>, Plan, Books) {
    let mut ship = plan(id, size);
    // A second material, for who wants to tell plates and hull apart.
    ship.materials.push(ship.materials[0]);
    let waist = size[0] / 2;
    ship.blocks
        .retain(|(c, _)| (c[0] - waist).abs() > 2 || c[1] == size[1] / 2 && c[2] == size[2] / 2);
    let mut books = Books::default();
    let mut ties = Vec::new();
    for (key, x, on) in [(1, -1, 0), (2, size[0], size[0] - 1)] {
        let first = ship.blocks.len() as u32;
        let plate: Cells = (0..size[1] * size[2])
            .map(|i| [x, i % size[1], i / size[1]])
            .collect();
        ship.blocks.extend(plate.iter().map(|&c| (c, 1)));
        let on = [on, size[1] / 2, size[2] / 2];
        ties.push((key, on, first, plate.len() as u32));
        books.ties.insert(key, (on, plate));
    }
    let on = [2, 1, 1];
    ties.push((3, on, 0, 0));
    books.ties.insert(3, (on, Cells::new()));
    books.cells = ship.blocks.iter().map(|b| b.0).collect();
    (tied(ship.bytes(), JOIN_BYTES + 4, &ties), ship, books)
}

/// Crashes into each other and into the ground. A host that takes away what it is told, and nothing else, has the
/// blocks of every ship after each tick, those of parts and what hangs on them too, and no block is told twice.
#[test]
fn what_a_crash_breaks_is_told_once() {
    // Crushed, crumbs, dug, parts, ties that fell, ships that ended.
    let mut seen = [0; 6];
    for round in 0..72 {
        let crushing = round != 0;
        let world = create(1 + round % 3, -2, 4, crushing);
        go_on(world, &[], &flat(None)).unwrap();
        let mut ids = 1000;
        grant(world, ids, ids + 100).unwrap();
        ids += 100;
        let mut books: BTreeMap<u64, Books> = BTreeMap::new();
        let speed = 60.0 + 9.0 * f64::from(round % 24);
        // Head to head, or one into the waist of the other.
        let side = round % 2 == 1;
        for (id, x, turn) in [(1u64, -36.0, 1.0), (2, 14.0, -1.0)] {
            let size = [24 + round % 5, 4 + round % 3, 5];
            let (mut bytes, mut ship, book) = plated(id, size);
            let offset = f64::from(round % 7) * id as f64 * 0.4;
            ship.position = [x, 12.0 + offset, offset];
            let fall = f64::from((round % 6 - 2).max(0)) * 15.0;
            ship.velocity = [speed * turn, -fall, 0.0];
            if side && id == 2 {
                // It lies across.
                let half = std::f64::consts::FRAC_1_SQRT_2;
                ship.attitude = [0.0, half, 0.0, half];
                ship.position[2] += f64::from(size[0]) / 2.0 + 2.0;
            }
            // Some are softer than the rock.
            if round % 3 > 0 {
                ship.materials.iter_mut().for_each(|m| m.1 *= 0.04);
            }
            // All but the ties is as it was, but for where it is, how fast and how strong.
            same_ties(&mut bytes, &ship);
            insert(world, &bytes, &mut [0; INSERTED_BYTES]).unwrap();
            books.insert(id, book);
        }
        // A small one in the way, with knobs on thin necks.
        let mut small = plan(3, [5, 1, 2]);
        for x in [0, 2, 4] {
            small.blocks.extend([1, 2, 3, 4].map(|y| ([x, y, 0], 1)));
        }
        small.position = [4.0, 13.0, 2.0];
        small.materials.iter_mut().for_each(|m| m.1 *= 0.02);
        enter(world, &small).unwrap();
        let cells = small.blocks.iter().map(|b| b.0).collect();
        books.insert(
            3,
            Books {
                cells,
                ..Books::default()
            },
        );
        let mut holes = Cells::new();
        for tick in 0..40 {
            let when = format!("round {round}, tick {tick}");
            let came = change(world, &[], &[]).unwrap();
            let parent: BTreeMap<u64, u64> = came.splits.iter().map(|s| (s.1, s.0)).collect();
            let known = |ship: u64| *parent.get(&ship).unwrap_or(&ship);
            let mut out = vec![0; came.lost * LOST_BYTES];
            lost(world, &mut out).unwrap();
            for block in out.chunks(LOST_BYTES) {
                let half = |k: usize| i32::from_le_bytes(block[k..k + 4].try_into().unwrap());
                let ship = u64::from_le_bytes(block[..8].try_into().unwrap());
                let at = [half(8), half(12), half(16)];
                let book = books.get_mut(&known(ship)).unwrap();
                assert!(book.cells.remove(&at), "{when}: {ship} lost {at:?} before");
                book.ties.values_mut().for_each(|t| _ = t.1.remove(&at));
                assert!(half(20) > 0 && (half(24) == 0 || half(24) == 1) && half(28) == 0);
                seen[1 - half(24) as usize] += 1;
            }
            for (ship, key) in fell(world) {
                let book = books.get_mut(&known(ship)).unwrap();
                let (_, cells) = book.ties.remove(&key).expect("it fell before");
                cells
                    .iter()
                    .for_each(|c| assert!(book.cells.remove(c), "{when}"));
                seen[4] += 1;
            }
            for (ship, part) in &came.splits {
                // It may have ended at once.
                if !came.ships.iter().any(|s| s.0 == *part) {
                    continue;
                }
                let cells: Cells = cells_of(world, *part).into_iter().collect();
                let book = books.get_mut(ship).unwrap();
                assert!(cells.is_subset(&book.cells), "{when}");
                book.cells.retain(|c| !cells.contains(c));
                let gone = |t: &([i32; 3], Cells)| cells.contains(&t.0);
                let ties = book.ties.iter().filter(|t| gone(t.1));
                let ties = ties.map(|(k, t)| (*k, t.clone())).collect();
                book.ties.retain(|_, t| !gone(t));
                books.insert(*part, Books { cells, ties });
                seen[3] += 1;
            }
            for ship in &came.ended {
                let book = books.remove(&known(*ship)).unwrap();
                assert!(
                    book.cells.is_empty(),
                    "{when}: {} blocks left",
                    book.cells.len()
                );
                seen[5] += 1;
            }
            assert!(books.keys().eq(came.ships.iter().map(|s| &s.0)), "{when}");
            for (ship, book) in &books {
                let cells: Cells = cells_of(world, *ship).into_iter().collect();
                assert!(cells == book.cells, "{when}, ship {ship}");
                let held = book.ties.values().all(|t| cells.contains(&t.0));
                assert!(held, "{when}: a plate hangs on nothing");
            }
            let mut out = vec![0; came.dug * DUG_BYTES];
            dug(world, &mut out).unwrap();
            if came.dug > 0 {
                let short = out.len() - 1;
                assert_eq!(dug(world, &mut out[..short]).err(), no(Status::Size, 0));
            }
            for cell in out.chunks(DUG_BYTES) {
                let cell =
                    [0, 4, 8].map(|k| i32::from_le_bytes(cell[k..k + 4].try_into().unwrap()));
                assert!(cell[1] < 0 && holes.insert(cell), "{when}: {cell:?}");
                seen[2] += 1;
            }
            if came.ids < 50 {
                grant(world, ids, ids + 100).unwrap();
                ids += 100;
            }
        }
        if !crushing {
            assert_eq!(seen, [0; 6]);
            assert_eq!(books.len(), 3);
        }
        close(world).unwrap();
    }
    println!("crushed, crumbs, dug, parts, fallen, ended: {seen:?}");
    let least = [2000, 100, 200, 10, 20, 0];
    assert!(seen.iter().zip(least).all(|(s, l)| *s >= l), "{seen:?}");
}

/// What a tick told can be read until the next one, whatever becomes of its ships meanwhile: they are taken out, and
/// others come into their places.
#[test]
fn the_news_of_a_tick_outlives_its_ships() {
    let world = create(1, -2, 4, true);
    go_on(world, &[], &flat(None)).unwrap();
    grant(world, 1000, 1100).unwrap();
    // It falls on one end, so that the plate there breaks and its block too.
    let (mut bytes, mut ship, _) = plated(1, [24, 4, 5]);
    let half = std::f64::consts::FRAC_1_SQRT_2;
    (ship.position, ship.attitude) = ([0.0, 3.0, 0.0], [0.0, 0.0, half, half]);
    ship.velocity = [0.0, -120.0, 0.0];
    // Its plates and what they hang on are softer than the rock, the rest is harder.
    (ship.materials[0].1, ship.materials[1].1) = (3e5, 3e6);
    let hull = ship.blocks.iter_mut().filter(|b| (0..24).contains(&b.0[0]));
    hull.filter(|b| b.0 != [0, 2, 2]).for_each(|b| b.1 = 2);
    same_ties(&mut bytes, &ship);
    insert(world, &bytes, &mut [0; INSERTED_BYTES]).unwrap();
    // Another one looks on.
    enter(
        world,
        &Plan {
            position: [30.0, 20.0, 20.0],
            ..plan(2, [3, 3, 3])
        },
    )
    .unwrap();

    let read = |came: &Came| {
        let mut news = [
            vec![0; came.lost * LOST_BYTES],
            vec![0; came.dug * DUG_BYTES],
        ];
        lost(world, &mut news[0]).unwrap();
        dug(world, &mut news[1]).unwrap();
        (news, fell(world), cells_of(world, 2))
    };
    let (mut kinds, mut next) = ([0; 3], 10);
    let mut ship = 1;
    for _ in 0..40 {
        let came = change(world, &[], &[]).unwrap();
        let first = read(&came);
        kinds[0] += came.lost;
        kinds[1] += came.dug;
        kinds[2] += first.1.len();
        if came.lost == 0 || came.dug == 0 || !came.ships.iter().any(|s| s.0 == ship) {
            continue;
        }
        remove(world, ship).unwrap();
        assert_eq!(read(&came), first, "it is gone");
        assert_eq!(
            cells(world, ship, &mut [0; 8]).err(),
            no(Status::UnknownShip, 0)
        );
        stored(world);
        // The next one gets its place, falls the same way, and has ties before its first tick.
        ship = next;
        next += 1;
        bytes[8..16].copy_from_slice(&ship.to_le_bytes());
        insert(world, &bytes, &mut [0; INSERTED_BYTES]).unwrap();
        assert_eq!(read(&came), first, "another one is there");
        stored(world);
    }
    println!("lost, dug, fallen: {kinds:?}");
    assert!(next > 11 && kinds.iter().all(|k| *k > 0), "{kinds:?}");
    close(world).unwrap();
}

/// The sizes that the code works with are those of the text.
#[test]
fn the_layout_adds_up() {
    let size = |field: &str| {
        let kind = field.split(' ').nth(1).unwrap();
        let at = kind.find(['u', 'i', 'f']).unwrap();
        let bits: usize = kind[at + 1..].parse().unwrap();
        kind[..at].parse().unwrap_or(1) * bits / 8
    };
    let parts = LAYOUT.split("; ").map(|p| p.split_once(": ").unwrap());
    let sizes: Vec<_> = parts
        .map(|(name, fields)| (name, fields.split(", ").map(size).sum::<usize>()))
        .collect();
    let numbers = COMMAND_BYTES - 16;
    let should = [
        ("hull", HULL_HEADER),
        ("material", MATERIAL_BYTES),
        ("block", BLOCK_BYTES),
        ("tie", TIE_BYTES),
        ("built", BUILT_BYTES),
        ("join", JOIN_BYTES),
        ("tick", TICK_HEADER),
        ("command", COMMAND_BYTES),
        ("helm", numbers),
        ("push", numbers),
        ("drive", numbers),
        ("fit", FIT_HEADER),
        ("thruster", THRUSTER_BYTES),
        ("ground", GROUND_BYTES),
        ("rough", ROUGH_BYTES),
        ("batch", BATCH_BYTES),
        ("set", SET_BYTES),
        ("load", LOAD_BYTES),
        ("ticked", TICKED_HEADER),
        ("refused", REFUSED_BYTES),
        ("split", SPLIT_BYTES),
        ("ended", ENDED_BYTES),
        ("flown", FLOWN_BYTES),
        ("group", GROUP_BYTES),
        ("cells", CELLS_HEADER),
        ("section", SECTION_BYTES),
        ("lost", LOST_BYTES),
        ("dug", DUG_BYTES),
        ("fallen", FALLEN_BYTES),
        ("ship", SHIP_BYTES),
        ("fault", 8),
        ("records", RECORDS_HEADER),
        ("stored", STORED_BYTES),
    ];
    assert_eq!(sizes, should);
}

fn entry(at: [i32; 3], what: u32) -> Vec<u8> {
    let at = at.iter().flat_map(|v| v.to_le_bytes());
    at.chain(what.to_le_bytes()).collect()
}

fn rough(at: [i32; 3], bits: &[u64; 64]) -> Vec<u8> {
    let mut out = entry(at, ROUGH);
    bits.iter()
        .for_each(|w| out.extend_from_slice(&w.to_le_bytes()));
    out
}

/// Rock below 0 and air above, but for the section at `without`.
fn flat(without: Option<[i32; 3]>) -> Vec<u8> {
    let all = (0..10 * 10 * 6).map(|i| [i % 10 - 5, i / 100 - 2, i / 10 % 10 - 5]);
    all.filter(|&at| Some(at) != without)
        .flat_map(|at| entry(at, SECTION + [EMPTY, SOFT][(at[1] < 0) as usize]))
        .collect()
}

fn near_ground(id: u64, height: f64) -> Plan {
    Plan {
        position: [2.0, height, 2.0],
        ..plan(id, [6, 3, 5])
    }
}

#[test]
fn a_ship_waits_for_the_ground_and_lands_on_it() {
    let world = create(1, -2, 4, false);
    enter(world, &near_ground(1, 6.0)).unwrap();
    for _ in 0..3 {
        let ship = &go(world, &[]).unwrap().1[0];
        assert_eq!(ship.waits, (1, [0; 3]));
        assert_eq!((ship.position, ship.velocity), ([2.0, 6.0, 2.0], [0.0; 3]));
    }
    let gap = [0, 0, 0];
    assert_eq!(go_on(world, &[], &flat(Some(gap))).unwrap().1[0].waits.0, 1);
    // The last one is rough: a single layer at its bottom, so the ship lands one block higher.
    let mut layer = [0; 64];
    layer[..4].fill(u64::MAX);
    let (_, ships) = go_on(world, &[], &rough(gap, &layer)).unwrap();
    assert_eq!(ships[0].waits.0, 0);
    let mut last = go(world, &[]).unwrap().1;
    (0..80).for_each(|_| last = go(world, &[]).unwrap().1);
    assert!((last[0].position[1] - 1.0).abs() < 0.02, "{last:?}");
    // The layer goes cell by cell, and the ship falls onto the rock.
    let cells: Vec<u8> = (0..256)
        .flat_map(|i| entry([i % 16, 0, i / 16], EMPTY))
        .collect();
    go_on(world, &[], &cells).unwrap();
    (0..60).for_each(|_| last = go(world, &[]).unwrap().1);
    assert!(last[0].position[1].abs() < 0.02, "{last:?}");
    // Of the sections that are unloaded, only the one within reach matters.
    go_on(world, &[], &entry([0, 1, 0], FORGET)).unwrap();
    assert_eq!(go(world, &[]).unwrap().1[0].waits.0, 0);
    go_on(world, &[], &entry([0, 0, 0], FORGET)).unwrap();
    assert_eq!(go(world, &[]).unwrap().1[0].waits.0, 1);
    close(world).unwrap();
}

#[test]
fn a_ship_put_into_the_ground_names_a_cell() {
    let world = create(1, -2, 4, false);
    go_on(world, &[], &flat(None)).unwrap();
    enter(world, &near_ground(1, 0.0)).unwrap();
    enter(
        world,
        &Plan {
            position: [-40.0, -0.5, 2.0],
            ..near_ground(2, 0.0)
        },
    )
    .unwrap();
    let ships = go(world, &[]).unwrap().1;
    assert_eq!(ships[0].waits, (0, [0; 3]));
    let (why, [x, y, z]) = ships[1].waits;
    assert!(why == 2 && y == -1 && (-40..-34).contains(&x) && (2..7).contains(&z));
    assert_eq!(ships[1].position, [-40.0, -0.5, 2.0]);
    close(world).unwrap();
}

/// If anything about a tick is wrong, neither its ground nor its commands happen.
#[test]
fn ground_and_commands_are_refused_together() {
    let (world, twin) = (create(1, -2, 4, false), create(1, -2, 4, false));
    for w in [world, twin] {
        go_on(w, &[], &flat(None)).unwrap();
        enter(w, &near_ground(1, 5.0)).unwrap();
    }
    let floor: Vec<u8> = (-3..6)
        .flat_map(|x| (-3..6).flat_map(move |z| entry([x * 4, 3, z * 4], HARD)))
        .collect();
    let steer = helm(1, [3.0, 0.0, 0.0]);
    let with = |more: Vec<u8>| [floor.clone(), more].concat();
    let n = 81;
    let cases = [
        (with(entry([0; 3], 3)), Status::Ground, n),
        (with(entry([0; 3], 7)), Status::Ground, n),
        (with(entry([0; 3], 10)), Status::Ground, n),
        (with(entry([0; 3], u32::MAX)), Status::Ground, n),
        (with(entry([0, 64, 0], SOFT)), Status::Ground, n),
        (with(entry([0, 4, 0], SECTION)), Status::Ground, n),
        (with(entry([i32::MIN, 0, 0], FORGET)), Status::Ground, n),
        (
            with(entry([i32::MAX, 0, i32::MIN], SOFT)),
            Status::Ground,
            n,
        ),
        (with(vec![0]), Status::Size, 0),
        (with(entry([0; 3], ROUGH)), Status::Size, 0),
        (
            with(rough([0; 3], &[1; 64])[..527].to_vec()),
            Status::Size,
            0,
        ),
        (
            rough([0; 3], &[1; 64]).repeat(MAX_ROUGH + 1),
            Status::TooMany,
            0,
        ),
        (
            entry([0; 3], SOFT).repeat(MAX_PLAIN + 1),
            Status::TooMany,
            0,
        ),
    ];
    for (i, (ground, status, detail)) in cases.iter().enumerate() {
        let refused = go_on(world, &[steer], ground).err();
        assert_eq!(refused, no(*status, *detail), "case {i}");
    }
    // Good ground with a bad command.
    let stranger = helm(9, [0.0; 3]);
    assert_eq!(
        go_on(world, &[steer, stranger], &floor).err(),
        no(Status::UnknownShip, 1)
    );
    for _ in 0..30 {
        assert_eq!(go(world, &[steer]), go(twin, &[steer]));
    }
    // As much as fits, on the other hand, is taken.
    let most = [
        rough([1, 1, 1], &[1; 64]).repeat(MAX_ROUGH),
        entry([0, 9, 0], HARD).repeat(MAX_PLAIN),
    ];
    go_on(world, &[], &most.concat()).unwrap();
    let bad = [(3, 2), (0, 1 << 21), (-(1 << 21), 0), (i32::MIN, i32::MAX)];
    assert_eq!(bad.map(|(low, high)| create(1, low, high, false)), [0; 4]);
    close(world).unwrap();
    close(twin).unwrap();
}

// ---- Ships that change.

/// A batch: what it does to a ship, what it says about the helm, and its cells.
#[derive(Clone)]
struct Batch(u64, u32, (u32, [i32; 3]), Vec<([i32; 3], u32)>);

const SAME: (u32, [i32; 3]) = (SAME_HELM, [0; 3]);

fn bytes(batches: &[Batch]) -> Vec<u8> {
    let mut out = Vec::new();
    for Batch(ship, kind, (helm, at), sets) in batches {
        out.extend_from_slice(&ship.to_le_bytes());
        out.extend_from_slice(&kind.to_le_bytes());
        out.extend_from_slice(&(sets.len() as u32).to_le_bytes());
        out.extend_from_slice(&helm.to_le_bytes());
        at.iter()
            .for_each(|v| out.extend_from_slice(&v.to_le_bytes()));
        out.extend_from_slice(&[0; 8]);
        for &(at, material) in sets {
            out.extend_from_slice(&entry(at, material));
        }
    }
    out
}

/// The same for one batch with loads: name, weight, place, and the cell that carries it.
fn loaded(batch: Batch, loads: &[(u64, f64, [f64; 3], [i32; 3])]) -> Vec<u8> {
    let mut out = bytes(&[batch]);
    out[32..36].copy_from_slice(&(loads.len() as u32).to_le_bytes());
    for (key, kg, at, on) in loads {
        out.extend_from_slice(&key.to_le_bytes());
        put(&mut out, &[*kg]);
        put(&mut out, at);
        put(&mut out, &[0.0; 6]);
        out.extend_from_slice(&entry(*on, 0));
    }
    out
}

/// Everything that a tick tells besides the ships.
#[derive(Debug, Default, PartialEq)]
struct Came {
    refused: Vec<(u32, u32, u64, [i32; 3])>,
    splits: Vec<(u64, u64)>,
    ended: Vec<u64>,
    lost: usize,
    dug: usize,
    ids: u64,
    /// Ships and their blocks.
    ships: Vec<(u64, u64)>,
}

fn change(world: i64, commands: &[Command], changes: &[u8]) -> Result<Came, Refusal> {
    let mut out = vec![0xaa; ROOM];
    tick(world, &tick_bytes(commands), &[], changes, &mut out)?;
    let word = |at: usize| u64::from_le_bytes(out[at..at + 8].try_into().unwrap());
    let half = |at: usize| u32::from_le_bytes(out[at..at + 4].try_into().unwrap());
    let [ships, refused, splits, ended] = [4, 20, 24, 28].map(|at| half(at) as usize);
    let first = TICKED_HEADER + ships * SHIP_BYTES;
    let second = first + refused * REFUSED_BYTES;
    let third = second + splits * SPLIT_BYTES;
    let ship = |i| TICKED_HEADER + i * SHIP_BYTES;
    let refusal = |i| {
        let at = first + i * REFUSED_BYTES;
        let cell = [16, 20, 24].map(|k| half(at + k) as i32);
        (half(at), half(at + 4), word(at + 8), cell)
    };
    Ok(Came {
        refused: (0..refused).map(refusal).collect(),
        splits: (0..splits)
            .map(|i| second + i * SPLIT_BYTES)
            .map(|at| (word(at), word(at + 8)))
            .collect(),
        ended: (0..ended).map(|i| word(third + i * ENDED_BYTES)).collect(),
        lost: half(32) as usize,
        dug: half(48) as usize,
        ids: word(40),
        ships: (0..ships)
            .map(|i| (word(ship(i)), word(ship(i) + 8)))
            .collect(),
    })
}

fn stored(world: i64) -> Vec<u8> {
    let mut out = vec![0; RECORDS_HEADER + MAX_SHIPS * STORED_BYTES];
    records(world, &mut out).unwrap();
    out
}

/// Where a ship has blocks, by the call for it.
fn cells_of(world: i64, ship: u64) -> Vec<[i32; 3]> {
    let count = match cells(world, ship, &mut []) {
        Err(Refusal(Status::Size, count)) => count as usize,
        other => panic!("{other:?}"),
    };
    let mut out = vec![0; CELLS_HEADER + count * SECTION_BYTES];
    let short = out.len() - 1;
    let size = no(Status::Size, count as u32);
    assert_eq!(cells(world, ship, &mut out[..short]).err(), size);
    cells(world, ship, &mut out).unwrap();
    assert_eq!(out[..4], SHIP_ABI.to_le_bytes());
    assert_eq!(out[4..8], (count as u32).to_le_bytes());
    let mut all = Vec::new();
    for section in out[CELLS_HEADER..].chunks(SECTION_BYTES) {
        let half = |k: usize| i32::from_le_bytes(section[k..k + 4].try_into().unwrap());
        let at = [half(0), half(4), half(8)];
        let mut any = false;
        for i in 0..4096usize {
            let word = 16 + (i >> 6) * 8;
            let word = u64::from_le_bytes(section[word..word + 8].try_into().unwrap());
            if word >> (i & 63) & 1 == 1 {
                let c = [i & 15, i >> 8, i >> 4 & 15];
                all.push([0, 1, 2].map(|a| at[a] * 16 + c[a] as i32));
                any = true;
            }
        }
        assert!(any, "an empty section");
    }
    all.sort_unstable();
    all
}

/// Two boxes and a rod between them, far out in the ship's own coordinates.
fn dumbbell(id: u64) -> Plan {
    let boxes = (0..216).map(|i| [i % 6, i / 6 % 6, i / 36]);
    let small = (0..64).map(|i| [10 + i % 4, i / 4 % 4, i / 16]);
    let rod = (6..10).map(|x| [x, 0, 0]);
    let all = boxes.chain(small).chain(rod);
    Plan {
        blocks: all.map(|c| ([c[0] - 9, c[1] + 30, c[2] - 40], 1)).collect(),
        ..plan(id, [1; 3])
    }
}

fn rod() -> Vec<([i32; 3], u32)> {
    (6..10).map(|x| ([x - 9, 30, -40], 0)).collect()
}

#[test]
fn one_bad_batch_leaves_the_others_alone() {
    let world = create(1, 0, 0, false);
    for id in 1..=5 {
        enter(world, &plan(id, [4, 3, 3])).unwrap();
    }
    let top = |m| vec![([0, 2, 0], m)];
    let everything: Vec<_> = plan(3, [4, 3, 3]).blocks;
    let everything = everything.iter().map(|b| (b.0, 0)).collect();
    let far = [4, 8, 0];
    let batches = [
        Batch(1, BUILD, SAME, top(0)),
        // The first cell would do.
        Batch(
            2,
            BUILD,
            SAME,
            vec![([0, 2, 0], 0), (far, 1), ([-1, 0, 0], 1)],
        ),
        Batch(9, BUILD, SAME, top(0)),
        Batch(3, BUILD, SAME, everything),
        Batch(4, BUILD, (HELM_AT, [0, 2, 0]), top(0)),
        Batch(4, BUILD, SAME, vec![([1, 2, 0], 0), ([0, 2, 0], 77)]),
        Batch(4, BUILD, SAME, vec![([1, 2, 0], 0), ([0, 2, 0], 256)]),
        Batch(2, NOTHING, SAME, top(0)),
        Batch(5, BUILD, (HELM_AT, [0, 2, 0]), vec![([1, 2, 0], 0)]),
        Batch(
            5,
            DAMAGE,
            SAME,
            vec![([2, 2, 0], 999), (far, 0), ([2, 2, 0], 0)],
        ),
    ];
    let came = change(world, &[helm(2, [5.0, 0.0, 0.0])], &bytes(&batches)).unwrap();
    let refused = [
        (1, Status::Outside, 2, far),
        (2, Status::UnknownShip, 9, [0; 3]),
        (3, Status::NoBlocks, 3, [0; 3]),
        (4, Status::NoHelm, 4, [0, 2, 0]),
        (5, Status::Material, 4, [0, 2, 0]),
        (6, Status::Material, 4, [0, 2, 0]),
    ];
    assert_eq!(
        came.refused,
        refused.map(|(b, s, id, at)| (b, s as u32, id, at))
    );
    assert_eq!(came.ships, [(1, 35), (2, 36), (3, 36), (4, 36), (5, 34)]);
    // The next tick knows nothing of it.
    let calm = change(world, &[], &[]).unwrap();
    assert_eq!(calm.refused, []);
    assert_eq!(calm.ships, came.ships);
    close(world).unwrap();
}

#[test]
fn a_damaged_buffer_changes_nothing_at_all() {
    let world = create(1, 0, 0, false);
    enter(world, &plan(1, [4, 3, 3])).unwrap();
    change(world, &[], &[]).unwrap();
    let before = stored(world);
    let good = Batch(1, BUILD, SAME, vec![([0, 2, 0], 0)]);
    let with = |bad: Batch| bytes(&[good.clone(), bad]);
    let many = |n: usize| vec![([0, 2, 0], 0); n];
    let whole = with(good.clone());
    let mut long = whole.clone();
    long[12..16].copy_from_slice(&u32::MAX.to_le_bytes());
    let bad = [
        (with(Batch(1, 3, SAME, vec![])), Status::Batch, 1),
        (with(Batch(1, BUILD, (3, [0; 3]), vec![])), Status::Batch, 1),
        (
            with(Batch(1, DAMAGE, (NO_HELM, [0; 3]), vec![])),
            Status::Batch,
            1,
        ),
        (whole[..whole.len() - 1].to_vec(), Status::Size, 0),
        (
            whole[..BATCH_BYTES + SET_BYTES + 5].to_vec(),
            Status::Size,
            0,
        ),
        (
            bytes(&vec![good.clone(); MAX_BATCHES + 1]),
            Status::TooMany,
            0,
        ),
        (
            with(Batch(1, BUILD, SAME, many(MAX_SETS))),
            Status::TooMany,
            0,
        ),
        (long, Status::TooMany, 0),
    ];
    for (i, (bytes, status, detail)) in bad.iter().enumerate() {
        let push = [push(1, [0.0; 3], [1e6; 3])];
        let got = change(world, &push, bytes);
        assert_eq!(got.err(), no(*status, *detail), "{i}");
        assert_eq!(stored(world), before, "{i}");
    }
    // As much as may be.
    let most = Batch(1, BUILD, SAME, many(MAX_SETS - MAX_BATCHES + 1));
    let mut all = vec![good; MAX_BATCHES - 1];
    all.push(most);
    let came = change(world, &[], &bytes(&all)).unwrap();
    assert_eq!((came.refused, came.ships), (vec![], vec![(1, 35)]));
    close(world).unwrap();
}

#[test]
fn a_ship_breaks_into_ids_that_were_granted() {
    let world = create(1, 0, 0, false);
    enter(world, &dumbbell(5)).unwrap();
    enter(world, &dumbbell(8)).unwrap();
    // The helm of the second is on its small end.
    let cut = |helm| [Batch(5, DAMAGE, SAME, rod()), Batch(8, BUILD, helm, rod())];
    let cut = bytes(&cut((HELM_AT, [1, 30, -40])));
    let came = change(world, &[], &cut).unwrap();
    // Nobody gave ids, so they stay, less what was asked for.
    let whole = Came {
        ships: vec![(5, 280), (8, 280)],
        ..Came::default()
    };
    assert_eq!(came, whole);
    assert_eq!(change(world, &[], &[]).unwrap(), whole);
    for (from, until) in [(5, 9), (3, 3), (4, 3), (1 << 63, u64::MAX)] {
        assert_eq!(
            grant(world, from, until).err(),
            no(Status::Ids, 0),
            "{from}"
        );
    }
    grant(world, 20, 23).unwrap();
    assert_eq!(grant(world, 22, 30).err(), no(Status::Ids, 0));
    // Enough for one: there may be two parts of each.
    let came = change(world, &[], &[]).unwrap();
    assert_eq!((came.splits, came.ids), (vec![(5, 20)], 2));
    let came = change(world, &[], &[]).unwrap();
    assert_eq!((came.splits, came.ids), (vec![(8, 21)], 1));
    assert_eq!(came.ships, [(5, 216), (8, 64), (20, 64), (21, 216)]);
    // Cells stay where they were in the ship's own coordinates.
    let plan = dumbbell(5);
    let side = |small: bool| {
        let is = |c: &[i32; 3]| if small { c[0] >= 1 } else { c[0] < -3 };
        let mut all: Vec<_> = plan.blocks.iter().map(|b| b.0).filter(is).collect();
        all.sort_unstable();
        all
    };
    for (ship, small) in [(5, false), (20, true), (8, true), (21, false)] {
        assert_eq!(cells_of(world, ship), side(small), "{ship}");
    }
    assert_eq!(cells(world, 6, &mut []).err(), no(Status::UnknownShip, 0));
    close(world).unwrap();
}

/// A ship that is shot to pieces is gone for good, with everything that it was told in the same tick.
#[test]
fn a_ship_that_ended_never_comes_back() {
    let world = create(1, 0, 0, false);
    enter(world, &plan(1, [4, 3, 3])).unwrap();
    enter(world, &dumbbell(2)).unwrap();
    grant(world, 10, 20).unwrap();
    let most = plan(1, [4, 3, 3]).blocks;
    let shot = most[..30].iter().map(|b| (b.0, 0)).collect();
    // One side of the second falls to crumbs.
    let mut holes = rod();
    holes.push(([1, 30, -39], 0));
    let batches = [
        Batch(1, DAMAGE, SAME, shot),
        Batch(1, BUILD, SAME, vec![([0; 3], 1)]),
        Batch(2, DAMAGE, SAME, holes),
    ];
    let commands = [helm(1, [1.0, 0.0, 0.0]), push(1, [0.0; 3], [1.0; 3])];
    let came = change(world, &commands, &bytes(&batches)).unwrap();
    assert_eq!(came.ended, [1]);
    assert_eq!(came.refused, [(1, Status::UnknownShip as u32, 1, [0; 3])]);
    assert_eq!(came.ships, [(2, 216)]);
    assert_eq!(came.lost, 6 + 63);
    let mut out = vec![0; came.lost * LOST_BYTES];
    let short = out.len() - 1;
    assert_eq!(lost(world, &mut out[..short]).err(), no(Status::Size, 0));
    lost(world, &mut out).unwrap();
    let ships = out
        .chunks(LOST_BYTES)
        .map(|b| u64::from_le_bytes(b[..8].try_into().unwrap()));
    assert_eq!(ships.filter(|&s| s == 1).count(), 6);
    let last: Vec<u8> = most[30..].iter().flat_map(|b| entry(b.0, b.1)).collect();
    let told: Vec<u8> = out[..6 * LOST_BYTES]
        .chunks(LOST_BYTES)
        .flat_map(|b| &b[8..24])
        .copied()
        .collect();
    let sorted = |bytes: &[u8]| {
        let mut all: Vec<_> = bytes.chunks(16).map(<[u8]>::to_vec).collect();
        all.sort_unstable();
        all
    };
    assert_eq!(sorted(&told), sorted(&last));

    let again = enter(world, &plan(1, [4, 3, 3]));
    assert_eq!(again.err(), no(Status::IdTaken, 0));
    assert_eq!(grant(world, 1, 2).err(), no(Status::Ids, 0));
    let came = change(world, &[], &[]).unwrap();
    assert_eq!((came.ended, came.lost), (vec![], 0));
    // One that was only taken out may come again.
    remove(world, 2).unwrap();
    enter(world, &dumbbell(2)).unwrap();
    close(world).unwrap();
}

/// Weights that move with a ship come with its blocks or not at all.
#[test]
fn loads_belong_to_their_batch() {
    let world = create(1, 0, 0, false);
    enter(world, &plan(1, [4, 3, 3])).unwrap();
    let seen = |changes: &[u8]| {
        let mut out = vec![0; ROOM];
        tick(world, &tick_bytes(&[]), &[], changes, &mut out).unwrap();
        let word = |at: usize| u64::from_le_bytes(out[at..at + 8].try_into().unwrap());
        let half = |at: usize| u32::from_le_bytes(out[at..at + 4].try_into().unwrap());
        let ship = |k: usize| f64::from_bits(word(TICKED_HEADER + 8 * k));
        let first = TICKED_HEADER + SHIP_BYTES;
        let cell = [16, 20, 24].map(|k| half(first + k) as i32);
        let refused = (half(20) > 0).then(|| (half(first + 4), cell));
        (ship(2), [10, 11, 12].map(ship), refused)
    };
    let (empty, middle, _) = seen(&[]);
    assert_eq!(middle, [2.0, 1.5, 1.5]);
    let take = |material| Batch(1, BUILD, SAME, vec![([1, 2, 0], material)]);
    let one = plan(1, [4, 3, 3]).materials[0].0 as f64;
    let on = [2, 1, 1];
    // As heavy as the ship, one block further along x, three along y, and five along z.
    let far = [3.0, 4.5, 6.5];
    let nothing = Batch(1, BUILD, SAME, vec![]);
    let (mass, centre, refused) = seen(&loaded(nothing.clone(), &[(7, empty, far, on)]));
    assert_eq!(
        (mass, centre, refused),
        (2.0 * empty, [2.5, 3.0, 4.0], None)
    );
    // The block that goes and the load that comes for it cancel, and the other load moves to the middle.
    let both = [(9, one, [1.5, 2.5, 0.5], on), (7, empty, middle, on)];
    let (mass, centre, refused) = seen(&loaded(take(0), &both));
    assert_eq!((mass, refused), (2.0 * empty, None));
    assert!((DVec3::from(centre) - DVec3::from(middle)).length() < 1e-12);
    let bad = [
        (9, -1.0, middle, on),
        (9, f64::NAN, middle, on),
        (9, 2e9, middle, on),
        (9, 1.0, [f64::INFINITY, 0.0, 0.0], on),
        (9, 1.0, [2e3, 0.0, 0.0], on),
        (9, 1.0, middle, [2, 1, 8]),
    ];
    for (i, load) in bad.into_iter().enumerate() {
        let (mass, now, refused) = seen(&loaded(take(1), &[(7, 0.0, middle, on), load]));
        assert_eq!((mass, now), (2.0 * empty, centre), "{i}");
        assert_eq!(refused, Some((Status::Load as u32, load.3)), "{i}");
    }
    // How hard it is to turn comes along, and has to be real too.
    let own = |entries: [f64; 6]| {
        let mut bytes = loaded(nothing.clone(), &[(7, empty, middle, on)]);
        let mut six = Vec::new();
        put(&mut six, &entries);
        bytes[BATCH_BYTES + 40..][..48].copy_from_slice(&six);
        seen(&bytes).2
    };
    assert_eq!(own([3.0, 4.0, 5.0, 0.1, 0.2, 0.3]), None);
    let refused = Some((Status::Load as u32, on));
    assert_eq!(own([3.0, 4.0, 9.0, 0.1, 0.2, 0.3]), refused);
    assert_eq!(own([3.0, 4.0, 5.0, 0.1, f64::NAN, 0.3]), refused);
    seen(&loaded(nothing.clone(), &[(7, empty, middle, on)]));
    let gone = [(9, 0.0, middle, on), (7, 0.0, middle, on)];
    let (mass, centre, _) = seen(&loaded(take(1), &gone));
    assert_eq!((mass, centre), (empty, middle));

    // What does not hold together refuses the tick.
    let damage = Batch(1, DAMAGE, SAME, vec![]);
    let many = vec![(9, 1.0, middle, on); MAX_LOADS + 1];
    let whole = loaded(nothing.clone(), &gone);
    let mut tied = loaded(Batch(1, DAMAGE, SAME, vec![]), &[]);
    tied[36] = 1;
    tied.extend([0; TIE_BYTES]);
    for (bytes, status) in [
        (loaded(damage, &gone), Status::Batch),
        (loaded(nothing.clone(), &many), Status::TooMany),
        (whole[..whole.len() - 1].to_vec(), Status::Size),
        (tied, Status::Batch),
    ] {
        assert_eq!(change(world, &[], &bytes).err(), no(status, 0));
    }
    let most = loaded(nothing, &many[1..]);
    assert_eq!(change(world, &[], &most).unwrap().refused, []);
    close(world).unwrap();
}

/// Builds the hull of a plan and gives its handle.
fn hull_of(plan: &Plan) -> u64 {
    let mut out = [0; BUILT_BYTES];
    build(&plan.bytes()[JOIN_BYTES..], &mut out).unwrap();
    u64::from_le_bytes(out[..8].try_into().unwrap())
}

fn join_with(world: i64, plan: &Plan, hull: u64) -> Result<(), Refusal> {
    let mut head = plan.bytes()[..JOIN_BYTES].to_vec();
    head[16..24].copy_from_slice(&hull.to_le_bytes());
    join(world, &head)
}

/// A hull may come from any thread, joins once, and is used up even if the world refuses the ship.
#[test]
fn a_hull_joins_once_or_is_given_back() {
    let world = create(1, 0, 0, false);
    let ship = plan(1, [9, 4, 5]);
    let hulls = std::thread::scope(|s| {
        let each = |_| s.spawn(|| hull_of(&ship));
        let all: Vec<_> = (0..4).map(each).collect();
        all.into_iter().map(|t| t.join().unwrap()).collect::<BTreeSet<_>>()
    });
    let [a, b, c, d] = hulls.into_iter().collect::<Vec<_>>()[..] else {
        panic!("each has a handle of its own");
    };
    assert_eq!(join_with(world, &ship, a), Ok(()));
    assert_eq!(join_with(world, &ship, a).err(), no(Status::NoHull, 0));
    assert_eq!(join_with(world, &ship, b).err(), no(Status::IdTaken, 0));
    assert_eq!(join_with(world, &plan(2, [1; 3]), b).err(), no(Status::NoHull, 0));
    assert_eq!(discard(c), Ok(()));
    assert_eq!(discard(c).err(), no(Status::NoHull, 0));
    assert_eq!(discard(0).err(), no(Status::NoHull, 0));
    // It outlives the world for which it was built, and another one takes it.
    close(world).unwrap();
    let other = create(1, 0, 0, false);
    assert_eq!(join_with(other, &plan(2, [1; 3]), d), Ok(()));
    assert_eq!(go(other, &[]).unwrap().1[0].blocks, 9 * 4 * 5);
    close(other).unwrap();
}

/// Ships whose hulls were built elsewhere, in any order, fly bit for bit like those built on the spot, with any number
/// of threads.
#[test]
fn where_a_hull_was_built_changes_nothing() {
    let plans: Vec<_> = (1..=6)
        .map(|id| Plan {
            // Close enough to meet.
            position: [7.0 * id as f64, 80.0, 0.0],
            ..plan(id, [6 + id as i32, 3, 4])
        })
        .collect();
    let fly = |threads: i32, apart: bool| {
        let world = create(threads, 0, 0, true);
        grant(world, 1000, 1100).unwrap();
        // Two threads build at a time, from the last to the first.
        let half = |odd: u64| {
            let mine = plans.iter().rev().filter(|p| p.id % 2 == odd);
            mine.map(|p| (p.id, hull_of(p))).collect::<Vec<_>>()
        };
        let mut hulls = BTreeMap::new();
        if apart {
            std::thread::scope(|s| {
                let other = s.spawn(|| half(0));
                hulls.extend(half(1));
                hulls.extend(other.join().unwrap());
            });
        }
        let mut all = Vec::new();
        for tick in 0..120u64 {
            // Two join in every tenth tick, while the others fly.
            for p in plans.iter().filter(|p| (p.id - 1) / 2 * 10 == tick) {
                match hulls.get(&p.id) {
                    Some(hull) => join_with(world, p, *hull).unwrap(),
                    None => enter(world, p).map(drop).unwrap(),
                }
            }
            go(world, &[helm(1, [30.0, 0.0, 0.0])]).unwrap();
            all.push(stored(world));
        }
        close(world).unwrap();
        all
    };
    let here = fly(1, false);
    for threads in [1, 2, 8] {
        assert!(fly(threads, true) == here, "{threads} threads");
    }
}
