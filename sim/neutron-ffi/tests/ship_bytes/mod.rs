//! A ship to bring in as one row of bytes: first what `join` reads, then what `build` reads.

use neutron_ffi::ships::*;

/// Where the materials begin.
pub const SHIP_HEADER: usize = JOIN_BYTES + HULL_HEADER;
/// Number of blocks and fingerprint.
pub const INSERTED_BYTES: usize = 16;

/// Builds the hull and lets it join, both on this thread. The handle of the hull is filled in here.
pub fn insert(world: i64, bytes: &[u8], out: &mut [u8]) -> Result<(), Refusal> {
    let Some((head, hull)) = bytes.split_at_checked(JOIN_BYTES) else {
        return join(world, bytes);
    };
    let mut built = [0; BUILT_BYTES];
    build(hull, &mut built)?;
    let mut head = head.to_vec();
    head[16..24].copy_from_slice(&built[..8]);
    out[..INSERTED_BYTES].copy_from_slice(&built[8..]);
    join(world, &head)
}
