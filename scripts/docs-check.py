#!/usr/bin/env python3
"""just docs-check: hold docs to the caps, frontmatter and links in config/docs-check.toml.

    python3 scripts/docs-check.py            # report; fail on enforced groups
    python3 scripts/docs-check.py --write    # also regenerate generated docs
    python3 scripts/docs-check.py --strict   # fail on every group
"""
from __future__ import annotations

import argparse
import datetime as dt
import re
import subprocess
import sys
import tomllib
from dataclasses import dataclass
from pathlib import Path

import faction_docs

ROOT = Path(__file__).resolve().parent.parent
CONFIG = ROOT / "config" / "docs-check.toml"

READABLE = ("*.md", "*.html", "*.toml", "*.json", "*.properties", "*.py", "*.rs", "*.java", "*.wgsl", "*.svg", "*.gradle", "*.sh", "*.yml", "*.yaml", "*.cfg",
            "justfile")
GROUPS = ("size", "links", "retired", "frontmatter", "plans", "decisions", "generated", "tool-files", "repeats")
KINDS = {"rule", "design", "howto", "reference", "plan", "decision"}
AREAS = {"platform", "sim", "mod", "assets", "gameplay", "multiplayer", "ops"}
STATUSES = {"current", "draft"}
GENERATED = {"docs/decisions/index.md", "docs/README.md", faction_docs.PAGE, faction_docs.CRAFTS_PAGE}
AREA_ORDER = ("platform", "gameplay", "sim", "mod", "multiplayer", "assets", "ops")
TITLE_RE = re.compile(r"^# (.+)$", re.M)
LINK_RE = re.compile(r"\[[^\]]*\]\(<?([^)\s>]+)>?(?:\s+\"[^\"]*\")?\)")
HEADING_RE = re.compile(r"^### (D-\S*)(.*)$", re.M)
ENTRY_RE = re.compile(r"^D-(\d{3,}) · (\d{4}-\d{2}-\d{2}) · ([^·]+?) · (.+)$")
FENCE_RE = re.compile(r"^[ \t]*(`{3,}|~{3,})[^\n]*\n.*?^[ \t]*\1[ \t]*$", re.M | re.S)
INLINE_CODE_RE = re.compile(r"`[^`\n]*`")
RETIREMENT_RE = re.compile(r"\b(retire[sd]?|retirement|deleted|removed)\b", re.I)
REPEAT_MIN = 120


@dataclass
class Finding:
    group: str
    level: str
    path: str
    message: str


def glob_match(path: str, pattern: str) -> bool:
    regex = ""
    i = 0
    while i < len(pattern):
        if pattern.startswith("**/", i):
            regex += "(?:.*/)?"
            i += 3
        elif pattern.startswith("**", i):
            regex += ".*"
            i += 2
        elif pattern[i] == "*":
            regex += "[^/]*"
            i += 1
        elif pattern[i] == "?":
            regex += "[^/]"
            i += 1
        else:
            regex += re.escape(pattern[i])
            i += 1
    return re.fullmatch(regex, path) is not None


def git(root: Path, *args: str) -> subprocess.CompletedProcess:
    return subprocess.run(["git", "-C", str(root), *args], capture_output=True, text=True, check=False)


def markdown_files(root: Path) -> list[str]:
    files: set[str] = set()
    for args in (("ls-files", "-z"), ("ls-files", "-z", "--others", "--exclude-standard")):
        result = subprocess.run(["git", "-C", str(root), *args, "*.md", "**/*.md"], capture_output=True)
        if result.returncode != 0:
            print("docs:check: cannot list git files", file=sys.stderr)
            continue
        files.update(p for p in result.stdout.decode().split("\0") if p)
    return sorted(p for p in files if (root / p).is_file())


def frontmatter(text: str) -> dict[str, str] | None:
    if not text.startswith("---\n"):
        return None
    end = text.find("\n---", 4)
    if end < 0:
        return None
    fields: dict[str, str] = {}
    for line in text[4:end].splitlines():
        key, sep, value = line.partition(":")
        if sep:
            fields[key.strip()] = value.split("#", 1)[0].strip()
    return fields


def needs_frontmatter(path: str) -> bool:
    name = path.rsplit("/", 1)[-1]
    if name in ("AGENTS.md", "SKILL.md", "CLAUDE.md") or path in GENERATED:
        return False
    return path.startswith("docs/") or "/docs/" in path


def strip_fences(text: str) -> str:
    return FENCE_RE.sub("", text)


def sentences(text: str) -> list[str]:
    units: list[str] = []
    for block in re.split(r"\n\s*\n|\n(?=\s*(?:[-*|]|\d+\.) )", text):
        units.extend(re.split(r"(?<=[.;!?])\s+", block))
    return units


def area_changed_since(root: Path, path: str, since: dt.date) -> bool:
    folder = str(Path(path).parent)
    return bool(git(root, "log", "-1", "--format=%H", f"--since={since.isoformat()}", "--", folder).stdout.strip())


def root_paragraphs(root: Path) -> list[str]:
    agents = root / "AGENTS.md"
    if not agents.exists():
        return []
    paras = [" ".join(p.split()) for p in re.split(r"\n\s*\n|\n(?=\s*[-*] )", strip_fences(agents.read_text()))]
    return [p.lstrip("-* ") for p in paras if len(p) >= REPEAT_MIN]


def other_games(root: Path, words: list[str]) -> list[Finding]:
    """Names of other games in what people can read: docs, settings and code, but not in ids."""
    if not words:
        return []
    listed = subprocess.run(["git", "-C", str(root), "ls-files", "-z", *READABLE], capture_output=True, text=True, check=True)
    # Captions are in capitals. Other spellings stay free, because they may be command words or parts.
    spellings = [re.escape(s) for w in words for s in (w, w.upper())]
    word = re.compile(rf"(?<!\w)(?:{'|'.join(spellings)})(?!\w)")
    return [Finding("retired", "fail", path, f"line {n} says `{hit[0]}`, a name from another game")
            for path in listed.stdout.split("\0") if path and (root / path).is_file()
            and not path.startswith("docs/decisions/") and path not in ("config/docs-check.toml", "config/old-names.toml")
            for n, line in enumerate((root / path).read_text(errors="replace").split("\n"), 1) if (hit := word.search(line))]


def check(root: Path, cfg: dict, today: dt.date) -> tuple[list[Finding], dict[str, str]]:
    findings: list[Finding] = other_games(root, cfg.get("other-games", []))
    exempt = cfg.get("exempt", [])
    caps = cfg.get("cap", [])
    retired = cfg.get("retired", [])
    files = [p for p in markdown_files(root) if not any(glob_match(p, g) for g in exempt)]
    repeats = root_paragraphs(root)
    decisions: dict[str, list[str]] = {}
    decision_rows: list[tuple[int, str, str, str]] = []
    replaces: list[tuple[str, str, str]] = []
    replaced_by: dict[str, str] = {}
    doc_rows: list[tuple[str, str, str, str]] = []

    for name in ("CLAUDE.md", "GEMINI.md"):
        if (root / name).exists():
            findings.append(Finding("tool-files", "fail", name,
                                    "no per-tool rule copy at the root: every tool reads AGENTS.md"))

    for path in files:
        full = root / path
        raw = full.read_bytes()
        text = raw.decode("utf-8", errors="replace")
        size = len(raw)

        for cap in ([] if path in GENERATED else caps):
            if glob_match(path, cap["glob"]):
                fail, warn, lines = cap.get("fail", 0), cap.get("warn", 0), cap.get("lines", 0)
                if fail and size > fail:
                    findings.append(Finding("size", "fail", path, f"{size} bytes, over the {fail}-byte cap"))
                elif warn and size > warn:
                    findings.append(Finding("size", "warn", path, f"{size} bytes, over the {warn}-byte warning"))
                if lines and text.count("\n") > lines:
                    findings.append(Finding("size", "fail", path, f"{text.count(chr(10))} lines, over {lines}"))
                break

        unfenced = strip_fences(text)
        for target in LINK_RE.findall(INLINE_CODE_RE.sub("", unfenced)):
            if re.match(r"^[a-z][a-z0-9+.-]*:", target) or target.startswith(("#", "/")):
                continue
            rel = target.split("#", 1)[0]
            if not rel or "(" in rel:
                continue
            dest = (full.parent / rel).resolve()
            if not dest.exists():
                findings.append(Finding("links", "fail", path, f"broken link: {target}"))

        if not path.startswith("docs/decisions/"):
            hits: set[str] = set()
            for unit in sentences(unfenced):
                if RETIREMENT_RE.search(unit):
                    continue
                hits.update(name for name in retired if name in unit)
            for name in sorted(hits):
                findings.append(Finding("retired", "fail", path, f"names retired `{name}`"))

        if repeats and path != "AGENTS.md" and (path.startswith(("docs/agents/", ".agents/skills/"))
                                                or path.endswith("/SKILL.md")):
            flat = " ".join(unfenced.split())
            for para in repeats:
                if para in flat:
                    findings.append(Finding("repeats", "warn", path,
                                            f"repeats a root AGENTS.md paragraph word for word: \"{para[:60]}...\""))

        if path.startswith("docs/") and path not in GENERATED and not path.startswith("docs/decisions/"):
            fm_row = frontmatter(text) or {}
            body = unfenced[unfenced.find("\n---", 4) + 4:] if fm_row else unfenced
            title = TITLE_RE.search(body)
            doc_rows.append((fm_row.get("area", ""), path, title.group(1).strip() if title else path.rsplit("/", 1)[-1],
                             fm_row.get("kind", "")))

        in_plans = path.startswith("docs/plans/")
        if needs_frontmatter(path):
            fm = frontmatter(text)
            if fm is None:
                findings.append(Finding("frontmatter", "fail", path, "doc without frontmatter"))
                if in_plans:
                    findings.append(Finding("plans", "fail", path, "plan without frontmatter and `expires:`"))
            else:
                kind = fm.get("kind", "")
                if kind not in KINDS:
                    findings.append(Finding("frontmatter", "fail", path, f"kind `{kind}` is not one of {sorted(KINDS)}"))
                if fm.get("area", "") not in AREAS:
                    findings.append(Finding("frontmatter", "fail", path,
                                            f"area `{fm.get('area', '')}` is not one of {sorted(AREAS)}"))
                if "status" in fm and fm["status"] not in STATUSES:
                    findings.append(Finding("frontmatter", "fail", path, f"status `{fm['status']}` is not current or draft"))
                if not fm.get("last_verified"):
                    findings.append(Finding("frontmatter", "fail", path, "no last_verified date"))
                else:
                    try:
                        verified = dt.date.fromisoformat(fm["last_verified"])
                        if (today - verified).days > 90 and area_changed_since(root, path, verified):
                            findings.append(Finding("frontmatter", "warn", path,
                                                    f"last_verified {verified} is over 90 days old and its area changed since"))
                    except ValueError:
                        findings.append(Finding("frontmatter", "fail", path, "last_verified is not a date"))
                if in_plans and kind != "plan":
                    findings.append(Finding("plans", "fail", path, f"a doc in docs/plans/ has kind `{kind}`, not plan"))
                if kind == "plan" or in_plans:
                    try:
                        expires = dt.date.fromisoformat(fm.get("expires", ""))
                        if expires < today:
                            findings.append(Finding("plans", "fail", path,
                                                    f"plan expired {expires}: fold its design into a design doc and delete it"))
                    except ValueError:
                        findings.append(Finding("plans", "fail", path, "plan without an `expires:` date"))

        if path.startswith("docs/decisions/") and path not in GENERATED:
            for match in HEADING_RE.finditer(unfenced):
                heading = f"{match.group(1)}{match.group(2)}"
                entry = ENTRY_RE.match(heading)
                if not entry:
                    findings.append(Finding("decisions", "fail", path,
                                            f"malformed decision heading: `### {heading[:60]}`"))
                    continue
                did = f"D-{entry.group(1)}"
                decisions.setdefault(did, []).append(path)
                decision_rows.append((int(entry.group(1)), entry.group(2), entry.group(3).strip(), entry.group(4).strip()))
                body = unfenced[match.end():].split("\n### ", 1)[0]
                line = re.search(r"^Supersedes: (.*)$", body, re.M)
                newer, _, mark = (line.group(1) if line else "none").partition("Superseded by:")
                if mark:
                    replaced_by[did] = mark.strip()
                if not newer.startswith("none"):
                    replaces += [(path, did, old) for old in re.findall(r"D-\d+", re.sub(r"\([^)]*\)", "", newer))]

    for did, where in sorted(decisions.items()):
        if len(where) > 1:
            findings.append(Finding("decisions", "fail", where[0], f"{did} is defined {len(where)} times"))
    for path, did, old in replaces:
        if old in decisions and not re.search(rf"{did}\b", replaced_by.get(old, "")):
            findings.append(Finding("decisions", "fail", path,
                                    f"{did} supersedes {old}, but {old}'s entry has no `Superseded by: {did}`"))

    generated: dict[str, str] = {}
    if (root / "docs/decisions").is_dir():
        rows = ["# Decisions index", "",
                "Generated by `just docs-check --write`; never edit by hand. Entries live in the monthly files.",
                "", "| ID | Date | Who | Decision |", "|---|---|---|---|"]
        for number, date, who, title in sorted(decision_rows):
            mark = replaced_by.get(f"D-{number:03d}")
            rows.append(f"| D-{number:03d} | {date} | {who} | {title}{f' · **superseded by {mark}**' if mark else ''} |")
        generated["docs/decisions/index.md"] = "\n".join(rows) + "\n"
    if doc_rows and "generated" in cfg.get("enforce", []):
        generated["docs/README.md"] = docs_readme(doc_rows)
    if (root / faction_docs.SOURCE).exists():
        generated.update(faction_docs.generate((root / faction_docs.SOURCE).read_text()))
    for path, want in generated.items():
        have = (root / path).read_text() if (root / path).exists() else None
        if have != want:
            findings.append(Finding("generated", "fail", path, "stale: run `just docs-check --write`"))
    return findings, generated


def docs_readme(rows: list[tuple[str, str, str, str]]) -> str:
    out = ["# Stormkeel Docs Map", "",
           "Generated by `just docs-check --write` from each doc's frontmatter; never edit by hand.",
           "Rules start at [`AGENTS.md`](../AGENTS.md); decisions live in [decisions](decisions/index.md).", ""]
    areas = sorted({r[0] for r in rows}, key=lambda a: (AREA_ORDER.index(a) if a in AREA_ORDER else len(AREA_ORDER), a))
    for area in areas:
        out += [f"## {area.capitalize() if area else 'Uncategorized'}", "", "| Doc | Kind | Path |", "|---|---|---|"]
        for _, path, title, kind in sorted(r for r in rows if r[0] == area):
            rel = path[len("docs/"):]
            label = title.replace("\\", "\\\\").replace("|", "\\|").replace("[", "\\[").replace("]", "\\]")
            out.append(f"| [{label}]({rel}) | {kind or '—'} | `{rel}` |")
        out.append("")
    return "\n".join(out)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--config", type=Path, default=CONFIG)
    parser.add_argument("--write", action="store_true", help="regenerate generated docs first")
    parser.add_argument("--strict", action="store_true", help="fail on every group")
    parser.add_argument("--today", type=dt.date.fromisoformat, default=dt.date.today())
    parser.add_argument("--quiet", action="store_true", help="print only the summary")
    args = parser.parse_args(argv)

    cfg = tomllib.loads(args.config.read_text())
    more = args.config.with_name("old-names.toml")
    for key, names in tomllib.loads(more.read_text()).items() if more.is_file() else ():
        cfg[key] = [*cfg.get(key, []), *names]
    enforce = set(GROUPS) if args.strict else set(cfg.get("enforce", []))
    unknown = enforce - set(GROUPS)
    if unknown:
        print(f"docs:check: unknown groups in enforce: {sorted(unknown)}", file=sys.stderr)
        return 2

    findings, generated = check(args.root, {**cfg, "enforce": enforce}, args.today)
    if args.write and generated:
        for path, content in generated.items():
            (args.root / path).write_text(content)
        findings = [f for f in findings if f.group != "generated"]

    failed = [f for f in findings if f.level == "fail" and f.group in enforce]
    if not args.quiet:
        for f in sorted(findings, key=lambda f: (f.group, f.path)):
            mark = "FAIL" if f in failed else f.level
            print(f"{mark:4} {f.group:11} {f.path}: {f.message}")
    counts = {g: sum(1 for f in findings if f.group == g) for g in GROUPS}
    summary = ", ".join(f"{g} {n}{' (enforced)' if g in enforce else ''}" for g, n in counts.items() if n or g in enforce)
    print(f"docs:check: {len(findings)} findings ({summary or 'none'}); {len(failed)} failing")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
