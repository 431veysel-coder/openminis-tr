#!/usr/bin/env python3
"""Ekip araç kümeleri tek kaynak denetimi — `team_policy.json` ↔ Kotlin ↔ sandbox.

[T-ekip-01-depo] `minis_tools/team_policy.json` tek kaynaktır:
  - Kotlin:  TeamPolicy.BASE_TOOLS / PRIVILEGED_TOOLS, CollabToolSets T_READONLY/T_WRITER/T_BUILDER
  - Python:  minis_tools/teamwork.py (_load_team_policy)

Bu betik üçünü karşılaştırır. Çıkış 0 = uyum, 1 = ayrışma var.

  python3 scripts/ci/check_team_policy_parity.py
"""
from __future__ import annotations

import json
import os
import re
import sys

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
ASSETS = os.path.join(REPO, "src/android/app/src/main/assets/default_mount/usr/local")
JSON_PATH = os.path.join(ASSETS, "lib/minis_tools/team_policy.json")
TEAM_POLICY_KT = os.path.join(
    REPO, "src/android/app/src/main/java/com/openminis/app/tools/TeamPolicy.kt")
COLLAB_SETS_KT = os.path.join(
    REPO, "src/android/app/src/main/java/com/openminis/app/tools/CollabToolSets.kt")
TEAMWORK_PY = os.path.join(ASSETS, "lib/minis_tools/teamwork.py")

STR_RE = re.compile(r'"([^"\n]+)"')


def _block(src: str, pattern: str) -> str:
    m = re.search(pattern, src, re.S)
    return m.group(0) if m else ""


def kotlin_sets() -> dict:
    """Kotlin kaynağından kümeleri çıkar."""
    tp = open(TEAM_POLICY_KT, encoding="utf-8").read()
    cs = open(COLLAB_SETS_KT, encoding="utf-8").read()
    out: dict[str, set[str]] = {}

    def grab(src: str, name: str) -> set[str]:
        blk = _block(src, r"val %s\b[^=]*=\s*setOf\((.*?)\)" % re.escape(name))
        return set(STR_RE.findall(blk))

    out["base_tools"] = grab(tp, "BASE_TOOLS")
    out["privileged_tools"] = grab(tp, "PRIVILEGED_TOOLS")

    ro = grab(cs, "T_READONLY")
    wr_extra = set()
    blk = _block(cs, r"val T_WRITER\b[^=]*=\s*T_READONLY\s*\+\s*setOf\((.*?)\)")
    wr_extra = set(STR_RE.findall(blk))
    bu_extra = set()
    blk = _block(cs, r"val T_BUILDER\b[^=]*=\s*T_WRITER\s*\+\s*setOf\((.*?)\)")
    bu_extra = set(STR_RE.findall(blk))
    out["toolsets"] = {
        "T_READONLY": ro,
        "T_WRITER": ro | wr_extra,
        "T_BUILDER": ro | wr_extra | bu_extra,
    }
    return out


def python_sets() -> dict:
    """teamwork.py'nin gömülü varsayılanı (dosyasız yedek) — JSON ile aynı olmalı."""
    src = open(TEAMWORK_PY, encoding="utf-8").read()
    out: dict[str, set[str]] = {}
    m = re.search(r"_TP_DEFAULT\s*=\s*\{(.*?)\n\}\n", src, re.S)
    if not m:
        return out
    blk = m.group(0)

    def items(key: str) -> set[str]:
        mm = re.search(r'"%s":\s*\[(.*?)\]' % re.escape(key), blk, re.S)
        return set(STR_RE.findall(mm.group(1))) if mm else set()

    out["base_tools"] = items("base_tools")
    out["privileged_tools"] = items("privileged_tools")
    out["toolsets"] = {name: items(name) for name in ("T_READONLY", "T_WRITER", "T_BUILDER")}
    return out


def compare(label: str, want: set[str], got: set[str], problems: list[str]) -> None:
    for x in sorted(want - got):
        problems.append(f"{label}: JSON'da var, {label.split('.')[0]} tarafında yok: {x}")
    for x in sorted(got - want):
        problems.append(f"{label}: {label.split('.')[0]} tarafında var, JSON'da yok: {x}")


def main() -> int:
    if not os.path.isfile(JSON_PATH):
        print(f"team policy parity: JSON yok: {JSON_PATH}")
        return 1
    data = json.load(open(JSON_PATH, encoding="utf-8"))
    want = {
        "base_tools": set(data.get("base_tools") or []),
        "privileged_tools": set(data.get("privileged_tools") or []),
        "toolsets": {k: set(v) for k, v in (data.get("toolsets") or {}).items()},
    }
    kt = kotlin_sets()
    py = python_sets()
    problems: list[str] = []

    if not kt.get("base_tools") or not kt.get("privileged_tools"):
        problems.append("Kotlin kaynağından küme okunamadı (TeamPolicy.kt biçimi değişti mi?)")
    if not py:
        problems.append("teamwork.py _TP_DEFAULT okunamadı")
    if problems:
        print("team policy parity (%d):" % len(problems))
        for p in problems:
            print("  - " + p)
        return 1

    for key in ("base_tools", "privileged_tools"):
        compare(f"kotlin.{key}", want[key], kt[key], problems)
        compare(f"python.{key}", want[key], py[key], problems)
    for name in ("T_READONLY", "T_WRITER", "T_BUILDER"):
        compare(f"kotlin.{name}", want["toolsets"][name], kt["toolsets"][name], problems)
        compare(f"python.{name}", want["toolsets"][name], py["toolsets"][name], problems)

    if problems:
        print("team policy parity (%d):" % len(problems))
        for p in problems:
            print("  - " + p)
        return 1
    print("team policy parity: OK — team_policy.json ↔ TeamPolicy/CollabToolSets ↔ teamwork.py (T-ekip-01-depo)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
