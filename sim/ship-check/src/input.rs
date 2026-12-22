//! A request is one line of JSON, then the raw little-endian `f64` numbers it announces.

use std::collections::BTreeMap;
use std::io::{BufRead, Read};

use glam::DVec3;
use serde::Deserialize;

use crate::chain::WIDE;

/// Farther out than this, rounding could rival the tolerances.
const FARTHEST: f64 = WIDE;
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
    /// `sets` of triangles, each against the same `others`. The sets stay in memory, the others stream by.
    Crossings {
        sets: Vec<usize>,
        others: usize,
        /// Which side is moved a hair off the grid: the others, or else the sets.
        nudge_others: bool,
    },
    /// Meshes as runs of equal solids: (how many, faces, corners per face).
    Motion {
        nodes: Vec<NodeSpec>,
        tracks: BTreeMap<String, Vec<[f64; 2]>>,
        stretches: Vec<[f64; 2]>,
        /// (stretch, node, from, to): the node is only there between these two frames.
        shown: Vec<(usize, String, f64, f64)>,
        meshes: Vec<(String, Vec<[usize; 3]>)>,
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
        if p.abs().cmple(DVec3::splat(FARTHEST)).all() { Ok(p) } else { Err(format!("bad request: point {p} is not within {FARTHEST:e} blocks")) }
    }
}
