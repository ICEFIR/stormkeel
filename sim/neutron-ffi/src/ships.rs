//! The bridge to Hearthcrag, our ship engine: one call per server tick for all ships of a dimension.
//!
//! Two kinds of trouble are kept apart. Input that is *refused* changes nothing, and the world goes on. A
//! *fault* is a panic or a bug: the world is spent, and only closing it still works. All numbers are
//! little-endian and lie in the order of [`LAYOUT`], without gaps. Ships come by rising id.
//!
//! Positions are those of the ship's own (0, 0, 0). Velocities are those of the centre of mass, and
//! `centre` says where it is in ship coordinates.

use std::collections::{BTreeMap, HashSet};
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::{Arc, Mutex, MutexGuard, OnceLock, PoisonError};
use std::thread::ThreadId;
use std::time::Instant;

use glam::{DQuat, DVec3};
use hearthcrag::body::{Body, Env, Load};
use hearthcrag::drive::{Ask, Drive, People};
use hearthcrag::helm::Helm;
use hearthcrag::hull::{Block, Hull, Materials, Refused as Unfit, SECTION as SIDE};
use hearthcrag::pilot::Wish;
use hearthcrag::record::RECORD_BYTES;
use hearthcrag::thrusters::{Aim, Levers, Make, Quarter, Seen, Thruster, Thrusters};
use hearthcrag::world::{
    Bits, Cells, Fault, Ground, MAX_SPEED, Terrain, Tie, Unwelcome, Waits, World,
};
use jni::JNIEnv;
use jni::objects::{JByteBuffer, JClass, JMethodID};
use jni::signature::{Primitive, ReturnType};
use jni::sys::{jboolean, jint, jlong};
use neutron_sim::drives::{DriveAim, DrivesConfig};
use neutron_sim::handles::SlotHandle;

use crate::ranges_disjoint;

/// Every field of every buffer, in order. `EngineWorld.java` has the same text. The calls below read and
/// write one field after the other, so whoever changes their order changes the text as well.
///
/// `hull` is followed by its materials, blocks and `tie`s, `tick` by its commands, `ticked` and `records` by their
/// ships, and `fault` by ids. The numbers of a command are those of `helm`, `push` or `drive`. `fit` is followed by its
/// `thruster`s. The ground comes in a
/// buffer of its own: any number of `ground`, each followed by `rough` if it is a [`ROUGH`] section. So do
/// changes of ships: any number of `batch`, each followed by its `set`s, its `load`s and its
/// `tie`s. A tie names its blocks by their place among the blocks or `set`s before it, perhaps none. If it
/// `ends`, that is 1 and it names none. After the ships of `ticked` come its
/// `refused`, then its `split`s, then its `ended`, then its `flown`, each followed by its `group`s. `cells` is followed by its `section`s.
pub const LAYOUT: &str = "\
hull: abi u32, ties u32, materials u32, blocks u32; \
material: kg u32, zero u32, strength f64, key u64; \
block: cell 3i32, material u32; \
tie: key u64, to 3i32, first u32, count u32, ends u32; \
built: hull u64, blocks u64, fingerprint u64; \
join: abi u32, zero u32, id u64, hull u64, position 3f64, attitude 4f64, velocity 3f64, spin 3f64; \
tick: abi u32, commands u32, zero 3u64; \
command: ship u64, kind u32, zero u32, numbers 16f64; \
helm: velocity 3f64, facing 4f64, accel f64, turn f64, lift f64, zero 6f64; \
push: point 3f64, impulse 3f64, zero 10f64; \
drive: engines 2f64, wheel f64, lift f64, trim 2f64, wish 4f64, generation f64, people f64, way 2f64, most f64, zero f64; \
fit: abi u32, thrusters u32, ship u64, bow u32, zero u32; \
thruster: cell 3i32, make u32, way 3i32, zero u32, power f64; \
ground: at 3i32, what u32; \
rough: bits 64u64; \
batch: ship u64, kind u32, sets u32, helm u32, at 3i32, loads u32, ties u32; \
set: at 3i32, material u32; \
load: key u64, kg f64, point 3f64, own 6f64, on 3i32, zero u32; \
ticked: abi u32, ships u32, tick u64, micros u32, refused u32, splits u32, ended u32, lost u32, fallen u32, ids u64, dug u32, flown u32; \
refused: batch u32, status u32, ship u64, at 3i32, zero u32; \
split: ship u64, part u64; \
ended: ship u64; \
flown: ship u64, lift f64, push f64, turn f64, reserve f64, brake f64, after f64, power f64, engines 2f64, wheel f64, lever f64, trim 2f64, generation u32, groups u32; \
group: number u32, share f32, at 3f32, push 3f32; \
cells: abi u32, sections u32; \
section: at 3i32, zero u32, bits 64u64; \
lost: ship u64, at 3i32, material u32, crushed u32, zero u32; \
dug: at 3i32; \
fallen: ship u64, key u64; \
ship: id u64, blocks u64, mass f64, position 3f64, attitude 4f64, centre 3f64, velocity 3f64, spin 3f64, waits u32, inside 3i32; \
fault: abi u32, ships u32; \
records: abi u32, ships u32, tick u64; \
stored: id u64, record 208u8";

/// Names the layout: FNV-1a of the text. It stands at the front of every buffer but that of the ground, which
/// comes with the one of its tick, and Java compares it when a world opens.
pub const SHIP_ABI: u32 = {
    let (text, mut hash, mut i) = (LAYOUT.as_bytes(), 0x811c_9dc5u32, 0);
    while i < text.len() {
        hash = (hash ^ text[i] as u32).wrapping_mul(0x0100_0193);
        i += 1;
    }
    hash
};
pub const MAX_WORLDS: usize = 64;
pub const MAX_THREADS: i32 = 64;
/// Most ships that a host may bring in, and most of all with the parts that come off them. A ship whose parts
/// might be too many stays whole until there is room.
pub const MAX_SHIPS: usize = 256;
pub const MAX_BODIES: usize = 1024;
/// Changes of ships in one tick: batches, and cells in all of them.
pub const MAX_BATCHES: usize = 64;
pub const MAX_SETS: usize = 8192;
/// Loads in all batches of a tick.
pub const MAX_LOADS: usize = 1024;
/// Ties in all batches of a tick, and those of a ship that comes in.
pub const MAX_TIES: usize = 1024;
pub const MAX_SHIP_TIES: usize = 1 << 16;
pub const MAX_COMMANDS: usize = 1024;
/// Thrusters of one ship, and groups of them on all ships of a world.
pub const MAX_THRUSTERS: usize = 4096;
pub const MAX_GROUPS: usize = 8192;
pub const MAX_BLOCKS: usize = 1 << 20;
/// Rough sections in one tick, and all other entries about the ground.
pub const MAX_ROUGH: usize = 64;
pub const MAX_PLAIN: usize = 8192;

pub const HULL_HEADER: usize = 16;
pub const MATERIAL_BYTES: usize = 24;
pub const BLOCK_BYTES: usize = 16;
pub const BUILT_BYTES: usize = 24;
pub const JOIN_BYTES: usize = 128;
pub const TICK_HEADER: usize = 32;
pub const COMMAND_BYTES: usize = 144;
pub const FIT_HEADER: usize = 24;
pub const THRUSTER_BYTES: usize = 40;
pub const SHIP_BYTES: usize = 168;
pub const GROUND_BYTES: usize = 16;
pub const ROUGH_BYTES: usize = 512;
pub const RECORDS_HEADER: usize = 16;
pub const BATCH_BYTES: usize = 40;
pub const SET_BYTES: usize = 16;
pub const LOAD_BYTES: usize = 104;
pub const TIE_BYTES: usize = 32;
pub const FALLEN_BYTES: usize = 16;
pub const TICKED_HEADER: usize = 56;
pub const REFUSED_BYTES: usize = 32;
pub const SPLIT_BYTES: usize = 16;
pub const ENDED_BYTES: usize = 8;
pub const FLOWN_BYTES: usize = 120;
pub const GROUP_BYTES: usize = 32;
pub const CELLS_HEADER: usize = 8;
pub const SECTION_BYTES: usize = 528;
pub const LOST_BYTES: usize = 32;
pub const DUG_BYTES: usize = 12;
/// What the buffer for the results of a tick has to hold, so that whatever happens fits.
pub const RESULT_BYTES: usize = TICKED_HEADER
    + MAX_BODIES * (SHIP_BYTES + SPLIT_BYTES + ENDED_BYTES + FLOWN_BYTES)
    + MAX_GROUPS * GROUP_BYTES
    + MAX_BATCHES * REFUSED_BYTES;
pub const STORED_BYTES: usize = 8 + RECORD_BYTES;

/// Steers towards velocity[3] and attitude[4] with at most so much acceleration and turn; the last number
/// is the share of the weight that it carries. Then six zeros. The thrusters of the ship stand by meanwhile: they are told as if they carried her, but push nothing.
pub const HELM: u32 = 1;
/// Pushes at a point[3] with an impulse[3] in newton seconds, both in ship coordinates; then ten zeros.
pub const PUSH: u32 = 2;
/// What is asked of the thrusters of a ship. The levers: engines to port and starboard, wheel, lift, trim[2]. The wish:
/// ahead, side, climb, turn. The generation of the control that has power, or 0, and whose it is: 0 human, 1 dwarven, 2 fae.
/// A level direction as x and z in the world, both 0 for none, and the highest speed along it. The last number is 0.
pub const DRIVE: u32 = 3;
/// The lever for the lift when it is amidships and says nothing.
pub const AMIDSHIPS: f64 = -1.0;

/// A batch of which nothing is done. The ship was taken out after the host had asked for it.
pub const NOTHING: u32 = 0;
/// Sets cells to what the host has there now, material 0 for no block, and loads, 0 kg for none. Everything
/// happens or nothing.
pub const BUILD: u32 = 1;
/// Shoots cells away. Whatever is named as their material is not looked at. A ship of which too little is left ends.
pub const DAMAGE: u32 = 2;
/// What a batch says about the helm: it stays where it is, it is in this cell now, or there is none.
pub const SAME_HELM: u32 = 0;
pub const HELM_AT: u32 = 1;
pub const NO_HELM: u32 = 2;

/// What an entry about the ground says of a world cell: [`EMPTY`] or something that breaks or never does.
pub const EMPTY: u32 = 0;
pub const SOFT: u32 = 1;
pub const HARD: u32 = 2;
/// Added to these if it is about a whole section, by its place in sections.
pub const SECTION: u32 = 4;
/// A section whose blocks follow, one bit for each cell: `y << 8 | z << 4 | x`. All of them can break.
pub const ROUGH: u32 = 8;
/// Nobody knows any longer what a section holds.
pub const FORGET: u32 = 9;

/// Newtons that crush a block of the ground. Nothing breaks yet.
const ROCK: f64 = 1e6;
/// Highest and lowest section that a world may name for its ground.
const MOST_HEIGHT: i32 = 1 << 20;

/// Farthest point from the ship's own origin at which something may push, and the largest push along an
/// axis. As many of them as fit one tick stay far below what the engine takes for a mistake.
const MAX_REACH: f64 = 4096.0;
const MAX_IMPULSE: f64 = 1e9;
const MAX_ACCEL: f64 = 1000.0;
const MAX_SPIN: f64 = 1000.0;
/// How far the squared length of an attitude may be from one.
const ROUNDED: f64 = 1e-3;

/// How a call ended. All but [`Status::Fault`] leave the world as it was.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(u32)]
pub enum Status {
    Ok = 0,
    /// The caller was built for another layout.
    Abi = 1,
    /// A buffer is no direct one, is too short, or does not have the length its counts call for. Also:
    /// two buffers overlap, or the one for results is read-only.
    Size = 2,
    /// The world is spent.
    Fault = 3,
    /// No open world has this handle.
    Closed = 4,
    WrongThread = 5,
    /// A number is not finite, out of range, or not 0 where it has to be. Detail: which command, or 0.
    Number = 6,
    /// Detail: which command.
    UnknownShip = 7,
    IdTaken = 8,
    /// More ships, blocks, materials or commands than may be. Nothing is ever cut off.
    TooMany = 9,
    /// Detail: which command. A kind that does not exist, a second helm for a ship, or one for thrusters on a ship that
    /// has none.
    Command = 10,
    NoBlocks = 11,
    TooLarge = 12,
    /// Detail: the number of the material.
    Material = 13,
    /// Two blocks are in one cell.
    CellTwice = 14,
    InPieces = 15,
    /// The attitude is no rotation, or the ship would reach beyond the edge of the world.
    Place = 16,
    /// Detail: which entry about the ground. It says something that does not exist, or of a place that cannot
    /// hold anything.
    Ground = 17,
    /// The cell lies outside of the box that the ship was built for.
    Outside = 18,
    /// There is no block in the cell of the helm.
    NoHelm = 19,
    /// Detail: which batch. A kind that does not exist, something about the helm that does not, or damage with
    /// a load.
    Batch = 20,
    /// The ids are none, or do not lie above all that were granted, or a ship has one of them.
    Ids = 21,
    /// A load with a weight or a place that cannot be. The cell that should carry it is named.
    Load = 22,
    /// A tie that cannot be: a block of it is not there, or the one that it hangs on is not or hangs on another.
    /// Detail for a hull: which tie.
    Tie = 23,
    /// No hull waits under this handle: it was never built, joined already or was given back.
    NoHull = 24,
    /// Detail: which thruster. Its make does not exist, it points nowhere, or another is in its cell.
    Thruster = 25,
}

/// Why a call was refused, and where.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Refusal(pub Status, pub u32);

type Outcome = Result<(), Refusal>;

fn refuse<T>(status: Status) -> Result<T, Refusal> {
    Err(Refusal(status, 0))
}

/// The status in the lower half, the detail in the upper.
fn told(outcome: Outcome) -> jlong {
    let Refusal(status, detail) = outcome.err().unwrap_or(Refusal(Status::Ok, 0));
    (u64::from(detail) << 32 | u64::from(status as u32)) as jlong
}

// ---- Worlds and their handles.

/// The cells of a rough section, as [`Cells`] holds them.
type Rough = Box<Bits>;

struct Ships {
    world: World,
    spent: bool,
    fail_next: bool,
    /// Ships by id, and the ones that have a helm this tick. Reused from tick to tick.
    known: Vec<(u64, SlotHandle)>,
    steered: Vec<bool>,
    /// What flies the ships that have thrusters.
    drives: BTreeMap<u64, Flown>,
    /// What the host said about the ground, taken apart. This grows to what one tick may say, also if that is
    /// refused in the end: with `spare` at most about 560 kB.
    sections: Vec<([i32; 3], Option<Cells>)>,
    cells: Vec<([i32; 3], Ground)>,
    /// Memory for rough sections, to be used again.
    spare: Vec<Rough>,
    /// The cells of a batch.
    sets: Vec<Block>,
    cut: Vec<[i32; 3]>,
    loads: Vec<Load>,
    ties: Vec<TieRange>,
    /// What came of the newest tick: batches that were refused, ships that are no more, and the blocks of
    /// fragments.
    refused: Vec<Refused>,
    ended: Vec<u64>,
    lost: Vec<(u64, Block)>,
    /// The same for what contact crushed.
    crushed: Vec<(u64, Block)>,
    /// Ties that fell, by ship and key.
    fallen: Vec<(u64, u64)>,
    /// All ships that ever ended here. None may come back under its id.
    gone: HashSet<u64>,
}

/// A tie as it lies in a buffer: key, carrier if it does not end, and which of the cells before it.
type TieRange = (u64, Option<[i32; 3]>, std::ops::Range<usize>);

/// Reads ties whose blocks are among so many cells.
fn read_ties(bytes: &[u8], cells: usize, ties: &mut Vec<TieRange>) -> Result<(), u32> {
    ties.clear();
    for (i, tie) in bytes.as_chunks::<TIE_BYTES>().0.iter().enumerate() {
        let mut read = Reader(tie);
        let key = read.u64();
        let to = [read.u32(), read.u32(), read.u32()].map(|v| v as i32);
        let (first, count, ends) = (read.u32() as usize, read.u32() as usize, read.u32());
        if first + count > cells || ends > 1 || ends == 1 && count > 0 {
            return Err(i as u32);
        }
        ties.push((key, (ends == 0).then_some(to), first..first + count));
    }
    Ok(())
}

/// The ties that these ranges of cells stand for.
fn ties_of<'a>(ranges: &[TieRange], cells: &'a [[i32; 3]]) -> Vec<Tie<'a>> {
    let one = |(key, to, range): &TieRange| Tie {
        key: *key,
        to: *to,
        cells: &cells[range.clone()],
    };
    ranges.iter().map(one).collect()
}

struct Flown {
    drive: Drive,
    /// Whether there was a block for each thruster that was named. Those without are left out of the drive.
    stands: Vec<bool>,
}

/// A batch that was refused, by its number, with the first cell at fault.
struct Refused {
    batch: u32,
    status: Status,
    ship: u64,
    at: [i32; 3],
}

/// Blocks of fragments that there is always room for.
const KEPT_LOST: usize = 1 << 14;

struct Open {
    owner: ThreadId,
    ships: Mutex<Ships>,
}

struct Slot {
    generation: u32,
    open: Option<Arc<Open>>,
}

/// Held only to find a world, never while one works, so dimensions do not wait for each other.
static WORLDS: Mutex<Vec<Slot>> = Mutex::new(Vec::new());

fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

/// Opens a world of its own for the calling thread. From the section `low` up to `high`, that one excluded,
/// ships wait until they know the ground around them; elsewhere there is nothing. Gives 0 if there are too
/// many worlds, or a number makes no sense.
pub fn create(threads: i32, low: i32, high: i32, crushing: bool) -> i64 {
    let heights = -MOST_HEIGHT..=MOST_HEIGHT;
    let sound = heights.contains(&low) && heights.contains(&high) && low <= high;
    if !(1..=MAX_THREADS).contains(&threads) || !sound {
        return 0;
    }
    let Ok(ground) = Terrain::unknown(low..high, ROCK) else {
        return 0;
    };
    let env = Env {
        crushing,
        ..Env::default()
    };
    let mut world = World::new(ground, env, threads as usize);
    world.most_ships = MAX_BODIES;
    let open = Arc::new(Open {
        owner: std::thread::current().id(),
        ships: Mutex::new(Ships {
            world,
            spent: false,
            fail_next: false,
            known: Vec::with_capacity(MAX_BODIES),
            steered: Vec::with_capacity(MAX_BODIES),
            drives: BTreeMap::new(),
            sections: Vec::new(),
            cells: Vec::new(),
            spare: Vec::new(),
            sets: Vec::new(),
            cut: Vec::new(),
            loads: Vec::new(),
            ties: Vec::new(),
            fallen: Vec::new(),
            refused: Vec::new(),
            ended: Vec::new(),
            lost: Vec::new(),
            crushed: Vec::new(),
            gone: HashSet::new(),
        }),
    });
    let mut slots = lock(&WORLDS);
    let usable = |s: &Slot| s.open.is_none() && s.generation < i32::MAX as u32;
    let index = slots.iter().position(usable).unwrap_or(slots.len());
    if index == slots.len() {
        if slots.iter().filter(|s| s.open.is_some()).count() >= MAX_WORLDS {
            return 0;
        }
        slots.push(Slot {
            generation: 0,
            open: None,
        });
    }
    let slot = &mut slots[index];
    slot.generation += 1;
    slot.open = Some(open);
    let handle = SlotHandle {
        index: index as u32,
        generation: slot.generation,
    };
    handle.pack() as i64
}

fn find(slots: &mut [Slot], handle: i64) -> Result<&mut Slot, Refusal> {
    let handle = SlotHandle::unpack(handle as u64);
    let slot = slots.get_mut(handle.index as usize);
    let slot = slot.filter(|s| s.generation == handle.generation);
    let slot = slot.ok_or(Refusal(Status::Closed, 0))?;
    match &slot.open {
        None => refuse(Status::Closed),
        Some(open) if open.owner != std::thread::current().id() => refuse(Status::WrongThread),
        Some(_) => Ok(slot),
    }
}

/// Closes a world, also a spent one.
pub fn close(handle: i64) -> Outcome {
    let open = find(&mut lock(&WORLDS), handle)?.open.take();
    // Freed after the lock is back.
    drop(open);
    Ok(())
}

/// Runs a call on a world. A panic in it spends the world.
fn with(handle: i64, call: impl FnOnce(&mut Ships) -> Outcome) -> Outcome {
    let open = find(&mut lock(&WORLDS), handle)?.open.clone();
    let open = open.ok_or(Refusal(Status::Closed, 0))?;
    let ships = &mut *lock(&open.ships);
    if ships.spent {
        return refuse(Status::Fault);
    }
    let outcome = catch_unwind(AssertUnwindSafe(|| call(ships)));
    let outcome = outcome.unwrap_or_else(|_| refuse(Status::Fault));
    ships.spent = outcome == refuse(Status::Fault);
    outcome
}

// ---- Reading and writing buffers.

/// Reads numbers one after the other. Whoever makes one has checked the length.
struct Reader<'a>(&'a [u8]);

impl Reader<'_> {
    fn take<const N: usize>(&mut self) -> [u8; N] {
        let (head, rest) = self.0.split_first_chunk::<N>().unwrap();
        self.0 = rest;
        *head
    }

    fn u32(&mut self) -> u32 {
        u32::from_le_bytes(self.take())
    }

    fn u64(&mut self) -> u64 {
        u64::from_le_bytes(self.take())
    }

    fn f64(&mut self) -> f64 {
        f64::from_le_bytes(self.take())
    }

    /// Three numbers of at most `most` each, whatever their sign.
    fn vector(&mut self, most: f64) -> Option<DVec3> {
        let v = DVec3::new(self.f64(), self.f64(), self.f64());
        // Not a number is not below anything.
        v.to_array().iter().all(|n| n.abs() <= most).then_some(v)
    }

    fn rotation(&mut self) -> Option<DQuat> {
        let q = DQuat::from_xyzw(self.f64(), self.f64(), self.f64(), self.f64());
        ((q.length_squared() - 1.0).abs() < ROUNDED).then_some(q)
    }

    /// A number from 0 to `most`.
    fn share(&mut self, most: f64) -> Option<f64> {
        Some(self.f64()).filter(|v| (0.0..=most).contains(v))
    }

    fn zeros<const N: usize>(&mut self) -> Option<()> {
        (self.take::<N>() == [0; N]).then_some(())
    }
}

struct Writer<'a>(&'a mut [u8]);

impl Writer<'_> {
    fn put(&mut self, bytes: &[u8]) {
        let (head, rest) = std::mem::take(&mut self.0).split_at_mut(bytes.len());
        head.copy_from_slice(bytes);
        self.0 = rest;
    }

    fn floats(&mut self, numbers: &[f64]) {
        numbers.iter().for_each(|v| self.put(&v.to_le_bytes()));
    }
}

// ---- What can be asked of a world.

/// Hulls that are built and have not joined a world, by handle. No handle is ever given twice. There is no limit here:
/// it would be met or not by the speed of the threads that build. Whoever has hulls built keeps to one of its own.
static HULLS: Mutex<Shelf> = Mutex::new(Shelf {
    last: 0,
    hulls: BTreeMap::new(),
});

struct Shelf {
    last: u64,
    hulls: BTreeMap<u64, Hull>,
}

/// Builds the hull of a ship to be. It belongs to no world yet, so any thread may do it, while worlds go on. That is
/// nearly all the work of bringing in a ship. The hull waits until it joins a world or is given back.
pub fn build(input: &[u8], out: &mut [u8]) -> Outcome {
    if input.len() < HULL_HEADER || out.len() < BUILT_BYTES {
        return refuse(Status::Size);
    }
    let hull = hull_of(input)?;
    let (count, fingerprint) = (hull.blocks(), hull.fingerprint());
    let mut shelf = lock(&HULLS);
    shelf.last += 1;
    let handle = shelf.last;
    shelf.hulls.insert(handle, hull);
    drop(shelf);
    let mut write = Writer(out);
    write.put(&handle.to_le_bytes());
    write.put(&count.to_le_bytes());
    write.put(&fingerprint.to_le_bytes());
    Ok(())
}

fn hull_of(input: &[u8]) -> Result<Hull, Refusal> {
    let mut read = Reader(input);
    if read.u32() != SHIP_ABI {
        return refuse(Status::Abi);
    }
    let ties = read.u32() as usize;
    let (materials, blocks) = (read.u32() as usize, read.u32() as usize);
    if materials > 255 || blocks > MAX_BLOCKS || ties > MAX_SHIP_TIES {
        return refuse(Status::TooMany);
    }
    let end = HULL_HEADER + materials * MATERIAL_BYTES + blocks * BLOCK_BYTES;
    if input.len() != end + ties * TIE_BYTES {
        return refuse(Status::Size);
    }
    let mut palette = Materials {
        kg: [0; 256],
        strength: [0.0; 256],
        key: [0; 256],
    };
    for m in 1..=materials {
        let bad = Refusal(Status::Material, m as u32);
        palette.kg[m] = read.u32();
        read.zeros::<4>().ok_or(bad)?;
        palette.strength[m] = read.share(f64::MAX).ok_or(bad)?;
        palette.key[m] = read.u64();
        // Java has no unsigned numbers, so what is beyond theirs was a negative weight.
        if palette.kg[m] == 0 || palette.kg[m] > i32::MAX as u32 || palette.strength[m] == 0.0 {
            return Err(bad);
        }
    }
    let mut list = Vec::with_capacity(blocks);
    for _ in 0..blocks {
        let at = [read.u32(), read.u32(), read.u32()].map(|v| v as i32);
        let material = read.u32();
        if material == 0 || material as usize > materials {
            return Err(Refusal(Status::Material, material));
        }
        list.push(Block {
            at,
            material: material as u8,
        });
    }
    let mut hull = Hull::build(&list, Arc::new(palette)).map_err(|why| match why {
        Unfit::Empty => Refusal(Status::NoBlocks, 0),
        Unfit::BadMaterial(m) => Refusal(Status::Material, u32::from(m)),
        _ => Refusal(Status::TooLarge, 0),
    })?;
    if hull.blocks() != blocks as u64 {
        return refuse(Status::CellTwice);
    }
    if ties > 0 {
        let cells: Vec<[i32; 3]> = list.iter().map(|b| b.at).collect();
        let mut ranges = Vec::new();
        let bad = |at| Refusal(Status::Tie, at);
        read_ties(&input[end..], cells.len(), &mut ranges).map_err(bad)?;
        let ties = ties_of(&ranges, &cells);
        let which = |at: [i32; 3]| {
            let names = |t: &Tie| t.to == Some(at) || t.cells.contains(&at);
            bad(ties.iter().position(names).unwrap_or(0) as u32)
        };
        hull.tie(&ties).map_err(which)?;
    }
    if hull.in_pieces() {
        return refuse(Status::InPieces);
    }
    Ok(hull)
}

fn take_hull(handle: u64) -> Result<Hull, Refusal> {
    let hull = lock(&HULLS).hulls.remove(&handle);
    hull.ok_or(Refusal(Status::NoHull, 0))
}

/// Gives back a hull that joins no world.
pub fn discard(hull: u64) -> Outcome {
    take_hull(hull).map(drop)
}

/// How many hulls wait. For tests, which look whether any was forgotten.
pub fn hulls_waiting() -> usize {
    lock(&HULLS).hulls.len()
}

/// Puts a ship into the world, with a hull that was built before. That takes some microseconds, whatever its size. The
/// hull is used up, also if the world refuses the ship.
pub fn join(handle: i64, input: &[u8]) -> Outcome {
    if input.len() != JOIN_BYTES {
        return refuse(Status::Size);
    }
    let mut read = Reader(input);
    if read.u32() != SHIP_ABI {
        return refuse(Status::Abi);
    }
    let number = Refusal(Status::Number, 0);
    let zero = read.zeros::<4>();
    let id = read.u64();
    let hull = take_hull(read.u64())?;
    zero.ok_or(number)?;
    let position = read.vector(f64::MAX).ok_or(number)?;
    let rotation = read.rotation().ok_or(Refusal(Status::Place, 0))?;
    // The engine cuts what is too fast. A ship that was read a moment ago always passes.
    let velocity = read.vector(2.0 * MAX_SPEED).ok_or(number)?;
    let spin = read.vector(MAX_SPIN).ok_or(number)?;
    with(handle, |ships| {
        if ships.world.bodies().count() >= MAX_SHIPS {
            return refuse(Status::TooMany);
        }
        if ships.gone.contains(&id) {
            return refuse(Status::IdTaken);
        }
        let mut body = Box::new(Body::new(hull, position, rotation));
        (body.vel, body.spin) = (velocity, spin);
        ships.world.insert(id, body).map_err(|why| match why {
            Unwelcome::IdTaken => Refusal(Status::IdTaken, 0),
            Unwelcome::NotFinite => Refusal(Status::Place, 0),
            Unwelcome::Spent => Refusal(Status::Fault, 0),
        })?;
        Ok(())
    })
}

enum Order {
    Helm(Helm, f64),
    Push(DVec3, DVec3),
    Drive(Ask),
}

/// A number from -1 to 1.
fn lever(read: &mut Reader) -> Option<f64> {
    Some(read.f64()).filter(|v| (-1.0..=1.0).contains(v))
}

fn ask(read: &mut Reader) -> Option<Ask> {
    let mut next = || lever(read);
    let (engines, wheel) = ([next()?, next()?], next()?);
    let lift = Some(next()?).filter(|&v| v != AMIDSHIPS);
    if lift.is_some_and(|v| v < 0.0) {
        return None;
    }
    let levers = Levers {
        engines,
        wheel,
        lift,
        trim: [next()?, next()?],
    };
    let wish = Wish {
        ahead: next()?,
        side: next()?,
        climb: next()?,
        turn: next()?,
    };
    let generation = read.f64();
    let people = read.f64();
    let way = DVec3::new(lever(read)?, 0.0, lever(read)?);
    let most = read.share(MAX_SPEED)?;
    read.zeros::<8>()?;
    let bound = (way != DVec3::ZERO).then_some((way, most));
    if bound.is_some_and(|b| (b.0.length_squared() - 1.0).abs() > ROUNDED) {
        return None;
    }
    Some(Ask {
        levers,
        wish,
        generation: [0.0, 1.0, 2.0, 3.0].iter().position(|&g| g == generation)? as u8,
        people: match people {
            0.0 => People::Human,
            1.0 => People::Dwarven,
            2.0 => People::Fae,
            _ => return None,
        },
        bound,
    })
}

/// Ship, kind and numbers of a command that has the right length.
fn order(bytes: &[u8], at: u32) -> Result<(u64, Order), Refusal> {
    let mut read = Reader(bytes);
    let (ship, kind) = (read.u64(), read.u32());
    let mut numbers = || {
        read.zeros::<4>()?;
        Some(match kind {
            HELM => {
                let helm = Helm {
                    velocity: read.vector(MAX_SPEED)?,
                    facing: read.rotation()?,
                    max_accel: read.share(MAX_ACCEL)?,
                    max_turn: read.share(MAX_ACCEL)?,
                };
                let lift = read.share(1.0)?;
                read.zeros::<48>()?;
                Order::Helm(helm, lift)
            }
            DRIVE => Order::Drive(ask(&mut read)?),
            _ => {
                let push = Order::Push(read.vector(MAX_REACH)?, read.vector(MAX_IMPULSE)?);
                read.zeros::<80>()?;
                push
            }
        })
    };
    if !(HELM..=DRIVE).contains(&kind) {
        return Err(Refusal(Status::Command, at));
    }
    let order = numbers().ok_or(Refusal(Status::Number, at))?;
    Ok((ship, order))
}

/// Takes apart what the host says about the ground, if all of it makes sense.
fn read_ground(
    bytes: &[u8],
    terrain: &Terrain,
    sections: &mut Vec<([i32; 3], Option<Cells>)>,
    cells: &mut Vec<([i32; 3], Ground)>,
    spare: &mut Vec<Rough>,
) -> Outcome {
    spare.extend(sections.drain(..).filter_map(|(_, cells)| match cells {
        Some(Cells::Soft(bits)) => Some(bits),
        _ => None,
    }));
    cells.clear();
    let mut read = Reader(bytes);
    let (mut rough, mut plain) = (0, 0);
    while !read.0.is_empty() {
        let bad = Refusal(Status::Ground, (rough + plain) as u32);
        if read.0.len() < GROUND_BYTES {
            return refuse(Status::Size);
        }
        let at = [read.u32(), read.u32(), read.u32()].map(|v| v as i32);
        let what = read.u32();
        *if what == ROUGH {
            &mut rough
        } else {
            &mut plain
        } += 1;
        if rough > MAX_ROUGH || plain > MAX_PLAIN {
            return refuse(Status::TooMany);
        }
        let whole = what >= SECTION;
        let section = if whole {
            at
        } else {
            at.map(|v| v.div_euclid(16))
        };
        if !terrain.takes(section) {
            return Err(bad);
        }
        let kind = |k: u32| [Ground::Empty, Ground::Soft, Ground::Hard][k as usize];
        match what {
            EMPTY..=HARD => cells.push((at, kind(what))),
            4..=6 => sections.push((at, Some(Cells::All(kind(what - SECTION))))),
            ROUGH => {
                if read.0.len() < ROUGH_BYTES {
                    return refuse(Status::Size);
                }
                let mut bits = spare.pop().unwrap_or_else(|| Box::new([0; 64]));
                bits.fill_with(|| read.u64());
                sections.push((at, Some(Cells::Soft(bits))));
            }
            FORGET => sections.push((at, None)),
            _ => return Err(bad),
        }
    }
    Ok(())
}

/// A batch as it lies in the buffer, with its cells.
#[derive(Clone, Copy)]
struct Batch<'a> {
    ship: u64,
    kind: u32,
    helm: u32,
    at: [i32; 3],
    sets: &'a [u8],
    loads: &'a [u8],
    ties: &'a [u8],
}

/// All batches of a buffer, by their number. Stops at what does not hold together.
fn batches(bytes: &[u8]) -> impl Iterator<Item = Result<(u32, Batch<'_>), Refusal>> {
    let (mut rest, mut number, mut sets, mut loads, mut ties) = (bytes, 0, 0, 0, 0);
    std::iter::from_fn(move || {
        if rest.is_empty() {
            return None;
        }
        let bytes = std::mem::take(&mut rest);
        let Some((head, body)) = bytes.split_at_checked(BATCH_BYTES) else {
            return Some(refuse(Status::Size));
        };
        let mut read = Reader(head);
        let (ship, kind, count, helm) = (read.u64(), read.u32(), read.u32() as usize, read.u32());
        let at = [read.u32(), read.u32(), read.u32()].map(|v| v as i32);
        let (more, tied) = (read.u32() as usize, read.u32() as usize);
        sets += count.min(MAX_SETS + 1);
        loads += more.min(MAX_LOADS + 1);
        ties += tied.min(MAX_TIES + 1);
        let many = sets > MAX_SETS || loads > MAX_LOADS || ties > MAX_TIES;
        if number as usize == MAX_BATCHES || many {
            return Some(refuse(Status::TooMany));
        }
        let end = [count * SET_BYTES, more * LOAD_BYTES, tied * TIE_BYTES];
        if body.len() < end.iter().sum() {
            return Some(refuse(Status::Size));
        }
        let (sets, body) = body.split_at(end[0]);
        let (loads, body) = body.split_at(end[1]);
        let (ties, after) = body.split_at(end[2]);
        if kind > DAMAGE
            || helm > NO_HELM
            || kind == DAMAGE && (helm != SAME_HELM || more + tied > 0)
        {
            return Some(Err(Refusal(Status::Batch, number)));
        }
        (rest, number) = (after, number + 1);
        let batch = Batch {
            ship,
            kind,
            helm,
            at,
            sets,
            loads,
            ties,
        };
        Some(Ok((number - 1, batch)))
    })
}

impl Ships {
    /// Carries out a batch, or tells why not and in which cell. Then nothing of it has happened.
    fn carry_out(&mut self, batch: &Batch) -> Result<(), (Status, [i32; 3])> {
        if batch.kind == NOTHING {
            return Ok(());
        }
        let found = self.known.binary_search_by_key(&batch.ship, |k| k.0);
        let handle = found.ok().map(|i| self.known[i].1);
        let handle = handle.filter(|&h| self.world.get(h).is_some());
        let handle = handle.ok_or((Status::UnknownShip, [0; 3]))?;
        self.sets.clear();
        for set in batch.sets.as_chunks::<SET_BYTES>().0 {
            let mut read = Reader(set);
            let at = [read.u32(), read.u32(), read.u32()].map(|v| v as i32);
            let material = if batch.kind == DAMAGE { 0 } else { read.u32() };
            let material = u8::try_from(material).map_err(|_| (Status::Material, at))?;
            self.sets.push(Block { at, material });
        }
        if batch.kind == DAMAGE {
            self.cut.clear();
            self.cut.extend(self.sets.iter().map(|b| b.at));
            let broken = self.world.hit(handle, &self.cut);
            self.lost
                .extend(broken.debris.into_iter().map(|b| (batch.ship, b)));
            if broken.gone {
                self.ended.push(batch.ship);
            }
            return Ok(());
        }
        if batch.helm == HELM_AT {
            let last = self.sets.iter().rfind(|b| b.at == batch.at);
            let hull = self.world.get(handle).unwrap().hull();
            if !last.map_or(hull.has_block(batch.at), |b| b.material != 0) {
                return Err((Status::NoHelm, batch.at));
            }
        }
        self.loads.clear();
        self.loads
            .extend(batch.loads.as_chunks::<LOAD_BYTES>().0.iter().map(|load| {
                let mut read = Reader(load);
                Load {
                    key: read.u64(),
                    kg: read.f64(),
                    at: DVec3::new(read.f64(), read.f64(), read.f64()),
                    own: std::array::from_fn(|_| read.f64()),
                    on: [read.u32(), read.u32(), read.u32()].map(|v| v as i32),
                }
            }));
        read_ties(batch.ties, self.sets.len(), &mut self.ties)
            .map_err(|_| (Status::Tie, [0; 3]))?;
        // Making ties takes memory, like all that is new.
        let ties = if self.ties.is_empty() {
            Vec::new()
        } else {
            self.cut.clear();
            self.cut.extend(self.sets.iter().map(|b| b.at));
            ties_of(&self.ties, &self.cut)
        };
        if !self.sets.is_empty() || !self.loads.is_empty() || !ties.is_empty() {
            let done = self
                .world
                .change(handle, &self.sets, &self.loads, &ties)
                .unwrap();
            done.map_err(|bad| {
                let status = match bad[0].1 {
                    Unfit::Empty => Status::NoBlocks,
                    Unfit::BadMaterial(_) => Status::Material,
                    Unfit::BadLoad => Status::Load,
                    Unfit::BadTie => Status::Tie,
                    _ => Status::Outside,
                };
                (status, bad[0].0)
            })?;
        }
        if batch.helm != SAME_HELM {
            let helm = (batch.helm == HELM_AT).then_some(batch.at);
            self.world.get_mut(handle).unwrap().helm = helm;
        }
        Ok(())
    }

    /// Notes what the step broke, by id: the ships may be gone when somebody reads it.
    fn note_wreckage(&mut self) {
        let (world, wreckage) = (&self.world, &self.world.wreckage);
        let id = |h: SlotHandle| {
            let gone = || wreckage.gone.iter().find(|g| g.0 == h).map(|g| g.1);
            world.get(h).map(Body::id).or_else(gone).unwrap()
        };
        let crushed = wreckage.blocks.iter();
        self.crushed
            .extend(crushed.map(|&(h, block)| (id(h), block)));
        for part in wreckage.debris.chunk_by(|a, b| a.0 == b.0) {
            let ship = id(part[0].0);
            self.lost.extend(part.iter().map(|&(_, b)| (ship, b)));
        }
        let fallen = wreckage.fallen.iter();
        self.fallen.extend(fallen.map(|(h, key, _)| (id(*h), *key)));
        self.ended.extend(wreckage.gone.iter().map(|g| g.1));
        self.gone.extend(&self.ended);
    }
}

/// Takes what is new about the ground, first the sections and then the cells, then changes ships, carries out
/// all commands and moves every ship by one tick, or refuses all of it. A batch that asks for what cannot be is
/// refused by itself, and the tick goes on.
pub fn tick(handle: i64, input: &[u8], ground: &[u8], changes: &[u8], out: &mut [u8]) -> Outcome {
    with(handle, |ships| {
        if input.len() < TICK_HEADER {
            return refuse(Status::Size);
        }
        let mut read = Reader(input);
        if read.u32() != SHIP_ABI {
            return refuse(Status::Abi);
        }
        let commands = read.u32() as usize;
        read.zeros::<24>().ok_or(Refusal(Status::Number, 0))?;
        if commands > MAX_COMMANDS {
            return refuse(Status::TooMany);
        }
        if input.len() != TICK_HEADER + commands * COMMAND_BYTES {
            return refuse(Status::Size);
        }
        ships.known.clear();
        let all = ships.world.bodies().map(|(h, b)| (b.id(), h));
        ships.known.extend(all);
        if out.len() < RESULT_BYTES {
            return refuse(Status::Size);
        }
        ships.steered.clear();
        ships.steered.resize(ships.known.len(), false);
        // Everything is looked at before anything happens.
        let orders = || {
            let commands = input[TICK_HEADER..].as_chunks::<COMMAND_BYTES>().0;
            commands.iter().zip(0u32..)
        };
        let place = |known: &[(u64, SlotHandle)], ship: u64, at: u32| {
            let found = known.binary_search_by_key(&ship, |k| k.0);
            found.map_err(|_| Refusal(Status::UnknownShip, at))
        };
        for (bytes, at) in orders() {
            let (ship, order) = order(bytes, at)?;
            let i = place(&ships.known, ship, at)?;
            let helm = !matches!(order, Order::Push(..));
            let nothing = matches!(order, Order::Drive(_)) && !ships.drives.contains_key(&ship);
            if nothing || helm && std::mem::replace(&mut ships.steered[i], true) {
                return Err(Refusal(Status::Command, at));
            }
        }
        let terrain = ships.world.terrain();
        let (sections, cells, spare) = (&mut ships.sections, &mut ships.cells, &mut ships.spare);
        read_ground(ground, terrain, sections, cells, spare)?;
        for batch in batches(changes) {
            batch?;
        }
        // If something panics from here on, no ship is to blame that was named in an older buffer.
        let _ = tell_fault(&Fault { ships: Vec::new() }, out);
        // Both were looked at, so neither can be refused.
        ships.world.send_ground(&ships.sections).unwrap();
        ships.world.edit_terrain(&ships.cells).unwrap();
        ships.refused.clear();
        ships.ended.clear();
        ships.lost.clear();
        ships.lost.shrink_to(KEPT_LOST);
        ships.crushed.clear();
        ships.crushed.shrink_to(KEPT_LOST);
        ships.fallen.clear();
        ships.fallen.shrink_to(KEPT_LOST);
        for (number, batch) in batches(changes).map(Result::unwrap) {
            if let Err((status, at)) = ships.carry_out(&batch) {
                ships.refused.push(Refused {
                    batch: number,
                    status,
                    ship: batch.ship,
                    at,
                });
            }
        }
        let env = ships.world.env;
        for (bytes, at) in orders() {
            let (id, order) = order(bytes, at)?;
            let handle = ships.known[place(&ships.known, id, at)?].1;
            // It may just have been shot to pieces.
            let Some(mut ship) = ships.world.get_mut(handle) else {
                continue;
            };
            match order {
                Order::Helm(helm, lift) => {
                    if let Some(flown) = ships.drives.get_mut(&id) {
                        flown.drive.stand_by(&ship, &env);
                    }
                    helm.steer(ship, &env, lift);
                }
                Order::Push(point, impulse) => ship.push(point, impulse),
                Order::Drive(ask) => {
                    let flown = ships.drives.get_mut(&id).unwrap();
                    flown.drive.steer(&mut ship, &env, Some(&ask));
                }
            }
        }
        // Those of which nothing was said go on by themselves.
        for (&(id, handle), steered) in ships.known.iter().zip(&ships.steered) {
            if !steered
                && let Some(flown) = ships.drives.get_mut(&id)
                && let Some(mut ship) = ships.world.get_mut(handle)
            {
                flown.drive.steer(&mut ship, &env, None);
            }
        }
        assert!(!ships.fail_next, "a panic on purpose, see fail_next_tick");
        let start = Instant::now();
        if let Err(fault) = ships.world.step() {
            return tell_fault(&fault, out);
        }
        let micros = start.elapsed().as_micros().min(u128::from(u32::MAX)) as u32;
        let sound = |b: &Body| b.is_finite() && b.mass().is_finite() && b.centre().is_finite();
        let broken = ships.world.bodies().filter(|(_, b)| !sound(b));
        let broken: Vec<u64> = broken.map(|(_, b)| b.id()).collect();
        if !broken.is_empty() {
            return tell_fault(&Fault { ships: broken }, out);
        }
        ships.note_wreckage();
        for ship in &ships.ended {
            ships.drives.remove(ship);
        }
        if !ships.drives.is_empty() {
            for (_, body) in ships.world.bodies() {
                if let Some(flown) = ships.drives.get_mut(&body.id()) {
                    flown.drive.look(body);
                }
            }
        }
        let splits = &ships.world.wreckage.splits;
        let parts = splits.iter().map(|s| s.1.len()).sum();
        let mut write = Writer(out);
        write.put(&SHIP_ABI.to_le_bytes());
        write.put(&(ships.world.bodies().count() as u32).to_le_bytes());
        write.put(&ships.world.tick().to_le_bytes());
        write.put(&micros.to_le_bytes());
        for count in [
            ships.refused.len(),
            parts,
            ships.ended.len(),
            ships.crushed.len() + ships.lost.len(),
            ships.fallen.len(),
        ] {
            write.put(&(count as u32).to_le_bytes());
        }
        write.put(&ships.world.ids_left().to_le_bytes());
        write.put(&(ships.world.wreckage.terrain.len() as u32).to_le_bytes());
        write.put(&(ships.drives.len() as u32).to_le_bytes());
        for (_, body) in ships.world.bodies() {
            write.put(&body.id().to_le_bytes());
            write.put(&body.hull().blocks().to_le_bytes());
            write.floats(&[body.mass()]);
            write.floats(&body.host_to_world(DVec3::ZERO).to_array());
            write.floats(&body.rot.to_array());
            for v in [body.centre(), body.vel, body.spin] {
                write.floats(&v.to_array());
            }
            let (waits, inside) = match body.waits() {
                None => (0u32, [0; 3]),
                Some(Waits::Unknown) => (1, [0; 3]),
                Some(Waits::Inside(cell)) => (2, cell),
            };
            write.put(&waits.to_le_bytes());
            inside.iter().for_each(|v| write.put(&v.to_le_bytes()));
        }
        for r in &ships.refused {
            write.put(&r.batch.to_le_bytes());
            write.put(&(r.status as u32).to_le_bytes());
            write.put(&r.ship.to_le_bytes());
            r.at.iter().for_each(|v| write.put(&v.to_le_bytes()));
            write.put(&[0; 4]);
        }
        let id = |h: SlotHandle| ships.world.get(h).unwrap().id();
        for (parent, parts) in splits {
            // It keeps its largest piece, or one with a helm, so it is still there.
            for &part in parts {
                write.put(&id(*parent).to_le_bytes());
                write.put(&id(part).to_le_bytes());
            }
        }
        for ship in &ships.ended {
            write.put(&ship.to_le_bytes());
        }
        for (_, body) in ships.world.bodies() {
            if let Some(flown) = ships.drives.get(&body.id()) {
                tell_drive(body, &flown.drive, &mut write);
            }
        }
        Ok(())
    })
}

/// Writes `flown` and its groups. Whatever is no number there is 0.
fn tell_drive(body: &Body, drive: &Drive, write: &mut Writer) {
    let told = drive.told();
    let by_control = match usize::from(told.generation) {
        0 => 0.0,
        generation => drives().control.kw_per_t[generation - 1] * body.mass(),
    };
    let levers = &told.levers;
    let [port, starboard] = levers.engines;
    let sound = |v: f64| if v.is_finite() { v } else { 0.0 };
    let shown = [
        told.lift,
        told.push,
        told.turn,
        told.reserve,
        told.brake,
        told.brakes_after,
    ];
    let lift = levers.lift.unwrap_or(AMIDSHIPS);
    write.put(&body.id().to_le_bytes());
    write.floats(&shown.map(sound));
    write.floats(&[told.power + by_control, port, starboard, levers.wheel, lift].map(sound));
    write.floats(&levers.trim.map(sound));
    write.put(&u32::from(told.generation).to_le_bytes());
    write.put(&(drive.thrusters.groups() as u32).to_le_bytes());
    let bow = drive.thrusters.bow;
    for (number, at, push, share) in drive.thrusters.pushes(Seen::of(body, bow)) {
        write.put(&(number as u32).to_le_bytes());
        let (at, push) = (bow.to_own(at), bow.to_own(push));
        for v in [share, at.x, at.y, at.z, push.x, push.y, push.z] {
            write.put(&(sound(v) as f32).to_le_bytes());
        }
    }
}

/// The table, and its makes as the engine takes them.
fn drives() -> &'static DrivesConfig {
    static TABLE: OnceLock<DrivesConfig> = OnceLock::new();
    TABLE.get_or_init(|| DrivesConfig::embedded().expect("drives.toml is checked by a test"))
}

fn makes() -> &'static [Make] {
    static MAKES: OnceLock<Vec<Make>> = OnceLock::new();
    MAKES.get_or_init(|| {
        let make = |d: &neutron_sim::drives::DriveSpec| Make {
            aim: match d.aim {
                DriveAim::Thruster => Aim::Nozzle,
                DriveAim::Lift => Aim::Lift,
                DriveAim::Rudder => Aim::Vane,
                DriveAim::Fin => Aim::Fin,
            },
            strongest: d.newtons,
            back: d.back,
            swing: d.swing_deg.to_radians().tan(),
            swing_time: d.swing_seconds,
            spool: d.seconds,
            top: d.top_speed,
            cruise: d.cruise,
            cost: d.cost,
            draws: d.kw_per_kn,
        };
        drives().drive.iter().map(make).collect()
    })
}

/// Says which cells of a ship are thrusters, instead of all that was said before; none takes the helm of thrusters away.
/// `out` gets the number of the group for each, as the ticks name it, or 0xffffffff if there is no block in its cell. Such
/// a one is left out.
pub fn fit(handle: i64, input: &[u8], out: &mut [u8]) -> Outcome {
    with(handle, |ships| {
        if input.len() < FIT_HEADER {
            return refuse(Status::Size);
        }
        let mut read = Reader(input);
        if read.u32() != SHIP_ABI {
            return refuse(Status::Abi);
        }
        let (count, id, bow) = (read.u32() as usize, read.u64(), read.u32());
        read.zeros::<4>().ok_or(Refusal(Status::Number, 0))?;
        if count > MAX_THRUSTERS {
            return refuse(Status::TooMany);
        }
        if input.len() != FIT_HEADER + count * THRUSTER_BYTES || out.len() < 4 * count {
            return refuse(Status::Size);
        }
        if bow > 3 {
            return refuse(Status::Number);
        }
        let ship = ships.world.bodies().find(|(_, b)| b.id() == id);
        let hull = ship.ok_or(Refusal(Status::UnknownShip, 0))?.1.hull();
        let (mut all, mut cells) = (Vec::with_capacity(count), HashSet::with_capacity(count));
        let mut stands = Vec::with_capacity(count);
        for i in 0..count {
            let bad = Refusal(Status::Thruster, i as u32);
            let at = [read.u32(), read.u32(), read.u32()].map(|v| v as i32);
            let make = read.u32();
            let make = drives()
                .drive
                .iter()
                .position(|d| d.id == make)
                .ok_or(bad)?;
            let way = [read.u32(), read.u32(), read.u32()].map(|v| f64::from(v as i32));
            let way = DVec3::from_array(way);
            read.zeros::<4>().ok_or(bad)?;
            let power = read.share(1.0).ok_or(bad)?;
            if way.length_squared() != 1.0 || !cells.insert(at) {
                return Err(bad);
            }
            stands.push(hull.has_block(at));
            if stands[i] {
                all.push(Thruster {
                    at,
                    way,
                    make,
                    power,
                });
            }
        }
        let others = ships.drives.iter().filter(|d| *d.0 != id);
        let others: usize = others.map(|d| d.1.drive.thrusters.most_groups()).sum();
        let thrusters = Thrusters::turned(makes(), &all, Quarter(bow as u8));
        let thrusters = thrusters.map_err(|bad| Refusal(Status::Thruster, bad as u32))?;
        if others + thrusters.most_groups() > MAX_GROUPS {
            return refuse(Status::TooMany);
        }
        let mut write = Writer(out);
        let mut group = thrusters.group_of();
        for &stands in &stands {
            let group = if stands {
                group.next().unwrap() as u32
            } else {
                u32::MAX
            };
            write.put(&group.to_le_bytes());
        }
        drop(group);
        if count == 0 {
            ships.drives.remove(&id);
        } else if let Some(flown) = ships.drives.get_mut(&id) {
            flown.drive.refit(thrusters);
            flown.stands = stands;
        } else {
            let drive = Drive::new(thrusters);
            ships.drives.insert(id, Flown { drive, stands });
        }
        Ok(())
    })
}

/// Gives the thrusters of a ship their power, a share from 0 to 1 for each that was named, also for those left out.
pub fn power(handle: i64, id: u64, input: &[u8]) -> Outcome {
    with(handle, |ships| {
        let flown = ships
            .drives
            .get_mut(&id)
            .ok_or(Refusal(Status::UnknownShip, 0))?;
        let (shares, rest) = input.as_chunks::<8>();
        if !rest.is_empty() || shares.len() != flown.stands.len() {
            return refuse(Status::Size);
        }
        let share = |bytes: &[u8; 8]| f64::from_le_bytes(*bytes);
        let bad = shares.iter().position(|b| !(0.0..=1.0).contains(&share(b)));
        if let Some(bad) = bad {
            return Err(Refusal(Status::Number, bad as u32));
        }
        let standing = shares.iter().zip(&flown.stands).filter(|s| *s.1);
        flown
            .drive
            .set_power(standing.map(|s| share(s.0)).enumerate());
        Ok(())
    })
}

/// Gives the engine ids for parts, from the first up to `until`, that one excluded.
pub fn grant(handle: i64, from: u64, until: u64) -> Outcome {
    with(handle, |ships| {
        let sound = until <= i64::MAX as u64 && from < until;
        let used = ships.gone.iter().any(|id| (from..until).contains(id));
        if !sound || used || !ships.world.grant(from..until) {
            return refuse(Status::Ids);
        }
        Ok(())
    })
}

/// Tells which cells of a ship hold a block now, by sections of its own coordinates. If there is too little
/// room, the detail says how many sections there are.
pub fn cells(handle: i64, id: u64, out: &mut [u8]) -> Outcome {
    with(handle, |ships| {
        let ship = ships.world.bodies().find(|(_, b)| b.id() == id);
        let hull = ship.ok_or(Refusal(Status::UnknownShip, 0))?.1.hull();
        let [lo, hi] = hull.bounds().map(|c| hull.to_host(c));
        let first = lo.map(|v| v.div_euclid(SIDE));
        let last = hi.map(|v| (v - 1).div_euclid(SIDE));
        let mut count = 0;
        let mut write = Writer(out.get_mut(CELLS_HEADER..).unwrap_or_default());
        for z in first[2]..=last[2] {
            for y in first[1]..=last[1] {
                for x in first[0]..=last[0] {
                    let bits = hull.section([x, y, z]);
                    if bits == [0; 64] {
                        continue;
                    }
                    count += 1;
                    if write.0.len() < SECTION_BYTES {
                        write.0 = &mut [];
                        continue;
                    }
                    [x, y, z, 0]
                        .iter()
                        .for_each(|v| write.put(&v.to_le_bytes()));
                    bits.iter().for_each(|v| write.put(&v.to_le_bytes()));
                }
            }
        }
        if out.len() < CELLS_HEADER + count as usize * SECTION_BYTES {
            return Err(Refusal(Status::Size, count));
        }
        let mut write = Writer(out);
        write.put(&SHIP_ABI.to_le_bytes());
        write.put(&count.to_le_bytes());
        Ok(())
    })
}

/// Names the ties that fell in the newest tick, as many as it said.
pub fn fallen(handle: i64, out: &mut [u8]) -> Outcome {
    with(handle, |ships| {
        if out.len() < ships.fallen.len() * FALLEN_BYTES {
            return refuse(Status::Size);
        }
        let mut write = Writer(out);
        for (ship, key) in &ships.fallen {
            write.put(&ship.to_le_bytes());
            write.put(&key.to_le_bytes());
        }
        Ok(())
    })
}

/// Names the blocks that ships lost in the newest tick, as many as it said: first what contact crushed, then
/// fragments and what was left of ships that ended.
pub fn lost(handle: i64, out: &mut [u8]) -> Outcome {
    with(handle, |ships| {
        if out.len() < (ships.crushed.len() + ships.lost.len()) * LOST_BYTES {
            return refuse(Status::Size);
        }
        let mut write = Writer(out);
        let mut put = |ship: u64, block: &Block, crushed: u32| {
            write.put(&ship.to_le_bytes());
            block.at.iter().for_each(|v| write.put(&v.to_le_bytes()));
            write.put(&u32::from(block.material).to_le_bytes());
            write.put(&crushed.to_le_bytes());
            write.put(&[0; 4]);
        };
        for (lost, crushed) in [(&ships.crushed, 1), (&ships.lost, 0)] {
            lost.iter()
                .for_each(|(ship, block)| put(*ship, block, crushed));
        }
        Ok(())
    })
}

/// Names the cells of the ground that ships crushed in the newest tick, as many as it said.
pub fn dug(handle: i64, out: &mut [u8]) -> Outcome {
    with(handle, |ships| {
        let cells = &ships.world.wreckage.terrain;
        if out.len() < cells.len() * DUG_BYTES {
            return refuse(Status::Size);
        }
        let mut write = Writer(out);
        let all = cells.iter().flatten();
        all.for_each(|v| write.put(&v.to_le_bytes()));
        Ok(())
    })
}

/// Names the ships of a fault, as many as there is room for.
fn tell_fault(fault: &Fault, out: &mut [u8]) -> Outcome {
    let room = (out.len() - 8) / 8;
    let ships = &fault.ships[..fault.ships.len().min(room)];
    let mut write = Writer(out);
    write.put(&SHIP_ABI.to_le_bytes());
    write.put(&(ships.len() as u32).to_le_bytes());
    ships.iter().for_each(|id| write.put(&id.to_le_bytes()));
    refuse(Status::Fault)
}

pub fn remove(handle: i64, id: u64) -> Outcome {
    with(handle, |ships| {
        let ship = ships.world.bodies().find(|(_, b)| b.id() == id);
        let ship = ship.ok_or(Refusal(Status::UnknownShip, 0))?.0;
        ships.world.remove(ship);
        ships.drives.remove(&id);
        Ok(())
    })
}

/// What to store of every ship besides its blocks.
pub fn records(handle: i64, out: &mut [u8]) -> Outcome {
    with(handle, |ships| {
        let count = ships.world.bodies().count();
        if out.len() < RECORDS_HEADER + count * STORED_BYTES {
            return refuse(Status::Size);
        }
        let mut write = Writer(out);
        write.put(&SHIP_ABI.to_le_bytes());
        write.put(&(count as u32).to_le_bytes());
        write.put(&ships.world.tick().to_le_bytes());
        for (_, body) in ships.world.bodies() {
            write.put(&body.id().to_le_bytes());
            // Blocks only change within a tick, which ends with a step.
            let record = body.record(ships.world.tick()).unwrap();
            write.put(&record.to_bytes());
        }
        Ok(())
    })
}

/// Makes the next tick panic inside the engine call, so that a host can test what it does then.
pub fn fail_next_tick(handle: i64) -> Outcome {
    with(handle, |ships| {
        ships.fail_next = true;
        Ok(())
    })
}

// ---- The entries for Java. Each is one of the functions above.

/// Catches what is left to catch: panics outside of a world's own call.
fn guarded(call: impl FnOnce() -> Outcome) -> jlong {
    let outcome = catch_unwind(AssertUnwindSafe(call));
    told(outcome.unwrap_or_else(|_| refuse(Status::Fault)))
}

/// Address and length of the first `len` bytes of a direct buffer.
fn direct(env: &JNIEnv, buffer: &JByteBuffer, len: jint) -> Result<(*mut u8, usize), Refusal> {
    let size = Refusal(Status::Size, 0);
    let len = usize::try_from(len).map_err(|_| size)?;
    let start = env.get_direct_buffer_address(buffer).map_err(|_| size)?;
    let room = env.get_direct_buffer_capacity(buffer).map_err(|_| size)?;
    if start.is_null() || len > room {
        return Err(size);
    }
    Ok((start, len))
}

/// Refuses a buffer that Java may only read. Asks without taking any memory after the first time.
fn writable(env: &mut JNIEnv, buffer: &JByteBuffer) -> Outcome {
    static READ_ONLY: OnceLock<JMethodID> = OnceLock::new();
    let size = Refusal(Status::Size, 0);
    if buffer.is_null() {
        return Err(size);
    }
    let method = match READ_ONLY.get() {
        Some(method) => *method,
        None => {
            let found = env.get_method_id("java/nio/Buffer", "isReadOnly", "()Z");
            *READ_ONLY.get_or_init(|| found.expect("java.nio.Buffer has isReadOnly"))
        }
    };
    let boolean = ReturnType::Primitive(Primitive::Boolean);
    // SAFETY: the method belongs to java.nio.Buffer, which is never unloaded and which every byte buffer is.
    // It takes nothing and gives a boolean.
    let answer = unsafe { env.call_method_unchecked(buffer, method, boolean, &[]) };
    match answer.and_then(|v| v.z()) {
        Ok(false) => Ok(()),
        _ => Err(size),
    }
}

fn with_buffers(
    env: &mut JNIEnv,
    (input, input_len): (&JByteBuffer, jint),
    (out, out_len): (&JByteBuffer, jint),
    call: impl FnOnce(&[u8], &mut [u8]) -> Outcome,
) -> Outcome {
    let (input, input_len) = direct(env, input, input_len)?;
    writable(env, out)?;
    let (out, out_len) = direct(env, out, out_len)?;
    if !ranges_disjoint(input as usize, input_len, out as usize, out_len) {
        return refuse(Status::Size);
    }
    // SAFETY: both ranges lie in direct buffers that live through the call, they do not overlap, and `out` may
    // be written. The native methods are private to `EngineWorld`, which uses the buffers of a call on its thread only.
    let (input, out) = unsafe {
        (
            std::slice::from_raw_parts(input, input_len),
            std::slice::from_raw_parts_mut(out, out_len),
        )
    };
    call(input, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativeLayout(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    SHIP_ABI as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativeCreate(
    _env: JNIEnv,
    _class: JClass,
    threads: jint,
    low: jint,
    high: jint,
    crushing: jboolean,
) -> jlong {
    catch_unwind(|| create(threads, low, high, crushing != 0)).unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativeClose(
    _env: JNIEnv,
    _class: JClass,
    world: jlong,
) -> jlong {
    guarded(|| close(world))
}

/// The one call that may come from any thread. Its buffers belong to that thread until it is over.
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativeBuild(
    mut env: JNIEnv,
    _class: JClass,
    input: JByteBuffer,
    input_len: jint,
    out: JByteBuffer,
    out_len: jint,
) -> jlong {
    guarded(|| with_buffers(&mut env, (&input, input_len), (&out, out_len), build))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativeDiscard(
    _env: JNIEnv,
    _class: JClass,
    hull: jlong,
) -> jlong {
    guarded(|| discard(hull as u64))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativeHullsWaiting(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    catch_unwind(hulls_waiting).unwrap_or(0) as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativeJoin(
    env: JNIEnv,
    _class: JClass,
    world: jlong,
    input: JByteBuffer,
    input_len: jint,
) -> jlong {
    guarded(|| {
        let (input, len) = direct(&env, &input, input_len)?;
        // SAFETY: the range lies in a direct buffer that lives through the call, and that `EngineWorld` uses on this
        // thread only.
        join(world, unsafe { std::slice::from_raw_parts(input, len) })
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativeFit(
    mut env: JNIEnv,
    _class: JClass,
    world: jlong,
    input: JByteBuffer,
    input_len: jint,
    out: JByteBuffer,
    out_len: jint,
) -> jlong {
    let call = |input: &[u8], out: &mut [u8]| fit(world, input, out);
    guarded(|| with_buffers(&mut env, (&input, input_len), (&out, out_len), call))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativePower(
    env: JNIEnv,
    _class: JClass,
    world: jlong,
    ship: jlong,
    input: JByteBuffer,
    input_len: jint,
) -> jlong {
    guarded(|| {
        let (input, len) = direct(&env, &input, input_len)?;
        // SAFETY: as for a ship that joins.
        let input = unsafe { std::slice::from_raw_parts(input, len) };
        power(world, ship as u64, input)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativeTick(
    mut env: JNIEnv,
    _class: JClass,
    world: jlong,
    input: JByteBuffer,
    input_len: jint,
    ground: JByteBuffer,
    ground_len: jint,
    changes: JByteBuffer,
    changes_len: jint,
    out: JByteBuffer,
    out_len: jint,
) -> jlong {
    guarded(|| {
        let ground = direct(&env, &ground, ground_len)?;
        let changes = direct(&env, &changes, changes_len)?;
        with_buffers(
            &mut env,
            (&input, input_len),
            (&out, out_len),
            |input, out| {
                let (start, len) = (out.as_ptr() as usize, out.len());
                let apart = |(at, n): (*mut u8, usize)| ranges_disjoint(at as usize, n, start, len);
                if !apart(ground) || !apart(changes) {
                    return refuse(Status::Size);
                }
                // SAFETY: as for the other two buffers; those that are only read may be the same memory.
                let read = |(at, n): (*mut u8, usize)| unsafe { std::slice::from_raw_parts(at, n) };
                tick(world, input, read(ground), read(changes), out)
            },
        )
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativeRemove(
    _env: JNIEnv,
    _class: JClass,
    world: jlong,
    ship: jlong,
) -> jlong {
    guarded(|| remove(world, ship as u64))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativeGrant(
    _env: JNIEnv,
    _class: JClass,
    world: jlong,
    from: jlong,
    until: jlong,
) -> jlong {
    guarded(|| grant(world, from as u64, until as u64))
}

/// Runs a call that only writes.
fn with_out(
    env: &mut JNIEnv,
    out: &JByteBuffer,
    out_len: jint,
    call: impl FnOnce(&mut [u8]) -> Outcome,
) -> Outcome {
    writable(env, out)?;
    let (out, out_len) = direct(env, out, out_len)?;
    // SAFETY: the range lies in a direct buffer that lives through the call and that Java uses on this
    // thread only.
    call(unsafe { std::slice::from_raw_parts_mut(out, out_len) })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativeCells(
    mut env: JNIEnv,
    _class: JClass,
    world: jlong,
    ship: jlong,
    out: JByteBuffer,
    out_len: jint,
) -> jlong {
    let call = |out: &mut [u8]| cells(world, ship as u64, out);
    guarded(|| with_out(&mut env, &out, out_len, call))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativeFallen(
    mut env: JNIEnv,
    _class: JClass,
    world: jlong,
    out: JByteBuffer,
    out_len: jint,
) -> jlong {
    guarded(|| with_out(&mut env, &out, out_len, |out| fallen(world, out)))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativeDug(
    mut env: JNIEnv,
    _class: JClass,
    world: jlong,
    out: JByteBuffer,
    out_len: jint,
) -> jlong {
    guarded(|| with_out(&mut env, &out, out_len, |out| dug(world, out)))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativeLost(
    mut env: JNIEnv,
    _class: JClass,
    world: jlong,
    out: JByteBuffer,
    out_len: jint,
) -> jlong {
    guarded(|| with_out(&mut env, &out, out_len, |out| lost(world, out)))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativeRecords(
    mut env: JNIEnv,
    _class: JClass,
    world: jlong,
    out: JByteBuffer,
    out_len: jint,
) -> jlong {
    guarded(|| with_out(&mut env, &out, out_len, |out| records(world, out)))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_projectneutron_neutron_ship_EngineWorld_nativeFailNextTick(
    _env: JNIEnv,
    _class: JClass,
    world: jlong,
) -> jlong {
    guarded(|| fail_next_tick(world))
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The engine has no fault on demand, so what is told about one is tested by itself.
    #[test]
    fn a_fault_names_its_ships_as_far_as_there_is_room() {
        let fault = Fault {
            ships: vec![3, 9, 27, 81],
        };
        let mut out = [0xff; TICK_HEADER];
        assert_eq!(tell_fault(&fault, &mut out), refuse(Status::Fault));
        let mut read = Reader(&out);
        assert_eq!((read.u32(), read.u32()), (SHIP_ABI, 3));
        assert_eq!([read.u64(), read.u64(), read.u64()], [3, 9, 27]);
    }
}
