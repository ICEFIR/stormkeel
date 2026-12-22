//! A request is one line of JSON, then the raw little-endian `f64` numbers it announces.

use std::collections::BTreeMap;
use std::io::{BufRead, Read};

use glam::DVec3;
use serde::Deserialize;

use crate::limits::WIDE;

const POINT: usize = 24;
const CHUNK: usize = POINT << 13;
const EARLY: &str = "bad request: the numbers end too early";
const LONGEST_HEADER: u64 = 1 << 28;

#[derive(Deserialize)]
pub struct Request {
    /// Points that follow, as the sender counts them. A mismatch is refused before anyone waits for numbers.
    pub points: usize,
    #[serde(flatten)]
    pub check: Check,
}

#[derive(Deserialize)]
#[serde(tag = "check", rename_all = "lowercase", deny_unknown_fields)]
pub enum Check {
    /// `sets` of solids, each against the same `others`, all standing where they are. Solids come as runs of equal
    /// ones: (how many, faces, corners per face).
    Poses { sets: Vec<Vec<[usize; 3]>>, others: Vec<[usize; 3]> },
    /// Outward `triangles` that a mesh draws, and the solids it says are behind them.
    Drawn { solids: Vec<[usize; 3]>, triangles: usize },
    Motion {
        nodes: Vec<NodeSpec>,
        tracks: BTreeMap<String, Vec<[f64; 2]>>,
        stretches: Vec<[f64; 2]>,
        /// A node that is not always there: the first and last frame of every time that it is.
        shown: BTreeMap<String, Vec<[f64; 2]>>,
        meshes: Vec<(String, Vec<[usize; 3]>)>,
        /// Nodes that change their shape: at rising frames the mesh they are then, straight in between.
        shapes: BTreeMap<String, Vec<(f64, String)>>,
        /// Two parts that must touch, first and last frame, and how deep they may enter one another then.
        allowed: Vec<(String, String, f64, f64, f64)>,
        /// Nodes that are liquid, and the parts that may dip into each.
        liquids: BTreeMap<String, Vec<String>>,
    },
    /// Boxes carried by nodes against `fixed` boxes, over every pose inside `ranges`.
    Certify {
        nodes: Vec<NodeSpec>,
        ranges: BTreeMap<String, [f64; 2]>,
        parts: Vec<(String, usize)>,
        fixed: usize,
        frame: Option<String>,
        gap: f64,
    },
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct NodeSpec {
    pub name: String,
    pub parent: Option<String>,
    pub mesh: Option<String>,
    pub at: [f64; 3],
    pub scale: [f64; 3],
    pub axis: String,
    pub travel: bool,
    pub slide: Option<[f64; 3]>,
    pub effect: bool,
    pub aim: String,
    pub aim_axis: f64,
}

/// The next request, or `None` at the end of the input.
pub fn request(from: &mut impl BufRead) -> Result<Option<Request>, String> {
    let mut line = Vec::new();
    from.by_ref().take(LONGEST_HEADER).read_until(b'\n', &mut line).map_err(|e| format!("cannot read the request: {e}"))?;
    if line.is_empty() {
        return Ok(None);
    }
    serde_json::from_slice(&line).map(Some).map_err(|e| format!("bad request: {e}"))
}

/// The numbers behind a request, read piece by piece so that a big hull never has to fit in memory as it came.
pub struct Numbers<R> {
    from: R,
    bytes: Vec<u8>,
    next: usize,
    left: usize,
}

impl<R: Read> Numbers<R> {
    pub fn new(from: R, sent: usize, points: Option<usize>) -> Result<Self, String> {
        let left = points.and_then(|n| n.checked_mul(POINT)).ok_or("bad request: more numbers than a computer can hold")?;
        if points != Some(sent) {
            return Err(format!("bad request: {sent} points are sent, but the pieces need {}", points.unwrap_or(0)));
        }
        Ok(Self { from, bytes: Vec::new(), next: 0, left })
    }

    pub fn point(&mut self) -> Result<DVec3, String> {
        if self.next == self.bytes.len() {
            let size = self.left.min(CHUNK);
            self.bytes.resize(size, 0);
            self.from.read_exact(&mut self.bytes).map_err(|_| EARLY.to_string())?;
            self.left -= size;
            self.next = 0;
        }
        let raw: &[u8; POINT] = self.bytes.get(self.next..self.next + POINT).and_then(|b| b.try_into().ok()).ok_or(EARLY)?;
        self.next += POINT;
        let at = |k: usize| f64::from_le_bytes([raw[k], raw[k + 1], raw[k + 2], raw[k + 3], raw[k + 4], raw[k + 5], raw[k + 6], raw[k + 7]]);
        let p = DVec3::new(at(0), at(8), at(16));
        if p.abs().cmple(DVec3::splat(WIDE)).all() { Ok(p) } else { Err(format!("point {p} is not within {WIDE} blocks of the origin")) }
    }
}
