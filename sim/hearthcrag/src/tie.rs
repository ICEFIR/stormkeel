//! Plates and the like: blocks that hang on one block of the hull and hold nothing together themselves. They
//! weigh, collide and break like others. When the block they hang on goes, all of them go; when it goes with
//! a part, they do too.

use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::hash::BuildHasherDefault;

use crate::digest::{Digest, Digested};
use crate::grid::BitGrid;
use crate::ground::Quick;

/// Blocks that shall hang on another one, in host coordinates.
#[derive(Clone, Copy, Debug)]
pub struct Tie<'a> {
    /// The host's name for it, one of its own on each ship. One that is there already is replaced.
    pub key: u64,
    /// The block they hang on. It must not hang on another itself. The tie lives until that block goes. With
    /// none it ends now, whatever `cells` says, and its blocks are part of the hull.
    pub to: Option<[i32; 3]>,
    /// Each belongs to the tie that named it last. A tie may have none, or lose all of them.
    pub cells: &'a [[i32; 3]],
}

/// A tie as the hull knows it. Cells go by their number in the grid.
#[derive(Clone)]
pub(crate) struct Held {
    pub to: u32,
    /// Those that are still its own are in [`Ties::of`].
    cells: Vec<u32>,
    left: u32,
}

/// All ties of a hull that has any.
#[derive(Clone)]
pub(crate) struct Ties {
    /// The blocks that hold the ship together: all that hang on none.
    pub frame: BitGrid,
    pub list: BTreeMap<u64, Held>,
    /// The tie of each block that hangs on one.
    of: HashMap<u64, u64, BuildHasherDefault<Quick>>,
    /// The blocks that carry some, with the keys of those.
    carriers: BTreeSet<(u32, u64)>,
    /// Ties whose carrier was lost since the last step. It may be back.
    shaken: BTreeSet<u64>,
}

impl Digested for Ties {
    fn digest(&self, d: &mut Digest) {
        self.list.len().digest(d);
        for (key, held) in &self.list {
            (*key, held.to).digest(d);
            let mut cells: Vec<u32> = self.cells(*key, held).collect();
            cells.sort_unstable();
            cells.digest(d);
        }
        self.shaken.len().digest(d);
        self.shaken.iter().for_each(|k| k.digest(d));
    }
}

impl Ties {
    pub fn new(solid: &BitGrid) -> Self {
        Self {
            frame: solid.clone(),
            list: BTreeMap::new(),
            of: HashMap::default(),
            carriers: BTreeSet::new(),
            shaken: BTreeSet::new(),
        }
    }

    pub fn is_tied(&self, cell: u32) -> bool {
        self.key(cell).is_some()
    }

    /// The tie that the block in a cell hangs on.
    pub fn key(&self, cell: u32) -> Option<u64> {
        self.of.get(&u64::from(cell)).copied()
    }

    pub fn carries(&self, cell: u32) -> bool {
        self.carriers
            .range((cell, 0)..=(cell, u64::MAX))
            .next()
            .is_some()
    }

    /// The blocks that hang on a tie. Others that did may hang elsewhere now.
    pub fn cells<'a>(&'a self, key: u64, held: &'a Held) -> impl Iterator<Item = u32> + 'a {
        let all = held.left as usize == held.cells.len();
        let own = move |c: &u32| all || self.of.get(&u64::from(*c)) == Some(&key);
        held.cells.iter().copied().filter(own)
    }

    /// Notes a tie. Its cells are taken from the ties they belonged to.
    pub fn put(&mut self, key: u64, to: u32, mut cells: Vec<u32>) {
        // The same cell may be named twice.
        cells.sort_unstable();
        cells.dedup();
        for &c in &cells {
            self.release(c);
            self.of.insert(u64::from(c), key);
        }
        let left = cells.len() as u32;
        self.carriers.insert((to, key));
        self.list.insert(key, Held { to, cells, left });
    }

    /// Takes a tie out and gives the cells that hung on it.
    pub fn take(&mut self, key: u64) -> Option<(u32, Vec<u32>)> {
        let held = self.list.remove(&key)?;
        self.carriers.remove(&(held.to, key));
        self.shaken.remove(&key);
        let cells: Vec<u32> = self.cells(key, &held).collect();
        cells
            .iter()
            .for_each(|&c| _ = self.of.remove(&u64::from(c)));
        Some((held.to, cells))
    }

    /// The block in a cell hangs on nothing any more. Tells whether it did. The tie stays, also without blocks.
    pub fn release(&mut self, cell: u32) -> bool {
        let Some(key) = self.of.remove(&u64::from(cell)) else {
            return false;
        };
        let held = self.list.get_mut(&key).expect("it hangs on that");
        held.left -= 1;
        if held.left == 0 {
            held.cells = Vec::new();
        }
        true
    }

    /// A block of the frame is gone, and with it perhaps what others hang on.
    pub fn lose(&mut self, cell: u32) {
        let keys = self.carriers.range((cell, 0)..=(cell, u64::MAX));
        self.shaken.extend(keys.map(|k| k.1));
    }

    /// Ties that have lost their carrier, by key.
    pub fn take_shaken(&mut self) -> BTreeSet<u64> {
        std::mem::take(&mut self.shaken)
    }

    pub fn is_shaken(&self) -> bool {
        !self.shaken.is_empty()
    }
}
