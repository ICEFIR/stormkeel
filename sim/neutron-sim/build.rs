//! Refuses to build with a broken `config/balance/factions.toml`.

#[allow(dead_code)]
#[path = "src/factions.rs"]
mod factions;

fn main() {
    println!("cargo:rerun-if-changed=../../config/balance/factions.toml");
    println!("cargo:rerun-if-changed=src/factions.rs");
    println!("cargo:rerun-if-changed=build.rs");
    if let Err(e) = factions::FactionsConfig::parse(factions::EMBEDDED_FACTIONS) {
        eprintln!("error: {e}");
        std::process::exit(1);
    }
}
