#!/usr/bin/env python3
"""Tani raporu — toleransli derleme kosusunun TUM islerini toplar, hatalari listeler.

Cikis kodu HER ZAMAN 0'dir: bu bir BILGI kapisidir, kirmizi yanmaz.
Kullanim:
  python3 scripts/ci/tani_rapor.py --run-id 123 --out tani-raporu.md --json tani-raporu.json
  (GITHUB_TOKEN ortamda; repo GITHUB_REPOSITORY ya da --repo)
"""
from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import tempfile
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from collect_failures import collect  # noqa: E402

ANSI = re.compile(r"\x1b\[[0-9;]*m")


def api(path: str) -> dict:
    repo = os.environ.get("GITHUB_REPOSITORY", "431veysel-coder/openminis-tr")
    url = f"https://api.github.com/repos/{repo}{path}"
    req = urllib.request.Request(
        url,
        headers={
            "Authorization": "Bearer " + os.environ["GITHUB_TOKEN"],
            "Accept": "application/vnd.github+json",
            "User-Agent": "minis-tani",
        },
    )
    with urllib.request.urlopen(req, timeout=60) as r:
        return json.load(r)


def job_log(job_id: int) -> str:
    """Job gunlugunu indirir. curl -L kullanilir: Authorization basligi baska
    host'a (blob) gecmez, imzali URL zaten yetkili."""
    fd, path = tempfile.mkstemp(suffix=".log")
    os.close(fd)
    try:
        subprocess.run(
            [
                "curl", "-sL", "-o", path,
                "-H", "Authorization: Bearer " + os.environ["GITHUB_TOKEN"],
                "-H", "Accept: application/vnd.github+json",
                f"https://api.github.com/repos/{os.environ.get('GITHUB_REPOSITORY', '431veysel-coder/openminis-tr')}/actions/jobs/{job_id}/logs",
            ],
            timeout=180, check=False,
        )
        return Path(path).read_text("utf-8", "ignore")
    finally:
        try:
            os.unlink(path)
        except OSError:
            pass


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--run-id", required=True)
    ap.add_argument("--out", default="tani-raporu.md")
    ap.add_argument("--json", default="tani-raporu.json")
    a = ap.parse_args()

    jobs = api(f"/actions/runs/{a.run_id}/jobs")["jobs"]
    rows, details = [], []
    for j in jobs:
        log = job_log(j["id"])
        res = collect(ANSI.sub("", log))
        bad_steps = [s["name"] for s in j.get("steps", []) if s.get("conclusion") == "failure"]
        rows.append({
            "is": j["name"], "durum": j.get("conclusion") or j.get("status"),
            "kirmizi_adim": bad_steps,
            "derleme_hatasi": len(res["compile_errors"]),
            "test_hatasi": len(res["test_failures"]),
            "kapi_ihlali": len(res["gate_violations"]),
            "ozet": res.get("summary", ""),
            "dosyalar": res.get("compile_by_file", {}),
        })
        if res["compile_errors"] or res["test_failures"] or res["gate_violations"] or bad_steps:
            details.append({"is": j["name"], "kirmizi_adim": bad_steps, "res": res})

    lines = ["# Tani raporu — toleransli derleme", "",
             f"Kosu: https://github.com/{os.environ.get('GITHUB_REPOSITORY', '431veysel-coder/openminis-tr')}/actions/runs/{a.run_id}", "",
             "| is | durum | kirmizi adim | derleme | test | kapi |", "|---|---|---|---:|---:|---:|"]
    for r in rows:
        lines.append(f"| {r['is']} | {r['durum']} | {', '.join(r['kirmizi_adim']) or '—'} | {r['derleme_hatasi']} | {r['test_hatasi']} | {r['kapi_ihlali']} |")
    lines.append("")
    for d in details:
        lines.append(f"## {d['is']}")
        for k in d["kirmizi_adim"]:
            lines.append(f"- kirmizi adim: `{k}`")
        ce = d["res"]["compile_errors"]
        if ce:
            lines.append(f"### Derleme hatalari ({len(ce)})")
            seen = set()
            for c in ce[:200]:
                key = (c["file"], c["line"], c["message"][:80])
                if key in seen:
                    continue
                seen.add(key)
                lines.append(f"- `{c['file']}:{c['line']}:{c['col']}` — {c['message']}")
        tf = d["res"]["test_failures"]
        if tf:
            lines.append(f"### Test hatalari ({len(tf)})")
            for t in tf[:200]:
                lines.append(f"- `{t['test']}`" + (f" — {t['detail'][0]}" if t["detail"] else ""))
        gv = d["res"]["gate_violations"]
        if gv:
            lines.append(f"### Kapi ihlalleri ({len(gv)})")
            for g in gv[:100]:
                lines.append(f"- {g}")
        lines.append("")

    Path(a.out).write_text("\n".join(lines) + "\n", encoding="utf-8")
    Path(a.json).write_text(json.dumps({"run_id": a.run_id, "jobs": rows}, ensure_ascii=False, indent=1), encoding="utf-8")
    print("\n".join(lines[:40]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
