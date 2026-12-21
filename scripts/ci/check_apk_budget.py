#!/usr/bin/env python3
"""APK boyut bütçesi kapısı.

Kullanım:
  python3 scripts/ci/check_apk_budget.py [--apk PATH] [--budget FILE]

`--apk` verilmezse `apk-budget.json` içindeki `apk` yolu kullanılır.
Boyut `max_bytes`'ı aşarsa çıkış kodu 1 (CI işi başarısız), `warn_bytes`'ı
aşarsa yalnızca uyarı yazılır.
"""
from __future__ import annotations

import json
import os
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def main() -> int:
    argv = sys.argv[1:]
    apk = None
    budget_file = ROOT / "scripts" / "ci" / "apk-budget.json"
    i = 0
    while i < len(argv):
        if argv[i] == "--apk" and i + 1 < len(argv):
            apk = Path(argv[i + 1]); i += 2
        elif argv[i] == "--budget" and i + 1 < len(argv):
            budget_file = Path(argv[i + 1]); i += 2
        else:
            i += 1

    cfg = json.loads(budget_file.read_text(encoding="utf-8"))
    apk = apk or (ROOT / cfg["apk"])
    if not apk.exists():
        print(f"apk budget: APK bulunamadı: {apk}")
        return 2

    size = apk.stat().st_size
    max_b = int(cfg["max_bytes"])
    warn_b = int(cfg.get("warn_bytes", max_b))
    mib = 1024 * 1024
    print(f"apk budget: {apk.name} = {size / mib:.1f} MiB "
          f"(uyarı {warn_b / mib:.0f} MiB, tavan {max_b / mib:.0f} MiB)")
    if size > max_b:
        print(f"::error::APK boyut bütçesi aşıldı: {size} > {max_b} bayt "
              f"({size / mib:.1f} > {max_b / mib:.0f} MiB)")
        return 1
    if size > warn_b:
        print(f"::warning::APK bütçeye yaklaştı: {size / mib:.1f} MiB "
              f"(uyarı eşiği {warn_b / mib:.0f} MiB)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
