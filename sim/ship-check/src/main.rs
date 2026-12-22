//! Checks that the moving parts of a ship model touch nothing. A tool for building ships; the game never runs it.
//!
//! `ship-check [--threads N] [--serve] < requests > answers`. Each request is a line of JSON and the numbers it
//! announces (`input.rs`); each answer is one line of JSON. Whoever sends them is `scripts/ship_parts/ship_check.py`.
//! With `--serve` the program ends as soon as its input closes, also in the middle of a check, so it never outlives
//! the script that asked.

mod certify;
mod crossings;
mod input;
mod joints;
mod motion;
#[cfg(test)]
mod random;
mod reach;
mod solids;
mod tree;
mod work;

use std::collections::BTreeMap;
use std::io::{BufRead, Write, stdin, stdout};
use std::process::{ExitCode, exit};

use input::{Numbers, Request};
use joints::{Nodes, Tracks};
use tree::Aabb;

/// Few enough to run beside other work without asking.
const THREADS: usize = 2;

fn total(counts: impl IntoIterator<Item = usize>, each: usize) -> Option<usize> {
    counts.into_iter().try_fold(0usize, |n, k| n.checked_add(k))?.checked_mul(each)
}

fn json(value: impl serde::Serialize) -> Result<String, String> {
    serde_json::to_string(&value).map_err(|e| format!("cannot write the answer: {e}"))
}

/// A request whose numbers have all been read.
type Check = Box<dyn FnOnce() -> Result<String, String>>;

fn prepare(request: Request, from: &mut impl BufRead, threads: usize) -> Result<Check, String> {
    match request {
        Request::Crossings { sets, others, nudge_others } => {
            let count = total(sets.iter().copied().chain([others]), 3);
            let found = crossings::count(&sets, others, nudge_others, &mut Numbers::new(from, count)?, threads)?;
            Ok(Box::new(move || json(found)))
        }
        Request::Motion { nodes, tracks, stretches, shown, meshes } => {
            let sizes = meshes.iter().flat_map(|(_, runs)| runs).map(|[n, faces, around]| n.checked_mul(*faces)?.checked_mul(*around));
            let count = sizes.collect::<Option<Vec<usize>>>().and_then(|s| total(s, 1));
            let mut numbers = Numbers::new(from, count)?;
            let meshes = meshes.into_iter().map(|(name, runs)| Ok((name, solids::Solids::read(&runs, &mut numbers)?))).collect::<Result<_, String>>()?;
            let nodes = Nodes::new(nodes)?;
            let tracks = Tracks::new(&nodes, tracks)?;
            let mut seen = BTreeMap::new();
            for (stretch, node, from, to) in shown {
                seen.insert((stretch, nodes.find(&node)?), (from, to));
            }
            let moves = motion::Moves { nodes, tracks, meshes, stretches, shown: seen };
            Ok(Box::new(move || json(moves.check(threads)?)))
        }
        Request::Certify { nodes, ranges, parts, fixed, frame, gap } => {
            let mut numbers = Numbers::new(from, total(parts.iter().map(|p| p.1).chain([fixed]), 2))?;
            let mut boxes = |n: usize| (0..n).map(|_| Ok(Aabb { lo: numbers.point()?, hi: numbers.point()? })).collect::<Result<Vec<_>, String>>().and_then(certify::Boxes::new);
            let parts = parts.into_iter().map(|(name, n)| Ok((name, boxes(n)?))).collect::<Result<_, String>>()?;
            let fixed = boxes(fixed)?;
            let (swept, range) = certify::Swept::new(&Nodes::new(nodes)?, ranges, parts, fixed, frame.as_deref(), gap)?;
            Ok(Box::new(move || json(swept.certify(range, threads))))
        }
    }
}

/// Waits for more input and leaves the program when there will be none.
fn until_closed() {
    if stdin().lock().fill_buf().is_ok_and(|more| !more.is_empty()) {
        return;
    }
    exit(0);
}

fn run() -> Result<(), String> {
    let (mut threads, mut serve) = (THREADS, false);
    let mut args = std::env::args().skip(1);
    while let Some(arg) = args.next() {
        match arg.as_str() {
            "--serve" => serve = true,
            "--threads" => threads = args.next().and_then(|n| n.parse().ok()).filter(|n| (1..=256).contains(n)).ok_or("--threads needs a number from 1 to 256")?,
            _ => return Err(format!("unknown argument {arg:?}; usage: ship-check [--threads N] [--serve] < requests")),
        }
    }
    loop {
        let check = {
            let mut from = stdin().lock();
            match input::request(&mut from)? {
                Some(request) => prepare(request, &mut from, threads)?,
                None => return Ok(()),
            }
        };
        let watch = serve.then(|| std::thread::spawn(until_closed));
        let answer = check()?;
        let mut out = stdout().lock();
        writeln!(out, "{answer}").and_then(|()| out.flush()).map_err(|e| format!("cannot write the answer: {e}"))?;
        if let Some(w) = watch {
            w.join().map_err(|_| "lost the input")?;
        }
    }
}

fn main() -> ExitCode {
    match run() {
        Ok(()) => ExitCode::SUCCESS,
        Err(why) => {
            eprintln!("ship-check: {why}");
            ExitCode::from(2)
        }
    }
}
