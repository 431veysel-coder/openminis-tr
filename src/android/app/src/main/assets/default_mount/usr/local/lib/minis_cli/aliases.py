"""minis alias / palette — kullanıcı takma adları, profil kısayolları, dokunmatik pano."""
from __future__ import annotations

import os
import re
import sys
from pathlib import Path

from . import core as C

NAME_RE = re.compile(r"^[a-zA-Z][a-zA-Z0-9_-]{0,31}$")


def store_path() -> Path:
    return C.subdir("aliases") / "aliases.json"


def _load() -> dict:
    data = C.read_json(store_path(), None)
    if not isinstance(data, dict):
        data = {}
    data.setdefault("active_profile", "default")
    profiles = data.get("profiles")
    if not isinstance(profiles, dict):
        profiles = {}
    profiles.setdefault("default", {"aliases": {}, "shortcuts": []})
    for p in profiles.values():
        p.setdefault("aliases", {})
        p.setdefault("shortcuts", [])
    data["profiles"] = profiles
    return data


def _save(data: dict) -> None:
    C.write_json(store_path(), data)


def active_profile() -> str:
    env = os.environ.get("MINIS_PROFILE")
    if env:
        return env
    return _load().get("active_profile") or "default"


def _prof(data: dict, name: str | None = None) -> dict:
    pn = name or active_profile()
    profs = data["profiles"]
    if pn not in profs:
        profs[pn] = {"aliases": {}, "shortcuts": []}
    return profs[pn]


def alias_names() -> list[str]:
    d = _load()
    names = set()
    for p in d["profiles"].values():
        names.update(p.get("aliases", {}).keys())
    return sorted(names)


def resolve(name: str):
    """Verilen ad için alias tanımı (aktif profil önce, sonra diğer profiller)."""
    d = _load()
    cur = _prof(d)
    if name in cur.get("aliases", {}):
        return cur["aliases"][name], active_profile()
    for pn, p in d["profiles"].items():
        if name in p.get("aliases", {}):
            return p["aliases"][name], pn
    return None


def expand_alias(name: str) -> str | None:
    hit = resolve(name)
    if not hit:
        return None
    cmd = hit[0]
    # zincirleme alias'ları çöz (en fazla 8 seviye)
    seen = {name}
    for _ in range(8):
        token = cmd.split(None, 1)[0] if cmd.strip() else ""
        if token and token not in seen:
            nxt = resolve(token)
            if nxt:
                rest = cmd.split(None, 1)
                cmd = nxt[0] + ((" " + rest[1]) if len(rest) > 1 else "")
                seen.add(token)
                continue
        break
    return cmd


def add_alias(name: str, command: str, profile: str | None = None, description: str = "") -> None:
    d = _load()
    p = _prof(d, profile)
    p["aliases"][name] = command
    if description:
        p.setdefault("descriptions", {})[name] = description
    _save(d)


def remove_alias(name: str, profile: str | None = None) -> bool:
    d = _load()
    p = _prof(d, profile)
    if name in p["aliases"]:
        del p["aliases"][name]
        p.get("descriptions", {}).pop(name, None)
        _save(d)
        return True
    return False


def shortcuts(profile: str | None = None) -> list[dict]:
    d = _load()
    return list(_prof(d, profile).get("shortcuts", []))


def add_shortcut(label: str, command: str, icon: str = "▶", profile: str | None = None) -> None:
    d = _load()
    p = _prof(d, profile)
    items = [s for s in p["shortcuts"] if s.get("label") != label]
    items.append({"label": label, "command": command, "icon": icon})
    p["shortcuts"] = items
    _save(d)


def remove_shortcut(label: str, profile: str | None = None) -> bool:
    d = _load()
    p = _prof(d, profile)
    before = len(p["shortcuts"])
    p["shortcuts"] = [s for s in p["shortcuts"] if s.get("label") != label]
    _save(d)
    return len(p["shortcuts"]) != before


def cmd_alias(args: list[str]) -> int:
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis alias — user-defined aliases and profile shortcuts\n\n"
            "  minis alias list [--profile P]\n"
            "  minis alias add <name> <command...> [--desc TXT] [--profile P]\n"
            "  minis alias rm <name>\n"
            "  minis alias run <name> [args...]\n"
            "  minis alias export [--to FILE] [--profile P]\n"
            "  minis alias import <FILE> [--merge]\n"
            "  minis alias profile list|use <name>|rm <name>\n"
            "Aliases are expanded when you type `@name` or `minis @name`.\n",
            "minis alias — kullanıcı takma adları ve profil kısayolları\n\n"
            "  minis alias list [--profile P]\n"
            "  minis alias add <ad> <komut...> [--desc METİN] [--profile P]\n"
            "  minis alias rm <ad>\n"
            "  minis alias run <ad> [argüman...]\n"
            "  minis alias export [--to DOSYA] [--profile P]\n"
            "  minis alias import <DOSYA> [--merge]\n"
            "  minis alias profile list|use <ad>|rm <ad>\n"
            "Alias'lar `@ad` ya da `minis @ad` yazınca açılır.\n"))
        return 0
    profile = C.pop_opt(args, "--profile", "-p")
    if sub == "list":
        d = _load()
        pn = profile or active_profile()
        p = _prof(d, pn)
        if C.want_json():
            C.emit({"profile": pn, "aliases": p["aliases"], "shortcuts": p["shortcuts"],
                    "profiles": sorted(d["profiles"].keys())})
            return 0
        print(C.c(C.L(f"profile: {pn}", f"profil: {pn}"), "bold"))
        if not p["aliases"]:
            print(C.L("  (no aliases)", "  (alias yok)"))
        for name, cmd in sorted(p["aliases"].items()):
            desc = p.get("descriptions", {}).get(name, "")
            print(f"  @{name:<16} → {C.truncate(cmd, 80)}" + (f"  {C.c('# ' + desc, 'dim')}" if desc else ""))
        if p["shortcuts"]:
            print(C.c(C.L("  shortcuts:", "  kısayollar:"), "cyan"))
            for s in p["shortcuts"]:
                print(f"    {s.get('icon', '▶')} {s.get('label')}: {C.truncate(s.get('command', ''), 70)}")
        return 0
    if sub == "add":
        # --desc değerini ayıkla
        desc = ""
        if "--desc" in args:
            i = args.index("--desc")
            desc = args[i + 1] if i + 1 < len(args) else ""
            del args[i:i + 2]
        name = args[1] if len(args) > 1 else ""
        cmd = " ".join(args[2:]).strip()
        if not NAME_RE.match(name) or not cmd:
            print(C.L("usage: minis alias add <name> <command...>", "kullanım: minis alias add <ad> <komut...>"))
            return 2
        add_alias(name, cmd, profile, desc)
        print(C.L(f"alias @{name} → {cmd}", f"alias @{name} → {cmd}"))
        return 0
    if sub == "rm" or sub == "remove":
        name = (args[1] if len(args) > 1 else "").lstrip("@")
        ok = remove_alias(name, profile)
        print(C.L(f"removed @{name}" if ok else "no such alias", f"@{name} silindi" if ok else "alias bulunamadı"))
        return 0 if ok else 1
    if sub == "run" or sub == "exec":
        name = (args[1] if len(args) > 1 else "").lstrip("@")
        extra = args[2:]
        exp = expand_alias(name)
        if exp is None:
            print(C.L(f"no such alias: @{name}", f"alias bulunamadı: @{name}"))
            return 1
        if extra:
            exp = exp + " " + C.shell_join(extra)
        rc, out, err = C.run_capture(exp, env=C.child_env())
        sys.stdout.write(out)
        sys.stderr.write(err)
        return rc
    if sub == "export":
        to = C.pop_opt(args, "--to", "-o")
        d = _load()
        pn = profile or active_profile()
        payload = {"minis_alias_export": 1, "profile": pn, "content": _prof(d, pn)}
        text = C.json.dumps(payload, ensure_ascii=False, indent=2)
        if to:
            Path(to).parent.mkdir(parents=True, exist_ok=True)
            Path(to).write_text(text + "\n", encoding="utf-8")
            print(C.L(f"exported profile '{pn}' → {to}", f"'{pn}' profili dışa aktarıldı → {to}"))
        else:
            print(text)
        return 0
    if sub == "import":
        src = args[1] if len(args) > 1 else ""
        merge = C.pop_flag(args, "--merge")
        p = Path(src) if src else None
        if not p or not p.is_file():
            print(C.L("file not found", "dosya bulunamadı"))
            return 2
        payload = C.parse_json_output(p.read_text(encoding="utf-8"))
        if not isinstance(payload, dict) or "content" not in payload:
            print(C.L("invalid alias export file", "geçersiz alias dışa aktarma dosyası"))
            return 2
        d = _load()
        target_name = payload.get("profile") or "imported"
        if not merge:
            target_name = profile or target_name
        target = _prof(d, target_name)
        content = payload["content"] or {}
        target["aliases"].update(content.get("aliases", {}))
        existing = {s.get("label"): s for s in target.get("shortcuts", [])}
        for s in content.get("shortcuts", []):
            existing[s.get("label")] = s
        target["shortcuts"] = list(existing.values())
        _save(d)
        print(C.L(f"imported {len(content.get('aliases', {}))} aliases into profile '{target_name}'",
                  f"{len(content.get('aliases', {}))} alias '{target_name}' profiline aktarıldı"))
        return 0
    if sub == "profile":
        act = args[1] if len(args) > 1 else "list"
        d = _load()
        if act == "list":
            for pn in sorted(d["profiles"]):
                mark = "*" if pn == d.get("active_profile") else " "
                print(f" {mark} {pn}  ({len(d['profiles'][pn].get('aliases', {}))} alias, {len(d['profiles'][pn].get('shortcuts', []))} shortcut)")
            return 0
        if act == "use":
            pn = args[2] if len(args) > 2 else ""
            if not pn:
                return 2
            _prof(d, pn)
            d["active_profile"] = pn
            _save(d)
            print(C.L(f"active profile → {pn}", f"aktif profil → {pn}"))
            return 0
        if act in ("rm", "remove"):
            pn = args[2] if len(args) > 2 else ""
            if pn == "default" or pn == d.get("active_profile"):
                print(C.L("cannot remove default/active profile", "varsayılan/aktif profil silinemez"))
                return 2
            d["profiles"].pop(pn, None)
            _save(d)
            print(C.L(f"profile {pn} removed", f"{pn} profili silindi"))
            return 0
        return 2
    print(C.L(f"unknown alias subcommand: {sub}", f"bilinmeyen alias alt komutu: {sub}"))
    return 2


def cmd_palette(args: list[str]) -> int:
    """Dokunmatik kısayol panosu: sık komutları buton olarak listeler; `--run <label>` çalıştırır."""
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis palette — touch shortcut board for frequent CLI commands\n\n"
            "  minis palette list\n"
            "  minis palette add <label> <command...> [--icon 🔧]\n"
            "  minis palette rm <label>\n"
            "  minis palette run <label>            (single tap = run)\n"
            "  minis palette html [--out FILE]      (touch-friendly board, default /var/minis/workspace/minis-palette.html)\n"
            "  minis palette init                   (seed from your top history + shortcuts)\n",
            "minis palette — sık CLI komutları için dokunmatik kısayol panosu\n\n"
            "  minis palette list\n"
            "  minis palette add <etiket> <komut...> [--icon 🔧]\n"
            "  minis palette rm <etiket>\n"
            "  minis palette run <etiket>           (tek dokunuş = çalıştır)\n"
            "  minis palette html [--out DOSYA]     (dokunmatik pano; varsayılan /var/minis/workspace/minis-palette.html)\n"
            "  minis palette init                   (geçmişteki en sık komutlardan başlat)\n"))
        return 0
    if sub == "list":
        items = shortcuts()
        if C.want_json():
            C.emit({"shortcuts": items})
            return 0
        if not items:
            print(C.L("palette is empty — add with: minis palette add <label> <command>",
                      "pano boş — ekleyin: minis palette add <etiket> <komut>"))
        for s in items:
            print(f"  {s.get('icon', '▶')} {C.c(s.get('label', ''), 'bold'):<20} {C.truncate(s.get('command', ''), 80)}")
        return 0
    if sub == "add":
        icon = "▶"
        if "--icon" in args:
            i = args.index("--icon")
            icon = args[i + 1] if i + 1 < len(args) else icon
            del args[i:i + 2]
        label = args[1] if len(args) > 1 else ""
        cmd = " ".join(args[2:]).strip()
        if not label or not cmd:
            print(C.L("usage: minis palette add <label> <command...>", "kullanım: minis palette add <etiket> <komut...>"))
            return 2
        add_shortcut(label, cmd, icon)
        print(C.L(f"shortcut '{label}' added", f"'{label}' kısayolu eklendi"))
        return 0
    if sub == "rm" or sub == "remove":
        label = args[1] if len(args) > 1 else ""
        ok = remove_shortcut(label)
        print(C.L(f"removed {label}" if ok else "no such shortcut", f"{label} silindi" if ok else "kısayol bulunamadı"))
        return 0 if ok else 1
    if sub == "run":
        label = args[1] if len(args) > 1 else ""
        for s in shortcuts():
            if s.get("label") == label:
                rc, out, err = C.run_capture(s.get("command", ""), env=C.child_env())
                sys.stdout.write(out)
                sys.stderr.write(err)
                return rc
        print(C.L(f"no such shortcut: {label}", f"kısayol bulunamadı: {label}"))
        return 1
    if sub == "init":
        from . import history as H
        added = 0
        for cmd, _n in H.frequent(limit=8):
            label = C.truncate(cmd.replace(" ", "-"), 18)
            if not any(s.get("label") == label for s in shortcuts()):
                add_shortcut(label, cmd, "⚡")
                added += 1
        print(C.L(f"{added} shortcuts seeded from history", f"geçmişten {added} kısayol eklendi"))
        return 0
    if sub == "html":
        out = C.pop_opt(args, "--out", "-o") or "/var/minis/workspace/minis-palette.html"
        html = _palette_html()
        Path(out).parent.mkdir(parents=True, exist_ok=True)
        Path(out).write_text(html, encoding="utf-8")
        print(C.L(f"wrote {out}", f"{out} yazıldı"))
        return 0
    print(C.L(f"unknown palette subcommand: {sub}", f"bilinmeyen palette alt komutu: {sub}"))
    return 2


def _palette_html() -> str:
    import html as _h
    items = shortcuts()
    cards = []
    for s in items:
        label = _h.escape(str(s.get("label", "")))
        cmd = _h.escape(str(s.get("command", "")))
        icon = _h.escape(str(s.get("icon", "▶")))
        cards.append(
            f'<button class="card" onclick="navigator.clipboard&&navigator.clipboard.writeText(this.dataset.cmd);'
            f'this.classList.add(\'copied\');setTimeout(()=>this.classList.remove(\'copied\'),900)" data-cmd="{cmd}">'
            f'<span class="ic">{icon}</span><span class="lb">{label}</span><span class="cmd">{cmd}</span></button>'
        )
    body = "\n".join(cards) or '<p class="empty">Henüz kısayol yok — <code>minis palette add</code></p>'
    return f"""<!doctype html>
<html lang="tr"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>minis · dokunmatik kısayol panosu</title>
<style>
body{{margin:0;background:#0e1116;color:#e6edf3;font-family:system-ui,-apple-system,sans-serif;padding:16px}}
h1{{font-size:18px;margin:0 0 12px;font-weight:600}}
.grid{{display:grid;grid-template-columns:repeat(auto-fill,minmax(150px,1fr));gap:10px}}
.card{{display:flex;flex-direction:column;align-items:flex-start;gap:4px;padding:14px;border-radius:14px;border:1px solid #2a3441;background:#161b22;color:inherit;text-align:left;font:inherit;cursor:pointer;min-height:96px}}
.card:active{{transform:scale(.97)}} .card.copied{{border-color:#3fb950;background:#12261a}}
.ic{{font-size:20px}} .lb{{font-weight:600;font-size:14px}} .cmd{{font-size:11px;color:#8b949e;word-break:break-all}}
.empty{{color:#8b949e}}
</style>
<h1>⚡ minis — dokunmatik kısayol panosu</h1>
<div class="grid">{body}</div>
<script>document.querySelectorAll('.card').forEach(b=>b.title='Dokun: komutu kopyala · terminalde yapıştır')</script>
</html>
"""
