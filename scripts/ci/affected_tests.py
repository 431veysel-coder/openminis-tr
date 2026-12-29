#!/usr/bin/env python3
"""Degisen dosyalara gore hedefli Gradle test filtresi uretir (L3).

Cikis: tek satir Gradle argumanlari (ornek: --tests com.openminis.app.git.* --tests ...)
      ya da FULL (tam test kosulmali: core/model/gradle/res degisti ya da cok paket).

Kullanim:
  python3 scripts/ci/affected_tests.py --base origin/main
  python3 scripts/ci/affected_tests.py --base origin/main --json

Kural:
  src/android/app/src/{main,test}/java/com/openminis/app/<paket...>/Dosya.kt → com.openminis.app.<paket>.*
  package-info: test dosyasi kendi paketini kapsar.
  core/ veya provider/ modulu, *.gradle.kts, res/, assets/, AndroidManifest → FULL
  > MAX_PACKAGES (6) farkli paket → FULL
  degisiklik yok → FULL (guvenli taraf)
"""
from __future__ import annotations

import json
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MAX_PACKAGES = 6
TEST_BASE = ROOT / "src/android/app/src/test/java/com/openminis/app"
PKG_PREFIX = "src/android/app/src/"
PKG_MARK = "java/com/openminis/app/"
FULL_TRIGGERS = ("build.gradle.kts", "settings.gradle.kts", "gradle.properties", "AndroidManifest.xml",
                 "/res/", "/assets/", "src/android/core/", "src/android/provider/", "build-logic/")


def changed_files(base: str) -> list:
    r = subprocess.run(["git", "diff", "--name-only", f"{base}...HEAD"], cwd=ROOT,
                       capture_output=True, text=True)
    if r.returncode != 0:
        return []
    return [l.strip() for l in r.stdout.splitlines() if l.strip()]


def _has_tests(pkg: str) -> bool:
    rel = pkg[len("com.openminis.app"):].strip(".") if pkg.startswith("com.openminis.app") else pkg
    p = TEST_BASE / rel.replace(".", "/") if rel else TEST_BASE
    return p.is_dir() and any(p.rglob("*.kt"))


def _resolve(pkg: str):
    """Paketin kendi test dizini yoksa ust pakete bak; hicbiri yoksa None."""
    cur = pkg
    while True:
        if _has_tests(cur):
            return cur
        if "." not in cur or cur == "com":
            return None
        cur = cur.rsplit(".", 1)[0]


def plan(files: list) -> dict:
    if not files:
        return {"mode": "FULL", "reason": "degisiklik listesi bos (base bulunamadi ya da fark yok)", "packages": []}
    for f in files:
        for trig in FULL_TRIGGERS:
            if trig in f:
                return {"mode": "FULL", "reason": f"tetik: {f}", "packages": []}
    pkgs = set()
    for f in files:
        if PKG_PREFIX in f and PKG_MARK in f:
            rest = f.split(PKG_MARK, 1)[1]
            pkg = rest.rsplit("/", 1)[0] if "/" in rest else ""
            pkgs.add("com.openminis.app" + ("." + pkg.replace("/", ".") if pkg else ""))
        elif f.endswith(".kt") or f.endswith(".java"):
            pkgs.add("*")
    if not pkgs:
        return {"mode": "FULL", "reason": "testlerle iliskili dosya yok (emniyet: tam kosu)", "packages": []}
    if "*" in pkgs or len(pkgs) > MAX_PACKAGES:
        return {"mode": "FULL", "reason": f"cok/ bilinmeyen paket ({len(pkgs)})", "packages": sorted(pkgs)[:10]}
    resolved = set()
    for pk in pkgs:
        r = _resolve(pk)
        if r is None:
            return {"mode": "FULL", "reason": f"test dizini yok: {pk}", "packages": []}
        resolved.add(r)
    return {"mode": "TARGETED", "reason": "degisen paketler", "packages": sorted(resolved)}


def main(argv: list) -> int:
    base = "origin/main"
    if "--base" in argv:
        base = argv[argv.index("--base") + 1]
    files = changed_files(base)
    p = plan(files)
    if "--json" in argv:
        print(json.dumps({**p, "files": len(files)}, ensure_ascii=False))
        return 0
    if p["mode"] == "FULL":
        print("FULL")
    else:
        print(" ".join(f"--tests {x}.*" for x in p["packages"]))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
