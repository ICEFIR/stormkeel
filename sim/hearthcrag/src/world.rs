//! The world: ships, terrain, characters and the 20 Hz tick.

use std::cmp::Reverse;
use std::collections::VecDeque;
use std::ops::Range;
use std::panic::{AssertUnwindSafe, catch_unwind};

use glam::{DQuat, DVec3};
use neutron_sim::handles::SlotHandle;
use rayon::prelude::*;

use crate::body::{Body, Env, Load, ShipMut};
use crate::character::{Character, Near};
use crate::contact::{Sample, cell_at, near_bricks, touches};
use crate::digest::{Digest, Digested};
use crate::grid::{BRICK, Shape};
pub use crate::ground::{Bits, Cells, Ground, Terrain, Waits};
use crate::ground::{Changed, KEPT, Piece};
pub use crate::group::GROUND;
use crate::group::{BUDGET, Group, Ledger, NEAR, Pair, PairState};
use crate::hull::{Added, BIG_PART, Block, Damage, Hull, MAX_PARTS, Refused, SECTION};
use crate::solver::FIXED;
pub use crate::tie::Tie;

/// Seconds per tick.
pub const TICK: f64 = 0.05;
/// Fastest any block of any ship may move, m/s: 50 blocks a tick. Faster ships are slowed as a whole.
pub const MAX_SPEED: f64 = 1000.0;
/// Farthest from the origin along each axis that any part of a ship's box can go, in blocks.
pub const FAR: f64 = 1e8;
/// A blow may give a ship this many times the speed of the fastest ship it could touch, plus the speed
/// that covers `SHOVE` blocks in a tick.
const LEVERAGE: f64 = 2.0;
const SHOVE: f64 = 0.75;
/// Ships of fewer blocks than this are scrap, and scrap may spin only so fast that its blocks move at
/// `SCRAP_SPIN` around its middle, m/s. The shortest steps that anyone near needs would follow from it.
const SCRAP: u64 = 512;
const SCRAP_SPIN: f64 = 60.0;
/// Severed parts smaller than this become debris.
pub const MIN_PART: u64 = 64;
/// Cells in the boxes of ships that are searched for loose parts in one tick, but always one ship. A ship of
/// 393 x 82 x 162 with 310,000 blocks takes about 10 ms.
const SPLIT_WORK: u64 = 6 << 20;
/// Room for debris that is kept from tick to tick.
const KEPT_DEBRIS: usize = 1 << 14;
/// A ship crushed down to fewer blocks than this is gone.
const REMNANT: u64 = 8;

/// Most entries of one call of [`World::edit_terrain`], so that no list grows without end. It is far more than
/// a wreck of the ships we build has. A solid one could have more, up to [`crate::hull::MAX_CELLS`]; then it
/// takes several calls.
pub const MAX_CHANGES: usize = 1 << 24;

/// Most sections in one call of [`World::send_ground`].
pub const MAX_SECTIONS: usize = 1 << 16;

/// Cells of the ground that changed: the first and the last of a box, and whether one was empty before.
#[derive(Clone, Copy)]
struct Moved {
    first: [i32; 3],
    last: [i32; 3],
    new: bool,
}

/// How far from a ship the ground may matter within a tick, for one that is never faster than `limit`: it
/// moves, and then looks for what comes within reach of the rest of the tick and a half.
const fn reach(limit: f64) -> f64 {
    limit * TICK * 2.6 + NEAR + 1.0
}

/// The farthest that a copy of the ground has to reach from a ship.
pub(crate) const FARTHEST_LOOK: f64 = reach(MAX_SPEED) + SPARE;

#[derive(Default)]
struct Slot {
    generation: u32,
    body: Option<Box<Body>>,
}

/// How much further than it has to a copy of the ground reaches, in blocks, so that it lasts for a while.
const SPARE: f64 = 16.0;

/// Fastest a ship may become in a tick, by the speed of the fastest one that it could touch.
fn limit(speed: f64) -> f64 {
    (speed * LEVERAGE + SHOVE / TICK).min(MAX_SPEED)
}

/// A cell of the ground that reaches into a ship, if its copy of the ground has one. Lying on it or beside it
/// is no overlap, and neither is a rounding or the little that a ship at rest sinks in.
fn ground_inside(body: &Body, ground: &Piece) -> Option<[i32; 3]> {
    let (map, target) = (body.frame().relative_to(&ground.frame()), &ground.shape);
    // Every block counts, not only those at the surface: something may be shut in.
    let solid = &body.hull.shape.solid;
    let mut balls = Shape::with_surface(solid.clone(), solid.clone());
    balls.count_bricks();
    let (mut bricks, mut found) = (Vec::new(), Vec::new());
    near_bricks(&balls, target, &map, 0.0, None, &mut bricks);
    // First whether the middle of a block is in solid ground. That shows no contact if there is no way out
    // close by.
    let mut deep: Option<[i32; 3]> = None;
    for corner in bricks.iter().map(|&b| balls.brick_at(b).map(|v| v * BRICK)) {
        for i in 0..BRICK * BRICK * BRICK {
            let at = [i % BRICK, i / BRICK % BRICK, i / (BRICK * BRICK)];
            let c = [0, 1, 2].map(|a| corner[a] + at[a]);
            let middle = map.apply(DVec3::from_array(c.map(|v| v as f64 + 0.5)));
            let there = middle.floor().to_array().map(|v| v as i32);
            if solid.get(c) && target.solid.get(there) {
                deep = Some(deep.map_or(there, |d| d.min(there)));
            }
        }
    }
    // Then whether one reaches into some from the side.
    if deep.is_none() {
        let bricks = bricks.into_iter();
        touches(
            &balls,
            target,
            &map,
            bricks,
            Sample::ALL,
            usize::MAX,
            &mut found,
        );
        let into = found.iter().filter(|t| t.gap < -0.1);
        deep = into.map(|t| cell_at(target, t.cell)).min();
    }
    deep.map(|cell| ground.to_world(cell))
}

/// Work done in the last tick, for profiling and tests.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct StepStats {
    pub groups: u32,
    /// Pairs whose boxes were close enough to look at.
    pub pairs: u32,
    /// Substeps of the group that took most.
    pub substeps: u32,
    pub touches: u64,
    pub contacts: u64,
    pub newton_steps: u32,
    /// Fastest speed at which a contact that should hold still closed, m/s.
    pub residual: f64,
    /// Sets of ships whose contacts could not be solved, so that they stuck together instead.
    pub stuck: u32,
    /// Sets of ships whose solution was drawn towards sticking together, because it would have added
    /// energy.
    pub damped: u32,
    /// Sets of ships whose contact would have thrown one of them beyond its speed limit. They were drawn
    /// towards moving on together instead.
    pub yielded: u32,
    /// Searches that looked at a sample of the surface, and sets of ships whose contacts were estimated,
    /// because there was too much to do, see [`crate::group::BUDGET`].
    pub coarse: u32,
    pub rough: u32,
    /// Ships that waited for the ground, see [`Waits`].
    pub waiting: u32,
    /// Work of the busiest group, in units of the budget.
    pub work: u64,
    /// Energy taken from ships for being too fast since the end of the last step.
    pub limited: f64,
    /// Pairs that crushed as many blocks as one tick may. They held still for the rest of it, and the blow
    /// goes on in the next.
    pub capped: u32,
    /// Ships that the host gave a state that is not a number or no rotation. They went on from the end
    /// of the last tick.
    pub bad_states: u32,
    /// Ships that came with loads that are not numbers. The loads were dropped.
    pub bad_loads: u32,
}

/// What contact destroyed in one tick, for the host to show and to mirror.
#[derive(Default)]
pub struct Wreckage {
    /// Crushed blocks in host coordinates of the ship that had them.
    pub blocks: Vec<(SlotHandle, Block)>,
    /// Crushed terrain, by the world cell.
    pub terrain: Vec<[i32; 3]>,
    /// Ships that broke, with the parts that came off.
    pub splits: Vec<(SlotHandle, Vec<SlotHandle>)>,
    /// Fragments too small to live on, also in host coordinates of their ship: every block of this tick,
    /// however many. First what fell off ships that broke, in rising order of id, each by z, then y, then x.
    /// Then what was left of ships that ended, in falling order of id. A ship can be in both.
    pub debris: Vec<(SlotHandle, Block)>,
    /// Ties that lost the block they hung on, or hung on a fragment, by key within each ship, and their blocks.
    /// Those are not in `debris`.
    pub fallen: Vec<(SlotHandle, u64, Vec<Block>)>,
    /// Ships that ended, with their ids. None of their blocks is left.
    pub gone: Vec<(SlotHandle, u64)>,
}

/// A step went wrong inside the engine. That is a bug, never the host's doing. Nothing of the tick was
/// published, and the world is spent: it holds no ships, takes none and will not step again. The host has
/// the last good state, its blocks and the [`crate::record::Record`]s of the tick before, and builds a new
/// world from them.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Fault {
    /// Ids of the ships it happened among, if that is known. If it happens again, leave them out.
    pub ships: Vec<u64>,
}

/// Why a ship cannot enter the world.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Unwelcome {
    /// Another ship has this id, in the world or parked, or it was granted to the engine for parts, see
    /// [`World::grant`], or it is [`GROUND`].
    IdTaken,
    /// The world is spent, see [`Fault`].
    Spent,
    /// Position, attitude or velocity is not a number, the attitude is no rotation, or the ship's box
    /// reaches beyond [`FAR`].
    NotFinite,
}

pub struct World {
    pub env: Env,
    pub(crate) terrain: Terrain,
    pub characters: Vec<Character>,
    /// Work that ships close to each other may take together in a tick, see [`BUDGET`]. Beyond it results
    /// get coarser. It is part of the state: the same input gives the same result only for the same budget.
    pub budget: u64,
    pub stats: StepStats,
    pub wreckage: Wreckage,
    /// Energy taken by contacts since the world began.
    pub ledger: Ledger,
    tick: u64,
    slots: Vec<Slot>,
    free: Vec<u32>,
    /// Ids and slots of all ships, by id. The id decides every order in the world, so neither the slot
    /// nor the moment a ship was made has any influence.
    live: Vec<(u64, usize)>,
    /// Those of them that sit out the tick at hand, see [`Waits`].
    waiting: Vec<(u64, usize)>,
    /// What pairs of ships remember, by ids; [`GROUND`] stands for the terrain.
    memory: Vec<((u64, u64), PairState)>,
    plan: Plan,
    pool: Option<rayon::ThreadPool>,
    /// Ids for parts to come, and the end of the last block of them.
    ids: VecDeque<Range<u64>>,
    granted: u64,
    /// Ships taken out of the simulation for a while, by id.
    parked: Vec<(u64, Box<Body>)>,
    fault: Option<Fault>,
    /// Broken states found between ticks, and what the ledger said at the end of the last one.
    bad_states: u32,
    reported: f64,
    /// Memory for moving characters.
    near: Near,
    news: News,
    changes: Changes,
    /// Most ships there may be. A ship whose parts might go beyond that waits in pieces.
    pub most_ships: usize,
    /// Ships that wait to be searched for loose parts, those first that have waited longest.
    queue: Vec<(Reverse<u32>, u64, usize)>,
}

/// Memory for changes of a ship's blocks.
#[derive(Default)]
struct Changes {
    order: Vec<(usize, Block)>,
    blocks: Vec<Block>,
    added: Added,
}

/// Memory for changes of the ground, empty in between.
#[derive(Default)]
struct News {
    /// Cells and sections in the order in which they are carried out.
    cells: Vec<u128>,
    sections: Vec<usize>,
    changed: Changed,
    moved: Vec<Moved>,
    /// Boxes around neighbouring ones of `moved`.
    around: Vec<[DVec3; 2]>,
}

impl News {
    /// Keeps the memory for the next time, unless it is very much.
    fn clear(&mut self) {
        self.changed.clear();
        fn clear<T>(list: &mut Vec<T>) {
            list.clear();
            list.shrink_to(KEPT);
        }
        clear(&mut self.cells);
        clear(&mut self.sections);
        clear(&mut self.moved);
        clear(&mut self.around);
    }
}

/// Memory for planning a tick, reused from tick to tick.
#[derive(Default)]
struct Plan {
    groups: Vec<Group>,
    /// Groups in use this tick.
    count: usize,
    before: Vec<Option<(DVec3, DQuat)>>,
    /// Speed to expect of each ship, and the most it is allowed.
    speed: Vec<f64>,
    limit: Vec<f64>,
    boxes: Vec<[DVec3; 2]>,
    /// Ships by the low end of their box, and those the sweep is passing through.
    sweep: Vec<usize>,
    open: Vec<usize>,
    /// Pairs found so far this tick, and those the last sweep added.
    met: Vec<(usize, usize)>,
    fresh: Vec<(usize, usize)>,
    near: Vec<(usize, usize, PairState)>,
    root: Vec<usize>,
    place: Vec<(usize, usize)>,
    moved: Vec<(DVec3, f64)>,
}

/// Why [`World::edit`] did nothing: every cell at fault, with its reason.
pub type BadCells = Vec<([i32; 3], Refused)>;

/// Outcome of [`World::break_blocks`] and [`World::hit`].
#[derive(Default)]
pub struct Broken {
    pub removed: Vec<Block>,
    pub severed: Vec<SlotHandle>,
    /// Every block of fragments too small to live on.
    pub debris: Vec<Block>,
    /// So little was left that the ship has ended. Its last blocks are among those removed or debris.
    pub gone: bool,
    /// Ties that fell, see [`Wreckage::fallen`]. After [`World::hit`] they come with the next step.
    pub fallen: Vec<(u64, Vec<Block>)>,
}

impl World {
    /// `threads` only changes speed: contact groups share nothing, and inside one only searches that
    /// write to separate places run at the same time, so results do not depend on it. If the threads
    /// cannot be had, the world runs on the caller's.
    pub fn new(terrain: Terrain, env: Env, threads: usize) -> Self {
        let build = || rayon::ThreadPoolBuilder::new().num_threads(threads).build();
        Self {
            env,
            terrain,
            budget: BUDGET,
            characters: Vec::new(),
            stats: StepStats::default(),
            wreckage: Wreckage::default(),
            ledger: Ledger::default(),
            tick: 0,
            slots: Vec::new(),
            free: Vec::new(),
            live: Vec::new(),
            waiting: Vec::new(),
            memory: Vec::new(),
            plan: Plan::default(),
            ids: VecDeque::new(),
            granted: 0,
            parked: Vec::new(),
            fault: None,
            bad_states: 0,
            reported: 0.0,
            near: Near::default(),
            news: News::default(),
            changes: Changes::default(),
            most_ships: usize::MAX,
            queue: Vec::new(),
            pool: (threads > 1).then(build).and_then(Result::ok),
        }
    }

    /// The whole tick-side cost of creating a ship: the body arrives finished from a worker. `id` names
    /// the ship for good, across saves and servers. Equal worlds give equal ids to equal ships. A ship
    /// faster than [`MAX_SPEED`] is slowed. If its blocks do not hang together, it parts on the first tick.
    pub fn insert(&mut self, id: u64, mut body: Box<Body>) -> Result<SlotHandle, Unwelcome> {
        // A state that had to be replaced is not where the host wanted the ship.
        if std::mem::take(&mut body.repaired) || !body.settle() {
            return Err(Unwelcome::NotFinite);
        }
        if self.fault.is_some() {
            return Err(Unwelcome::Spent);
        }
        if self.is_taken(id) {
            return Err(Unwelcome::IdTaken);
        }
        self.ledger.limited += body.limit_speed(DVec3::ZERO, MAX_SPEED);
        Ok(self.admit(id, body))
    }

    fn is_taken(&self, id: u64) -> bool {
        id == GROUND
            || self.ids.iter().any(|block| block.contains(&id))
            || self.live.binary_search_by_key(&id, |l| l.0).is_ok()
            || self.parked.iter().any(|p| p.0 == id)
    }

    /// Gives the engine ids for the parts that come off ships. Whoever hands out ids has to have stored
    /// that these are gone before it calls this, so that none is ever given twice: not after a crash, not
    /// in another world. Blocks are used up in turn; each has to lie above the one before, and no ship may
    /// have an id from it. Returns false and changes nothing otherwise.
    pub fn grant(&mut self, block: Range<u64>) -> bool {
        let used = |id: u64| block.contains(&id);
        let good = !block.is_empty()
            && block.start >= self.granted
            && !self.live.iter().any(|l| used(l.0))
            && !self.parked.iter().any(|p| used(p.0));
        if good {
            self.granted = block.end;
            self.ids.push_back(block);
        }
        good
    }

    /// How many parts can still get an id. A ship that would need more than there are stays one body, in
    /// pieces, until there are enough.
    pub fn ids_left(&self) -> u64 {
        self.ids.iter().map(|b| b.end - b.start).sum()
    }

    /// How many parts can still get an id and a place.
    fn parts_left(&self) -> u64 {
        let room = self.most_ships.saturating_sub(self.live.len());
        self.ids_left().min(room as u64)
    }

    /// Most parts that a hull of so many blocks can break into.
    fn most_parts(hull: &Hull) -> u64 {
        hull.blocks / BIG_PART + MAX_PARTS as u64
    }

    /// Takes a ship out of the simulation and keeps it as it is: nothing moves or harms it, and its id
    /// stays taken. For ships whose surroundings are not loaded, or that the host cannot house yet. First falls what
    /// lost its hold since the last step, as in a step, and is added to [`World::wreckage`]. If damage leaves too
    /// little then, the ship ends and there is none to park.
    pub fn park(&mut self, handle: SlotHandle) -> Option<u64> {
        self.get(handle)?;
        // What the host set last has to be put right first, as before a step.
        self.check(self.place_of(handle));
        let id = self.get(handle)?.id;
        self.let_fall(id, handle);
        self.clear_remnant(id, handle);
        let mut body = self.remove(handle)?;
        // It can be stored from now on, though no step comes.
        body.hurt &= body.hull.settle();
        // As when it is put in, so that one that was stored and brought back is the same.
        body.note_pose();
        body.mark_sound();
        let at = self.parked.partition_point(|p| p.0 < id);
        self.parked.insert(at, (id, body));
        Some(id)
    }

    pub fn parked(&self, id: u64) -> Option<&Body> {
        let at = self.parked.binary_search_by_key(&id, |p| p.0).ok()?;
        Some(&self.parked[at].1)
    }

    /// Takes a parked ship out for good.
    pub fn take_parked(&mut self, id: u64) -> Option<Box<Body>> {
        let at = self.parked.binary_search_by_key(&id, |p| p.0).ok()?;
        Some(self.parked.remove(at).1)
    }

    /// Puts a parked ship back, moving as it did.
    pub fn unpark(&mut self, id: u64) -> Option<SlotHandle> {
        let body = self.take_parked(id)?;
        Some(self.admit(id, body))
    }

    /// Ticks since the world began.
    pub fn tick(&self) -> u64 {
        self.tick
    }

    /// Adds a sound ship under an id that is free.
    fn admit(&mut self, id: u64, mut body: Box<Body>) -> SlotHandle {
        body.id = id;
        (body.ground, body.waits) = (Piece::default(), None);
        body.note_pose();
        body.mark_sound();
        let index = self.free.pop().unwrap_or_else(|| {
            self.slots.push(Slot::default());
            self.slots.len() as u32 - 1
        });
        self.slots[index as usize].body = Some(body);
        let at = self.live.partition_point(|l| l.0 < id);
        self.live.insert(at, (id, index as usize));
        self.handle(index as usize)
    }

    pub fn terrain(&self) -> &Terrain {
        &self.terrain
    }

    /// Sets cells of the ground, by their place in the world, to what the host has there now. The last
    /// entry for a cell counts. Either all of it happens or nothing: then every cell too far out is named.
    /// Cells of a section that was not sent yet are left out, because they will be in it. Ships that are
    /// not near notice nothing. More than [`MAX_CHANGES`] entries are refused.
    ///
    /// A ship whose pose the host has changed since the last step, if only for a moment, looks for contacts
    /// again however far the change is. That does no harm; a ship at rest may drift by a hair.
    pub fn edit_terrain(&mut self, cells: &[([i32; 3], Ground)]) -> Result<(), BadCells> {
        if let Some((at, _)) = cells.get(MAX_CHANGES) {
            return Err(vec![(*at, Refused::TooMany)]);
        }
        // Sorted by section, then by x, y and z in it, and of equal cells the last entry first, all in one
        // number. So neighbours lie together.
        let mut news = std::mem::take(&mut self.news);
        let order = &mut news.cells;
        let mut outside: BadCells = Vec::new();
        for (i, (at, _)) in cells.iter().enumerate() {
            let section = at.map(|v| v.div_euclid(SECTION));
            if !self.terrain.takes(section) {
                outside.push((*at, Refused::Outside));
                continue;
            }
            let [x, y, z] = section.map(|v| (v + (1 << 23)) as u128);
            let [cx, cy, cz] = at.map(|v| v.rem_euclid(SECTION) as u128);
            let cell = cx << 8 | cy << 4 | cz;
            let key = ((x << 24 | y) << 24 | z) << 12 | cell;
            order.push(key << 32 | (u32::MAX - i as u32) as u128);
        }
        if !outside.is_empty() {
            news.clear();
            self.news = news;
            return Err(outside);
        }
        order.sort_unstable();
        order.dedup_by_key(|k| *k >> 32);
        for part in order.chunk_by(|a, b| a >> 44 == b >> 44) {
            let entry = |k: &u128| cells[(u32::MAX - *k as u32) as usize];
            let section = entry(&part[0]).0.map(|v| v.div_euclid(SECTION));
            let cells = part.iter().map(|k| {
                let (at, to) = entry(k);
                (at.map(|v| v.rem_euclid(SECTION)), to)
            });
            self.terrain
                .set(section, cells, &mut news.changed, |c, new| {
                    let at = [0, 1, 2].map(|a| section[a] * SECTION + c[a]);
                    let (first, last) = (at, at);
                    news.moved.push(Moved { first, last, new });
                });
        }
        self.follow_ground(news);
        Ok(())
    }

    /// Says what whole sections hold now, or with nothing that this is no longer known, for a section that
    /// the host unloads. Either all of it happens or nothing: then every section is named that cannot hold
    /// anything, by its first cell. Of two entries for a section the last counts.
    pub fn send_ground(&mut self, sections: &[([i32; 3], Option<Cells>)]) -> Result<(), BadCells> {
        let first = |at: [i32; 3]| at.map(|v| v.saturating_mul(SECTION));
        if let Some((at, _)) = sections.get(MAX_SECTIONS) {
            return Err(vec![(first(*at), Refused::TooMany)]);
        }
        let outside = sections.iter().filter(|(at, _)| !self.terrain.takes(*at));
        let outside: BadCells = outside
            .map(|(at, _)| (first(*at), Refused::Outside))
            .collect();
        if !outside.is_empty() {
            return Err(outside);
        }
        let mut news = std::mem::take(&mut self.news);
        // By place, and of equal ones the last first.
        let order = &mut news.sections;
        order.extend(0..sections.len());
        order.sort_unstable_by_key(|&i| (sections[i].0, Reverse(i)));
        order.dedup_by_key(|i| sections[*i].0);
        for (at, cells) in order.iter().map(|&i| &sections[i]) {
            let different = match cells {
                Some(cells) => self.terrain.send(*at, cells, &mut news.changed),
                None => self.terrain.forget(*at, &mut news.changed),
            };
            if different {
                let (first, last) = (first(*at), first(*at).map(|v| v + SECTION - 1));
                let new = cells.is_some();
                news.moved.push(Moved { first, last, new });
            }
        }
        self.follow_ground(news);
        Ok(())
    }

    /// Makes the copies that ships have of the ground follow it, and tells those that remember contacts.
    fn follow_ground(&mut self, mut news: News) {
        self.tell_ships(&mut news);
        news.clear();
        self.news = news;
    }

    fn tell_ships(&mut self, news: &mut News) {
        let News {
            changed,
            moved,
            around,
            ..
        } = news;
        let moved = &moved[..];
        self.terrain.make_ready(changed);
        for body in self.slots.iter_mut().filter_map(|s| s.body.as_mut()) {
            body.ground.follow(&self.terrain, changed);
        }
        if moved.is_empty() {
            return;
        }
        // What a ship remembers of the ground belongs to the pose it was found at. If the host has put it
        // elsewhere, it may well be back before the step, so where it is now says nothing.
        let (live, slots, ledger) = (&self.live, &self.slots, &mut self.ledger);
        let body = |id: u64| {
            let at = live.binary_search_by_key(&id, |l| l.0);
            let slot = live[at.expect("only ships in the world are remembered")].1;
            slots[slot].body.as_deref().unwrap()
        };
        let place = |c: [i32; 3]| DVec3::from_array(c.map(f64::from));
        let bounds = |some: &[Moved]| {
            let (mut lo, mut hi) = ([i32::MAX; 3], [i32::MIN; 3]);
            for m in some {
                lo = [0, 1, 2].map(|a| lo[a].min(m.first[a]));
                hi = [0, 1, 2].map(|a| hi[a].max(m.last[a]));
            }
            [lo, hi].map(place)
        };
        // Neighbours come together, so a box around a few of them rules out many.
        let [first, last] = bounds(moved);
        let any_new = moved.iter().any(|m| m.new);
        self.memory.retain_mut(|(ids, state)| {
            if ids.1 != GROUND {
                return true;
            }
            let body = body(ids.0);
            if !body.is_where_seen() {
                state.end(ledger);
                return false;
            }
            // Most ships are far away. That shows without the box around the ship, by a cube that holds it
            // however it is turned, again with a block of margin for rounding.
            let wide = body.radius() + 1.0;
            let gap = (first - body.pos).max(body.pos - last - 1.0) - wide;
            if !state.minds_ground(gap.max(DVec3::ZERO).length(), any_new) {
                return true;
            }
            let [lo, hi] = body.aabb();
            // From a box of cells, by the lowest corners of its first and last cell, to the ship.
            let away = |first: DVec3, last: DVec3| {
                let gap = (first - hi).max(lo - last - 1.0);
                gap.max(DVec3::ZERO).length()
            };
            if !state.minds_ground(away(first, last), any_new) {
                return true;
            }
            if around.is_empty() {
                around.extend(moved.chunks(64).map(bounds));
            }
            for ([first, last], some) in around.iter().zip(moved.chunks(64)) {
                if state.minds_ground(away(*first, *last), any_new) {
                    for m in some {
                        state.ground_changed(away(place(m.first), place(m.last)), m.new);
                    }
                }
            }
            true
        });
    }

    /// Replaces the ground as a whole.
    pub fn set_terrain(&mut self, terrain: Terrain) {
        self.terrain = terrain;
        for slot in &mut self.slots {
            if let Some(body) = &mut slot.body {
                body.ground = Piece::default();
            }
        }
        self.forget_contacts(GROUND);
    }

    /// Lets ships sit out this tick that could by themselves reach ground nobody knows, and those that have never moved
    /// here and have ground inside them. Their motion stays; forces for this tick are lost.
    fn hold_back(&mut self, env: &Env) {
        let Self {
            terrain,
            slots,
            live,
            waiting,
            ..
        } = self;
        let gaps = terrain.has_gaps();
        live.retain(|&(id, slot)| {
            let body = slots[slot].body.as_deref_mut().unwrap();
            if !gaps {
                (body.entered, body.waits) = (true, None);
                return true;
            }
            let far = reach(limit(body.expected_speed(env).min(MAX_SPEED)));
            let [lo, hi] = body.aabb();
            let (lo, hi) = (lo - far, hi + far);
            body.waits = if !body.ground.is_known(terrain, lo, hi) {
                Some(Waits::Unknown)
            } else if body.entered {
                None
            } else {
                if !body.ground.covers(lo, hi) {
                    body.ground.cut(terrain, lo - SPARE, hi + SPARE);
                }
                let mut ground = std::mem::take(&mut body.ground);
                let cell = ground.inside(body.frame(), |ground| ground_inside(body, ground));
                body.ground = ground;
                cell.map(Waits::Inside)
            };
            body.entered |= body.waits.is_none();
            if body.waits.is_some() {
                (body.force, body.torque, body.parts) = (DVec3::ZERO, DVec3::ZERO, false);
                waiting.push((id, slot));
            }
            body.waits.is_none()
        });
    }

    /// Takes a ship out. The host may drop it on a worker.
    pub fn remove(&mut self, handle: SlotHandle) -> Option<Box<Body>> {
        self.get(handle)?;
        let at = self.place_of(handle);
        let (id, _) = self.live.remove(at);
        self.forget_contacts(id);
        let slot = &mut self.slots[handle.index as usize];
        slot.generation += 1;
        self.free.push(handle.index);
        let mut body = slot.body.take()?;
        // It belongs to this place.
        body.ground = Piece::default();
        for c in &mut self.characters {
            if c.aboard == Some(handle) {
                c.step_off(&body);
            }
        }
        Some(body)
    }

    pub fn get(&self, handle: SlotHandle) -> Option<&Body> {
        let slot = self.slots.get(handle.index as usize)?;
        slot.body
            .as_deref()
            .filter(|_| slot.generation == handle.generation)
    }

    pub fn get_mut(&mut self, handle: SlotHandle) -> Option<ShipMut<'_>> {
        self.body_mut(handle).map(ShipMut)
    }

    fn body_mut(&mut self, handle: SlotHandle) -> Option<&mut Body> {
        let slot = self.slots.get_mut(handle.index as usize)?;
        slot.body
            .as_deref_mut()
            .filter(|_| slot.generation == handle.generation)
    }

    /// All ships, by id.
    pub fn bodies(&self) -> impl Iterator<Item = (SlotHandle, &Body)> {
        let body = |&(_, i): &(u64, usize)| Some((self.handle(i), self.slots[i].body.as_deref()?));
        self.live.iter().filter_map(body)
    }

    fn handle(&self, index: usize) -> SlotHandle {
        SlotHandle {
            index: index as u32,
            generation: self.slots[index].generation,
        }
    }

    /// Where a ship of this world stands in `live`.
    fn place_of(&self, handle: SlotHandle) -> usize {
        let is_it = |l: &(u64, usize)| l.1 == handle.index as usize;
        self.live.iter().position(is_it).unwrap()
    }

    fn forget_contacts(&mut self, id: u64) {
        let ledger = &mut self.ledger;
        self.memory.retain_mut(|(ids, state)| {
            let concerned = ids.0 == id || ids.1 == id;
            if concerned {
                state.end(ledger);
            }
            !concerned
        });
    }

    /// Checks what the host may have done to a ship through [`World::get_mut`].
    fn check(&mut self, at: usize) {
        let (id, slot) = self.live[at];
        let body = self.slots[slot].body.as_deref_mut().unwrap();
        body.enter();
        self.bad_states += std::mem::take(&mut body.repaired) as u32;
        self.ledger.limited += body.limit_speed(DVec3::ZERO, MAX_SPEED);
        if !body.note_pose() {
            // Moved by hand, so contacts have to be searched from nothing.
            self.forget_contacts(id);
        }
    }

    /// Breaks blocks given in host coordinates. Severed parts join the world at once; a ship that
    /// loses its last block disappears.
    pub fn break_blocks(&mut self, handle: SlotHandle, cells: &[[i32; 3]]) -> Option<Broken> {
        let hull = &self.get(handle)?.hull;
        if !cells.iter().any(|&c| hull.has_block(c)) {
            // A miss leaves no trace at all.
            return Some(Broken::default());
        }
        self.check(self.place_of(handle));
        let left = self.parts_left();
        let body = self.body_mut(handle)?;
        body.hurt = true;
        let (helm, hull) = (body.helm, &mut body.hull);
        let mut damage = Damage::default();
        for &c in cells {
            damage.removed.extend(hull.crush(hull.to_hull(c)).0);
        }
        if Self::most_parts(hull) <= left {
            hull.separate(MIN_PART, helm, &mut damage);
        } else {
            hull.drop_fallen(&mut damage);
        }
        let removed = std::mem::take(&mut damage.removed);
        let mut broken = Broken {
            debris: std::mem::take(&mut damage.debris),
            severed: Vec::new(),
            removed,
            gone: false,
            fallen: std::mem::take(&mut damage.fallen),
        };
        if !broken.removed.is_empty() || !broken.debris.is_empty() || !damage.severed.is_empty() {
            broken.severed = self.take_damage(handle, damage.severed);
        }
        self.end_if_worn(handle, &mut broken);
        Some(broken)
    }

    /// Sets blocks of a ship to what the host has now, material 0 for none, anywhere in the box the ship
    /// was built for. The last entry for a cell counts. Either all of it happens or nothing: then every
    /// cell that cannot be is named with the reason, or [`Refused::Empty`] with the first cell if no block
    /// would be left. What an edit cuts loose parts in the next step.
    pub fn edit(&mut self, handle: SlotHandle, blocks: &[Block]) -> Option<Result<(), BadCells>> {
        self.change(handle, blocks, &[], &[])
    }

    /// Like [`World::edit`], and sets loads in the same moment, 0 kg to take one away. So what moves from
    /// blocks to a load or back leaves the weight of the ship and its middle where they were. Ties are made with
    /// the blocks that are there then.
    pub fn change(
        &mut self,
        handle: SlotHandle,
        blocks: &[Block],
        loads: &[Load],
        ties: &[Tie],
    ) -> Option<Result<(), BadCells>> {
        let body = self.get(handle)?;
        let hull = &body.hull;
        let refusal = |b: &Block| hull.check_block(*b).err().map(|why| (b.at, why));
        let bad = loads.iter().filter(|l| !body.takes_load(l));
        let bad = bad.map(|l| (l.on, Refused::BadLoad));
        let refused: Vec<_> = blocks.iter().filter_map(refusal).chain(bad).collect();
        if !refused.is_empty() {
            return Some(Err(refused));
        }
        let mut changes = std::mem::take(&mut self.changes);
        let last = &mut changes.order;
        last.clear();
        last.extend(blocks.iter().copied().enumerate());
        let hull = &self.get(handle)?.hull;
        last.sort_unstable_by_key(|(i, b)| (b.at, std::cmp::Reverse(*i)));
        last.dedup_by_key(|(_, b)| b.at);
        let more = |b: &Block| (b.material != 0) as i64 - hull.has_block(b.at) as i64;
        changes.blocks.clear();
        changes.blocks.extend(changes.order.iter().map(|o| o.1));
        if let Some(at) = hull.check_ties(&changes.blocks, ties, &mut changes.added) {
            self.changes = changes;
            return Some(Err(vec![(at, Refused::BadTie)]));
        }
        let last = &changes.order;
        let change: i64 = last.iter().map(|(_, b)| more(b)).sum();
        if hull.blocks as i64 + change <= 0 {
            self.changes = changes;
            return Some(Err(vec![(blocks[0].at, Refused::Empty)]));
        }
        let at = self.place_of(handle);
        self.check(at);
        let id = self.live[at].0;
        let body = self.body_mut(handle).unwrap();
        let before = body.kinetic_energy();
        body.hull
            .set_blocks(&changes.blocks, ties, &mut changes.added);
        loads.iter().for_each(|&l| body.put_load(l));
        body.follow_hull();
        // Blocks and loads come and go with the motion of the ship.
        let brought = body.kinetic_energy() - before;
        let limited = body.limit_speed(DVec3::ZERO, MAX_SPEED);
        self.ledger.debris -= brought;
        self.ledger.limited += limited;
        if !blocks.is_empty() {
            self.refresh_contacts(id, true);
        }
        self.changes = changes;
        Some(Ok(()))
    }

    /// Makes contacts of a ship be searched again, because its blocks changed.
    fn refresh_contacts(&mut self, id: u64, new_brick: bool) {
        for (ids, state) in &mut self.memory {
            if ids.0 == id || ids.1 == id {
                state.expire(new_brick);
            }
        }
    }

    /// Breaks blocks like [`World::break_blocks`], but leaves the check for loose parts to the next
    /// step, where it runs on the workers. This is the call for weapons.
    pub fn hit(&mut self, handle: SlotHandle, cells: &[[i32; 3]]) -> Broken {
        let has_block = |b: &Body| cells.iter().any(|&c| b.hull.has_block(c));
        if !self.get(handle).is_some_and(has_block) {
            return Broken::default();
        }
        let at = self.place_of(handle);
        self.check(at);
        let id = self.live[at].0;
        let body = self.body_mut(handle).unwrap();
        let (mut lost, mut new_brick) = (Vec::new(), false);
        for &host in cells {
            let (block, first) = body.hull.crush(body.hull.to_hull(host));
            lost.extend(block);
            new_brick |= first;
        }
        let mut broken = Broken {
            removed: lost,
            ..Broken::default()
        };
        if body.hull.blocks == 0 {
            // The body still has the mass from before.
            self.ledger.debris += body.kinetic_energy();
            self.remove(handle);
            broken.gone = true;
            return broken;
        }
        let before = body.kinetic_energy();
        body.after_damage();
        let gone = before - body.kinetic_energy();
        let limited = body.limit_speed(DVec3::ZERO, MAX_SPEED);
        self.ledger.debris += gone;
        self.ledger.limited += limited;
        self.refresh_contacts(id, new_brick);
        self.end_if_worn(handle, &mut broken);
        broken
    }

    /// Ends a ship that lost blocks if next to nothing is left of it, so that no dead one can be parked or
    /// stored.
    fn end_if_worn(&mut self, handle: SlotHandle, broken: &mut Broken) {
        let Some(body) = self.body_mut(handle) else {
            broken.gone = true;
            return;
        };
        if !std::mem::take(&mut body.worn) || body.hull.blocks >= REMNANT {
            return;
        }
        self.ledger.debris += body.kinetic_energy();
        let blocks = self.remove(handle).unwrap().hull.block_list();
        broken.debris.extend(blocks);
        broken.gone = true;
    }

    /// Brings the world in line with a hull that lost blocks and perhaps came apart.
    fn take_damage(&mut self, handle: SlotHandle, severed: Vec<Hull>) -> Vec<SlotHandle> {
        let body = self.body_mut(handle).unwrap();
        // The body still has the mass from before.
        let mut energy = body.kinetic_energy();
        if body.hull.blocks == 0 {
            self.ledger.debris += energy;
            self.remove(handle);
            return Vec::new();
        }
        let parts = severed.into_iter();
        let parts: Vec<Box<Body>> = parts.map(|h| Box::new(body.severed(h))).collect();
        let id = body.id;
        // A load belongs to the block that carries it, and to the ship if that block is lost.
        body.loads
            .retain(|l| !parts.iter().any(|p| p.loads.contains(l)));
        body.after_fall();
        energy -= body.kinetic_energy();
        // A new centre of mass can make a ship seem a little faster.
        let mut limited = body.limit_speed(DVec3::ZERO, MAX_SPEED);
        body.mark_sound();
        self.forget_contacts(id);
        let mut severed = Vec::new();
        for mut part in parts {
            energy -= part.kinetic_energy();
            limited += part.limit_speed(DVec3::ZERO, MAX_SPEED);
            // A part lies in the box of its ship and moves as that did, so what holds for one holds for the
            // other.
            let fits = part.settle();
            debug_assert!(fits);
            let id = self.ids[0].next().expect("there were enough for all");
            if self.ids[0].is_empty() {
                self.ids.pop_front();
            }
            severed.push(self.admit(id, part));
        }
        self.ledger.debris += energy;
        self.ledger.limited += limited;
        for i in 0..self.characters.len() {
            if self.characters[i].aboard == Some(handle) {
                let mut character = self.characters[i].clone();
                character.follow_split(self, handle, &severed);
                self.characters[i] = character;
            }
        }
        severed
    }

    /// Advances one tick, or fails and leaves the world spent.
    pub fn step(&mut self) -> Result<(), Fault> {
        if let Some(fault) = &self.fault {
            return Err(fault.clone());
        }
        let ledger = self.ledger;
        // The pool leaves the world while it is in use, because the closure borrows the world.
        let pool = self.pool.take();
        let run = AssertUnwindSafe(|| match &pool {
            Some(pool) => pool.install(|| self.advance(true)),
            None => self.advance(false),
        });
        let nameless = |_| Err(Fault { ships: Vec::new() });
        let outcome = catch_unwind(run).unwrap_or_else(nameless);
        self.pool = pool;
        if let Err(fault) = &outcome {
            self.fault = Some(fault.clone());
            self.live.clear();
            self.waiting.clear();
            self.slots.clear();
            self.free.clear();
            self.parked.clear();
            self.ids.clear();
            self.memory.clear();
            self.characters.clear();
            self.plan = Plan::default();
            (self.stats, self.wreckage) = (StepStats::default(), Wreckage::default());
            self.ledger = ledger;
        }
        outcome
    }

    fn advance(&mut self, parallel: bool) -> Result<(), Fault> {
        let env = self.env.tamed();
        self.stats = StepStats::default();
        for at in 0..self.live.len() {
            self.check(at);
            let body = self.slots[self.live[at].1].body.as_deref_mut().unwrap();
            self.stats.bad_loads += body.drop_bad_loads() as u32;
            body.gather_engines();
        }
        self.stats.bad_states = std::mem::take(&mut self.bad_states);
        self.hold_back(&env);
        self.stats.waiting = self.waiting.len() as u32;
        for &(_, slot) in &self.live {
            let body = self.slots[slot].body.as_deref_mut().unwrap();
            if body.hull.blocks < SCRAP {
                self.ledger.limited += body.limit_spin(SCRAP_SPIN);
            }
        }
        let mut plan = std::mem::take(&mut self.plan);
        plan.before.clear();
        let pose = |s: &Slot| s.body.as_ref().map(|b| (b.pos, b.rot));
        plan.before.extend(self.slots.iter().map(pose));
        self.group(&mut plan, &env, parallel);
        let terrain = &self.terrain;
        let groups = &mut plan.groups[..plan.count];
        if parallel {
            let step = |g: &mut Group| g.step(&env, terrain, true);
            groups.par_iter_mut().for_each(step);
        } else {
            let step = |g: &mut Group| g.step(&env, terrain, false);
            groups.iter_mut().for_each(step);
        }
        let failed = groups.iter().filter(|g| g.failed);
        let mut ships: Vec<u64> = failed.flat_map(|g| g.ids()).collect();
        if !ships.is_empty() {
            ships.sort_unstable();
            return Err(Fault { ships });
        }
        self.collect(&mut plan);
        self.live.append(&mut self.waiting);
        self.live.sort_unstable();
        self.split_loose(parallel);
        self.clear_remnants();
        self.tick += 1;
        let mut characters = std::mem::take(&mut self.characters);
        let mut near = std::mem::take(&mut self.near);
        for c in &mut characters {
            c.step(self, &env, &plan.before, &mut near);
        }
        (self.characters, self.near) = (characters, near);
        self.stats.limited = self.ledger.limited - self.reported;
        self.reported = self.ledger.limited;
        self.plan = plan;
        Ok(())
    }

    /// Puts bodies and memories back and gathers what the groups report.
    fn collect(&mut self, plan: &mut Plan) {
        self.wreckage.blocks.clear();
        self.wreckage.terrain.clear();
        self.wreckage.splits.clear();
        self.wreckage.debris.clear();
        // An unusual tick should not cost memory for good.
        self.wreckage.debris.shrink_to(KEPT_DEBRIS);
        self.wreckage.blocks.shrink_to(KEPT_DEBRIS);
        self.wreckage.terrain.shrink_to(KEPT_DEBRIS);
        self.wreckage.gone.clear();
        self.wreckage.fallen.clear();
        self.stats.groups = plan.count as u32;
        self.stats.pairs = plan.met.len() as u32;
        plan.moved.clear();
        plan.moved.resize(self.live.len(), (DVec3::ZERO, 0.0));
        for group in &mut plan.groups[..plan.count] {
            let (all, one) = (&mut self.stats, &group.stats);
            all.substeps = all.substeps.max(one.substeps);
            all.touches += one.touches;
            all.contacts += one.contacts;
            all.newton_steps += one.newton_steps;
            all.residual = all.residual.max(one.residual);
            all.stuck += one.stuck;
            all.damped += one.damped;
            all.capped += one.capped;
            all.yielded += one.yielded;
            all.coarse += one.coarse;
            all.rough += one.rough;
            all.work = all.work.max(one.work);
            self.ledger += group.ledger;
            for &(i, block) in &group.crushed {
                let handle = self.handle(group.slots[i]);
                self.wreckage.blocks.push((handle, block));
            }
            let slots = group.slots.iter().zip(&group.moved);
            for (body, (&slot, &moved)) in group.bodies.drain(..).zip(slots) {
                let at = self.live.binary_search_by_key(&body.id, |l| l.0).unwrap();
                plan.moved[at] = moved;
                self.slots[slot].body = Some(body);
            }
            self.memory
                .extend(group.pairs.drain(..).map(|p| (p.ids, p.state)));
            self.wreckage.terrain.append(&mut group.dug);
        }
        self.dig();
        // Pairs that belonged to two groups only lost some distance.
        for (a, b, mut state) in plan.near.drain(..) {
            let ((da, ra), (db, rb)) = (plan.moved[a], plan.moved[b]);
            state.slack -= (da - db).length() + ra + rb;
            state.end(&mut self.ledger);
            let ids = (self.live[a].0, self.live[b].0);
            self.memory.push((ids, state));
        }
        self.memory.sort_unstable_by_key(|m| m.0);
    }

    /// Takes the crushed cells out of the ground, and out of the copies that other ships have of it.
    fn dig(&mut self) {
        if self.wreckage.terrain.is_empty() {
            return;
        }
        let mut news = std::mem::take(&mut self.news);
        let section = |c: &[i32; 3]| c.map(|v| v.div_euclid(SECTION));
        for part in self
            .wreckage
            .terrain
            .chunk_by(|a, b| section(a) == section(b))
        {
            let cells = part
                .iter()
                .map(|c| (c.map(|v| v.rem_euclid(SECTION)), Ground::Empty));
            self.terrain
                .set(section(&part[0]), cells, &mut news.changed, |_, _| {});
        }
        self.follow_ground(news);
    }

    /// Ends ships that damage left next to nothing of.
    fn clear_remnants(&mut self) {
        for at in (0..self.live.len()).rev() {
            let (id, slot) = self.live[at];
            self.clear_remnant(id, self.handle(slot));
            // What waits for ids or room is still to fall.
            if let Some(body) = self.slots[slot].body.as_deref_mut() {
                body.hurt &= body.hull.in_pieces();
            }
        }
    }

    fn clear_remnant(&mut self, id: u64, handle: SlotHandle) {
        if self.get(handle).is_none() {
            return;
        }
        let mut broken = Broken::default();
        self.end_if_worn(handle, &mut broken);
        if broken.gone {
            self.wreckage.gone.push((handle, id));
            let debris = broken.debris.into_iter().map(|b| (handle, b));
            self.wreckage.debris.extend(debris);
        }
    }

    /// Takes off a ship what hangs on blocks that are gone.
    fn let_fall(&mut self, id: u64, handle: SlotHandle) {
        let hull = &mut self.body_mut(handle).unwrap().hull;
        let mut damage = Damage::default();
        hull.drop_fallen(&mut damage);
        if damage.fallen.is_empty() {
            return;
        }
        // A tie without blocks takes nothing off the ship.
        if damage.fallen.iter().any(|f| !f.1.is_empty()) {
            self.take_damage(handle, Vec::new());
        }
        let fallen = damage.fallen.into_iter();
        self.wreckage
            .fallen
            .extend(fallen.map(|(key, blocks)| (handle, key, blocks)));
        if self.get(handle).is_none() {
            self.wreckage.gone.push((handle, id));
        }
    }

    /// Separates ships that lost blocks into the parts that still hang together. So no ship ends a step in
    /// pieces, unless it waits for its turn, for ids or for room.
    fn split_loose(&mut self, parallel: bool) {
        // First falls what hangs on nothing any more.
        let shaken = |l: &&(u64, usize)| {
            let body = self.slots[l.1].body.as_ref();
            body.is_some_and(|b| b.hull.is_shaken())
        };
        let shaken: Vec<(u64, usize)> = self.live.iter().filter(shaken).copied().collect();
        for (id, slot) in shaken {
            self.let_fall(id, self.handle(slot));
        }
        // Most doubts end close to where blocks were lost.
        self.queue.clear();
        for &(id, slot) in &self.live {
            let body = self.slots[slot].body.as_deref_mut().unwrap();
            body.parts = false;
            if body.hull.settle() {
                let waited = body.waited.map_or(0, |w| w.saturating_add(1));
                body.waited = Some(waited);
                self.queue.push((Reverse(waited), id, slot));
            } else {
                body.waited = None;
            }
        }
        if self.queue.is_empty() {
            return;
        }
        // The rest take a search through the whole ship, so only some do each tick. Whoever has waited longest is
        // first. It leaves the queue with the search, whether it breaks or was whole after all, so a ship for
        // which there is room waits for those before it and for nobody else.
        self.queue.sort_unstable();
        let (mut left, mut work, mut first) = (self.parts_left(), SPLIT_WORK, true);
        for &(_, _, slot) in &self.queue {
            let body = self.slots[slot].body.as_deref_mut().unwrap();
            let most = Self::most_parts(&body.hull);
            if most > left {
                continue;
            }
            if !first && body.hull.cells() > work {
                break;
            }
            (first, body.parts, body.waited) = (false, true, None);
            work = work.saturating_sub(body.hull.cells());
            left -= most;
        }
        // Those for which ids or room do not suffice may only seem to be in pieces. That is looked at if there is
        // work to spare. They keep their place.
        for &(_, _, slot) in &self.queue {
            let body = self.slots[slot].body.as_deref_mut().unwrap();
            if body.parts || body.hull.is_parted() {
                continue;
            }
            if !first && body.hull.cells() > work {
                break;
            }
            first = false;
            work = work.saturating_sub(body.hull.cells());
            body.hull.recheck();
            if !body.hull.loose {
                body.waited = None;
            }
        }
        let due = |slot: &Slot| slot.body.as_ref().is_some_and(|b| b.parts);
        if !self.slots.iter().any(due) {
            return;
        }
        let turn = |slot: &mut Slot| {
            if !due(slot) {
                return None;
            }
            let body = slot.body.as_mut()?;
            let mut damage = Damage::default();
            let helm = body.helm;
            body.hull.separate(MIN_PART, helm, &mut damage);
            let whole =
                damage.severed.is_empty() && damage.debris.is_empty() && damage.fallen.is_empty();
            (!whole).then_some((body.id, damage))
        };
        let mut split: Vec<(u64, Damage)> = if parallel {
            self.slots.par_iter_mut().filter_map(turn).collect()
        } else {
            self.slots.iter_mut().filter_map(turn).collect()
        };
        split.sort_unstable_by_key(|s| s.0);
        for (id, damage) in split {
            let at = self.live.binary_search_by_key(&id, |l| l.0).unwrap();
            let handle = self.handle(self.live[at].1);
            let parts = self.take_damage(handle, damage.severed);
            let debris = damage.debris.into_iter().map(|b| (handle, b));
            self.wreckage.debris.extend(debris);
            let fallen = damage.fallen.into_iter();
            self.wreckage
                .fallen
                .extend(fallen.map(|(key, blocks)| (handle, key, blocks)));
            if !parts.is_empty() {
                self.wreckage.splits.push((handle, parts));
            }
        }
    }

    /// Takes the bodies out of their slots into groups, so that no two groups can touch this tick.
    /// Pairs that are close but belong to different groups stay in `plan.near`.
    fn group(&mut self, plan: &mut Plan, env: &Env, parallel: bool) {
        let (live, slots, terrain) = (&self.live, &mut self.slots, &self.terrain);
        let memory = &mut self.memory;
        let mut recall = |ids: (u64, u64)| {
            let at = memory.binary_search_by_key(&ids, |m| m.0).ok()?;
            Some(std::mem::take(&mut memory[at].1))
        };
        plan.near.clear();
        plan.met.clear();
        plan.speed.clear();
        plan.limit.clear();
        for (i, &(id, _)) in live.iter().enumerate() {
            let state = recall((id, GROUND)).unwrap_or_default();
            plan.near.push((i, FIXED, state));
            let body = slots[live[i].1].body.as_deref().unwrap();
            let speed = body.expected_speed(env).min(MAX_SPEED);
            plan.speed.push(speed);
            plan.limit.push(limit(speed));
        }
        plan.root.clear();
        plan.root.extend(0..live.len());
        // Ships that can meet share their fastest speed, which may bring more ships within reach.
        loop {
            for ((&(_, slot), near), &limit) in live.iter().zip(&mut plan.near).zip(&plan.limit) {
                let body = slots[slot].body.as_deref_mut().unwrap();
                let [lo, hi] = body.aabb();
                let (lo, hi) = (lo - reach(limit), hi + reach(limit));
                if !body.ground.covers(lo, hi) {
                    body.ground.cut(terrain, lo - SPARE, hi + SPARE);
                    near.2.new_copy();
                }
            }
            let body = |i: usize| slots[live[i].1].body.as_deref().unwrap();
            plan.sweep_boxes(|i| body(i).aabb());
            for at in 0..plan.fresh.len() {
                let (i, j) = plan.fresh[at];
                // The body with fewer surface blocks supplies the balls: less work for the same answer.
                // A pair that met before keeps its order, and with it its contacts.
                let ids = (live[i].0, live[j].0);
                let entry = if let Some(state) = recall(ids) {
                    (i, j, state)
                } else if let Some(state) = recall((ids.1, ids.0)) {
                    (j, i, state)
                } else if body(j).hull.surface_blocks < body(i).hull.surface_blocks {
                    (j, i, PairState::default())
                } else {
                    (i, j, PairState::default())
                };
                plan.near.push(entry);
            }
            let limits = &plan.limit;
            // Brick lists reach further than this tick needs, so that they last for some more. Whether
            // two ships can meet now is a narrower question.
            let refresh = |(a, b, state): &mut (usize, usize, PairState)| {
                let needed = (limits[*a] + limits.get(*b).unwrap_or(&0.0)) * TICK * 1.01;
                let other = (*b != FIXED).then(|| body(*b));
                if state.slack < needed {
                    state.find_bricks(body(*a), other, needed * 1.5);
                }
                state.meets = !state.bricks.is_empty()
                    && other.is_some_and(|b| state.can_meet(body(*a), b, needed));
            };
            if parallel {
                plan.near.par_iter_mut().for_each(refresh);
            } else {
                plan.near.iter_mut().for_each(refresh);
            }
            for (a, b, _) in plan.near.iter().filter(|p| p.2.meets) {
                let (a, b) = (root(&mut plan.root, *a), root(&mut plan.root, *b));
                let (a, b) = (a.min(b), a.max(b));
                plan.root[b] = a;
                plan.speed[a] = plan.speed[a].max(plan.speed[b]);
            }
            let mut grown = false;
            for i in 0..live.len() {
                let limit = limit(plan.speed[root(&mut plan.root, i)]);
                grown |= limit > plan.limit[i];
                plan.limit[i] = limit;
            }
            if !grown {
                break;
            }
        }
        // Whoever is not remembered by now has parted.
        for (_, mut state) in self.memory.drain(..) {
            state.end(&mut self.ledger);
        }
        plan.count = 0;
        plan.place.clear();
        for (i, &(_, slot)) in live.iter().enumerate() {
            let r = root(&mut plan.root, i);
            let at = if r == i {
                if plan.count == plan.groups.len() {
                    plan.groups.push(Group::default());
                }
                plan.groups[plan.count].reset();
                plan.groups[plan.count].budget = self.budget;
                plan.count += 1;
                plan.count - 1
            } else {
                plan.place[r].0
            };
            let group = &mut plan.groups[at];
            plan.place.push((at, group.slots.len()));
            group.slots.push(slot);
        }
        let (groups, place) = (&mut plan.groups, &plan.place);
        plan.near.retain_mut(|(a, b, state)| {
            let ids = (live[*a].0, live.get(*b).map_or(GROUND, |l| l.0));
            let (at, a) = place[*a];
            let b = match place.get(*b) {
                Some(&(other, _)) if other != at => return true,
                Some(&(_, b)) => b,
                None => FIXED,
            };
            groups[at].pairs.push(Pair {
                ids,
                a,
                b,
                state: std::mem::take(state),
                braced: (0.0, 0.0),
                crushed: 0,
            });
            false
        });
        for (i, &(_, slot)) in self.live.iter().enumerate() {
            self.slots[slot].body.as_mut().unwrap().limit = plan.limit[i];
        }
        for group in &mut plan.groups[..plan.count] {
            let slots = &mut self.slots;
            let take = |&i: &usize| slots[i].body.take().unwrap();
            group.bodies.extend(group.slots.iter().map(take));
            let edges = group.bodies.iter().map(|b| !b.ground.is_whole());
            group.edge.extend(edges);
        }
    }

    /// Hash of everything that decides the future. It does not depend on slots or on the order in which
    /// ships were made. Like every [`Digested`] type it names all fields, so none can be forgotten.
    pub fn state_hash(&self) -> u64 {
        let Self {
            env,
            terrain,
            budget,
            characters,
            tick,
            memory,
            live,
            // Empty between ticks.
            waiting: _,
            ids,
            granted,
            most_ships,
            // Made anew in every tick.
            queue: _,
            parked,
            fault,
            // Decided by the above: bodies are hashed by id, slots are only storage.
            slots: _,
            free: _,
            // Reports about the past, never read again.
            stats: _,
            wreckage: _,
            ledger: _,
            bad_states: _,
            reported: _,
            // Memory and threads.
            plan: _,
            pool: _,
            near: _,
            news: _,
            changes: _,
        } = self;
        let d = &mut Digest::default();
        (*tick, terrain).digest(d);
        env.digest(d);
        live.len().digest(d);
        self.bodies().for_each(|(_, b)| (b, &b.ground).digest(d));
        (parked.len(), fault.is_some(), *budget).digest(d);
        parked.iter().for_each(|(_, b)| b.digest(d));
        granted.digest(d);
        most_ships.digest(d);
        for body in self
            .bodies()
            .map(|b| b.1)
            .chain(parked.iter().map(|p| &*p.1))
        {
            body.hull.trace().digest(d);
        }
        ids.iter().for_each(|b| (b.start, b.end).digest(d));
        memory.digest(d);
        for c in characters {
            let Character {
                aboard,
                grounded,
                pos,
                vel,
                wish,
                jump,
            } = c;
            // Which slot a ship has is chance; its id is not.
            let ship = aboard.and_then(|h| self.get(h));
            (ship.map_or(GROUND, |b| b.id), *grounded, *jump).digest(d);
            (*pos, *vel, *wish).digest(d);
        }
        d.0
    }
}

fn root(group: &mut [usize], mut i: usize) -> usize {
    while group[i] != i {
        group[i] = group[group[i]];
        i = group[i];
    }
    i
}

impl Plan {
    /// Sweeps along x for ships whose boxes, widened by what their limits allow, overlap: one can only
    /// meet those whose box has begun and not yet ended. Pairs that are new land in `fresh`.
    fn sweep_boxes(&mut self, bounds: impl Fn(usize) -> [DVec3; 2]) {
        self.boxes.clear();
        self.boxes
            .extend(self.limit.iter().enumerate().map(|(i, l)| {
                let ([lo, hi], reach) = (bounds(i), l * TICK + 1.0);
                [lo - reach, hi + reach]
            }));
        self.sweep.clear();
        self.sweep.extend(0..self.boxes.len());
        let boxes = &self.boxes;
        let start = |i: usize| boxes[i][0].x;
        self.sweep
            .sort_unstable_by(|&i, &j| start(i).total_cmp(&start(j)).then(i.cmp(&j)));
        self.open.clear();
        self.fresh.clear();
        for &i in &self.sweep {
            let [lo, hi] = boxes[i];
            self.open.retain(|&j| boxes[j][1].x >= lo.x);
            for &j in &self.open {
                let [low, high] = boxes[j];
                if low.y <= hi.y && lo.y <= high.y && low.z <= hi.z && lo.z <= high.z {
                    self.fresh.push((i.min(j), i.max(j)));
                }
            }
            self.open.push(i);
        }
        let met = &self.met;
        self.fresh.retain(|p| met.binary_search(p).is_err());
        self.fresh.sort_unstable();
        self.met.extend(&self.fresh);
        self.met.sort_unstable();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::group::tests::SABOTAGE;
    use crate::scenery::{empty_sky, palette, solid_box};

    fn ship(size: [i32; 3], pos: DVec3, vel: DVec3) -> Box<Body> {
        let hull = Hull::build(&solid_box(size), palette()).unwrap();
        let mut body = Body::new(hull, DVec3::ZERO, DQuat::IDENTITY);
        (body.pos, body.vel) = (pos, vel);
        Box::new(body)
    }

    /// A step that goes wrong in the middle of a crash shows nothing of it, not half the damage. The host
    /// builds the world again from the tick before.
    #[test]
    fn a_failed_step_publishes_nothing() {
        let env = Env {
            gravity: 0.0,
            air_density: 0.0,
            ..Env::default()
        };
        let mut world = crate::scenery::world(empty_sky(), env, 1);
        let ram = ship([12, 6, 6], -DVec3::X * 40.0, DVec3::X * 200.0);
        world.insert(1, ram).unwrap();
        let wall = ship([12, 12, 12], DVec3::new(0.0, 3.0, 0.0), DVec3::ZERO);
        world.insert(2, wall).unwrap();
        let far = ship([4; 3], DVec3::Y * 500.0, DVec3::ZERO);
        world.insert(3, far).unwrap();
        SABOTAGE.set(true);
        let mut last = Vec::new();
        let fault = loop {
            last.clear();
            for (_, b) in world.bodies() {
                last.push((b.record(world.tick()).unwrap(), b.hull().clone()));
            }
            if let Err(fault) = world.step() {
                break fault;
            }
            assert!(world.wreckage.blocks.is_empty());
        };
        SABOTAGE.set(false);
        assert_eq!(fault.ships, [1, 2], "the bystander is not blamed");
        assert_eq!(world.bodies().count(), 0);
        assert!(world.wreckage.blocks.is_empty() && world.wreckage.terrain.is_empty());
        assert_eq!(world.step(), Err(fault));
        let late = ship([1; 3], DVec3::ZERO, DVec3::ZERO);
        assert_eq!(world.insert(9, late), Err(Unwelcome::Spent));

        // From what the host has, the crash happens in full, and the books balance.
        let mut world = crate::scenery::world(empty_sky(), env, 1);
        for (record, hull) in last {
            let body = record.restore(hull, &[]).unwrap();
            world.insert(record.id, body).unwrap();
        }
        let energy = |w: &World| w.bodies().map(|(_, b)| b.kinetic_energy()).sum::<f64>();
        let before = energy(&world);
        for _ in 0..10 {
            world.step().unwrap();
        }
        let l = world.ledger;
        assert!(l.broken > 0.0);
        let now = energy(&world) + l.crushing + l.heat + l.debris + l.limited;
        assert!((now / before - 1.0).abs() < 1e-9);
    }

    /// What [`World::edit_terrain`] leaves of the memory of the ground: each cell asks each ship.
    fn one_by_one(world: &World, cells: &[([i32; 3], Ground)]) -> Vec<(u64, u64, u64)> {
        let ground = world.memory.iter().filter(|(ids, _)| ids.1 == GROUND);
        let ask = |(ids, state): &((u64, u64), PairState)| {
            let mut left = PairState::default();
            (left.slack, left.travel) = (state.slack, state.travel);
            let (_, body) = world.bodies().find(|(_, b)| b.id() == ids.0).unwrap();
            let [lo, hi] = body.aabb();
            for (at, to) in cells {
                let was = world.terrain.get(*at);
                if was != *to {
                    let low = DVec3::from_array(at.map(f64::from));
                    let away = (low - hi).max(lo - low - 1.0).max(DVec3::ZERO).length();
                    left.ground_changed(away, was == Ground::Empty);
                }
            }
            (ids.0, left.slack.to_bits(), left.travel.to_bits())
        };
        ground.map(ask).collect()
    }

    fn remembered(world: &World) -> Vec<(u64, u64, u64)> {
        let ground = world.memory.iter().filter(|(ids, _)| ids.1 == GROUND);
        let told =
            |(ids, s): &((u64, u64), PairState)| (ids.0, s.slack.to_bits(), s.travel.to_bits());
        ground.map(told).collect()
    }

    fn calm() -> Env {
        Env {
            gravity: 0.0,
            air_density: 0.0,
            ..Env::default()
        }
    }

    /// Found in review: the only new cell lies exactly as far away as the ship's list of bricks reaches.
    #[test]
    fn a_cell_exactly_at_the_reach_counts() {
        let ground = crate::scenery::terrain([-16; 3], [16; 3], |_| false);
        let mut world = World::new(ground, calm(), 1);
        let at = DVec3::new(2.0036250000000004, 0.0, 0.0);
        world.insert(1, ship([4; 3], at, DVec3::Y * 28.25)).unwrap();
        world.step().unwrap();
        assert_eq!(
            world.memory[0].1.slack, 4.0036249999999995,
            "another case than meant"
        );
        let cells = [([-8, 1, 0], Ground::Soft)];
        let should = one_by_one(&world, &cells);
        assert_eq!(f64::from_bits(should[0].1), f64::NEG_INFINITY);
        world.edit_terrain(&cells).unwrap();
        assert_eq!(remembered(&world), should);
    }

    /// Whatever is skipped, no ship misses a change that concerns it: not one tilted, and not where a cell
    /// lies at the very edge of what it minds or one rounding beside it.
    #[test]
    fn no_ship_misses_a_change_of_the_ground() {
        let mut state = 3u64;
        let mut roll = move || {
            state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
            let x = (state ^ state >> 30).wrapping_mul(0xbf58_476d_1ce4_e5b9);
            (x ^ x >> 27) as u32 as f64 / u32::MAX as f64
        };
        let mut edges = 0;
        for round in 0..3000 {
            let ground = crate::scenery::terrain([-32; 3], [32; 3], |c| c[1] == -30);
            let mut world = World::new(ground, calm(), 1);
            for id in 1..=3 {
                let at = [(); 3].map(|_| (roll() - 0.5) * 50.0);
                let mut body = ship([6, 3, 4], DVec3::from_array(at), DVec3::ZERO);
                if roll() < 0.7 {
                    let turn = [(); 4].map(|_| roll() - 0.5);
                    body.rot = DQuat::from_array(turn).normalize();
                }
                world.insert(id, body).unwrap();
            }
            world.env.crushing = false;
            world.step().unwrap();
            let n = [1, 2, 30, 200][(roll() * 3.999) as usize];
            let cells: Vec<([i32; 3], Ground)> = (0..n)
                .map(|_| {
                    let at = [(); 3].map(|_| (roll() * 63.0) as i32 - 32);
                    (at, [Ground::Soft, Ground::Empty][(roll() * 1.3) as usize])
                })
                .collect();
            // Often straight along x from the first ship, where only that distance counts.
            let mut cells = cells;
            if roll() < 0.7 {
                let middle = world.bodies().next().unwrap().1.pos.floor();
                (cells[0].0[1], cells[0].0[2]) = (middle.y as i32, middle.z as i32);
            }
            // Each ship minds exactly as far as one of the cells is away, or a rounding more or less.
            let boxes: Vec<(u64, [DVec3; 2])> =
                world.bodies().map(|(_, b)| (b.id(), b.aabb())).collect();
            for (ids, state) in world.memory.iter_mut().filter(|(ids, _)| ids.1 == GROUND) {
                let [lo, hi] = boxes.iter().find(|b| b.0 == ids.0).unwrap().1;
                let low = DVec3::from_array(cells[0].0.map(f64::from));
                let away = (low - hi).max(lo - low - 1.0).max(DVec3::ZERO).length();
                let near = |v: f64, k: f64| {
                    if k < 0.4 {
                        v
                    } else if k < 0.7 {
                        v.next_up()
                    } else {
                        v.next_down()
                    }
                };
                state.slack = near(away - 3.0, roll());
                state.travel = near((away - 3.0).max(0.0), roll());
                edges += (away <= state.slack + 3.0) as u32;
            }
            let should = one_by_one(&world, &cells);
            world.edit_terrain(&cells).unwrap();
            assert_eq!(remembered(&world), should, "round {round}");
        }
        assert!(edges > 1000, "{edges}");
    }

    /// Ships crash, ground is dug, changed, sent and taken away, and some have to wait. After every tick the
    /// copy that each ship has of the ground is the ground, those of ships that wait included.
    #[test]
    fn every_ship_has_the_ground_as_it_is() {
        let mut state = 9u64;
        let mut roll = move |n: i32| {
            state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
            let x = (state ^ state >> 30).wrapping_mul(0xbf58_476d_1ce4_e5b9);
            ((x ^ x >> 27) % n as u64) as i32
        };
        let (mut dug, mut waited, mut both) = (0, 0, 0);
        for round in 0..3 {
            let mut world = World::new(Terrain::unknown(-1..3, 1e6).unwrap(), Env::default(), 1);
            let slab =
                |at: [i32; 3]| Cells::All([Ground::Soft, Ground::Empty][(at[1] >= 0) as usize]);
            let mut all = Vec::new();
            for x in -4..4 {
                for y in -1..3 {
                    for z in -3..3 {
                        all.push(([x, y, z], Some(slab([x, y, z]))));
                    }
                }
            }
            world.send_ground(&all).unwrap();
            for id in 1..=4 {
                let at = [roll(60) - 30, 4 + roll(12), roll(30) - 15];
                let at = DVec3::from_array(at.map(f64::from));
                let down = DVec3::new(roll(40) as f64 - 20.0, -(roll(90) as f64), 0.0);
                world.insert(id, ship([4, 3, 4], at, down)).unwrap();
            }
            for tick in 0..25 {
                if roll(3) == 0 {
                    // Close to where the ships are.
                    let at = [roll(4) - 2, roll(3) - 1, roll(4) - 2];
                    let gone = roll(3) == 0;
                    let entry = (at, (!gone).then(|| slab(at)));
                    world.send_ground(&[entry]).unwrap();
                }
                let cells: Vec<_> = (0..roll(4))
                    .map(|_| {
                        let at = [roll(60) - 30, roll(6) - 3, roll(30) - 15];
                        (
                            at,
                            [Ground::Empty, Ground::Soft, Ground::Hard][roll(3) as usize],
                        )
                    })
                    .collect();
                world.edit_terrain(&cells).unwrap();
                // Now and then a blow that nobody could foresee.
                if roll(3) == 0 {
                    let (_, b) = world.bodies().next().unwrap();
                    let corner = b.aabb()[0] - DVec3::X * 8.0;
                    let ram = ship([6; 3], corner, DVec3::X * 600.0);
                    world.insert(100 + tick, ram).unwrap();
                }
                let place = |b: &Body| (b.id(), b.pos, b.rot);
                let before: Vec<_> = world.bodies().map(|(_, b)| place(b)).collect();
                world.step().unwrap();
                for (_, b) in world.bodies().filter(|(_, b)| !before.contains(&place(b))) {
                    let [lo, hi] = b.aabb();
                    let known = b.ground.is_known(&world.terrain, lo, hi);
                    assert!(known, "round {round}, tick {tick}: {} is at {lo}", b.id());
                }
                dug += world.wreckage.terrain.len();
                waited += world.stats.waiting;
                both += (world.stats.waiting > 0 && !world.wreckage.terrain.is_empty()) as u32;
                for (_, body) in world.bodies() {
                    let when = format!("round {round}, tick {tick}, ship {}", body.id());
                    crate::ground::tests::check(&body.ground, &world.terrain, &when);
                }
            }
        }
        assert!(
            dug > 100 && waited > 20 && both > 2,
            "{dug} {waited} {both}"
        );
    }
}
