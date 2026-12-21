#!/usr/bin/env python3
"""Uygulama Haritası katalog üreticisi (T-live-canvas-v2).

`*Screen.kt` dosyalarını, `Routes.kt` / `AppNavigation.kt` rota eşleşmelerini ve
`values/strings.xml` başlık anahtarlarını tarar; `assets/canvas/app-map-screens.json`
dosyasını üretir. Elle düzenlenmez.

  python3 scripts/gen_app_map_catalog.py          # üret
  python3 scripts/gen_app_map_catalog.py --check  # bayatsa çıkış 1 (CI kapısı)
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "src/android/app/src/main"
UI = APP / "java/com/openminis/app/ui"
OUT = APP / "assets/canvas/app-map-screens.json"
STRINGS = APP / "res/values/strings.xml"
NAV = APP / "java/com/openminis/app/ui/navigation/AppNavigation.kt"
ROUTES = APP / "java/com/openminis/app/navigation/Routes.kt"

FUN = re.compile(r"@Composable\s+(?:internal\s+|private\s+)?fun\s+([A-Za-z0-9_]+Screen)\s*\(", re.S)
STR_REF = re.compile(r"R\.string\.([A-Za-z0-9_]+)")


def load_strings() -> dict[str, str]:
    if not STRINGS.is_file():
        return {}
    txt = STRINGS.read_text(encoding="utf-8", errors="ignore")
    return dict(re.findall(r'<string name="([^"]+)">(.*?)</string>', txt, re.S))


def route_map() -> dict[str, str]:
    """Ekran fonksiyonu adı -> en yakın rota değişkeni (AppNavigation.kt heuristiği)."""
    out: dict[str, str] = {}
    if NAV.is_file():
        txt = NAV.read_text(encoding="utf-8", errors="ignore")
        for m in re.finditer(r"composable\(\s*route\s*=\s*Routes\.([A-Za-z0-9_]+)", txt):
            seg = txt[m.end(): m.end() + 2500]
            rm = re.search(r"([A-Za-z0-9_]+)Screen\s*\(", seg)
            if rm:
                out.setdefault(rm.group(1), m.group(1))
    if ROUTES.is_file():
        txt = ROUTES.read_text(encoding="utf-8", errors="ignore")
        for m in re.finditer(r"const val ([A-Z0-9_]+)\s*=\s*\"([^\"]+)\"", txt):
            # id-style fallback: ABOUT -> about, ADD_PROVIDER -> addprovider (checked in build())
            out.setdefault("~" + m.group(1).lower().replace("_", ""), m.group(2))
    return out


def build() -> list[dict]:
    strings = load_strings()
    routes = route_map()
    screens: list[dict] = []
    for f in sorted(UI.rglob("*Screen.kt")):
        txt = f.read_text(encoding="utf-8", errors="ignore")
        for m in FUN.finditer(txt):
            fn = m.group(1)
            if fn in ("AppScreen",):
                continue
            refs = [k for k in dict.fromkeys(STR_REF.findall(txt)) if k in strings]
            title_key = next((k for k in refs if "title" in k), refs[0] if refs else "")
            title = strings.get(title_key, fn.replace("Screen", ""))
            route = routes.get(fn, "")
            if not route:
                sid = fn[:-6].lower() if fn.endswith("Screen") else fn.lower()
                route = routes.get("~" + sid, "")
            if not route:
                rv = re.search(r"Routes\.([A-Za-z0-9_]+)", txt)
                route = rv.group(1) if rv else ""
            buttons = [strings[k] for k in refs if any(w in k for w in ("btn", "button", "action", "ok", "save", "cancel"))][:6]
            screens.append({
                "id": fn[:-6].lower() if fn.endswith("Screen") else fn.lower(),
                "route": route,
                "title": title[:80],
                "sourceFile": f.relative_to(APP / "java/com/openminis/app").as_posix(),
                "buttons": buttons,
                "texts": refs[:8],
            })
    screens.sort(key=lambda s: s["id"])
    return screens


def main() -> int:
    data = build()
    text = json.dumps(data, ensure_ascii=False, indent=2) + "\n"
    if "--check" in sys.argv:
        if not OUT.is_file():
            print(f"app-map catalog: FAIL — {OUT} yok; üret: python3 scripts/gen_app_map_catalog.py")
            return 1
        cur = OUT.read_text(encoding="utf-8")
        if cur != text:
            print("app-map catalog: FAIL — katalog bayat; python3 scripts/gen_app_map_catalog.py çalıştır")
            return 1
        print(f"app-map catalog: OK — {len(data)} ekran, güncel")
        return 0
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(text, encoding="utf-8")
    print(f"app-map catalog: wrote {len(data)} screens → {OUT.relative_to(ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
