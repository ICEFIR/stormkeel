//! The sources this program was built from, so that nobody trusts an old build.

use std::path::Path;

macro_rules! sources {
    ($($file:literal),* $(,)?) => { &[$(($file, include_bytes!(concat!("../../", $file)))),*] };
}

/// Paths from the workspace folder and what they held.
const SOURCES: &[(&str, &[u8])] = sources![
    "Cargo.toml",
    "Cargo.lock",
    "ship-check/Cargo.toml",
    "ship-check/src/certify.rs",
    "ship-check/src/chain.rs",
    "ship-check/src/crossings.rs",
    "ship-check/src/input.rs",
    "ship-check/src/joints.rs",
    "ship-check/src/limits.rs",
    "ship-check/src/main.rs",
    "ship-check/src/motion.rs",
    "ship-check/src/random.rs",
    "ship-check/src/reach.rs",
    "ship-check/src/solids.rs",
    "ship-check/src/sources.rs",
    "ship-check/src/tree.rs",
    "ship-check/src/work.rs",
];

/// Whether the workspace still holds exactly these sources.
pub fn current(workspace: &Path) -> bool {
    SOURCES.iter().all(|(file, held)| std::fs::read(workspace.join(file)).is_ok_and(|now| now == *held))
}

#[test]
fn every_source_is_listed() {
    let here = Path::new(env!("CARGO_MANIFEST_DIR"));
    let mut found: Vec<String> = std::fs::read_dir(here.join("src")).unwrap().map(|f| format!("ship-check/src/{}", f.unwrap().file_name().into_string().unwrap())).collect();
    found.sort();
    let listed: Vec<&str> = SOURCES.iter().map(|s| s.0).filter(|f| f.contains("/src/")).collect();
    assert_eq!(found, listed);
    assert!(current(here.parent().unwrap()));
}
