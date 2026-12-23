//! What a host stores to bring a ship back: everything but its blocks, engines and loads, which the host
//! has itself.

use glam::{DQuat, DVec3};

use crate::body::{Body, Load, State};
use crate::digest::{Digest, Digested};
use crate::hull::{Doubt, Hull};

/// Version of the stored form. Older ones are refused, not guessed at.
pub const VERSION: u32 = 7;

/// Length of the stored form in bytes.
pub const RECORD_BYTES: usize = 4 + 6 * 4 + 21 * 8 + 3 * 4;

/// A ship between two ticks. Forces and the memory of contacts are not in it: a ship that rests settles
/// anew when it comes back, by less than a hundredth of a block.
///
/// Whatever a world holds after a step can be stored and brought back, bit for bit: the blocks from
/// [`Hull::block_list`], built with [`Hull::build_in`] in `room`, and the loads from [`Body::loads`].
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Record {
    pub id: u64,
    /// The box the ship can be built in, see [`Hull::room`].
    pub room: [[i32; 3]; 2],
    /// Centre of mass in host coordinates, where that is in the world, and its velocity.
    pub centre: DVec3,
    pub pos: DVec3,
    pub vel: DVec3,
    pub rot: DQuat,
    pub spin: DVec3,
    /// How many blocks this belongs to and their [`Hull::fingerprint`], and [`Record::mark`] of the loads.
    pub blocks: u64,
    pub fingerprint: u64,
    pub loads: u64,
    /// The tick of its world.
    pub tick: u64,
    /// Whether it has ever moved, see [`crate::ground::Waits::Inside`].
    pub entered: bool,
    /// Whether it may have loose parts, and for how many ticks it has waited to be rid of them. The ship that has
    /// waited longest is next.
    pub doubt: Doubt,
    pub waited: Option<u32>,
    /// Whether damage is why, so that the ship ends if too little is left when they have gone.
    pub hurt: bool,
}

/// Blocks of the ship have changed and no step has come since, so there is no record of it now. After the step
/// there is.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Unsettled;

/// Why a stored record cannot be used.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Stale {
    /// It is not [`RECORD_BYTES`] long.
    Length(usize),
    /// It was written by another version.
    Version(u32),
    /// The blocks are not those that it was made with.
    Blocks,
    /// The hull was built in another box.
    Room,
    /// The loads are not those that it was made with.
    Loads,
    /// The load with this key cannot be on this ship, weighs nothing, or is there twice.
    Load(u64),
    /// It places the ship where none can be: beyond the edge of the world, or nowhere.
    Place,
}

impl Record {
    /// The body that the record describes, with the blocks and loads it was made with. Its id is for
    /// [`crate::world::World::insert`].
    pub fn restore(&self, hull: Hull, loads: &[Load]) -> Result<Box<Body>, Stale> {
        if (hull.blocks(), hull.fingerprint()) != (self.blocks, self.fingerprint) {
            return Err(Stale::Blocks);
        }
        if hull.room() != self.room {
            return Err(Stale::Room);
        }
        let mut body = self.restore_anyway(hull, loads)?;
        // The blocks tell whether it is in pieces, but not whether anybody knew.
        body.hull.set_doubt(self.doubt);
        if Self::mark(&body.loads) != self.loads {
            return Err(Stale::Loads);
        }
        Ok(body)
    }

    /// A number that names a ship's loads.
    pub(crate) fn mark(loads: &[Load]) -> u64 {
        let mut d = Digest::default();
        loads.digest(&mut d);
        d.0
    }

    /// The same with whatever blocks the ship has now, and in any box. They are where they would be if
    /// they had been set before.
    pub fn restore_anyway(&self, hull: Hull, loads: &[Load]) -> Result<Box<Body>, Stale> {
        let mut body = Body::new(hull, DVec3::ZERO, self.rot);
        for &load in loads {
            let twice = body.loads.iter().any(|l| l.key == load.key);
            if twice || load.kg <= 0.0 || !body.set_load(load) {
                return Err(Stale::Load(load.key));
            }
        }
        // The attitude may have been rounded; the body has the one that is kept.
        let state = State {
            pos: self.pos,
            rot: body.rot,
            vel: self.vel,
            spin: self.spin,
        };
        body.entered = self.entered;
        body.waited = self.waited;
        body.hurt = self.hurt;
        body.set_state(state.about(body.centre() - self.centre));
        if !body.settle() {
            return Err(Stale::Place);
        }
        Ok(Box::new(body))
    }

    /// Little-endian: the version, `room`, the five whole numbers `id`, `loads`, `blocks`,
    /// `fingerprint` and `tick`, then `centre`, `pos`, `vel`, `spin` and `rot`,
    /// and in four bytes each 1 for `entered` plus 2 for `hurt`, the number of the `doubt`, and one more than `waited` or 0.
    pub fn to_bytes(&self) -> [u8; RECORD_BYTES] {
        let mut out = [0; RECORD_BYTES];
        out[..4].copy_from_slice(&VERSION.to_le_bytes());
        let (rest, last) = out[4..].split_last_chunk_mut::<12>().unwrap();
        let waited = self.waited.map_or(0, |w| w.saturating_add(1));
        let numbers = [
            u32::from(self.entered) | u32::from(self.hurt) << 1,
            self.doubt as u32,
            waited,
        ];
        for (to, v) in last.as_chunks_mut::<4>().0.iter_mut().zip(numbers) {
            *to = v.to_le_bytes();
        }
        let (room, words) = rest.split_at_mut(24);
        for (to, v) in room
            .as_chunks_mut::<4>()
            .0
            .iter_mut()
            .zip(self.room.as_flattened())
        {
            to.copy_from_slice(&v.to_le_bytes());
        }
        let vectors = [self.centre, self.pos, self.vel, self.spin];
        let floats = vectors.into_iter().flat_map(|v| v.to_array());
        let floats = floats.chain(self.rot.to_array()).map(f64::to_bits);
        let all = [
            self.id,
            self.loads,
            self.blocks,
            self.fingerprint,
            self.tick,
        ];
        for (to, word) in words
            .as_chunks_mut::<8>()
            .0
            .iter_mut()
            .zip(all.into_iter().chain(floats))
        {
            to.copy_from_slice(&word.to_le_bytes());
        }
        out
    }

    pub fn from_bytes(bytes: &[u8]) -> Result<Self, Stale> {
        let long = Stale::Length(bytes.len());
        let (version, rest) = bytes.split_first_chunk::<4>().ok_or(long)?;
        let version = u32::from_le_bytes(*version);
        if version != VERSION {
            return Err(Stale::Version(version));
        }
        if bytes.len() != RECORD_BYTES {
            return Err(long);
        }
        let (rest, last) = rest.split_last_chunk::<12>().ok_or(long)?;
        let last = last.as_chunks::<4>().0;
        let last = [0, 1, 2].map(|i| u32::from_le_bytes(last[i]));
        let (room, words) = rest.split_at(24);
        let (room, words) = (room.as_chunks::<4>().0, words.as_chunks::<8>().0);
        let corner = |i: usize| [0, 1, 2].map(|a| i32::from_le_bytes(room[i + a]));
        let word = |i: usize| u64::from_le_bytes(words[i]);
        let float = |i: usize| f64::from_bits(word(i));
        let vector = |i: usize| DVec3::new(float(i), float(i + 1), float(i + 2));
        Ok(Self {
            id: word(0),
            loads: word(1),
            blocks: word(2),
            fingerprint: word(3),
            tick: word(4),
            room: [corner(0), corner(3)],
            centre: vector(5),
            pos: vector(8),
            vel: vector(11),
            spin: vector(14),
            rot: DQuat::from_xyzw(float(17), float(18), float(19), float(20)),
            entered: last[0] & 1 != 0,
            hurt: last[0] & 2 != 0,
            doubt: match last[1] {
                0 => Doubt::None,
                1 => Doubt::Open,
                _ => Doubt::Parted,
            },
            waited: last[2].checked_sub(1),
        })
    }
}
