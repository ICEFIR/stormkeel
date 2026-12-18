//! Mirrored 1-bit `16x16x16` voxel occupancy cache (512 bytes per section) for zero-callback
//! native collision across missiles, beams, explosion occlusion, and fluid hull breaches (D-007).

use glam::Vec3;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct VoxelChunkMask {
    bits: [u64; 64],
}

impl Default for VoxelChunkMask {
    fn default() -> Self {
        Self { bits: [0u64; 64] }
    }
}

impl VoxelChunkMask {
    pub const SECTION_SIZE: usize = 16;

    #[inline]
    fn bit_index(x: usize, y: usize, z: usize) -> Option<(usize, u64)> {
        if x >= Self::SECTION_SIZE || y >= Self::SECTION_SIZE || z >= Self::SECTION_SIZE {
            return None;
        }
        let flat = (y << 8) | (z << 4) | x;
        Some((flat >> 6, 1u64 << (flat & 63)))
    }

    #[inline]
    pub fn set_solid(&mut self, x: usize, y: usize, z: usize, solid: bool) {
        if let Some((word, mask)) = Self::bit_index(x, y, z) {
            if solid {
                self.bits[word] |= mask;
            } else {
                self.bits[word] &= !mask;
            }
        }
    }

    #[inline]
    pub fn is_solid(&self, x: usize, y: usize, z: usize) -> bool {
        Self::bit_index(x, y, z)
            .map(|(word, mask)| (self.bits[word] & mask) != 0)
            .unwrap_or(false)
    }

    #[inline]
    pub fn solid_count(&self) -> u32 {
        self.bits.iter().map(|w| w.count_ones()).sum()
    }

    /// Fast 3D DDA traversal inside a single `[0, 16)^3` section. Returns hit voxel coordinates and distance `t`.
    pub fn raycast(&self, origin: Vec3, dir: Vec3, max_dist: f32) -> Option<([usize; 3], f32)> {
        let len = dir.length();
        if !len.is_finite() || len <= 1e-6 || max_dist <= 0.0 {
            return None;
        }
        let d = dir / len;
        let mut x = origin.x.floor() as i32;
        let mut y = origin.y.floor() as i32;
        let mut z = origin.z.floor() as i32;

        let step_x = if d.x >= 0.0 { 1 } else { -1 };
        let step_y = if d.y >= 0.0 { 1 } else { -1 };
        let step_z = if d.z >= 0.0 { 1 } else { -1 };

        let t_delta_x = if d.x.abs() > 1e-6 { (1.0 / d.x).abs() } else { f32::INFINITY };
        let t_delta_y = if d.y.abs() > 1e-6 { (1.0 / d.y).abs() } else { f32::INFINITY };
        let t_delta_z = if d.z.abs() > 1e-6 { (1.0 / d.z).abs() } else { f32::INFINITY };

        let next_x = if step_x > 0 { (x + 1) as f32 } else { x as f32 };
        let next_y = if step_y > 0 { (y + 1) as f32 } else { y as f32 };
        let next_z = if step_z > 0 { (z + 1) as f32 } else { z as f32 };

        let mut t_max_x = if d.x.abs() > 1e-6 { (next_x - origin.x) / d.x } else { f32::INFINITY };
        let mut t_max_y = if d.y.abs() > 1e-6 { (next_y - origin.y) / d.y } else { f32::INFINITY };
        let mut t_max_z = if d.z.abs() > 1e-6 { (next_z - origin.z) / d.z } else { f32::INFINITY };

        let mut t = 0.0f32;
        for _ in 0..64 {
            if x >= 0 && y >= 0 && z >= 0 && x < 16 && y < 16 && z < 16 {
                let (ux, uy, uz) = (x as usize, y as usize, z as usize);
                if self.is_solid(ux, uy, uz) {
                    return Some(([ux, uy, uz], t));
                }
            }
            if t_max_x < t_max_y {
                if t_max_x < t_max_z {
                    t = t_max_x;
                    t_max_x += t_delta_x;
                    x += step_x;
                } else {
                    t = t_max_z;
                    t_max_z += t_delta_z;
                    z += step_z;
                }
            } else if t_max_y < t_max_z {
                t = t_max_y;
                t_max_y += t_delta_y;
                y += step_y;
            } else {
                t = t_max_z;
                t_max_z += t_delta_z;
                z += step_z;
            }
            if t > max_dist {
                break;
            }
        }
        None
    }
}
