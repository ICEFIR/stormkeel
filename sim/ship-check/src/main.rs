//! Checks that the moving parts of a ship model touch nothing. A tool for building ships; the game never runs it.
//!
//! `ship-check [--threads N] [--serve SIM] < requests > answers`. Each request is a line of JSON and the numbers it
//! announces (`input.rs`); each answer is one line of JSON. Whoever sends them is `scripts/ship_parts/ship_check.py`.
//! With `--serve SIM` the program first says `ready` if it was built from the sources in that folder and stops with
//! exit code 3 if not. It ends as soon as its input closes, also in the middle of a check, so it never outlives the
//! script that asked.

mod certify;
mod chain;
mod input;
mod joints;
mod limits;
mod motion;
#[cfg(test)]
mod random;
mod reach;
mod solids;
mod sources;
mod tree;
mod work;

use std::collections::HashMap;
use std::io::{BufRead, Write, stdin, stdout};
use std::process::{ExitCode, exit};

use glam::DVec3;
use input::{Check, Numbers, Request};
use joints::{Nodes, Tracks};
use tree::Aabb;

/// Few enough to run beside other work without asking.
const THREADS: usize = 2;

fn total(counts: impl IntoIterator<Item = usize>, each: usize) -> Option<usize> {
    counts.into_iter().try_fold(0usize, |n, k| n.checked_add(k))?.checked_mul(each)
}

/// Points in these runs of solids.
fn needed<'a>(runs: impl Iterator<Item = &'a [usize; 3]>) -> Option<usize> {
    let sizes: Option<Vec<usize>> = runs.map(|[n, faces, around]| n.checked_mul(*faces)?.checked_mul(*around)).collect();
    total(sizes?, 1)
}

fn json(value: impl serde::Serialize) -> Result<String, String> {
    serde_json::to_string(&value).map_err(|e| format!("cannot write the answer: {e}"))
}

#[derive(serde::Serialize)]
struct Found<T> {
    found: Vec<T>,
}

/// How many drawn triangles have no solid behind them.
#[derive(serde::Serialize)]
struct Bare {
    bare: usize,
}

/// A request whose numbers have all been read.
type Job = Box<dyn FnOnce() -> Result<String, String>>;

fn prepare(Request { points, check }: Request, from: &mut impl BufRead, threads: usize) -> Result<Job, String> {
    match check {
        Check::Poses { sets, others } => {
            let mut numbers = Numbers::new(from, points, needed(sets.iter().flatten().chain(&others)))?;
            let sets = sets.iter().map(|runs| solids::Solids::read(runs, &mut numbers)).collect::<Result<Vec<_>, _>>()?;
            let others = solids::Solids::read(&others, &mut numbers)?;
            if sets.is_empty() || sets.iter().chain([&others]).any(|s| s.boxes.is_empty()) {
                return Err("a pose without solids, which nothing could touch".into());
            }
            Ok(Box::new(move || json(Found { found: work::each(threads, sets.len(), |i| motion::share_volume(&sets[i], &others)) })))
        }
        Check::Drawn { solids, triangles } => {
            let count = needed(solids.iter()).and_then(|n| n.checked_add(triangles.checked_mul(3)?));
            let mut numbers = Numbers::new(from, points, count)?;
            let solids = solids::Solids::read(&solids, &mut numbers)?;
            let drawn = (0..triangles).map(|_| Ok([numbers.point()?, numbers.point()?, numbers.point()?])).collect::<Result<Vec<_>, String>>()?;
            Ok(Box::new(move || {
                let parts: Vec<&[[DVec3; 3]]> = drawn.chunks(4096).collect();
                json(Bare { bare: work::each(threads, parts.len(), |i| parts[i].iter().filter(|t| !solids.back(t)).count()).iter().sum() })
            }))
        }
        Check::Motion { nodes, tracks, stretches, shown, meshes, shapes, allowed, liquids } => {
            let mut numbers = Numbers::new(from, points, needed(meshes.iter().flat_map(|(_, runs)| runs)))?;
            let mut meshes = meshes.into_iter().map(|(name, runs)| Ok((name, solids::Solids::read(&runs, &mut numbers)?))).collect::<Result<HashMap<_, _>, String>>()?;
            let nodes = Nodes::new(nodes)?;
            let tracks = Tracks::new(&nodes, tracks)?;
            let shown = shown.into_iter().map(|(node, times)| Ok((nodes.find(&node)?, times))).collect::<Result<_, String>>()?;
            let shapes = shapes.into_iter().map(|(node, keys)| {
                let keys = keys.into_iter().map(|(t, mesh)| Ok((t, meshes.remove(&mesh).ok_or_else(|| format!("shape {mesh:?} is missing or used twice"))?))).collect::<Result<_, String>>()?;
                Ok((nodes.find(&node)?, solids::Solids::changing(keys).map_err(|why| format!("part {node:?}: {why}"))?))
            });
            let shapes = shapes.collect::<Result<_, String>>()?;
            let allowed = allowed.into_iter().map(|(a, b, from, to, deep)| Ok(motion::Allowed { parts: [nodes.find(&a)?, nodes.find(&b)?], from, to, deep })).collect::<Result<_, String>>()?;
            let liquids = liquids.into_iter().map(|(node, dips)| Ok((nodes.find(&node)?, dips.iter().map(|n| nodes.find(n)).collect::<Result<_, String>>()?))).collect::<Result<_, String>>()?;
            let moves = motion::Moves { nodes, tracks, meshes, stretches, shown, shapes, allowed, liquids };
            Ok(Box::new(move || json(moves.check(threads)?)))
        }
        Check::Certify { nodes, ranges, parts, fixed, frame, gap } => {
            let mut numbers = Numbers::new(from, points, total(parts.iter().map(|p| p.1).chain([fixed]), 2))?;
            let mut boxes = |n: usize| (0..n).map(|_| Ok(Aabb { lo: numbers.point()?, hi: numbers.point()? })).collect::<Result<Vec<_>, String>>().and_then(certify::Boxes::new);
            let parts = parts.into_iter().map(|(name, n)| Ok((name, boxes(n)?))).collect::<Result<_, String>>()?;
            let fixed = boxes(fixed)?;
            let (swept, range) = certify::Swept::new(Nodes::new(nodes)?, ranges, parts, fixed, frame.as_deref(), gap)?;
            Ok(Box::new(move || json(swept.certify(range, threads)?)))
        }
    }
}

fn say(line: &str) -> Result<(), String> {
    let mut out = stdout().lock();
    writeln!(out, "{line}").and_then(|()| out.flush()).map_err(|e| format!("cannot write the answer: {e}"))
}

/// Waits for more input and leaves the program when there will be none.
fn until_closed() {
    if stdin().lock().fill_buf().is_ok_and(|more| !more.is_empty()) {
        return;
    }
    exit(0);
}

fn run() -> Result<(), String> {
    let (mut threads, mut serve) = (THREADS, None);
    let mut args = std::env::args().skip(1);
    while let Some(arg) = args.next() {
        match arg.as_str() {
            "--serve" => serve = Some(args.next().ok_or("--serve needs the folder of the sources")?),
            "--threads" => threads = args.next().and_then(|n| n.parse().ok()).filter(|n| (1..=256).contains(n)).ok_or("--threads needs a number from 1 to 256")?,
            _ => return Err(format!("unknown argument {arg:?}; usage: ship-check [--threads N] [--serve SIM] < requests")),
        }
    }
    if let Some(sim) = &serve {
        if !sources::current(sim.as_ref()) {
            exit(3);
        }
        say("ready")?;
    }
    loop {
        let check = {
            let mut from = stdin().lock();
            match input::request(&mut from)? {
                Some(request) => prepare(request, &mut from, threads)?,
                None => return Ok(()),
            }
        };
        let watch = serve.as_ref().map(|_| std::thread::spawn(until_closed));
        say(&check()?)?;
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
