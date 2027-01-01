#!/usr/bin/env python3
"""Uyumluluk matrisi kapisi: docs/COMPATIBILITY.md <-> kod SDK_INT dallari.

Denetlenenler (hepsi kirmizi):
  1. docs/COMPATIBILITY.md var; §1 tablosundaki minSdk/targetSdk/compileSdk degerleri
     app/build.gradle.kts ile ayni.
  2. 26..35 (targetSdk) arasi her seviyenin bir satiri var ve dolu:
     en az bir `dosya:satir` referansi + bos olmayan "Ne degisiyor" alani.
  3. Tablodaki her `dosya:satir` gercek bir dosyada SDK_INT iceren satira isaret eder
     (satir +-3 tolerans; satir kaymasi kirmizi degil).
  4. Kodda esigi olan ama 26..36 disinda kalan seviye yok; tabloda olup kodda
     esigi olmayan seviye `— (dal yok)` ile isaretli olmali.
Uyari (kirmizi degil): minSdk 26 alti olu dallar.

Kullanim: python3 scripts/ci/check_compat_matrix.py [--scan]
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DOC = ROOT / "docs" / "COMPATIBILITY.md"
GRADLE = ROOT / "src" / "android" / "app" / "build.gradle.kts"
SRC = ROOT / "src" / "android" / "app" / "src" / "main" / "java" / "com" / "openminis" / "app"

CODES = {
    "O": 26, "O_MR1": 27, "P": 28, "Q": 29, "R": 30, "S": 31, "S_V2": 32,
    "TIRAMISU": 33, "UPSIDE_DOWN_CAKE": 34, "VANILLA_ICE_CREAM": 35, "BAKLAVA": 36,
}
SDK_CMP = re.compile(
    r"SDK_INT\s*(?:>=|<=|>|<|==|!=)\s*(?:android\.os\.)?(?:Build\.)?(?:VERSION_CODES\.)?([A-Za-z0-9_]+)"
)
DOC_ROW = re.compile(r"^\|\s*(\d{2})\s*\|(.*)\|\s*$")
REF = re.compile(r"`([A-Za-z0-9_/]+\.kt):(\d+)`")
EMPTY_MARK = "(dal yok)"


def _level(tok: str) -> int | None:
    if tok.isdigit():
        return int(tok)
    return CODES.get(tok)


def scan_levels() -> dict[int, list[tuple[str, int]]]:
    """Seviye -> [(dosya, satir), ...] (yorum satirlari haric)."""
    out: dict[int, list[tuple[str, int]]] = {}
    if not SRC.is_dir():
        return out
    for p in sorted(SRC.rglob("*.kt")):
        text = p.read_bytes().decode("utf-8", "replace")
        for i, line in enumerate(text.splitlines(), 1):
            s = line.strip()
            if s.startswith("//") or s.startswith("*"):
                continue
            for m in SDK_CMP.finditer(line):
                lv = _level(m.group(1))
                if lv is None:
                    continue
                out.setdefault(lv, []).append((str(p.relative_to(SRC)).replace("\\", "/"), i))
    return out


def gradle_const() -> dict[str, str]:
    out: dict[str, str] = {}
    text = GRADLE.read_text(encoding="utf-8", errors="replace")
    for key in ("compileSdk", "minSdk", "targetSdk"):
        m = re.search(rf"^\s*{key}\s*=\s*(\d+)\s*$", text, re.M)
        if m:
            out[key] = m.group(1)
    return out


def parse_doc() -> tuple[dict[str, int], dict[int, dict]]:
    consts: dict[str, int] = {}
    rows: dict[int, dict] = {}
    if not DOC.is_file():
        return consts, rows
    text = DOC.read_text(encoding="utf-8", errors="replace")
    m = re.search(r"\| `minSdk` \| (\d+)", text)
    if m:
        consts["minSdk"] = int(m.group(1))
    m = re.search(r"\| `targetSdk` \| (\d+)", text)
    if m:
        consts["targetSdk"] = int(m.group(1))
    m = re.search(r"\| `compileSdk` \| (\d+)", text)
    if m:
        consts["compileSdk"] = int(m.group(1))
    for line in text.splitlines():
        m = DOC_ROW.match(line.strip())
        if not m:
            continue
        lv = int(m.group(1))
        cells = [c.strip() for c in m.group(2).split("|")]
        # cells: Android | Dal | Temsilci dal | Ne degisiyor
        if len(cells) < 4:
            continue
        rows[lv] = {
            "count": cells[1],
            "refs": [f"{a}:{b}" for a, b in REF.findall(cells[2])],
            "refs_cell": cells[2],
            "what": cells[3],
        }
    return consts, rows


def main() -> int:
    errors: list[str] = []
    warnings: list[str] = []
    if not DOC.is_file():
        print("FAIL: docs/COMPATIBILITY.md yok")
        return 1

    g = gradle_const()
    doc_consts, rows = parse_doc()
    for key in ("minSdk", "targetSdk", "compileSdk"):
        if key not in g:
            errors.append(f"build.gradle.kts icinde {key} bulunamadi")
        elif doc_consts.get(key) != int(g[key]):
            errors.append(
                f"{key}: belge {doc_consts.get(key)} != gradle {g[key]}"
            )

    levels = scan_levels()
    min_sdk = int(g.get("minSdk", "26"))
    target_sdk = int(g.get("targetSdk", "35"))

    # 2. kapsama + 3. referans dogrulama
    for lv in range(min_sdk, target_sdk + 1):
        row = rows.get(lv)
        if row is None:
            errors.append(f"API {lv}: matris satiri yok")
            continue
        in_code = levels.get(lv, [])
        if not in_code:
            if EMPTY_MARK not in row["refs_cell"]:
                errors.append(
                    f"API {lv}: kodda dal yok ama satir '{EMPTY_MARK}' ile isaretli degil"
                )
            continue
        if not row["refs"]:
            errors.append(f"API {lv}: kodda {len(in_code)} dal var, matriste referans yok")
        if not row["what"] or row["what"] in ("-", "—"):
            errors.append(f"API {lv}: 'Ne degisiyor' alani bos")
        for ref in row["refs"]:
            rel, _, ln_s = ref.rpartition(":")
            ln = int(ln_s)
            fp = SRC / rel
            if not fp.is_file():
                errors.append(f"API {lv}: referans dosya yok: {rel}")
                continue
            lines = fp.read_bytes().decode("utf-8", "replace").splitlines()
            lo = max(0, ln - 4)
            hi = min(len(lines), ln + 3)
            if not any("SDK_INT" in lines[i] for i in range(lo, hi)):
                errors.append(f"API {lv}: {rel}:{ln} SDK_INT satirina isaret etmiyor")

    # 4. aralik disi seviyeler
    for lv in sorted(levels):
        if lv < min_sdk:
            warnings.append(
                f"API {lv}: minSdk {min_sdk} alti olu dal ({len(levels[lv])} satir)"
            )
        elif lv > target_sdk + 1:
            errors.append(f"API {lv}: kodda dal var ama matris bandi disinda")

    for row_lv in sorted(rows):
        if row_lv > target_sdk + 1 and levels.get(row_lv):
            errors.append(f"API {row_lv}: matris satiri bandin disinda")

    for w in warnings:
        print(f"UYARI: {w}")
    if errors:
        for e in errors:
            print(f"FAIL: {e}")
        print(f"FAIL: uyumluluk matrisi — {len(errors)} hata")
        return 1
    if "--scan" in sys.argv:
        print(f"minSdk={min_sdk} targetSdk={target_sdk} compileSdk={g.get('compileSdk')}")
        for lv in sorted(levels):
            files = sorted({f for f, _ in levels[lv]})
            print(f"  {lv}: {len(levels[lv])} satir / {len(files)} dosya")
    print(
        f"OK: uyumluluk matrisi — {len(rows)} satir, "
        f"{sum(len(levels.get(lv, [])) for lv in levels)} SDK_INT dali, "
        f"minSdk {min_sdk}..targetSdk {target_sdk}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
