//! The bridge to the ship engine, as Java sees it: bytes in, bytes out, and a status.

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Env};
use hearthcrag::helm::Helm;
use hearthcrag::hull::Hull;
use hearthcrag::record::Record;
use hearthcrag::scenery::{empty_sky, palette, solid_box};
use hearthcrag::world::World;
use neutron_ffi::ships::*;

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
        put(&mut out, &self.position);
        put(&mut out, &self.attitude);
        put(&mut out, &self.velocity);
        put(&mut out, &self.spin);
        out.extend_from_slice(&(self.materials.len() as u32).to_le_bytes());
        out.extend_from_slice(&(self.blocks.len() as u32).to_le_bytes());
        assert_eq!(out.len(), INSERT_HEADER);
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

type Command = (u64, u32, [f64; 10]);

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
    (ship, HELM, [x, y, z, 0.0, 0.0, 0.0, 1.0, 6.0, 0.5, 1.0])
}

fn push(ship: u64, point: [f64; 3], impulse: [f64; 3]) -> Command {
    let mut numbers = [0.0; 10];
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

const ROOM: usize = TICK_HEADER + MAX_SHIPS * SHIP_BYTES;

/// Ticks a world and reads what comes back.
fn go(world: i64, commands: &[Command]) -> Result<(u64, Vec<Seen>), Refusal> {
    go_on(world, commands, &[])
}

fn go_on(world: i64, commands: &[Command], ground: &[u8]) -> Result<(u64, Vec<Seen>), Refusal> {
    let mut out = vec![0xaa; ROOM];
    tick(world, &tick_bytes(commands), ground, &mut out)?;
    let word = |at: usize| u64::from_le_bytes(out[at..at + 8].try_into().unwrap());
    let half = |at: usize| u32::from_le_bytes(out[at..at + 4].try_into().unwrap());
    assert_eq!(half(0), SHIP_ABI);
    let ships = (0..half(4) as usize).map(|i| {
        let at = TICK_HEADER + i * SHIP_BYTES;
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
    let world = create(1, 0, 0);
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
    let world = create(1, 0, 0);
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
    let (world, twin) = (create(1, 0, 0), create(1, 0, 0));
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
        (vec![good, (5, 0, [0.0; 10])], Status::Command, 1),
        (vec![good, (5, 3, [0.0; 10])], Status::Command, 1),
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
            tick(world, bytes, &[], &mut out).err(),
            no(*status, *detail),
            "case {i}"
        );
    }
    // Room for one ship of two.
    let small = &mut out[..TICK_HEADER + 2 * SHIP_BYTES - 1];
    assert_eq!(tick(world, &fine, &[], small).err(), no(Status::Size, 0));
    assert_eq!(tick(world, &fine, &[], &mut []).err(), no(Status::Size, 0));
    for _ in 0..5 {
        assert_eq!(go(world, &[good]), go(twin, &[good]));
    }
    close(world).unwrap();
    close(twin).unwrap();
}

#[test]
fn a_refused_ship_leaves_no_trace() {
    let world = create(1, 0, 0);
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
    for len in [0, INSERT_HEADER - 1, INSERT_HEADER, bytes.len() - 1] {
        assert_eq!(
            insert(world, &bytes[..len], &mut out).err(),
            no(Status::Size, 0)
        );
    }
    assert_eq!(
        insert(world, &bytes, &mut out[..15]).err(),
        no(Status::Size, 0)
    );
    // A count that no buffer could hold is refused before it is multiplied.
    let mut huge = bytes.clone();
    huge[124..128].fill(0xff);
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
            create(0, 0, 0),
            create(-3, 0, 0),
            create(MAX_THREADS + 1, 0, 0)
        ],
        [0; 3]
    );
    let world = create(1, 0, 0);
    assert!(world > 0);
    enter(world, &plan(1, [3, 3, 3])).unwrap();
    let elsewhere = std::thread::spawn(move || {
        let mut out = vec![0; ROOM];
        [
            tick(world, &tick_bytes(&[]), &[], &mut out),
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
    let next = create(1, 0, 0);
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
    let (world, other) = (create(1, 0, 0), create(1, 0, 0));
    enter(world, &plan(1, [3, 3, 3])).unwrap();
    enter(other, &plan(1, [3, 3, 3])).unwrap();
    go(world, &[]).unwrap();
    fail_next_tick(world).unwrap();
    let mut out = vec![0xaa; ROOM];
    let fault = no(Status::Fault, 0);
    assert_eq!(tick(world, &tick_bytes(&[]), &[], &mut out).err(), fault);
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
    let (world, again) = (create(1, 0, 0), create(1, 0, 0));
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
    let world = create(1, 0, 0);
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
            tick(world, &bytes, &[], &mut out)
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
        let world = create(threads, 0, 0);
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
        ("insert", INSERT_HEADER),
        ("material", MATERIAL_BYTES),
        ("block", BLOCK_BYTES),
        ("inserted", INSERTED_BYTES),
        ("tick", TICK_HEADER),
        ("command", COMMAND_BYTES),
        ("helm", numbers),
        ("push", numbers),
        ("ground", GROUND_BYTES),
        ("rough", ROUGH_BYTES),
        ("ticked", TICK_HEADER),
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
    let world = create(1, -2, 4);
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
    let world = create(1, -2, 4);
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
    let (world, twin) = (create(1, -2, 4), create(1, -2, 4));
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
    assert_eq!(bad.map(|(low, high)| create(1, low, high)), [0; 4]);
    close(world).unwrap();
    close(twin).unwrap();
}
