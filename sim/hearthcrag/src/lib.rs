//! Hearthcrag, our voxel ship engine (D-019): rigid ships made of blocks, with no dependency on Minecraft.
//!
//! A tick runs in four stages. [`world::World::step`] sorts ships that could touch into groups; each
//! [`group`] takes short substeps of contact search ([`contact`]), solving ([`solver`]) and crushing;
//! crushed ships that no longer hang together split; then characters move. All arithmetic is scalar `f64` in a fixed order, so equal inputs give equal bits.

pub mod body;
pub mod character;
pub mod contact;
pub mod digest;
pub mod drive;
pub mod grid;
pub mod ground;
pub mod group;
pub mod helm;
pub mod hull;
pub mod label;
pub mod mass;
pub mod mesh;
pub mod pilot;
pub mod record;
pub mod scenery;
pub mod snapshot;
pub mod solver;
pub mod thrusters;
pub mod tie;
pub mod world;
