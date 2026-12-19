//! Stormkeel — Standalone Interactive Fleet Battle Sandbox (`egui` + `wgpu`).
//!
//! Launches in <0.5s with `just render-lab` so developers and designers can playtest 1v1 / 3v3 / 5v5
//! airship battles across all 8 empire doctrines and 6 ship classes without booting Minecraft.
//! Pass `--headless-smoke` to run a deterministic 160-tick CI verification without a display server.

use eframe::egui::{self, Color32, Pos2, Rect, Stroke, Vec2 as EguiVec2};
use neutron_render::lab_sim::{
    FleetBattleSandbox, FleetSize, FleetTeam, ProjectileKind, TacticalOrder,
};

struct NeutronLabApp {
    sim: FleetBattleSandbox,
    zoom: f32,
    pan: EguiVec2,
    accumulator: f32,
}

impl Default for NeutronLabApp {
    fn default() -> Self {
        Self {
            sim: FleetBattleSandbox::new(),
            zoom: 1.0,
            pan: EguiVec2::ZERO,
            accumulator: 0.0,
        }
    }
}

impl NeutronLabApp {
    fn world_to_screen(&self, rect: Rect, world_x: f32, world_y: f32) -> Pos2 {
        let base_scale = (rect.width().min(rect.height()) / 760.0) * self.zoom;
        let center = rect.center() + self.pan;
        Pos2::new(center.x + world_x * base_scale, center.y + world_y * base_scale)
    }

    fn world_len(&self, rect: Rect, meters: f32) -> f32 {
        (rect.width().min(rect.height()) / 760.0) * self.zoom * meters
    }

    fn paint_battlefield(&mut self, ui: &mut egui::Ui) {
        let desired = ui.available_size();
        let (rect, response) = ui.allocate_exact_size(desired, egui::Sense::click_and_drag());
        if response.dragged() {
            self.pan += response.drag_delta();
        }
        let scroll = ui.input(|i| i.smooth_scroll_delta.y);
        if scroll.abs() > 0.1 && response.hovered() {
            self.zoom = (self.zoom * (1.0 + scroll * 0.002)).clamp(0.45, 3.0);
        }

        let painter = ui.painter_at(rect);
        // Deep dusk sky backdrop
        painter.rect_filled(rect, 0.0, Color32::from_rgb(13, 18, 28));

        // Tactical 100m grid
        let grid_color = Color32::from_rgba_unmultiplied(70, 96, 130, 38);
        for gx in (-5..=5).map(|i| i as f32 * 100.0) {
            let p0 = self.world_to_screen(rect, gx, -400.0);
            let p1 = self.world_to_screen(rect, gx, 400.0);
            painter.line_segment([p0, p1], Stroke::new(1.0_f32, grid_color));
        }
        for gy in (-4..=4).map(|i| i as f32 * 100.0) {
            let p0 = self.world_to_screen(rect, -600.0, gy);
            let p1 = self.world_to_screen(rect, 600.0, gy);
            painter.line_segment([p0, p1], Stroke::new(1.0_f32, grid_color));
        }

        // Spore / Steam Mist clouds
        for cloud in &self.sim.mist_clouds {
            let c = self.world_to_screen(rect, cloud.pos.x, cloud.pos.y);
            let r = self.world_len(rect, cloud.radius);
            painter.circle_filled(c, r, Color32::from_rgba_unmultiplied(126, 214, 152, 42));
            painter.circle_stroke(
                c,
                r,
                Stroke::new(1.5_f32, Color32::from_rgba_unmultiplied(164, 240, 185, 110)),
            );
        }

        // Beams
        for beam in &self.sim.beams {
            let p0 = self.world_to_screen(rect, beam.from.x, beam.from.y);
            let p1 = self.world_to_screen(rect, beam.to.x, beam.to.y);
            let col = if beam.mist_attenuated {
                Color32::from_rgba_unmultiplied(140, 220, 210, 120)
            } else if beam.team == FleetTeam::Red {
                Color32::from_rgb(255, 145, 76)
            } else {
                Color32::from_rgb(80, 235, 255)
            };
            painter.line_segment([p0, p1], Stroke::new(if beam.mist_attenuated { 1.6_f32 } else { 3.2_f32 }, col));
        }

        // Projectiles & swarm curving trails
        for proj in &self.sim.projectiles {
            let col = match proj.kind {
                ProjectileKind::SwarmMissile => Color32::from_rgb(255, 215, 92),
                ProjectileKind::ArtilleryShell => Color32::from_rgb(255, 130, 72),
                ProjectileKind::GreatTorpedo => Color32::from_rgb(255, 68, 96),
            };
            let mut prev: Option<Pos2> = None;
            for pt in &proj.trail {
                let sp = self.world_to_screen(rect, pt.x, pt.y);
                if let Some(p0) = prev {
                    painter.line_segment([p0, sp], Stroke::new(1.2_f32, Color32::from_rgba_unmultiplied(col.r(), col.g(), col.b(), 120)));
                }
                prev = Some(sp);
            }
            let head = self.world_to_screen(rect, proj.pos.x, proj.pos.y);
            let sz = match proj.kind {
                ProjectileKind::GreatTorpedo => 5.5,
                ProjectileKind::ArtilleryShell => 3.0,
                ProjectileKind::SwarmMissile => 2.5,
            };
            painter.circle_filled(head, sz, col);
        }

        // Strike Squadrons
        for sq in &self.sim.squadrons {
            let c = self.world_to_screen(rect, sq.pos.x, sq.pos.y);
            let col = if sq.team == FleetTeam::Red {
                Color32::from_rgb(255, 118, 96)
            } else {
                Color32::from_rgb(108, 208, 255)
            };
            painter.circle_stroke(c, 7.5_f32, Stroke::new(1.6_f32, col));
            painter.text(
                c + EguiVec2::new(9.0, -6.0),
                egui::Align2::LEFT_CENTER,
                format!("x{}", sq.craft_alive),
                egui::FontId::monospace(11.0),
                col,
            );
        }

        // Flak airbursts & ERA impact flashes
        for burst in &self.sim.flak_bursts {
            let c = self.world_to_screen(rect, burst.pos.x, burst.pos.y);
            let r = self.world_len(rect, burst.radius).max(4.0);
            let col = if burst.is_era_or_hit {
                Color32::from_rgba_unmultiplied(255, 178, 72, 180)
            } else {
                Color32::from_rgba_unmultiplied(215, 225, 238, 160)
            };
            painter.circle_stroke(c, r, Stroke::new(1.5_f32, col));
        }

        // Ships + Hex Shield Rings + Hull Bars
        for ship in &self.sim.ships {
            let c = self.world_to_screen(rect, ship.pos.x, ship.pos.y);
            let r = self.world_len(rect, ship.radius).max(6.0);
            let hull_col = if !ship.alive() {
                Color32::from_rgb(80, 84, 92)
            } else if ship.team == FleetTeam::Red {
                Color32::from_rgb(225, 92, 76)
            } else {
                Color32::from_rgb(76, 172, 240)
            };

            // Shield dome ring
            let sf = ship.shield_frac();
            if ship.alive() && sf > 0.01 {
                let sc = Color32::from_rgba_unmultiplied(84, 232, 255, (60.0 + 165.0 * sf) as u8);
                painter.circle_stroke(c, r * 1.45, Stroke::new(2.0_f32, sc));
            }

            // Directional ship hull diamond
            let fwd = EguiVec2::new(ship.heading.cos(), ship.heading.sin());
            let side = EguiVec2::new(-fwd.y, fwd.x);
            let pts = vec![
                c + fwd * (r * 1.25),
                c + side * (r * 0.65) - fwd * (r * 0.25),
                c - fwd * (r * 1.0),
                c - side * (r * 0.65) - fwd * (r * 0.25),
            ];
            painter.add(egui::Shape::convex_polygon(pts, hull_col, Stroke::new(1.4_f32, Color32::WHITE)));

            // Mini Hull bar
            if ship.alive() {
                let bw = (r * 2.2).max(24.0);
                let bar_y = c.y + r * 1.65;
                let bg = Rect::from_min_size(Pos2::new(c.x - bw * 0.5, bar_y), EguiVec2::new(bw, 4.0));
                painter.rect_filled(bg, 1.0, Color32::from_rgb(35, 38, 46));
                let fill = Rect::from_min_size(
                    Pos2::new(c.x - bw * 0.5, bar_y),
                    EguiVec2::new(bw * ship.hull_frac(), 4.0),
                );
                painter.rect_filled(fill, 1.0, Color32::from_rgb(92, 224, 128));
            }
        }
    }
}

impl eframe::App for NeutronLabApp {
    fn update(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        if !self.sim.paused {
            let dt = ctx.input(|i| i.unstable_dt).clamp(0.0, 0.05) * self.sim.time_scale;
            self.accumulator = (self.accumulator + dt).min(0.4);
            while self.accumulator >= 0.05 {
                self.sim.step(0.05);
                self.accumulator -= 0.05;
            }
            ctx.request_repaint();
        }

        egui::SidePanel::left("fleet_setup")
            .default_width(250.0)
            .show(ctx, |ui| {
                ui.heading("Stormkeel");
                ui.label("Fleet Battle Sandbox (v0.10-alpha)");
                ui.separator();

                ui.horizontal(|ui| {
                    if ui.button(if self.sim.paused { "▶ Play" } else { "⏸ Pause" }).clicked() {
                        self.sim.paused = !self.sim.paused;
                    }
                    if ui.button("⏭ Step").clicked() {
                        self.sim.step(0.05);
                    }
                    if ui.button("↻ Reset").clicked() {
                        self.sim.reset();
                    }
                });

                ui.add(egui::Slider::new(&mut self.sim.time_scale, 0.25..=8.0).text("Speed"));
                ui.separator();

                ui.label("Formation:");
                ui.horizontal(|ui| {
                    for sz in FleetSize::ALL {
                        if ui.selectable_label(self.sim.fleet_size == sz, sz.label()).clicked() {
                            self.sim.fleet_size = sz;
                            self.sim.reset();
                        }
                    }
                });

                let roster_len = self.sim.roster.len();
                if roster_len > 0 {
                    ui.separator();
                    let red_name = self.sim.roster[self.sim.red_doctrine_idx % roster_len].name.clone();
                    egui::ComboBox::from_label("Red Fleet")
                        .selected_text(red_name)
                        .show_ui(ui, |ui| {
                            for idx in 0..roster_len {
                                let label = format!(
                                    "{} [{}]",
                                    self.sim.roster[idx].name, self.sim.roster[idx].ship_class
                                );
                                if ui.selectable_value(&mut self.sim.red_doctrine_idx, idx, label).clicked() {
                                    self.sim.reset();
                                }
                            }
                        });

                    egui::ComboBox::from_label("Red Order")
                        .selected_text(self.sim.red_order.label())
                        .show_ui(ui, |ui| {
                            for ord in TacticalOrder::ALL {
                                ui.selectable_value(&mut self.sim.red_order, ord, ord.label());
                            }
                        });

                    ui.separator();
                    let blue_name = self.sim.roster[self.sim.blue_doctrine_idx % roster_len].name.clone();
                    egui::ComboBox::from_label("Blue Fleet")
                        .selected_text(blue_name)
                        .show_ui(ui, |ui| {
                            for idx in 0..roster_len {
                                let label = format!(
                                    "{} [{}]",
                                    self.sim.roster[idx].name, self.sim.roster[idx].ship_class
                                );
                                if ui.selectable_value(&mut self.sim.blue_doctrine_idx, idx, label).clicked() {
                                    self.sim.reset();
                                }
                            }
                        });

                    egui::ComboBox::from_label("Blue Order")
                        .selected_text(self.sim.blue_order.label())
                        .show_ui(ui, |ui| {
                            for ord in TacticalOrder::ALL {
                                ui.selectable_value(&mut self.sim.blue_order, ord, ord.label());
                            }
                        });
                }

                ui.separator();
                ui.label("Live Scenario Triggers:");
                if ui.button("Deploy Spore Mist (-70% Beams)").clicked() {
                    self.sim.trigger_spore_mist();
                }
                if ui.button("Launch Red 6x Torpedo Bombers").clicked() {
                    self.sim.trigger_carrier_strike_wing(FleetTeam::Red);
                }
                if ui.button("Fire Blue 2000mm GREAT Torp").clicked() {
                    self.sim.trigger_great_torpedo(FleetTeam::Blue);
                }
                ui.separator();
                ui.label(format!(
                    "Flagship Graph: leaks={} valve={} weld={:.0}%",
                    self.sim.flagship_leaks,
                    if self.sim.flagship_valve_closed { "SHUT" } else { "OPEN" },
                    self.sim.flagship_repair_progress * 100.0
                ));
                ui.horizontal(|ui| {
                    if ui.button("Pipe Breach").clicked() {
                        self.sim.trigger_flagship_pipe_breach();
                    }
                    if ui.button("Toggle Valve").clicked() {
                        self.sim.trigger_flagship_isolation_valve();
                    }
                    if ui.button("Drydock Weld").clicked() {
                        self.sim.trigger_flagship_drydock_repair();
                    }
                });
            });

        egui::SidePanel::right("telemetry")
            .default_width(240.0)
            .show(ctx, |ui| {
                ui.heading("Live Telemetry");
                ui.label(format!(
                    "Time: {:.1}s | Tick: {} | Hash: 0x{:08x}",
                    self.sim.elapsed_sec,
                    self.sim.ticks,
                    self.sim.state_hash() & 0xFFFF_FFFF
                ));
                let (ra, rh, rmh, rs, rms) = self.sim.team_totals(FleetTeam::Red);
                let (ba, bh, bmh, bs, bms) = self.sim.team_totals(FleetTeam::Blue);

                ui.separator();
                ui.colored_label(Color32::from_rgb(240, 110, 96), format!("RED FLEET ({} alive, {} kills)", ra, self.sim.red_kills));
                ui.add(egui::ProgressBar::new((rh / rmh).clamp(0.0, 1.0)).text(format!("Hull {:.0}%", (rh / rmh) * 100.0)));
                ui.add(egui::ProgressBar::new((rs / rms).clamp(0.0, 1.0)).text(format!("Shield {:.0}%", (rs / rms) * 100.0)));

                ui.separator();
                ui.colored_label(Color32::from_rgb(96, 190, 250), format!("BLUE FLEET ({} alive, {} kills)", ba, self.sim.blue_kills));
                ui.add(egui::ProgressBar::new((bh / bmh).clamp(0.0, 1.0)).text(format!("Hull {:.0}%", (bh / bmh) * 100.0)));
                ui.add(egui::ProgressBar::new((bs / bms).clamp(0.0, 1.0)).text(format!("Shield {:.0}%", (bs / bms) * 100.0)));

                ui.separator();
                ui.label(format!(
                    "Proj: {} | Beams: {} | Wings: {} | Mist: {}",
                    self.sim.projectiles.len(),
                    self.sim.beams.len(),
                    self.sim.squadrons.len(),
                    self.sim.mist_clouds.len()
                ));
                ui.separator();
                ui.label("Combat Log:");
                egui::ScrollArea::vertical().show(ui, |ui| {
                    for line in self.sim.event_log.iter().rev() {
                        ui.small(line);
                    }
                });
            });

        egui::CentralPanel::default().show(ctx, |ui| {
            self.paint_battlefield(ui);
        });
    }
}

fn run_headless_smoke() {
    let mut sim = FleetBattleSandbox::new();
    sim.trigger_spore_mist();
    sim.trigger_carrier_strike_wing(FleetTeam::Red);
    sim.trigger_great_torpedo(FleetTeam::Blue);
    sim.trigger_flagship_pipe_breach();
    sim.trigger_flagship_isolation_valve();
    sim.trigger_flagship_drydock_repair();

    for _ in 0..160 {
        sim.step(0.05);
    }

    let (ra, rh, _, _, _) = sim.team_totals(FleetTeam::Red);
    let (ba, bh, _, _, _) = sim.team_totals(FleetTeam::Blue);
    assert!(sim.total_damage_dealt > 0.0, "headless smoke must deal combat damage");
    println!(
        "neutron_lab --headless-smoke OK: ticks={} elapsed={:.1}s red_alive={} red_hull={:.0} blue_alive={} blue_hull={:.0} total_dmg={:.0} hash=0x{:016x}",
        sim.ticks,
        sim.elapsed_sec,
        ra,
        rh,
        ba,
        bh,
        sim.total_damage_dealt,
        sim.state_hash()
    );
}

fn main() -> eframe::Result<()> {
    if std::env::args().any(|a| a == "--headless-smoke") {
        run_headless_smoke();
        return Ok(());
    }
    let options = eframe::NativeOptions {
        viewport: egui::ViewportBuilder::default()
            .with_inner_size([1360.0, 820.0])
            .with_title("Stormkeel — Fleet Battle Sandbox (v0.10-alpha)"),
        ..Default::default()
    };
    eframe::run_native(
        "Stormkeel — Fleet Battle Sandbox",
        options,
        Box::new(|_cc| Ok(Box::new(NeutronLabApp::default()))),
    )
}
