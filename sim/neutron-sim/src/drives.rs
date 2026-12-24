//! The makes of thrusters, lift cores and fins, as `config/balance/drives.toml` has them.

use serde::Deserialize;

const EMBEDDED: &str = include_str!("../../../config/balance/drives.toml");

#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum DriveAim {
    Thruster,
    Lift,
    Rudder,
    Fin,
}

/// One make. The file says what each number means.
#[derive(Debug, Clone, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct DriveSpec {
    pub id: u32,
    pub key: String,
    pub aim: DriveAim,
    pub newtons: f64,
    pub back: f64,
    pub swing_deg: f64,
    pub swing_seconds: f64,
    pub seconds: f64,
    pub top_speed: f64,
    pub cruise: f64,
    pub cost: f64,
    pub kw_per_kn: f64,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ControlSpec {
    pub kw_per_t: [f64; 3],
}

#[derive(Debug, Clone, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct DrivesConfig {
    pub drive: Vec<DriveSpec>,
    pub control: ControlSpec,
}

impl DrivesConfig {
    pub fn embedded() -> Result<Self, String> {
        Self::parse(EMBEDDED)
    }

    pub fn parse(text: &str) -> Result<Self, String> {
        let all: Self = toml::from_str(text).map_err(|e| format!("drives.toml parse error: {e}"))?;
        for (i, d) in all.drive.iter().enumerate() {
            let numbers = [
                (d.newtons, 1.0, 1e12),
                (d.back, 0.0, 1.0),
                (d.swing_deg, 0.0, 60.0),
                (d.swing_seconds, 0.0, 600.0),
                (d.seconds, 0.05, 600.0),
                (d.top_speed, 1.0, 1000.0),
                (d.cruise, 0.01, 1.0),
                (d.cost, 0.01, 1000.0),
                (d.kw_per_kn, 0.0, 1e6),
            ];
            let twice = all.drive[..i].iter().any(|o| o.id == d.id || o.key == d.key);
            if twice || !numbers.iter().all(|(v, lo, hi)| (lo..=hi).contains(&v)) {
                return Err(format!("drives.toml, {}: a number out of range, or an id or key that another has", d.key));
            }
        }
        if !all.control.kw_per_t.iter().all(|v| (0.0..=1e6).contains(v)) {
            return Err("drives.toml: the power of a control is out of range".into());
        }
        Ok(all)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_table_is_sound_and_a_bad_one_is_refused() {
        let all = DrivesConfig::embedded().unwrap();
        assert!(all.drive.len() >= 5);
        for (good, bad) in [("id = 2", "id = 1"), ("cruise = 0.85", "cruise = nan"), ("top_speed = 40.0", "top_speed = 0.0"), ("back = 0.6", "bakc = 0.6")] {
            assert!(DrivesConfig::parse(&EMBEDDED.replacen(good, bad, 1)).is_err(), "{bad}");
        }
    }
}
