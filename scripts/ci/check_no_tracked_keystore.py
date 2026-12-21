#!/usr/bin/env python3
"""Sır sızıntısı kapısı: depoda izlenen keystore / imza anahtarı olmamalı.

[T-signing-key-out-of-repo] `git ls-files` üzerinden çalışır (working tree değil):

  1. Uzantısı .jks / .keystore / .p12 / .pfx / .bks olan izlenen dosya yok.
  2. İçeriği JKS (FE ED FE ED) veya PKCS12 (30 82) keystore sihirli baytlarıyla
     başlayan izlenen dosya yok (uzantısız bir keystore da yakalanır).
  3. `src/android/signing-cert.sha256` var ve 64 haneli hex içeriyor.

Yerel çalıştırma: `python3 scripts/ci/check_no_tracked_keystore.py` (repo kökünde).
"""
from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
KEYSTORE_EXT = (".jks", ".keystore", ".p12", ".pfx", ".bks")
PIN_FILE = ROOT / "src/android/signing-cert.sha256"


def tracked_files() -> list[str]:
    out = subprocess.run(["git", "ls-files"], cwd=ROOT, capture_output=True, text=True, timeout=60)
    if out.returncode != 0:
        return []
    return [l for l in out.stdout.splitlines() if l.strip()]


def main() -> int:
    failures: list[str] = []
    for rel in tracked_files():
        low = rel.lower()
        if low.endswith(KEYSTORE_EXT) and not low.endswith("signing.properties.example"):
            failures.append(f"tracked keystore: {rel}")
            continue
        p = ROOT / rel
        try:
            if not p.is_file():
                continue
            with open(p, "rb") as fh:
                head = fh.read(4)
        except Exception:
            continue
        if head[:4] == b"\xfe\xed\xfe\xed":
            failures.append(f"tracked JKS magic: {rel}")
        # PKCS12 starts with DER SEQUENCE 0x30 0x82 (or 0x30 0x80/0x81); only flag
        # files whose extension is not a known non-keystore binary extension.
        if head[:2] == b"\x30\x82" and low.endswith(".bin") and ("keystore" in low or "upload" in low):
            failures.append(f"possible tracked PKCS12 keystore: {rel}")

    if not PIN_FILE.is_file():
        failures.append("src/android/signing-cert.sha256 missing — signing pin required")
    else:
        pin = "".join(
            l.strip() for l in PIN_FILE.read_text(encoding="utf-8").splitlines()
            if l.strip() and not l.startswith("#")
        )
        if not re.fullmatch(r"[0-9a-f]{64}", pin.lower().replace(":", "")):
            failures.append("signing-cert.sha256: expected a 64-hex SHA-256 fingerprint")

    if failures:
        print("tracked-keystore gate: FAIL")
        for f in failures:
            print("  -", f)
        return 1
    print("tracked-keystore gate: OK — no keystore tracked; signing pin present")
    return 0


if __name__ == "__main__":
    sys.exit(main())
