set shell := ["bash", "-euo", "pipefail", "-c"]

# Helper: run Gradle with JDK 21 if available on multi-JDK Linux hosts, else inherit JAVA_HOME.
_jdk := 'if [ -z "${JAVA_HOME:-}" ] && [ -d /usr/lib/jvm/java-21-openjdk ]; then export JAVA_HOME=/usr/lib/jvm/java-21-openjdk; fi'
_gradle := _jdk + '; ./gradlew'
# Helper: incremental Cargo debug builds vs sccache-accelerated release builds (no hardcoded host paths).
_cargo_dev := 'unset RUSTC_WRAPPER; export CARGO_INCREMENTAL=1; cargo'
_cargo_rel := 'export CARGO_INCREMENTAL=0; if [ -z "${RUSTC_WRAPPER:-}" ] && command -v sccache >/dev/null 2>&1; then export RUSTC_WRAPPER=sccache; fi; cargo'

# List available recipes
default:
    @just --list

# Full local verification gate (docs + workflow + assets + audio + Rust sim + soak + NeoForge mod & JNI/netcode tests + ship module)
check: docs-check workflow-test assets-check sim-test sim-soak sim-build mod-build ships-build

# Validate docs format, caps, links, frontmatter, and decision IDs
docs-check *args:
    python3 scripts/docs-check.py {{args}}

# Regenerate docs/README.md, docs/decisions/index.md the faction ties page and map, and the craft numbers, then validate
docs-check-write:
    python3 scripts/docs-check.py --write

# Rename a faction (or its town with --town) everywhere: just faction-rename solaric_hawk "New Name"
faction-rename id name *args:
    python3 scripts/faction_docs.py {{quote(id)}} {{quote(name)}} {{args}}

# Unit-test the workflow & verification scripts (`docs-check.py`, `generate_assets.py`, ship verifier, concept solver)
workflow-test:
    python3 scripts/run_tests.py

# --- Assets & 3D Models (Create palette textures, Minecraft JSON, Blockbench .bbmodel) ---

assets-gen:
    python3 scripts/generate_assets.py --write --check

# Draw every building-block tile, three by three, into one picture to look at
tile-sheet out="mod/build/block-tiles.png":
    python3 scripts/generate_assets.py --tile-sheet "{{out}}"

assets-check:
    python3 scripts/generate_assets.py --check

# --- Procedural Sound Effects & sounds.json (mono 3D spatial + stereo 2D altitude beds) ---

# --- Real 3D Rendering (Blender Cycles OptiX & Rust wgpu live battle viewer, D-015) ---

# Stand an exported ship in a real Minecraft world, let it settle, and compare every block
prove-build structure: sim-build
    #!/usr/bin/env bash
    set -euo pipefail
    file="$(realpath -e -- {{quote(structure)}})"
    [[ -f "$file" && -r "$file" && -s "$file" ]] || { echo "not a readable structure file: $file" >&2; exit 1; }
    # The other game tests run in the same server; only the proof's own line, with a token that nothing else knows, decides about the ship.
    token="$(cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen)"
    mkdir -p .agent-tmp; log="$(mktemp -p .agent-tmp prove-build.XXXXXX)"; trap 'rm -f -- "$log"' EXIT
    {{_jdk}}; python3 scripts/minecraft_copy.py gameTestServer --jvm="-Dneutron.build=$file" --jvm="-Dneutron.build.token=$token" 2>&1 | tee "$log" || true
    grep -qE "\\[de\\.pr\\.ne\\.ga\\.BuildProofGameTests/\\]: build proof $token PASSED\$" "$log" || { echo "prove-build: FAILED: the ship did not stay as it was built, or was never judged" >&2; exit 1; }
    echo "prove-build: the ship stays as it was built"

# How long shields take for a thousand explosions, against the limits of D-062. Give it the machine alone, best at night; before a release and after larger changes to shields
shield-timing: sim-build
    #!/usr/bin/env bash
    set -uo pipefail
    mkdir -p .agent-tmp/shield-timing; record=".agent-tmp/shield-timing/$(git rev-parse --short=12 HEAD)$(git diff --quiet HEAD || echo -changed).txt"
    {
        echo "$(date -Is) commit $(git rev-parse HEAD)$(git diff --quiet HEAD || echo ', with changes')"
        echo "machine: $(uname -srm), $(sed -n 's/^model name[^:]*: //p' /proc/cpuinfo | head -n 1), $(getconf _NPROCESSORS_ONLN) threads"
        echo "load before: $(uptime | sed 's/.*average[s]*: //')"
    } | tee "$record"
    {{_jdk}}; python3 scripts/minecraft_copy.py gameTestServer --jvm=-Dneutron.shieldTiming=true 2>&1 | tee "$record.log"; code=${PIPESTATUS[0]}
    { grep -E "1000 explosions|failed at|required tests" "$record.log"; echo "load after: $(uptime | sed 's/.*average[s]*: //')"; echo "exit code: $code"; } | tee -a "$record"
    echo "shield-timing: kept in $record"; exit "$code"

# Ask the real game how its blocks join each other, and keep the answers for the test of the block check
joins-table: sim-build
    #!/usr/bin/env bash
    set -euo pipefail
    mkdir -p .agent-tmp; list="$(realpath .agent-tmp)/joins.txt"; trap 'rm -f -- "$list" "$list.out"' EXIT; rm -f -- "$list.out"
    python3 scripts/joins_table.py ids "$list"
    {{_jdk}}; python3 scripts/minecraft_copy.py gameTestServer --jvm="-Dneutron.joins=$list" || true  # other tests do not decide here
    python3 scripts/joins_table.py keep "$list"

# Picture of a finished .blend with the real Minecraft, Create and mod textures; needs one `just mod-build`, never saves a scene
preview-real blend out *args:
    PATH=/usr/bin:/bin:$PATH blender --background --factory-startup --python-exit-code 1 --python scripts/preview_real_textures.py -- "{{blend}}" --out "{{out}}" {{args}}

render-sim *args:
    {{_cargo_rel}} run --release --manifest-path sim/Cargo.toml --bin neutron-render -- --out docs/assets/concept/render-wgpu-live-battle.png {{args}}

# Launch the standalone interactive Rust egui + wgpu Fleet Battle Sandbox (pass `--headless-smoke` for CI)
render-lab *args:
    {{_cargo_rel}} run --release --manifest-path sim/Cargo.toml --bin neutron_lab -- {{args}}

# --- Selective Git LFS (Cloudflare R2 Worker managed by the private workspace, D-018) ---

lfs-setup:
    scripts/lfs/setup.sh

# --- Simulation (Rust, local-first with incremental dev & sccache release caching) ---

sim-test:
    {{_cargo_dev}} test --manifest-path sim/Cargo.toml

sim-soak:
    {{_cargo_rel}} test --release --manifest-path sim/Cargo.toml -- --ignored soak

sim-arena *args:
    {{_cargo_rel}} run --release --manifest-path sim/Cargo.toml --bin neutron_balance -- arena --config-dir config/balance {{args}}

sim-econ-soak *args:
    {{_cargo_rel}} run --release --manifest-path sim/Cargo.toml --bin neutron_balance -- econ-soak --config-dir config/balance {{args}}

# Automated Ship Sea-Trial & Survival Certification across all ship archetypes (pass `--ship <id>` to filter)
ship-trial *args:
    {{_cargo_rel}} run --release --manifest-path sim/Cargo.toml --bin neutron_balance -- ship-trial --config-dir config/balance {{args}}

sim-build:
    {{_cargo_rel}} build --release --manifest-path sim/Cargo.toml

sim-bench:
    {{_cargo_rel}} bench --manifest-path sim/Cargo.toml

# --- Local Disk & Build Cache Hygiene ---

disk-status:
    @df -h .
    @du -sh sim/target mod/build mod/.gradle .agent-tmp studio docs/assets 2>/dev/null || true
    @if command -v sccache >/dev/null 2>&1; then (sccache --show-stats | sed -n '1,12p') || true; fi

disk-clean-scratch:
    @find .agent-tmp/gates -mindepth 1 -maxdepth 1 -mtime +7 -exec rm -rf {} + 2>/dev/null || true
    @rm -rf .agent-tmp/balance-reports 2>/dev/null || true
    @echo "Cleaned stale gate logs (>7d) and ephemeral balance reports (incremental caches preserved)."

# --- Minecraft Mod (NeoForge 1.21.1, local-first) ---

mod-build: sim-build
    cd mod && {{_gradle}} test build

# Each Minecraft copy has its own folder, port and build snapshot, so several may run at once from one checkout.
# Options are checked first, so a wrong one costs no build.
# `--keep` plays in mod/run, which keeps its world and settings; the default starts fresh.
[positional-arguments]
mod-gametest *args:
    @python3 scripts/minecraft_copy.py check:gameTestServer --project mod "$@"
    @{{quote(just_executable())}} --justfile {{quote(justfile())}} sim-build
    {{_jdk}}; exec python3 scripts/minecraft_copy.py gameTestServer --project mod "$@"

mod-nettest: sim-build
    cd mod && {{_gradle}} test --tests '*NetStability*' --tests '*FfiRoundTrip*'

[positional-arguments]
run-client *args:
    @python3 scripts/minecraft_copy.py check:client --project mod "$@"
    @{{quote(just_executable())}} --justfile {{quote(justfile())}} sim-build
    {{_jdk}}; exec python3 scripts/minecraft_copy.py client --project mod "$@"

[positional-arguments]
run-server *args:
    @python3 scripts/minecraft_copy.py check:server --project mod "$@"
    @{{quote(just_executable())}} --justfile {{quote(justfile())}} sim-build
    {{_jdk}}; exec python3 scripts/minecraft_copy.py server --project mod "$@"

# --- Ship module: our own engine's ships as a mod of its own, without Sable on any class path ---

ships-build: sim-build
    cd ships && {{_jdk}}; ../mod/gradlew build

[positional-arguments]
ships-gametest *args:
    @python3 scripts/minecraft_copy.py check:gameTestServer --project ships "$@"
    @{{quote(just_executable())}} --justfile {{quote(justfile())}} sim-build
    {{_jdk}}; exec python3 scripts/minecraft_copy.py gameTestServer --project ships "$@"

# gamescope ends with 0 even if this fails: read the last line, "two-players: passed" or "two-players: FAILED".
# Two real clients on one flying ship; by hand, needs a display (or gamescope --backend headless) and about 7 GB
ships-two-players: sim-build
    {{_jdk}}; exec python3 scripts/two_players.py
