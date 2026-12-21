#!/usr/bin/env python3
"""Risk kuralları ayrışma kapısı (T-risk-rules-single-source).

Tek veri kaynağı: assets/default_mount/usr/local/lib/minis_cli/risk_rules.json.
Bu kapı şunları doğrular:

  1. JSON okunabilir; deny/require_approval/corpus alanları dolu.
  2. minis_cli/policy.py kuralları JSON'dan yükler (`_RULES_FILE`), gömülü
     ikinci bir deny/require_approval regex tablosu tutmaz.
  3. Korpus: her komut için CLI `classify_risk` beklenen kararı verir.
  4. Kotlin tarafı: SecurityGateImpl.kt'de aynı ayrışma noktaları (rm -rf /,
     mkfs/dd of=/dev, fork bomb, blok cihaz yazma) kalıcı olarak yer alır —
     OTW'de bu davranış regresyonu yakalanır.

Çıkış 0 = uyumlu. CI'da pr-check.yml'de çağrılır.
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
LIB = ROOT / "src/android/app/src/main/assets/default_mount/usr/local/lib"
RULES = LIB / "minis_cli" / "risk_rules.json"
POLICY = LIB / "minis_cli" / "policy.py"
KOTLIN_GATE = ROOT / "src/android/app/src/main/java/com/openminis/app/security/SecurityGateImpl.kt"


def main() -> int:
    failures: list[str] = []
    try:
        data = json.loads(RULES.read_text(encoding="utf-8"))
    except Exception as e:  # noqa: BLE001
        print(f"FAIL: risk_rules.json okunamadı: {e}")
        return 1

    for key in ("deny", "require_approval", "corpus"):
        if not data.get(key):
            failures.append(f"risk_rules.json: '{key}' boş")

    pol = POLICY.read_text(encoding="utf-8")
    if "_RULES_FILE" not in pol or "risk_rules.json" not in pol:
        failures.append("policy.py risk_rules.json'u okumuyor — gömülü kural tablosu geri gelmiş olabilir")
    if re.search(r'\{"match":\s*r?["\']', pol):
        failures.append("policy.py içinde gömülü kural (match literal) var — tek kaynak ihlali")

    # CLI kararları (davranış testi)
    sys.path.insert(0, str(LIB))
    try:
        from minis_cli import policy as P  # type: ignore
        for item in data.get("corpus", []):
            cmd, want = item["cmd"], item["decision"]
            got = P.classify_risk(cmd)
            if got != want:
                failures.append(f"korpus '{cmd}': beklenen {want}, gelen {got}")
    except Exception as e:  # noqa: BLE001
        failures.append(f"minis_cli.policy yüklenemedi: {e}")

    # Kotlin tarafındaki zorunlu ayrışma noktaları
    try:
        kt = KOTLIN_GATE.read_text(encoding="utf-8")
        for needle in ("FATAL_BANNED", "mkfs", "/dev/block/", "flash_image"):
            if needle not in kt:
                failures.append(f"SecurityGateImpl.kt: '{needle}' eksik (Kotlin risk sınıflandırıcısı)")
    except Exception as e:  # noqa: BLE001
        failures.append(f"SecurityGateImpl.kt okunamadı: {e}")

    if failures:
        print("risk policy parity: FAIL")
        for f in failures:
            print("  -", f)
        return 1
    print("risk policy parity: OK — tek kaynak risk_rules.json, korpus ve Kotlin ayrışma noktaları uyumlu")
    return 0


if __name__ == "__main__":
    sys.exit(main())
