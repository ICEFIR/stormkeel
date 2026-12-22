//! Deterministic Rust-packed GPU vertex builder directly from live `neutron-sim` state (D-015).
//!
//! Mirrors the exact zero-JVM-allocation buffer-packing model used for in-game instancing,
//! and runs 100% deterministically in `cargo test` with zero GPU requirements.

use std::f32::consts::TAU;

use bytemuck::{Pod, Zeroable};
use glam::{Mat4, Vec3};
use neutron_sim::abi::{StepInputHeader, ABI_VERSION};
use neutron_sim::fluid::{FluidKind, FluidVessel};
use neutron_sim::missile::{MissileKind, MissileSpawn};
use neutron_sim::shield::ShieldVolume;
use neutron_sim::WorldSim;

#[repr(C)]
#[derive(Copy, Clone, Debug, Pod, Zeroable)]
pub struct Vertex {
    pub position: [f32; 3],
    pub normal: [f32; 3],
    pub color: [f32; 4],
}

#[repr(C)]
#[derive(Copy, Clone, Debug, Pod, Zeroable)]
pub struct CameraUniform {
    pub view_proj: [[f32; 4]; 4],
}

pub struct PackedScene {
    pub triangles: Vec<Vertex>,
    pub lines: Vec<Vertex>,
    pub active_missiles: usize,
    pub total_ticks: u64,
    pub state_hash: u64,
}

impl PackedScene {
    fn push_box(&mut self, center: Vec3, half: Vec3, color: [f32; 4], emissive: bool) {
        let min = center - half;
        let max = center + half;
        let faces: [([Vec3; 4], Vec3); 6] = [
            // +X
            (
                [
                    Vec3::new(max.x, min.y, min.z),
                    Vec3::new(max.x, max.y, min.z),
                    Vec3::new(max.x, max.y, max.z),
                    Vec3::new(max.x, min.y, max.z),
                ],
                Vec3::X,
            ),
            // -X
            (
                [
                    Vec3::new(min.x, min.y, max.z),
                    Vec3::new(min.x, max.y, max.z),
                    Vec3::new(min.x, max.y, min.z),
                    Vec3::new(min.x, min.y, min.z),
                ],
                Vec3::NEG_X,
            ),
            // +Y
            (
                [
                    Vec3::new(min.x, max.y, min.z),
                    Vec3::new(min.x, max.y, max.z),
                    Vec3::new(max.x, max.y, max.z),
                    Vec3::new(max.x, max.y, min.z),
                ],
                Vec3::Y,
            ),
            // -Y
            (
                [
                    Vec3::new(min.x, min.y, max.z),
                    Vec3::new(min.x, min.y, min.z),
                    Vec3::new(max.x, min.y, min.z),
                    Vec3::new(max.x, min.y, max.z),
                ],
                Vec3::NEG_Y,
            ),
            // +Z
            (
                [
                    Vec3::new(min.x, min.y, max.z),
                    Vec3::new(max.x, min.y, max.z),
                    Vec3::new(max.x, max.y, max.z),
                    Vec3::new(min.x, max.y, max.z),
                ],
                Vec3::Z,
            ),
            // -Z
            (
                [
                    Vec3::new(max.x, min.y, min.z),
                    Vec3::new(min.x, min.y, min.z),
                    Vec3::new(min.x, max.y, min.z),
                    Vec3::new(max.x, max.y, min.z),
                ],
                Vec3::NEG_Z,
            ),
        ];

        for (quad, normal) in faces {
            let n = if emissive { [0.0, 0.0, 0.0] } else { normal.to_array() };
            let v = quad.map(|p| Vertex {
                position: p.to_array(),
                normal: n,
                color,
            });
            self.triangles.extend_from_slice(&[v[0], v[1], v[2], v[0], v[2], v[3]]);
        }
    }

    fn push_beam(&mut self, a: Vec3, b: Vec3, radius: f32, color: [f32; 4]) {
        let dir = (b - a).normalize_or_zero();
        let up = if dir.y.abs() > 0.9 { Vec3::X } else { Vec3::Y };
        let right = dir.cross(up).normalize_or_zero() * radius;
        let ortho = right.cross(dir).normalize_or_zero() * radius;
        let ring = [right, ortho, -right, -ortho];
        for i in 0..4 {
            let r0 = ring[i];
            let r1 = ring[(i + 1) % 4];
            let p0 = a + r0;
            let p1 = a + r1;
            let p2 = b + r1;
            let p3 = b + r0;
            let mk = |p: Vec3| Vertex {
                position: p.to_array(),
                normal: [0.0, 0.0, 0.0],
                color,
            };
            self.triangles
                .extend_from_slice(&[mk(p0), mk(p1), mk(p2), mk(p0), mk(p2), mk(p3)]);
        }
    }

    fn push_line(&mut self, a: Vec3, b: Vec3, color_a: [f32; 4], color_b: [f32; 4]) {
        self.lines.push(Vertex {
            position: a.to_array(),
            normal: [0.0, 0.0, 0.0],
            color: color_a,
        });
        self.lines.push(Vertex {
            position: b.to_array(),
            normal: [0.0, 0.0, 0.0],
            color: color_b,
        });
    }

    fn push_shield_wireframe(&mut self, center: Vec3, radius: f32, color: [f32; 4]) {
        let lat_rings = 7;
        let segs = 28;
        for r in 1..lat_rings {
            let phi = (r as f32 / lat_rings as f32) * std::f32::consts::PI;
            let y = center.y + radius * phi.cos();
            let ring_r = radius * phi.sin();
            for s in 0..segs {
                let a0 = (s as f32 / segs as f32) * TAU;
                let a1 = ((s + 1) as f32 / segs as f32) * TAU;
                self.push_line(
                    Vec3::new(center.x + ring_r * a0.cos(), y, center.z + ring_r * a0.sin()),
                    Vec3::new(center.x + ring_r * a1.cos(), y, center.z + ring_r * a1.sin()),
                    color,
                    color,
                );
            }
        }
        for m in 0..10 {
            let theta = (m as f32 / 10.0) * TAU;
            let steps = 20;
            for k in 0..steps {
                let p0 = (k as f32 / steps as f32) * std::f32::consts::PI;
                let p1 = ((k + 1) as f32 / steps as f32) * std::f32::consts::PI;
                let pt = |phi: f32| {
                    Vec3::new(
                        center.x + radius * phi.sin() * theta.cos(),
                        center.y + radius * phi.cos(),
                        center.z + radius * phi.sin() * theta.sin(),
                    )
                };
                self.push_line(pt(p0), pt(p1), color, color);
            }
        }
    }
}

/// Step a live `neutron-sim` battle for `ticks` ticks and pack all voxel airships, shields,
/// curving missile trails, and exact-aim broadside beams into GPU-ready vertex buffers.
pub fn simulate_and_pack_battle(ticks: u64) -> PackedScene {
    let mut world = WorldSim::new();

    let friendly_pos = Vec3::new(-32.0, 14.0, 0.0);
    let enemy_pos = Vec3::new(34.0, 18.0, -4.0);

    world.shields.add(1, ShieldVolume::new(1, friendly_pos, 15.5, 400.0));
    world.shields.add(1, ShieldVolume::new(2, enemy_pos, 14.0, 350.0));
    world.fluid_vessels.push(FluidVessel::new(1, FluidKind::Honey, 6.0, 0.85));
    world.fluid_vessels.push(FluidVessel::new(2, FluidKind::CryoCoolant, 6.0, 0.85));

    // Ripple-spawn a 56-missile curving swarm (alternating kinetic white-smoke & magenta plasma!)
    let missile_count = 56usize;
    let mut trails: Vec<Vec<Vec3>> = Vec::with_capacity(missile_count);
    for m in 0..missile_count {
        let from_friendly = m < 32;
        let idx = if from_friendly { m } else { m - 32 };
        let fan = ((idx as f32) * 0.34) - 2.6;
        let origin = if from_friendly {
            friendly_pos + Vec3::new(4.0, 3.5, (idx % 6) as f32 * 1.1 - 2.75)
        } else {
            enemy_pos + Vec3::new(-4.0, 3.0, (idx % 6) as f32 * 1.1 - 2.75)
        };
        let target = if from_friendly { enemy_pos } else { friendly_pos };
        let eject_vel = if from_friendly {
            Vec3::new(8.0, 16.0 + (idx % 4) as f32 * 4.0, fan * 9.5)
        } else {
            Vec3::new(-8.0, 15.0 + (idx % 4) as f32 * 4.5, -fan * 10.5)
        };
        let kind = if m % 3 == 0 {
            MissileKind::EnergyPlasma
        } else {
            MissileKind::KineticDirect
        };

        world.missiles.spawn(MissileSpawn {
            pos: origin,
            vel: eject_vel,
            target_pos: target,
            target_vel: Vec3::ZERO,
            kind,
            max_speed: 44.0,
            max_lateral_accel: 58.0,
            fuel_seconds: 8.0,
            boost_seconds: 0.25 + (idx % 5) as f32 * 0.08,
        });
        trails.push(vec![origin]);
    }

    let mut last_hash = 0u64;
    for t in 1..=ticks {
        let out = world.step_with_header(StepInputHeader {
            abi_version: ABI_VERSION,
            _pad0: 0,
            tick: t,
            dt_seconds: 0.05,
            command_count: 0,
            flags: 0,
            _reserved: 0,
        });
        last_hash = out.state_hash;
        for (i, trail) in trails.iter_mut().enumerate() {
            if i < world.missiles.active.len() && world.missiles.active[i] {
                trail.push(world.missiles.pos[i]);
            }
        }
    }

    let mut scene = PackedScene {
        triangles: Vec::with_capacity(4096),
        lines: Vec::with_capacity(8192),
        active_missiles: world.missiles.active_count(),
        total_ticks: ticks,
        state_hash: last_hash,
    };

    // Subtle tactical reference grid below the sky-battle
    let grid_color = [0.10, 0.16, 0.24, 1.0];
    for g in -6..=6 {
        let v = g as f32 * 10.0;
        scene.push_line(Vec3::new(-60.0, 0.0, v), Vec3::new(60.0, 0.0, v), grid_color, grid_color);
        scene.push_line(Vec3::new(v, 0.0, -60.0), Vec3::new(v, 0.0, 60.0), grid_color, grid_color);
    }

    // Friendly Create: Aeronautics Dreadnought voxel geometry
    let hull_col = [0.32, 0.35, 0.40, 1.0];
    let brass_col = [0.85, 0.64, 0.26, 1.0];
    let honey_col = [0.96, 0.72, 0.18, 1.0];
    scene.push_box(friendly_pos, Vec3::new(11.0, 2.2, 3.8), hull_col, false);
    scene.push_box(friendly_pos + Vec3::new(-3.5, 3.2, 0.0), Vec3::new(3.2, 1.8, 2.4), brass_col, false);
    scene.push_box(friendly_pos + Vec3::new(2.0, 2.8, 0.0), Vec3::new(5.0, 0.9, 1.2), brass_col, false);
    scene.push_box(friendly_pos + Vec3::new(-1.0, 1.0, 4.1), Vec3::new(2.0, 1.2, 0.6), honey_col, true);

    // Enemy Dreadnought voxel geometry
    let enemy_hull = [0.38, 0.28, 0.32, 1.0];
    scene.push_box(enemy_pos, Vec3::new(10.0, 2.1, 3.4), enemy_hull, false);
    scene.push_box(enemy_pos + Vec3::new(3.0, 3.0, 0.0), Vec3::new(2.8, 1.6, 2.2), brass_col, false);

    // Exact-aim Particle Accelerator / Railgun cyan beam between friendly muzzle and enemy shield!
    let beam_start = friendly_pos + Vec3::new(7.2, 3.0, 0.0);
    let beam_dir = (enemy_pos - beam_start).normalize();
    let shield_hit = enemy_pos - beam_dir * 14.0;
    scene.push_beam(beam_start, shield_hit, 0.38, [0.45, 0.96, 1.0, 1.0]);
    scene.push_box(shield_hit, Vec3::splat(1.25), [0.85, 1.0, 1.0, 1.0], true);

    // Energy Shield domes from `world.shields`
    for s in world.shields.placed.iter().map(|s| &s.volume) {
        let col = if s.sub_level_id == 1 {
            [0.20, 0.90, 1.0, 1.0]
        } else {
            [0.72, 0.40, 1.0, 1.0]
        };
        scene.push_shield_wireframe(s.local_center, s.radius, col);
    }

    // Live curving missile trails + missile warhead boxes straight from `world.missiles`
    for (i, trail) in trails.iter().enumerate() {
        let is_plasma = i % 3 == 0;
        let head_col = if is_plasma {
            [1.0, 0.32, 0.85, 1.0]
        } else {
            [1.0, 0.88, 0.42, 1.0]
        };
        let tail_col = if is_plasma {
            [0.42, 0.14, 0.52, 1.0]
        } else {
            [0.55, 0.58, 0.62, 1.0]
        };
        let n = trail.len();
        for seg in 1..n {
            let t0 = (seg - 1) as f32 / (n.max(2) - 1) as f32;
            let t1 = seg as f32 / (n.max(2) - 1) as f32;
            let lerp = |t: f32| {
                [
                    tail_col[0] + (head_col[0] - tail_col[0]) * t,
                    tail_col[1] + (head_col[1] - tail_col[1]) * t,
                    tail_col[2] + (head_col[2] - tail_col[2]) * t,
                    1.0,
                ]
            };
            scene.push_line(trail[seg - 1], trail[seg], lerp(t0), lerp(t1));
        }
        if let Some(&tip) = trail.last() {
            if i < world.missiles.active.len() && world.missiles.active[i] {
                scene.push_box(tip, Vec3::splat(0.45), head_col, true);
            }
        }
    }

    scene
}

pub fn build_camera(aspect: f32) -> CameraUniform {
    let eye = Vec3::new(-4.0, 38.0, 66.0);
    let target = Vec3::new(2.0, 16.0, -2.0);
    let view = Mat4::look_at_rh(eye, target, Vec3::Y);
    let proj = Mat4::perspective_rh(44.0f32.to_radians(), aspect, 0.5, 400.0);
    CameraUniform {
        view_proj: (proj * view).to_cols_array_2d(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn live_battle_packing_is_deterministic_and_non_empty() {
        let a = simulate_and_pack_battle(28);
        let b = simulate_and_pack_battle(28);
        assert_eq!(a.state_hash, b.state_hash, "sim packing must be deterministic");
        assert_eq!(a.triangles.len(), b.triangles.len());
        assert_eq!(a.lines.len(), b.lines.len());
        assert!(a.triangles.len() > 200);
        assert!(a.lines.len() > 500);
    }
}
