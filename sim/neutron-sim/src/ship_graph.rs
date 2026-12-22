//! Deterministic zero-GC Ship Subsystem Connectivity Graph, Partial Failure Engine,
//! Emergency Isolation Valves, and Animated Blueprint Drydock Repair with VFX emissions.
//!
//! Avoids JVM Create `KineticNetwork` rebuild storms by resolving localized hits, pipe/rail/conduit
//! disconnects, fluid leaks, and structural derelict states in flat Rust arrays (< 5 us per hit).

use glam::Vec3;
use serde::{Deserialize, Serialize};

use crate::politics::EmpireId;
use crate::state_hash::{hashed, hashed_as_number, must, HEALTH, PLACE, SECONDS};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[repr(u8)]
pub enum SubsystemKind {
    StructuralSpine = 0,
    Reactor = 1,
    FluidTank = 2,
    KineticGenerator = 3,
    ShieldProjector = 4,
    Turret = 5,
    AmmoRail = 6,
    Thruster = 7,
    IsolationValve = 8,
    ArmorHub = 9,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[repr(u8)]
pub enum LinkKind {
    Structural = 0,
    CoolantPipe = 1,
    PowerConduit = 2,
    KineticShaft = 3,
    AmmoFeed = 4,
}

hashed_as_number!(SubsystemKind, LinkKind);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum VfxKind {
    SteamVent = 1,
    HoneyLeak = 2,
    EmpSpark = 3,
    BarrelThermalGlow = 4,
    WeldingArc = 5,
    BlueprintScanWave = 6,
    BlockMaterialize = 7,
    HullBreachSmoke = 8,
    RicochetSparks = 9,
    EraCounterBlast = 10,
    FlakAirburst = 11,
    CarrierLaunch = 12,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct VfxEmission {
    pub kind: VfxKind,
    pub empire_style: EmpireId,
    pub local_pos: [f32; 3],
    pub intensity: f32,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize)]
pub struct SubsystemNode {
    pub id: u16,
    pub kind: SubsystemKind,
    pub local_pos: Vec3,
    pub hp: f32,
    pub max_hp: f32,
    pub emp_stun_seconds: f32,
    /// Only used by `IsolationValve`: when `true`, blocks coolant flow across this node to stop leaks.
    pub valve_closed: bool,
    /// True when the fluid tank or pipe segment is honey-filled (amber leak VFX vs steam vent).
    pub is_honey_fluid: bool,
    // Derived connectivity flags recomputed deterministically after damage or valve toggles:
    pub powered: bool,
    pub cooled: bool,
    pub kinetic_fed: bool,
    pub ammo_fed: bool,
    pub leaking: bool,
}

hashed!(SubsystemNode {
    id, kind, local_pos in PLACE, hp in HEALTH, max_hp in HEALTH, emp_stun_seconds in SECONDS, valve_closed, is_honey_fluid, powered, cooled, kinetic_fed, ammo_fed, leaking,
});

impl SubsystemNode {
    pub fn new(id: u16, kind: SubsystemKind, local_pos: Vec3, max_hp: f32) -> Self {
        let mhp = if max_hp.is_finite() {
            max_hp.max(1.0)
        } else {
            100.0
        };
        Self {
            id,
            kind,
            local_pos: if local_pos.is_finite() {
                local_pos
            } else {
                Vec3::ZERO
            },
            hp: mhp,
            max_hp: mhp,
            emp_stun_seconds: 0.0,
            valve_closed: false,
            is_honey_fluid: false,
            powered: true,
            cooled: true,
            kinetic_fed: true,
            ammo_fed: true,
            leaking: false,
        }
    }

    pub fn is_intact(&self) -> bool {
        self.hp > 0.0
    }

    pub fn is_operational(&self) -> bool {
        self.is_intact() && self.emp_stun_seconds <= 0.0
    }
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize)]
pub struct SubsystemEdge {
    pub a: u16,
    pub b: u16,
    pub kind: LinkKind,
    pub intact: bool,
}

hashed!(SubsystemEdge { a, b, kind, intact });

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct DamageReport {
    pub nodes_destroyed: u32,
    pub edges_severed: u32,
    pub turrets_disconnected: u32,
    pub shields_offline: u32,
    pub ammo_rails_broken: u32,
    pub active_leaks: u32,
    pub became_derelict: bool,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct RepairStepResult {
    pub nodes_repaired: u32,
    pub edges_repaired: u32,
    pub progress_fraction: f32,
    pub completed: bool,
}

/// Compact per-ship topology graph living in Rust (`neutron-sim`).
/// Pre-allocates BFS visited/queue scratch vectors for zero per-hit heap allocations.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ShipSubsystemGraph {
    pub sub_level_id: u64,
    pub empire_style: EmpireId,
    pub nodes: Vec<SubsystemNode>,
    pub edges: Vec<SubsystemEdge>,
    pub derelict: bool,
    pub leak_mass_shift: Vec3,
    #[serde(skip)]
    bfs_queue: Vec<u16>,
    #[serde(skip)]
    bfs_visited: Vec<bool>,
}

// The search buffers are filled anew by every search.
hashed!(ShipSubsystemGraph { sub_level_id, empire_style, nodes, edges, derelict, leak_mass_shift in PLACE } leaves out { bfs_queue, bfs_visited } if Self::edges_fit);

impl ShipSubsystemGraph {
    fn edges_fit(&self) -> Result<(), String> {
        let count = self.nodes.len();
        let outside = self.edges.iter().position(|e| e.a as usize >= count || e.b as usize >= count);
        must(outside.is_none(), || format!("edge {} leads to a node beyond the {count} there are", outside.unwrap_or_default()))
    }

    pub fn new(sub_level_id: u64, empire_style: EmpireId) -> Self {
        Self {
            sub_level_id,
            empire_style,
            nodes: Vec::with_capacity(32),
            edges: Vec::with_capacity(64),
            derelict: false,
            leak_mass_shift: Vec3::ZERO,
            bfs_queue: Vec::with_capacity(64),
            bfs_visited: Vec::with_capacity(64),
        }
    }

    /// Build a canonical Cruiser-class test/template ship graph with independent port/starboard
    /// wings, isolation valves, honey/cryo tanks, ammo rails, shield projectors, and turrets.
    pub fn canonical_cruiser(sub_level_id: u64, empire_style: EmpireId) -> Self {
        let mut g = Self::new(sub_level_id, empire_style);
        // 0: Spine, 1: Reactor, 2: Kinetic Generator, 3: Honey Tank, 4: Cryo Tank
        g.add_node(SubsystemNode::new(0, SubsystemKind::StructuralSpine, Vec3::new(0.0, 0.0, 0.0), 400.0));
        g.add_node(SubsystemNode::new(1, SubsystemKind::Reactor, Vec3::new(0.0, 0.0, -4.0), 300.0));
        g.add_node(SubsystemNode::new(2, SubsystemKind::KineticGenerator, Vec3::new(0.0, -1.0, -2.0), 220.0));
        let mut honey = SubsystemNode::new(3, SubsystemKind::FluidTank, Vec3::new(-3.0, -1.0, -2.0), 180.0);
        honey.is_honey_fluid = true;
        g.add_node(honey);
        g.add_node(SubsystemNode::new(4, SubsystemKind::FluidTank, Vec3::new(3.0, -1.0, -2.0), 180.0));
        // 5: Port Isolation Valve, 6: Starboard Isolation Valve
        let mut port_v = SubsystemNode::new(5, SubsystemKind::IsolationValve, Vec3::new(-5.0, 0.0, 2.0), 140.0);
        port_v.is_honey_fluid = true;
        g.add_node(port_v);
        g.add_node(SubsystemNode::new(6, SubsystemKind::IsolationValve, Vec3::new(5.0, 0.0, 2.0), 140.0));
        // 7: Port Turret, 8: Starboard Turret
        g.add_node(SubsystemNode::new(7, SubsystemKind::Turret, Vec3::new(-7.0, 2.0, 5.0), 200.0));
        g.add_node(SubsystemNode::new(8, SubsystemKind::Turret, Vec3::new(7.0, 2.0, 5.0), 200.0));
        // 9: Port Shield, 10: Starboard Shield
        g.add_node(SubsystemNode::new(9, SubsystemKind::ShieldProjector, Vec3::new(-6.0, 3.0, 0.0), 160.0));
        g.add_node(SubsystemNode::new(10, SubsystemKind::ShieldProjector, Vec3::new(6.0, 3.0, 0.0), 160.0));
        // 11: Ammo Rail (Port), 12: Ammo Rail (Starboard)
        g.add_node(SubsystemNode::new(11, SubsystemKind::AmmoRail, Vec3::new(-4.0, 1.0, 4.0), 110.0));
        g.add_node(SubsystemNode::new(12, SubsystemKind::AmmoRail, Vec3::new(4.0, 1.0, 4.0), 110.0));
        // 13: Aft Thruster Port, 14: Aft Thruster Starboard
        g.add_node(SubsystemNode::new(13, SubsystemKind::Thruster, Vec3::new(-5.0, 0.0, -12.0), 180.0));
        g.add_node(SubsystemNode::new(14, SubsystemKind::Thruster, Vec3::new(5.0, 0.0, -12.0), 180.0));

        // Power conduits (Reactor 1 -> Shields 9/10 & Thrusters 13/14)
        g.add_edge(1, 9, LinkKind::PowerConduit);
        g.add_edge(1, 10, LinkKind::PowerConduit);
        g.add_edge(1, 13, LinkKind::PowerConduit);
        g.add_edge(1, 14, LinkKind::PowerConduit);
        // Coolant pipes (Honey 3 -> Port Valve 5 -> Port Turret 7; Cryo 4 -> Stbd Valve 6 -> Stbd Turret 8)
        g.add_edge(3, 5, LinkKind::CoolantPipe);
        g.add_edge(5, 7, LinkKind::CoolantPipe);
        g.add_edge(4, 6, LinkKind::CoolantPipe);
        g.add_edge(6, 8, LinkKind::CoolantPipe);
        // Kinetic shafts (Gen 2 -> Turrets 7/8 & Ammo Rails 11/12)
        g.add_edge(2, 7, LinkKind::KineticShaft);
        g.add_edge(2, 8, LinkKind::KineticShaft);
        g.add_edge(2, 11, LinkKind::KineticShaft);
        g.add_edge(2, 12, LinkKind::KineticShaft);
        // Ammo feed rails (Rails 11/12 -> Turrets 7/8)
        g.add_edge(11, 7, LinkKind::AmmoFeed);
        g.add_edge(12, 8, LinkKind::AmmoFeed);

        g.recompute_connectivity();
        g
    }

    pub fn add_node(&mut self, node: SubsystemNode) {
        if self.nodes.len() >= (u16::MAX as usize) {
            return;
        }
        self.nodes.push(node);
        if self.bfs_visited.len() < self.nodes.len() {
            self.bfs_visited.resize(self.nodes.len(), false);
        }
        if self.bfs_queue.capacity() < self.nodes.len() {
            self.bfs_queue.reserve(self.nodes.len() - self.bfs_queue.len());
        }
    }

    pub fn add_edge(&mut self, a: u16, b: u16, kind: LinkKind) {
        if (a as usize) < self.nodes.len() && (b as usize) < self.nodes.len() && a != b {
            self.edges.push(SubsystemEdge {
                a,
                b,
                kind,
                intact: true,
            });
        }
    }

    /// Crewmate Tier 1 `D-016` action: crank an Emergency Isolation Valve open/closed to seal leaks.
    pub fn set_isolation_valve(&mut self, node_idx: usize, closed: bool) -> bool {
        let Some(node) = self.nodes.get_mut(node_idx) else {
            return false;
        };
        if node.kind != SubsystemKind::IsolationValve || !node.is_intact() {
            return false;
        }
        node.valve_closed = closed;
        self.recompute_connectivity();
        true
    }

    pub fn node_pos(&self, node_idx: usize) -> Option<[f32; 3]> {
        self.nodes.get(node_idx).map(|n| n.local_pos.to_array())
    }

    /// Advance EMP recovery timers and emit ongoing VFX for active leaks/breaches.
    pub fn step_timers(&mut self, dt: f32, vfx_out: &mut Vec<VfxEmission>) {
        if !dt.is_finite() || dt <= 0.0 {
            return;
        }
        let mut changed = false;
        for n in &mut self.nodes {
            if n.emp_stun_seconds > 0.0 {
                n.emp_stun_seconds = (n.emp_stun_seconds - dt).max(0.0);
                if n.emp_stun_seconds == 0.0 {
                    changed = true;
                }
            }
        }
        if changed {
            self.recompute_connectivity();
        }
        for n in &self.nodes {
            if n.leaking {
                vfx_out.push(VfxEmission {
                    kind: if n.is_honey_fluid {
                        VfxKind::HoneyLeak
                    } else {
                        VfxKind::SteamVent
                    },
                    empire_style: self.empire_style,
                    local_pos: n.local_pos.to_array(),
                    intensity: 0.85,
                });
            } else if n.emp_stun_seconds > 0.0 {
                vfx_out.push(VfxEmission {
                    kind: VfxKind::EmpSpark,
                    empire_style: self.empire_style,
                    local_pos: n.local_pos.to_array(),
                    intensity: (n.emp_stun_seconds / 6.0).clamp(0.2, 1.0),
                });
            } else if !n.is_intact() {
                vfx_out.push(VfxEmission {
                    kind: VfxKind::HullBreachSmoke,
                    empire_style: self.empire_style,
                    local_pos: n.local_pos.to_array(),
                    intensity: 0.65,
                });
            }
        }
    }

    /// Apply localized hull/subsystem impact in ship-local space, updating connectivity
    /// and emitting immediate battle-damage VFX instances (`D-015`).
    /// Non-finite hit parameters are rejected safely without applying core damage at `(0, 0, 0)`.
    pub fn apply_localized_hit(
        &mut self,
        local_hit: Vec3,
        radius: f32,
        damage: f32,
        emp_seconds: f32,
        vfx_out: &mut Vec<VfxEmission>,
    ) -> DamageReport {
        if !local_hit.is_finite()
            || !radius.is_finite()
            || !damage.is_finite()
            || !emp_seconds.is_finite()
            || radius <= 0.0
            || damage < 0.0
        {
            return DamageReport {
                nodes_destroyed: 0,
                edges_severed: 0,
                turrets_disconnected: 0,
                shields_offline: 0,
                ammo_rails_broken: 0,
                active_leaks: 0,
                became_derelict: false,
            };
        }
        let r = radius.clamp(0.5, 64.0);
        let dmg = damage.max(0.0);
        let emp = emp_seconds.clamp(0.0, 12.0);
        let hit = local_hit;

        let mut nodes_destroyed = 0u32;
        let mut edges_severed = 0u32;

        for node in &mut self.nodes {
            let d = node.local_pos.distance(hit);
            if d <= r {
                let falloff = (1.0 - (d / r) * 0.65).clamp(0.25, 1.0);
                let was_intact = node.is_intact();
                if dmg > 0.0 {
                    node.hp = (node.hp - dmg * falloff).max(0.0);
                }
                if emp > 0.0 && node.is_intact() {
                    node.emp_stun_seconds = (node.emp_stun_seconds + emp * falloff).min(12.0);
                    vfx_out.push(VfxEmission {
                        kind: VfxKind::EmpSpark,
                        empire_style: self.empire_style,
                        local_pos: node.local_pos.to_array(),
                        intensity: falloff,
                    });
                }
                if was_intact && !node.is_intact() {
                    nodes_destroyed += 1;
                    vfx_out.push(VfxEmission {
                        kind: VfxKind::HullBreachSmoke,
                        empire_style: self.empire_style,
                        local_pos: node.local_pos.to_array(),
                        intensity: 1.0,
                    });
                }
            }
        }

        // Sever edges whose midpoint falls inside the blast radius or whose endpoints were destroyed.
        for edge in &mut self.edges {
            if !edge.intact {
                continue;
            }
            let a_dead = !self.nodes[edge.a as usize].is_intact();
            let b_dead = !self.nodes[edge.b as usize].is_intact();
            let pa = self.nodes[edge.a as usize].local_pos;
            let pb = self.nodes[edge.b as usize].local_pos;
            let mid = (pa + pb) * 0.5;
            if a_dead || b_dead || (mid.distance(hit) <= r && dmg >= 40.0) {
                edge.intact = false;
                edges_severed += 1;
            }
        }

        let was_derelict = self.derelict;
        self.recompute_connectivity();

        let mut turrets_disconnected = 0u32;
        let mut shields_offline = 0u32;
        let mut ammo_rails_broken = 0u32;
        let mut active_leaks = 0u32;

        for n in &self.nodes {
            if n.leaking {
                active_leaks += 1;
                vfx_out.push(VfxEmission {
                    kind: if n.is_honey_fluid {
                        VfxKind::HoneyLeak
                    } else {
                        VfxKind::SteamVent
                    },
                    empire_style: self.empire_style,
                    local_pos: n.local_pos.to_array(),
                    intensity: 1.0,
                });
            }
            match n.kind {
                SubsystemKind::Turret => {
                    if !n.is_operational() || !n.cooled || !n.ammo_fed || !n.kinetic_fed {
                        turrets_disconnected += 1;
                        if n.is_intact() && !n.cooled {
                            vfx_out.push(VfxEmission {
                                kind: VfxKind::BarrelThermalGlow,
                                empire_style: self.empire_style,
                                local_pos: n.local_pos.to_array(),
                                intensity: 0.9,
                            });
                        }
                    }
                }
                SubsystemKind::ShieldProjector if !n.is_operational() || !n.powered => {
                    shields_offline += 1;
                }
                SubsystemKind::AmmoRail if !n.is_operational() || !n.kinetic_fed => {
                    ammo_rails_broken += 1;
                }
                _ => {}
            }
        }

        DamageReport {
            nodes_destroyed,
            edges_severed,
            turrets_disconnected,
            shields_offline,
            ammo_rails_broken,
            active_leaks,
            became_derelict: !was_derelict && self.derelict,
        }
    }

    fn bfs_reachable(&mut self, source_kind: SubsystemKind, link_kind: LinkKind, respect_valves: bool) {
        let n = self.nodes.len();
        self.bfs_visited.clear();
        self.bfs_visited.resize(n, false);
        self.bfs_queue.clear();

        for (i, node) in self.nodes.iter().enumerate() {
            if node.kind == source_kind && node.is_operational() {
                self.bfs_visited[i] = true;
                self.bfs_queue.push(i as u16);
            }
        }

        let mut head = 0usize;
        while head < self.bfs_queue.len() {
            let cur = self.bfs_queue[head] as usize;
            head += 1;
            if respect_valves
                && self.nodes[cur].kind == SubsystemKind::IsolationValve
                && self.nodes[cur].valve_closed
            {
                continue;
            }
            for edge in &self.edges {
                if !edge.intact || edge.kind != link_kind {
                    continue;
                }
                let next = if edge.a as usize == cur {
                    edge.b as usize
                } else if edge.b as usize == cur {
                    edge.a as usize
                } else {
                    continue;
                };
                if !self.bfs_visited[next] && self.nodes[next].is_operational() {
                    self.bfs_visited[next] = true;
                    self.bfs_queue.push(next as u16);
                }
            }
        }
    }

    /// Zero-allocation connectivity solver across power, coolant, kinetic SU, ammo rails,
    /// pressurized leaks (respecting Isolation Valves), and Sable derelict state.
    pub fn recompute_connectivity(&mut self) {
        let n = self.nodes.len();
        for node in &mut self.nodes {
            node.powered = false;
            node.cooled = false;
            node.kinetic_fed = false;
            node.ammo_fed = false;
            node.leaking = false;
        }

        // 1. Power conduits from intact operational Reactors.
        self.bfs_reachable(SubsystemKind::Reactor, LinkKind::PowerConduit, false);
        for i in 0..n {
            self.nodes[i].powered = self.bfs_visited[i];
        }

        // 2. Coolant pipes from intact FluidTanks (respecting closed IsolationValves!).
        self.bfs_reachable(SubsystemKind::FluidTank, LinkKind::CoolantPipe, true);
        for i in 0..n {
            self.nodes[i].cooled = self.bfs_visited[i];
        }

        // 3. Kinetic shafts from intact KineticGenerators (Create SU/RPM).
        self.bfs_reachable(SubsystemKind::KineticGenerator, LinkKind::KineticShaft, false);
        for i in 0..n {
            self.nodes[i].kinetic_fed = self.bfs_visited[i];
        }

        // 4. Ammo feeds from operational, kinetic-fed AmmoRails.
        for edge in &self.edges {
            if edge.intact && edge.kind == LinkKind::AmmoFeed {
                let a = edge.a as usize;
                let b = edge.b as usize;
                let a_rail = self.nodes[a].kind == SubsystemKind::AmmoRail
                    && self.nodes[a].is_operational()
                    && self.nodes[a].kinetic_fed;
                let b_rail = self.nodes[b].kind == SubsystemKind::AmmoRail
                    && self.nodes[b].is_operational()
                    && self.nodes[b].kinetic_fed;
                if a_rail && self.nodes[b].is_operational() {
                    self.nodes[b].ammo_fed = true;
                }
                if b_rail && self.nodes[a].is_operational() {
                    self.nodes[a].ammo_fed = true;
                }
            }
        }

        // 5. Pressurized leak detection: any pressurized (`cooled`) node touching a severed CoolantPipe
        // or destroyed neighbor vents steam/honey unless isolated by a closed IsolationValve!
        let mut mass_shift = Vec3::ZERO;
        for edge in &self.edges {
            if edge.kind != LinkKind::CoolantPipe {
                continue;
            }
            let a = edge.a as usize;
            let b = edge.b as usize;
            let broken = !edge.intact || !self.nodes[a].is_intact() || !self.nodes[b].is_intact();
            if !broken {
                continue;
            }
            for &idx in &[a, b] {
                let node = &mut self.nodes[idx];
                let valve_sealed =
                    node.kind == SubsystemKind::IsolationValve && node.valve_closed;
                if node.cooled && node.is_intact() && !valve_sealed {
                    node.leaking = true;
                    // Asymmetric fluid loss shifts ship center-of-mass away from the leaking flank.
                    let weight = if node.is_honey_fluid { 0.45 } else { 0.22 };
                    mass_shift -= node.local_pos.normalize_or_zero() * weight;
                }
            }
        }
        self.leak_mass_shift = if mass_shift.is_finite() {
            mass_shift
        } else {
            Vec3::ZERO
        };

        // 6. Sable Derelict Mission-Kill check: zero operational powered thrusters OR zero operational reactors.
        let any_reactor = self
            .nodes
            .iter()
            .any(|node| node.kind == SubsystemKind::Reactor && node.is_operational());
        let any_thruster = self
            .nodes
            .iter()
            .any(|node| node.kind == SubsystemKind::Thruster && node.is_operational() && node.powered);
        self.derelict = !any_reactor || !any_thruster;
    }

    fn repair_priority(kind: SubsystemKind) -> u8 {
        match kind {
            SubsystemKind::StructuralSpine => 0,
            SubsystemKind::Reactor | SubsystemKind::FluidTank | SubsystemKind::KineticGenerator => 1,
            SubsystemKind::IsolationValve | SubsystemKind::Thruster => 2,
            SubsystemKind::ArmorHub => 3,
            SubsystemKind::ShieldProjector | SubsystemKind::Turret => 4,
            SubsystemKind::AmmoRail => 5,
        }
    }

    /// Execute one throttled animated Blueprint Drydock repair wave (`max_ops` blocks/links per step).
    /// Restores components in architectural priority order (spine -> core -> pipes -> armor -> weapons),
    /// reconnecting severed links BEFORE reopening closed `IsolationValve`s so leaks never unseal mid-repair,
    /// and emits glowing `BlueprintScanWave`, `WeldingArc`, and `BlockMaterialize` VFX (`D-015`).
    pub fn step_blueprint_drydock_repair(
        &mut self,
        max_ops: u32,
        vfx_out: &mut Vec<VfxEmission>,
    ) -> RepairStepResult {
        let budget = max_ops.clamp(1, 32);
        let mut ops_used = 0u32;
        let mut nodes_repaired = 0u32;
        let mut edges_repaired = 0u32;

        let node_needs_structural_repair =
            |n: &SubsystemNode| n.hp < n.max_hp || n.emp_stun_seconds > 0.0;
        let any_pending = self
            .nodes
            .iter()
            .any(|n| node_needs_structural_repair(n) || n.valve_closed)
            || self.edges.iter().any(|e| !e.intact);
        if any_pending {
            vfx_out.push(VfxEmission {
                kind: VfxKind::BlueprintScanWave,
                empire_style: self.empire_style,
                local_pos: [0.0, 0.0, 0.0],
                intensity: 1.0,
            });
        }

        // Pass 1: repair structural HP & EMP damage in priority order (keeping closed valves sealed).
        for prio in 0..=5u8 {
            if ops_used >= budget {
                break;
            }
            for node in &mut self.nodes {
                if ops_used >= budget {
                    break;
                }
                if Self::repair_priority(node.kind) != prio {
                    continue;
                }
                if node_needs_structural_repair(node) {
                    let was_destroyed = !node.is_intact();
                    node.hp = node.max_hp;
                    node.emp_stun_seconds = 0.0;
                    ops_used += 1;
                    nodes_repaired += 1;
                    vfx_out.push(VfxEmission {
                        kind: if was_destroyed {
                            VfxKind::BlockMaterialize
                        } else {
                            VfxKind::WeldingArc
                        },
                        empire_style: self.empire_style,
                        local_pos: node.local_pos.to_array(),
                        intensity: 1.0,
                    });
                }
            }
        }

        // Pass 2: reconnect severed pipes, shafts, conduits, and ammo rails once endpoints are intact.
        for edge in &mut self.edges {
            if ops_used >= budget {
                break;
            }
            if !edge.intact
                && self.nodes[edge.a as usize].is_intact()
                && self.nodes[edge.b as usize].is_intact()
            {
                edge.intact = true;
                ops_used += 1;
                edges_repaired += 1;
                let mid = (self.nodes[edge.a as usize].local_pos
                    + self.nodes[edge.b as usize].local_pos)
                    * 0.5;
                vfx_out.push(VfxEmission {
                    kind: VfxKind::WeldingArc,
                    empire_style: self.empire_style,
                    local_pos: mid.to_array(),
                    intensity: 0.9,
                });
            }
        }

        // Pass 3: reopen closed IsolationValves ONLY after all nodes and edges are restored so leaks never reopen!
        let all_structure_restored = self.nodes.iter().all(|n| !node_needs_structural_repair(n))
            && self.edges.iter().all(|e| e.intact);
        if all_structure_restored {
            for node in &mut self.nodes {
                if ops_used >= budget {
                    break;
                }
                if node.valve_closed {
                    node.valve_closed = false;
                    ops_used += 1;
                    nodes_repaired += 1;
                    vfx_out.push(VfxEmission {
                        kind: VfxKind::WeldingArc,
                        empire_style: self.empire_style,
                        local_pos: node.local_pos.to_array(),
                        intensity: 0.85,
                    });
                }
            }
        }

        if nodes_repaired > 0 || edges_repaired > 0 {
            self.recompute_connectivity();
        }

        let total_items = self.nodes.len() + self.edges.len();
        let (progress_fraction, completed) = if total_items == 0 {
            (1.0, true)
        } else {
            let healthy_nodes = self
                .nodes
                .iter()
                .filter(|n| !node_needs_structural_repair(n) && !n.valve_closed)
                .count();
            let healthy_edges = self.edges.iter().filter(|e| e.intact).count();
            let done = healthy_nodes == self.nodes.len() && healthy_edges == self.edges.len();
            (((healthy_nodes + healthy_edges) as f32 / (total_items as f32)).clamp(0.0, 1.0), done)
        };

        RepairStepResult {
            nodes_repaired,
            edges_repaired,
            progress_fraction,
            completed,
        }
    }
}
