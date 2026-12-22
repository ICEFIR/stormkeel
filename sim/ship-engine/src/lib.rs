//! Voxel ship engine experiment (D-019): rigid ships made of blocks, with no dependency on Minecraft.
//!
//! A tick runs in three stages. [`world::World::step`] groups ships that could touch into islands;
//! each island takes short substeps of contact search ([`contact`]) and solving ([`solver`]); then
//! characters move. All arithmetic is scalar `f64` in a fixed order, so equal inputs give equal bits.

pub mod body;
pub mod character;
pub mod contact;
pub mod grid;
pub mod helm;
pub mod hull;
pub mod label;
pub mod mass;
pub mod mesh;
pub mod scenery;
pub mod solver;
pub mod world;
