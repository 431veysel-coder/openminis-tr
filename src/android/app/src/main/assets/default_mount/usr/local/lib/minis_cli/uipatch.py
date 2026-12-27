"""minis ui — uygulamanın derlemesiz arayüz yaması dosyasını yönetir (T-runtime-ui-patch).

Uygulama tarafı (`uipatch/UiPatchStore`) durumu
`<filesDir>/minis-global/shared/uipatch/patches.json` dosyasına yansıtır; guest'te
bu `/var/minis/shared/uipatch/patches.json` olur. Bu modül aynı dosyayı okur/yazar:

  minis ui patch list                              kayıtlı yamalar + metin geçersiz kılmalar
  minis ui patch add --screen chat --label "Özet" --value "bu oturumu özetle" [--kind chip|banner|note|section]
                     [--action prompt|route|url|copy|none] [--body "..."] [--icon spark] [--color accent] [--order 100]
  minis ui patch rm <id>            | enable <id> | disable <id>
  minis ui patch clear [--screen chat]
  minis ui text set <key> <yeni metin>  |  clear <key>  |  list
Şema: {"version":1,"patches":[{id,screen,kind,label,icon,action,value,body,color,enabled,order}],"texts":{"dil_anahtarı":"metin"}}
"""
from __future__ import annotations

import json
import time
from pathlib import Path

from . import core as C

KINDS = ("chip", "banner", "note", "section")
ACTIONS = ("prompt", "route", "url", "copy", "none")
SCREENS = ("chat", "git", "settings", "team", "*")
COLORS = ("default", "accent", "success", "warn", "danger")
ICONS = ("spark", "bolt", "star", "code", "bug", "play", "flag", "light", "book", "chat", "check")


def patch_file() -> Path:
    return Path("/var/minis/shared/uipatch/patches.json")


def load() -> dict:
    p = patch_file()
    if not p.is_file():
        return {"version": 1, "patches": [], "texts": {}}
    try:
        d = json.loads(p.read_text(encoding="utf-8"))
        if isinstance(d, dict):
            d.setdefault("patches", [])
            d.setdefault("texts", {})
            return d
    except Exception:
        pass
    return {"version": 1, "patches": [], "texts": {}}


def save(d: dict) -> None:
    p = patch_file()
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(json.dumps(d, ensure_ascii=False, indent=2), encoding="utf-8")


def _flag(args: list[str], name: str, default: str = "") -> str:
    if name in args:
        i = args.index(name)
        if i + 1 < len(args):
            return args[i + 1]
    return default


def _patch_help() -> int:
    print(C.L(
        "minis ui patch — runtime UI patches (no APK rebuild)\n"
        "  list | add --screen S --label L --value V [--kind K] [--action A] [--body B] [--icon I] [--color C] [--order N]\n"
        "  rm <id> | enable <id> | disable <id> | clear [--screen S]\n"
        "  screens: chat git settings team *   kinds: chip banner note section\n"
        "  actions: prompt route url copy none   file: /var/minis/shared/uipatch/patches.json",
        "minis ui patch — çalışma zamanı arayüz yamaları (APK derlenmez)\n"
        "  list | add --screen S --label L --value V [--kind K] [--action A] [--body B] [--icon I] [--color C] [--order N]\n"
        "  rm <id> | enable <id> | disable <id> | clear [--screen S]\n"
        "  ekranlar: chat git settings team *   türler: chip banner note section\n"
        "  eylemler: prompt route url copy none   dosya: /var/minis/shared/uipatch/patches.json"))
    return 0


def cmd_patch(args: list[str]) -> int:
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        return _patch_help()
    d = load()
    patches: list = d["patches"]
    if sub == "list":
        if C.want_json():
            C.emit(d)
            return 0
        if not patches:
            print(C.L("no patches", "yama yok"))
        for p in patches:
            state = "on" if p.get("enabled", True) else "off"
            print(f"[{p.get('id')}] {p.get('screen')} · {p.get('kind')} · {p.get('label')!r} · "
                  f"{p.get('action')} · {p.get('color', 'default')} · {state}"
                  + (f" · {p.get('body')!r}" if p.get("body") else ""))
        if d["texts"]:
            print(C.L("text overrides:", "metin geçersiz kılmalar:"))
            for k, v in d["texts"].items():
                print(f"  {k} → {v!r}")
        return 0
    if sub == "add":
        screen = _flag(args, "--screen", "chat")
        label = _flag(args, "--label", "")
        value = _flag(args, "--value", "")
        kind = _flag(args, "--kind", "chip")
        action = _flag(args, "--action", "prompt")
        body = _flag(args, "--body", "")
        icon = _flag(args, "--icon", "spark")
        color = _flag(args, "--color", "default")
        order_s = _flag(args, "--order", "100")
        if screen not in SCREENS:
            print(C.L(f"screen must be one of {', '.join(SCREENS)}", f"screen şunlardan biri olmalı: {', '.join(SCREENS)}"))
            return 2
        if kind not in KINDS or action not in ACTIONS:
            print(C.L("invalid kind/action", "geçersiz kind/action"))
            return 2
        if not label or (action != "none" and not value and kind == "chip"):
            print(C.L("--label and --value required", "--label ve --value gerekli"))
            return 2
        if len(patches) >= 32:
            print(C.L("patch limit reached (32)", "yama sınırı doldu (32)"))
            return 1
        pid = _flag(args, "--id", "") or f"p{int(time.time() * 1000):x}"
        patch = {"id": pid, "screen": screen, "kind": kind, "label": label[:120], "icon": icon,
                 "action": action, "value": value[:4000], "body": body[:400],
                 "color": color if color in COLORS else "default", "enabled": True,
                 "order": int(order_s) if order_s.lstrip("-").isdigit() else 100}
        patches = [p for p in patches if p.get("id") != pid] + [patch]
        patches.sort(key=lambda p: p.get("order", 100))
        d["patches"] = patches
        save(d)
        print(C.L(f"added [{pid}] {screen} · {kind} · {label!r}", f"eklendi [{pid}] {screen} · {kind} · {label!r}"))
        return 0
    if sub in ("rm", "remove", "enable", "disable"):
        pid = args[1] if len(args) > 1 else ""
        if sub in ("enable", "disable"):
            hit = [p for p in patches if p.get("id") == pid]
            if not hit:
                print(C.L(f"not found: {pid}", f"bulunamadı: {pid}"))
                return 1
            for p in hit:
                p["enabled"] = (sub == "enable")
            save(d)
            print(f"{sub}d {pid}")
            return 0
        left = [p for p in patches if p.get("id") != pid]
        if len(left) == len(patches):
            print(C.L(f"not found: {pid}", f"bulunamadı: {pid}"))
            return 1
        d["patches"] = left
        save(d)
        print(f"removed {pid}")
        return 0
    if sub == "clear":
        screen = _flag(args, "--screen", "")
        d["patches"] = [] if not screen else [p for p in patches if p.get("screen") != screen]
        save(d)
        print(C.L("cleared", "temizlendi"))
        return 0
    print(C.L(f"unknown patch subcommand: {sub}", f"bilinmeyen patch alt komutu: {sub}"))
    return 2


def cmd_text(args: list[str]) -> int:
    sub = args[0] if args else "list"
    d = load()
    texts: dict = d["texts"]
    if sub == "set":
        if len(args) < 3:
            print(C.L("usage: minis ui text set <key> <text>", "kullanım: minis ui text set <anahtar> <metin>"))
            return 2
        texts[args[1]] = " ".join(args[2:])
        save(d)
        print(f"{args[1]} → {texts[args[1]]!r}")
        return 0
    if sub in ("clear", "rm"):
        key = args[1] if len(args) > 1 else ""
        if key:
            texts.pop(key, None)
        else:
            texts.clear()
        save(d)
        print(C.L("text override cleared", "metin geçersiz kılma kaldırıldı"))
        return 0
    if C.want_json():
        C.emit(texts)
        return 0
    for k, v in texts.items():
        print(f"{k} → {v!r}")
    if not texts:
        print(C.L("no text overrides", "metin geçersiz kılma yok"))
    return 0


def cmd_ui(args: list[str]) -> int:
    sub = args[0] if args else "help"
    rest = args[1:]
    if sub in ("patch", "patches"):
        return cmd_patch(rest)
    if sub == "text":
        return cmd_text(rest)
    print(C.L(
        "minis ui — runtime UI of the app (no rebuild)\n"
        "  minis ui patch list|add|rm|enable|disable|clear   manage screen buttons/cards\n"
        "  minis ui text  set|clear|list                      override a UI string by resource key\n"
        "File: /var/minis/shared/uipatch/patches.json — the app picks changes up live.",
        "minis ui — uygulamanın çalışma zamanı arayüzü (derleme yok)\n"
        "  minis ui patch list|add|rm|enable|disable|clear   ekran düğmeleri/kartları\n"
        "  minis ui text  set|clear|list                      bir arayüz yazısını kaynak anahtarıyla değiştir\n"
        "Dosya: /var/minis/shared/uipatch/patches.json — uygulama değişikliği anında alır."))
    return 0
