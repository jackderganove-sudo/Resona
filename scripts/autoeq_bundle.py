#!/usr/bin/env python3
"""Builds the compact AutoEq bundle (round 16) from a checkout of
https://github.com/jaakkopasanen/AutoEq (MIT). Only the parametric EQ results are
needed; a sparse clone is enough:

    git clone --depth 1 --filter=blob:none --sparse https://github.com/jaakkopasanen/AutoEq.git autoeq
    cd autoeq && git sparse-checkout set --no-cone '/results/**/*ParametricEQ.txt' '/results/README.md' '/LICENSE'
    python3 scripts/autoeq_bundle.py autoeq app/src/main/assets/autoeq/profiles.txt

One profile per model: the source AutoEq recommends (results/README.md), otherwise the
first other source that has the model. Line format (UTF-8, one model per line):

    name|source|preamp|T fc gain q,T fc gain q,...      T = L (low shelf) P (peak) H (high shelf)

The header line starts with '#' and names the AutoEq commit. Same file in both repos
(Resona-Android assets, Resona iPad bundle).
"""
import re
import subprocess
import sys
import urllib.parse
from pathlib import Path

FILTER = re.compile(r"Filter\s+\d+:\s+ON\s+(LSC|PK|HSC|LS|HS|PEQ)\s+Fc\s+([\d.]+)\s+Hz\s+Gain\s+(-?[\d.]+)\s+dB\s+Q\s+([\d.]+)")
PREAMP = re.compile(r"Preamp:\s+(-?[\d.]+)\s+dB")
KIND = {"LSC": "L", "LS": "L", "PK": "P", "PEQ": "P", "HSC": "H", "HS": "H"}
LINK = re.compile(r"^- \[(.+?)\]\(\./(.+?)\)\s*$")


def parse(path: Path):
    text = path.read_text(encoding="utf-8", errors="replace")
    pre = PREAMP.search(text)
    filters = []
    for kind, fc, gain, q in FILTER.findall(text):
        filters.append(f"{KIND[kind]} {float(fc):g} {float(gain):g} {float(q):g}")
    if not filters:
        return None
    return (float(pre.group(1)) if pre else 0.0), filters


def main(src: str, out: str) -> None:
    root = Path(src)
    results = root / "results"
    by_model: dict[str, list[Path]] = {}
    for f in sorted(results.rglob("*ParametricEQ.txt")):
        by_model.setdefault(f.parent.name, []).append(f)

    chosen: dict[str, Path] = {}
    for line in (results / "README.md").read_text(encoding="utf-8").splitlines():
        m = LINK.match(line)
        if not m:
            continue
        name, rel = m.group(1), urllib.parse.unquote(m.group(2))
        folder = results / rel
        files = list(folder.glob("*ParametricEQ.txt")) if folder.is_dir() else []
        if files:
            chosen[name] = files[0]
        elif name in by_model:
            chosen[name] = by_model[name][0]
    for name, files in by_model.items():
        chosen.setdefault(name, files[0])

    try:
        commit = subprocess.run(["git", "-C", src, "rev-parse", "--short=12", "HEAD"],
                                capture_output=True, text=True, check=True).stdout.strip()
    except Exception:
        commit = "unknown"
    lines = [f"# AutoEq parametric EQ results (MIT, github.com/jaakkopasanen/AutoEq @ {commit}); "
             "name|source|preamp|T fc gain q,... (L low shelf, P peak, H high shelf)"]
    skipped = 0
    for name in sorted(chosen, key=str.casefold):
        parsed = parse(chosen[name])
        if parsed is None or "|" in name:
            skipped += 1
            continue
        preamp, filters = parsed
        source = chosen[name].relative_to(results).parts[0]
        lines.append(f"{name}|{source}|{preamp:g}|{','.join(filters)}")
    Path(out).parent.mkdir(parents=True, exist_ok=True)
    Path(out).write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"{len(lines) - 1} profiles, {skipped} skipped, {Path(out).stat().st_size // 1024} KiB → {out}")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
