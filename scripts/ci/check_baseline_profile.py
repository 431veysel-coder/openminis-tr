#!/usr/bin/env python3
"""Baseline profile kablolama kapisi (Faz 0.1).

Denetlenenler:
  1. src/android/settings.gradle.kts `include(":benchmark")` iceriyor
     (modul yoksa profil hicbir zaman uretilemez).
  2. BaselineProfileGenerator'daki `packageName` == :app `applicationId`.
  3. Cift yonlu degismez: `app/src/main/baseline-prof.txt` VAR ise
     `androidx.profileinstaller` bagimliligi `implementation(...)` olarak var;
     profil YOK ise bagimlilik da yok. (Profil olmadan eklenen kutuphane yalniz
     baslangicta bos bir ProfileInstaller gecisi ekler — build.gradle'daki
     kaldirma gerekcesi bu.)
  4. Profil varsa `baseline-prof.txt` bos degil ve en az bir `HSPL` / `Landroid/`
     satiri icerir (gercek profilin bicimsel izi).

Kaynak uretimi cihaz ister: `./gradlew :benchmark:connectedReleaseAndroidTest`.
Bu betik yalniz kablolamayi denetler, profilin icerigini olcmez.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ANDROID = ROOT / "src" / "android"
SETTINGS = ANDROID / "settings.gradle.kts"
GRADLE = ANDROID / "app" / "build.gradle.kts"
GEN = (
    ANDROID / "benchmark" / "src" / "main" / "java" / "com" / "openminis" / "linux"
    / "benchmark" / "BaselineProfileGenerator.kt"
)
PROFILE = ANDROID / "app" / "src" / "main" / "baseline-prof.txt"


def main() -> int:
    errors: list[str] = []

    if not SETTINGS.is_file():
        print("FAIL: settings.gradle.kts yok")
        return 1
    settings = SETTINGS.read_text(encoding="utf-8")
    if 'include(":benchmark")' not in settings:
        errors.append('settings.gradle.kts icinde include(":benchmark") yok')

    if not GEN.is_file():
        errors.append(f"BaselineProfileGenerator yok: {GEN.relative_to(ROOT)}")
    gradle = GRADLE.read_text(encoding="utf-8", errors="replace")
    m = re.search(r'applicationId\s*=\s*"([^"]+)"', gradle)
    app_id = m.group(1) if m else None
    if not app_id:
        errors.append("app/build.gradle.kts applicationId bulunamadi")
    elif GEN.is_file():
        gen = GEN.read_text(encoding="utf-8")
        m = re.search(r'packageName\s*=\s*"([^"]+)"', gen)
        if not m:
            errors.append("BaselineProfileGenerator packageName bulunamadi")
        elif m.group(1) != app_id:
            errors.append(
                f"packageName {m.group(1)} != applicationId {app_id}"
            )

    has_profile = PROFILE.is_file()
    dep_active = bool(
        re.search(r"^\s*implementation\(\"androidx\.profileinstaller:[^\"]+\"\)", gradle, re.M)
    )
    if has_profile and not dep_active:
        errors.append("baseline-prof.txt var ama androidx.profileinstaller bagimliligi yok")
    if not has_profile and dep_active:
        errors.append("androidx.profileinstaller var ama baseline-prof.txt yok")

    if has_profile:
        text = PROFILE.read_text(encoding="utf-8", errors="replace")
        if not text.strip():
            errors.append("baseline-prof.txt bos")
        elif not any(k in text for k in ("HSPL", "Landroid/", "Lcom/")):
            errors.append("baseline-prof.txt profil bicimine benzemiyor")

    if errors:
        for e in errors:
            print(f"FAIL: {e}")
        print(f"FAIL: baseline profile kablolamasi — {len(errors)} hata")
        return 1
    state = "profil VAR" if has_profile else "profil yok (uretim cihazda)"
    print(f"OK: baseline profile kablolamasi — :benchmark dahil, applicationId {app_id}, {state}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
