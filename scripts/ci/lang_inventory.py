#!/usr/bin/env python3
"""Dil envanteri: depodaki kaynak dosyalarin uzantiya gore sayimi.

Kapsam: `git ls-files src scripts docs release-notes` (izlenen dosyalar; calisma
agaci ve .git haric). Uzanti -> dosya sayisi + toplam satir.

Kullanim:
  python3 scripts/ci/lang_inventory.py               # Markdown tablo (konsol)
  python3 scripts/ci/lang_inventory.py --update docs/LANGUAGES.md
  python3 scripts/ci/lang_inventory.py --check docs/LANGUAGES.md

`--check`: belgedeki tablo taze sayimla ayni mi (CI kapisi). Insan ekledigi
aciklama satirlari korunur; yalnizca `<!-- LANG-INVENTORY:BEGIN -->` ile
`<!-- LANG-INVENTORY:END -->` arasi karsilastirilir.
"""
from __future__ import annotations

import subprocess
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCOPES = ["src", "scripts", "docs", "release-notes"]
BEGIN = "<!-- LANG-INVENTORY:BEGIN -->"
END = "<!-- LANG-INVENTORY:END -->"
# Kod sayilan uzantilar (tablo bunlari listeler, alfabetik)
CODE_EXT = [
    "kt", "kts", "java", "py", "sh", "js", "html", "cpp", "hpp", "swift",
    "so", "xml", "json", "md",
]
LABEL = {
    "kt": "Kotlin", "kts": "Kotlin DSL (Gradle)", "java": "Java", "py": "Python",
    "sh": "Bash", "js": "JavaScript", "html": "HTML", "cpp": "C++",
    "hpp": "C++ başlık", "swift": "Swift", "so": "Paylaşımlı nesne (ikili)",
    "xml": "XML", "json": "JSON", "md": "Markdown",
}


def tracked() -> list[str]:
    out = subprocess.run(
        ["git", "ls-files", "--", *SCOPES],
        cwd=ROOT, capture_output=True, text=True, timeout=120,
    )
    if out.returncode != 0:
        return []
    return [l for l in out.stdout.splitlines() if l.strip()]


def count() -> tuple[Counter, Counter, int]:
    files: Counter = Counter()
    lines: Counter = Counter()
    total = 0
    for rel in tracked():
        total += 1
        p = ROOT / rel
        name = p.name
        if "." not in name:
            files["(uzantısız)"] += 1
            continue
        ext = name.rsplit(".", 1)[1].lower()
        files[ext] += 1
        if ext in ("so", "png", "jpg", "ttf", "gz", "zip", "jar", "webp"):
            continue
        try:
            data = p.read_bytes()
        except OSError:
            continue
        if b"\x00" in data[:4096]:
            continue
        lines[ext] += data.count(b"\n") + (0 if data.endswith(b"\n") or not data else 1)
    return files, lines, total


def table(files: Counter, lines: Counter, total: int) -> str:
    out = [
        "| Uzantı | Dil | Dosya | Satır |",
        "|---|---|---:|---:|",
    ]
    for ext in CODE_EXT:
        n = files.get(ext, 0)
        if n == 0:
            continue
        out.append(f"| `.{ext}` | {LABEL.get(ext, ext)} | {n} | {lines.get(ext, 0)} |")
    other = sum(v for k, v in files.items() if k not in CODE_EXT and k != "(uzantısız)")
    others = sorted(k for k in files if k not in CODE_EXT and k != "(uzantısız)")
    out.append(f"| diğer ({len(others)} uzantı) | varlık/ikon/arşiv | {other} | — |")
    out.append(f"| **toplam** | | **{total}** | |")
    return "\n".join(out)


def main() -> int:
    files, lines, total = count()
    tbl = table(files, lines, total)
    block = f"{BEGIN}\n{tbl}\n{END}"

    if "--update" in sys.argv or "--check" in sys.argv:
        arg = "--update" if "--update" in sys.argv else "--check"
        dest = ROOT / sys.argv[sys.argv.index(arg) + 1]
        if arg == "--update":
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_text(
                "# Dil Envanteri\n\n"
                "> Üretici: `python3 scripts/ci/lang_inventory.py --update docs/LANGUAGES.md`\n"
                "> Denetim: `python3 scripts/ci/lang_inventory.py --check docs/LANGUAGES.md`\n"
                "> (CI: `PR check` → \"Language inventory\"; tablo bayatsa iş kırmızı.)\n\n"
                "## Kapsam\n\n"
                "- Kaynak: `git ls-files src scripts docs release-notes` — **izlenen** dosyalar;\n"
                "  çalışma ağacındaki izlenmeyen dosyalar ve `.git/` sayılmaz.\n"
                "- Satır sayısı: dosyadaki `\\n` adedi (+ son satırda yeni satır yoksa 1); ikili\n"
                "  dosyalar (`.so`, `.png`, `.ttf`, `.gz`, …) yalnız dosya olarak sayılır, satırı yoktur.\n"
                "- Kod dışı uzantılar (`svg`, `png`, `ttf`, `xx`, …) tek satırda \"diğer\" olarak toplanır.\n\n"
                "## Sütunlar\n\n"
                "- **Dosya**: o uzantıdaki izlenen dosya adedi.\n"
                "- **Satır**: o uzantıdaki izlenen dosyaların toplam satır adedi (ikili uzantılarda —).\n"
                "- **toplam**: kapsamdaki tüm izlenen dosyalar; satır toplamı verilmez (ikili dosyalar dahil).\n\n"
                "## Notlar\n\n"
                "- Bu tablo atölye dokümanlarındaki 00 §3 \"Dil envanteri\" satırının kaynağıdır;\n"
                "  elle düzenlenmez — `--update` ile yeniden üretilir.\n"
                "- `docs/COMPATIBILITY.md` §3 aynı sayıların özet satırını taşır (Swift 0 dahil:\n"
                "  Swift koşucusu `src/shared/bashism/validate_detector.swift` Faz 0.5 ile kaldırıldı).\n"
                "- Yeni bir dil/uzantı eklendiğinde `CODE_EXT` listesine yazılmadıkça \"diğer\"\n"
                "  satırında sayılır; tabloya çıkması için listeye eklenmeli.\n\n"
                "## Nasıl yorumlanır\n\n"
                "- `.kt` sayısı uygulamanın tamamıdır: `src/android/app/src/main` (üretim kodu) +\n"
                "  `src/android/app/src/test` (birim testleri) + `core`, `provider`, `benchmark` modülleri.\n"
                "- `.py` sayısı `scripts/ci/` kapıları + kök betikleri içerir; CI'da koşan kapılar\n"
                "  `scripts/ci/check_*.py` adındadır.\n"
                "- `.so` iki tanedir: PRoot yükleyicileri (`libproot-loader.so`, `libproot-loader32.so`)\n"
                "  APK'nın `jniLibs/arm64-v8a` klasörüne girer, derlenmez — hazır ikilidir.\n"
                "- `.swift` satırı yoktur: 0.5 temizliğinden sonra `git ls-files '*.swift'` boştur.\n\n"
                "## Bilinen sınırlar\n\n"
                "- Satır sayımı yorum ve boş satırları da içerir (dil başına \"kod satırı\" değildir).\n"
                "- Üretilen dosyalar (`build/`, `.gradle/`, `dist/`) kapsam dışıdır: izlenmedikleri için\n"
                "  sayıma girmezler.\n"
                "- Kapsam `deps/` dizinini içermez (yalnız `src`, `scripts`, `docs`, `release-notes`).\n\n"
                "## Tablo\n\n"
                f"{block}\n",
                encoding="utf-8",
            )
            print(f"yazıldı: {dest} — {total} dosya")
            return 0
        if not dest.is_file():
            print(f"FAIL: {dest} yok")
            return 1
        text = dest.read_text(encoding="utf-8")
        if BEGIN not in text or END not in text:
            print("FAIL: belgede LANG-INVENTORY işaretleri yok")
            return 1
        cur = text.split(BEGIN, 1)[1].split(END, 1)[0].strip()
        if cur != tbl.strip():
            print("FAIL: dil envanteri tablosu bayat — `--update` çalıştır")
            return 1
        print(f"OK: dil envanteri — {total} dosya")
        return 0

    print(tbl)
    for ext in ("kt", "py", "swift"):
        print(f"#{ext}={files.get(ext, 0)}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
