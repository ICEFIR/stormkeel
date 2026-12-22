//! What a host stores to bring a ship back: everything but its blocks, engines and loads, which the host
//! has itself.

use glam::{DQuat, DVec3};

use crate::body::Body;
use crate::hull::Hull;

/// Version of the stored form. Older ones are refused, not guessed at.
pub const VERSION: u32 = 1;

/// Length of the stored form in bytes.
pub const RECORD_BYTES: usize = 4 + 8 * 17;

/// A ship between two ticks. Forces and the memory of contacts are not in it: a ship that rests settles
/// anew when it comes back, by less than a hundredth of a block.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Record {
    pub id: u64,
    /// Parts that have come off so far. Their ids follow from this, so losing it could name two ships
    /// alike.
    pub parts: u64,
    /// World position of the host origin of the ship, and its velocity.
    pub origin: DVec3,
    pub vel: DVec3,
    pub rot: DQuat,
    pub spin: DVec3,
    /// [`Hull::fingerprint`] of the blocks this belongs to.
    pub fingerprint: u64,
    /// The tick of its world.
    pub tick: u64,
}

/// Why a stored record cannot be used.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Stale {
    /// It is not [`RECORD_BYTES`] long.
    Length(usize),
    /// It was written by another version.
    Version(u32),
    /// The blocks are not those that it was made with.
    Blocks,
}

impl Record {
    /// The body that the record describes, with the blocks it was made with. Its id is for
    /// [`crate::world::World::insert`].
    pub fn restore(&self, hull: Hull) -> Result<Box<Body>, Stale> {
        if hull.fingerprint() != self.fingerprint {
            return Err(Stale::Blocks);
        }
        Ok(self.restore_anyway(hull))
    }

    /// The same with whatever blocks the ship has now.
    pub fn restore_anyway(&self, hull: Hull) -> Box<Body> {
        let mut body = Body::new(hull, self.origin, self.rot);
        body.vel = self.vel + self.spin.cross(body.pos - self.origin);
        body.spin = self.spin;
        body.parts = self.parts;
        Box::new(body)
    }

    /// Little-endian, in the order of the fields after the version.
    pub fn to_bytes(&self) -> [u8; RECORD_BYTES] {
        let mut out = [0; RECORD_BYTES];
        out[..4].copy_from_slice(&VERSION.to_le_bytes());
        let (o, v, r, s) = (self.origin, self.vel, self.rot, self.spin);
        let floats = [
            o.x, o.y, o.z, v.x, v.y, v.z, r.x, r.y, r.z, r.w, s.x, s.y, s.z,
        ];
        let words = [self.id, self.parts]
            .into_iter()
            .chain(floats.map(f64::to_bits))
            .chain([self.fingerprint, self.tick]);
        for (to, word) in out[4..].as_chunks_mut::<8>().0.iter_mut().zip(words) {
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
        let (words, _) = rest.as_chunks::<8>();
        let word = |i: usize| u64::from_le_bytes(words[i]);
        let float = |i: usize| f64::from_bits(word(i));
        let vector = |i: usize| DVec3::new(float(i), float(i + 1), float(i + 2));
        Ok(Self {
            id: word(0),
            parts: word(1),
            origin: vector(2),
            vel: vector(5),
            rot: DQuat::from_xyzw(float(8), float(9), float(10), float(11)),
            spin: vector(12),
            fingerprint: word(15),
            tick: word(16),
        })
    }
}
