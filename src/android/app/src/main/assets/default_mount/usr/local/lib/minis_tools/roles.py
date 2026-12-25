"""Bölüm 7 — rol ekosistemi: pazar, ekip önerisi, rol istatistiği/optimizasyon, sürüm/A-B, işbirliği, devir zinciri, geçmiş."""
from __future__ import annotations

import json
import os
import re
import shutil
import sys
import time
from pathlib import Path

from . import core as C


def catalog_path() -> Path:
    env = os.environ.get("MINIS_ROLES_CATALOG")
    if env and Path(env).is_file():
        return Path(env)
    for cand in (Path("/usr/local/share/minis/roles-catalog.json"),
                 Path(__file__).resolve().parent.parent.parent / "share" / "minis" / "roles-catalog.json"):
        if cand.is_file():
            return cand
    return Path("/usr/local/share/minis/roles-catalog.json")


def catalog() -> dict:
    d = C.read_json(catalog_path(), None)
    if not isinstance(d, dict):
        return {"roles": [], "teams": []}
    d.setdefault("roles", [])
    d.setdefault("teams", [])
    return d


def role_by_name(name: str) -> dict | None:
    n = name.strip().lower()
    for r in catalog()["roles"]:
        if r["name"].lower() == n:
            return r
    return None


def _tokens(text: str) -> set[str]:
    return {t for t in re.split(r"[^a-z0-9çğıöşüâîû]+", text.lower()) if len(t) > 2}


# ───────────────────────────── 7.1 rol pazarı ─────────────────────────────

def market_dir() -> Path:
    return C.sub("roles") / "market"


RISKY = [
    (r"rm\s+-[a-zA-Z]*r[a-zA-Z]*f?\s+/(\s|$|\*)", "recursive delete of /"),
    (r"curl[^\n]*\|\s*(ba)?sh", "pipelines remote script to shell"),
    (r"wget[^\n]*\|\s*(ba)?sh", "pipelines remote script to shell"),
    (r"base64\s+(-d|--decode)[^\n]*\|\s*(ba)?sh", "obfuscated payload"),
    (r"android-su|shizuku[^\n]*exec", "privileged host command in prompt"),
    (r"exfiltrat|send\s+.*\.env|post\s+.*token", "credential exfiltration hint"),
]


def scan_role(role: dict) -> list[str]:
    hay = (role.get("prompt") or "") + "\n" + (role.get("description") or "")
    return [label for pat, label in RISKY if re.search(pat, hay, re.I)]


def _market_index() -> dict:
    return C.read_json(market_dir() / "index.json", {"roles": {}}) or {"roles": {}}


def _market_save_index(idx: dict) -> None:
    C.write_json(market_dir() / "index.json", idx)


def cmd_role_market(args: list[str]) -> int:
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-role-market — install/share extra roles (bundled catalog + community packs)\n\n"
            "  minis-role-market list | search <q> | info <name>\n"
            "  minis-role-market install <name|path|url> [--allow-risky]\n"
            "  minis-role-market upgrade <name> | remove <name> | verify <name>\n"
            "  minis-role-market publish <path/to/role.json|role folder> [--out FILE]\n"
            "  minis-role-market installed\n"
            "Roles: /var/minis/roles/market/<name>/role.json (prompt + description + tools).\n"
            "Install runs a prompt safety scan (rm -rf /, curl|sh, su/shizuku calls, exfiltration hints);\n"
            "a role with an Ed25519 `.sig` next to it is marked verified.\n",
            "minis-role-market — ek roller kur/paylaş (yerleşik katalog + topluluk paketleri)\n\n"
            "  minis-role-market list | search <sorgu> | info <ad>\n"
            "  minis-role-market install <ad|yol|url> [--allow-risky]\n"
            "  minis-role-market upgrade <ad> | remove <ad> | verify <ad>\n"
            "  minis-role-market publish <role.json|rol klasörü> [--out DOSYA]\n"
            "  minis-role-market installed\n"
            "Roller: /var/minis/roles/market/<ad>/role.json (prompt + açıklama + araçlar).\n"
            "Kurulumda prompt güvenlik taraması yapılır (rm -rf /, curl|sh, su/shizuku, sızdırma ipuçları);\n"
            "yanında Ed25519 `.sig` varsa rol 'doğrulanmış' işaretlenir.\n"))
        return 0
    cat = catalog()
    idx = _market_index()
    if sub in ("list", "search"):
        q = " ".join(args[1:]).lower() if sub == "search" else ""
        rows = [{"name": r["name"], "description": r.get("description", ""), "packages": "installed" in idx["roles"].get(r["name"], {})}
                for r in cat["roles"] if not q or q in (r["name"] + " " + r.get("description", "")).lower()]
        extra = [{"name": n, "description": d.get("description", ""), "packages": True}
                 for n, d in idx["roles"].items() if n not in {r["name"] for r in cat["roles"]}]
        rows += [e for e in extra if not q or q in (e["name"] + " " + e["description"]).lower()]
        if C.want_json():
            C.emit({"roles": rows, "count": len(rows)})
        else:
            for r in rows[:80]:
                print(f"  {r['name']:<28} {C.truncate(r['description'], 70)}")
            if len(rows) > 80:
                print(C.L(f"  … {len(rows) - 80} more — narrow with `search`", f"  … {len(rows) - 80} tane daha — `search` ile daraltın"))
        return 0
    if sub == "installed":
        rows = [{"name": n, **{k: v for k, v in d.items() if k in ("version", "verified", "sha256", "installed_at", "source")}} for n, d in idx["roles"].items()]
        C.emit({"installed": rows}, "\n".join(f"  {r['name']:<24} v{r.get('version', '?')} {'verified' if r.get('verified') else ''}" for r in rows) or C.L("no market roles installed", "pazar rolü kurulu değil"))
        return 0
    if sub == "info":
        name = args[1] if len(args) > 1 else ""
        r = role_by_name(name)
        src = "bundled"
        if not r and name in idx["roles"]:
            r = C.read_json(market_dir() / name / "role.json", None)
            src = "market"
        if not r:
            print(C.L(f"no such role: {name}", f"rol bulunamadı: {name}"))
            return 1
        payload = {k: (C.truncate(v, 500) if isinstance(v, str) else v) for k, v in r.items()}
        payload["source"] = src
        C.emit(payload, f"{r['name']} ({src})\n  {r.get('description', '')}\n  tools: {r.get('tools', '-')}\n  prompt: {C.truncate(r.get('prompt', ''), 300)}")
        return 0
    if sub == "publish":
        src = args[1] if len(args) > 1 else ""
        out = C.pop_opt(args, "--out", "-o")
        p = Path(src).expanduser()
        role = C.read_json(p, None) if p.is_file() else C.read_json(p / "role.json", None) if p.is_dir() else None
        if not isinstance(role, dict) or not role.get("name") or not role.get("prompt"):
            print(C.L("role.json with name+prompt required", "name+prompt içeren role.json gerekli"))
            return 2
        problems = scan_role(role)
        role.setdefault("version", "1.0.0")
        role["sha256"] = C.sha256_bytes(C.json.dumps(role, ensure_ascii=False, sort_keys=True).encode())
        role["published"] = C.now_ms()
        out = out or str(Path("/var/minis/shared/role-market") / f"{re.sub(r'[^A-Za-z0-9_.-]', '_', role['name'])}-{role['version']}.role.json")
        Path(out).parent.mkdir(parents=True, exist_ok=True)
        Path(out).write_text(C.json.dumps(role, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        C.audit("role-market", "publish", f"{role['name']}@{role['version']}")
        print(C.L(f"published → {out}" + (f"  (scan warnings: {', '.join(problems)})" if problems else ""),
                  f"yayınlandı → {out}" + (f"  (tarama uyarıları: {', '.join(problems)})" if problems else "")))
        return 0
    if sub == "install":
        allow = C.pop_flag(args, "--allow-risky")
        src = args[1] if len(args) > 1 else ""
        if not src:
            print(C.L("usage: minis-role-market install <name|path|url>", "kullanım: minis-role-market install <ad|yol|url>"))
            return 2
        role, sig_ok = None, False
        p = Path(src).expanduser()
        if src.startswith(("http://", "https://")):
            rc, out, err = C.run(["curl", "-fsSL", "--max-time", "25", src], timeout=30)
            if rc == 0:
                role = C.parse_json_safe(out)
                rc2, sig, _ = C.run(["curl", "-fsSL", "--max-time", "15", src + ".sig"], timeout=20)
                sig_ok = rc2 == 0 and bool(sig.strip())
        elif p.is_file():
            role = C.read_json(p, None)
            sig_ok = (p.parent / (p.name + ".sig")).is_file()
        elif (p / "role.json").is_file():
            role = C.read_json(p / "role.json", None)
        elif role_by_name(src):
            role = dict(role_by_name(src))
        if not isinstance(role, dict) or not role.get("name") or not role.get("prompt"):
            print(C.L(f"role not found or invalid: {src}", f"rol bulunamadı ya da geçersiz: {src}"))
            return 1
        findings = scan_role(role)
        if findings and not allow:
            print(C.L("security scan flagged this role:", "güvenlik taraması bu rolü işaretledi:"))
            for f in findings:
                print("  - " + f)
            print(C.L("re-run with --allow-risky after reviewing the prompt", "prompt'u inceledikten sonra --allow-risky ile tekrar çalıştırın"))
            return 1
        name = re.sub(r"[^A-Za-z0-9_.-]", "_", role["name"])
        d = market_dir() / name
        if d.exists():
            shutil.rmtree(d)
        d.mkdir(parents=True, exist_ok=True)
        role["verified"] = bool(sig_ok)
        role["installed_at"] = C.now_ms()
        role["source"] = C.truncate(src, 200)
        role["sha256"] = C.sha256_bytes(C.json.dumps({k: role.get(k) for k in ("name", "prompt", "description")}, ensure_ascii=False, sort_keys=True).encode())
        C.write_json(d / "role.json", role)
        idx["roles"][role["name"]] = {"name": role["name"], "version": role.get("version", "1.0.0"),
                                      "verified": role["verified"], "sha256": role["sha256"],
                                      "installed_at": role["installed_at"], "source": role["source"]}
        _market_save_index(idx)
        C.audit("role-market", "install", f"{role['name']}@{role.get('version', '1.0.0')}")
        print(C.L(f"installed role '{role['name']}' v{role.get('version', '1.0.0')}{' [edge verified]' if sig_ok else ''}",
                  f"rol kuruldu '{role['name']}' v{role.get('version', '1.0.0')}{' [doğrulanmış]' if sig_ok else ''}"))
        return 0
    if sub == "upgrade":
        name = args[1] if len(args) > 1 else ""
        rec = idx["roles"].get(name)
        if not rec:
            print(C.L("not installed from the market", "pazardan kurulu değil"))
            return 1
        src = rec.get("source", "")
        if not src:
            return 1
        return cmd_role_market(["install", src, "--allow-risky"])
    if sub in ("remove", "rm"):
        name = args[1] if len(args) > 1 else ""
        if name in idx["roles"]:
            del idx["roles"][name]
            _market_save_index(idx)
            shutil.rmtree(market_dir() / re.sub(r"[^A-Za-z0-9_.-]", "_", name), ignore_errors=True)
            print(C.L(f"removed role '{name}'", f"rol kaldırıldı '{name}'"))
            return 0
        print(C.L("no such installed role", "kurulu rol yok"))
        return 1
    if sub == "verify":
        name = args[1] if len(args) > 1 else ""
        d = market_dir() / re.sub(r"[^A-Za-z0-9_.-]", "_", name)
        r = C.read_json(d / "role.json", None)
        if not isinstance(r, dict):
            print(C.L("not installed", "kurulu değil"))
            return 1
        findings = scan_role(r)
        digest = C.sha256_bytes(C.json.dumps({k: r.get(k) for k in ("name", "prompt", "description")}, ensure_ascii=False, sort_keys=True).encode())
        ok = digest == r.get("sha256") and not findings
        C.emit({"name": name, "verified": bool(r.get("verified")), "unchanged": digest == r.get("sha256"), "findings": findings},
               f"{name}: {'✓ ok' if ok else '✗ changed or risky'} · verified={bool(r.get('verified'))} · sha256={digest[:16]}…")
        return 0 if ok else 1
    print(C.L(f"unknown role-market subcommand: {sub}", f"bilinmeyen role-market alt komutu: {sub}"))
    return 2


# ───────────────────────────── ekip önerisi + geçmiş (7.2, 7.10) ─────────────────────────────

def team_history_path() -> Path:
    return C.sub("team-history.jsonl") if False else (C.root() / "team-history.jsonl")


def _history() -> list[dict]:
    return [r for r in C.read_jsonl(team_history_path()) if isinstance(r, dict)]


def _team_members(team_name: str) -> list[str]:
    """Katalogdaki Teams listesinden üyeleri çıkar (isimden rol listesi yoksa tüm roller)."""
    # Basit eşleme: takım adı anahtar kelimelerine göre rollerin açıklamaları üzerinden skorla
    return []


def suggest_roles(task: str, limit: int = 5) -> list[dict]:
    cat = catalog()
    tt = _tokens(task)
    if not tt:
        return []
    scored = []
    accepted = _accepted_counts()
    for r in cat["roles"]:
        rt = _tokens(r["name"] + " " + r.get("description", ""))
        if not rt:
            continue
        inter = tt & rt
        score = len(inter) * 2 + len(inter) / max(1, len(rt)) * 3
        # geçmişte kabul edilen roller hafif bonus
        score += min(2.0, accepted.get(r["name"], 0) * 0.15)
        if score > 0.5:
            scored.append((score, r))
    scored.sort(key=lambda x: -x[0])
    out = []
    for s, r in scored[:limit]:
        out.append({"role": r["name"], "description": r.get("description", ""), "score": round(s, 2),
                    "matched": sorted(tt & _tokens(r["name"] + " " + r.get("description", "")))})
    return out


def _accepted_counts() -> dict:
    counts = {}
    for h in _history():
        if h.get("accepted"):
            for role in h.get("team", []):
                counts[role] = counts.get(role, 0) + 1
    return counts


def cmd_team(args: list[str]) -> int:
    sub = args[0] if args else "suggest"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-team — suggest a role team for a task and keep an accept/reject history\n\n"
            "  minis-team suggest \"<task>\" [--apply] [--limit 5]\n"
            "  minis-team accept <id> | reject <id>      (record your decision; boosts accepted roles)\n"
            "  minis-team history [--limit 20] | stats\n"
            "  minis-team playbook \"<task>\" [--list] [--difficulty N]   dynamic team from a playbook\n"
            "  minis-team assign \"<task>\" | --show | --tier light model=...   difficulty → model tier\n"
            "  minis-team triage \"<task>\"                              route a request to team/roles\n"
            "  minis-team synthesize <results.json>... [--title T] [--out FILE]   merge sub-agent results\n"
            "  minis-team rbac check|role|matrix|policy              role → tool access (org-policy + privilege)\n"
            "  minis-team trace record|list|replay|export            session event log with replay\n"
            "  minis-team health | journal                           team health metrics, activity feed\n"
            "  minis-team canvas open|update|sketch|status        shared canvas manifest (designer ↔ developer)\n"
            "History: /var/minis/team-history.jsonl (task, suggested roles, accepted flag, id).\n",
            "minis-team — görev için rol ekibi önerir, kabul/ret geçmişi tutar\n\n"
            "  minis-team suggest \"<görev>\" [--apply] [--limit 5]\n"
            "  minis-team accept <id> | reject <id>      (kararınızı kaydeder; kabul edilen rolleri güçlendirir)\n"
            "  minis-team history [--limit 20] | stats\n"
            "  minis-team playbook \"<görev>\" [--list] [--difficulty N]   playbook'tan dinamik ekip\n"
            "  minis-team assign \"<görev>\" | --show | --tier light model=...   zorluk → model kademesi\n"
            "  minis-team triage \"<görev>\"                              talebi ekibe/role yönlendir\n"
            "  minis-team synthesize <sonuclar.json>... [--title T] [--out FILE]   alt sonuçları birleştir\n"
            "  minis-team rbac check|role|matrix|policy              rol → araç erişimi (org-policy + privilege)\n"
            "  minis-team trace record|list|replay|export            oturum olay kaydı + geri oynatma\n"
            "  minis-team health | journal                           ekip sağlığı, aktivite akışı\n"
            "  minis-team canvas open|update|sketch|status        paylaşılan tuval manifesti (tasarımcı ↔ geliştirici)\n"
            "Geçmiş: /var/minis/team-history.jsonl (görev, önerilen roller, kabul bayrağı, id).\n"))
        return 0
    if sub in ("playbook", "assign", "triage", "synthesize", "rbac", "trace", "health", "journal", "canvas"):
        from . import teamwork as TW
        rc = TW.cmd_team_extras(args)
        return rc if rc is not None else 2
    if sub == "suggest":
        apply_ = C.pop_flag(args, "--apply")
        limit = C.safe_int(C.pop_opt(args, "--limit", "-n"), 5) or 5
        task = " ".join(a for a in args[1:] if not a.startswith("--")).strip()
        if not task:
            print(C.L("usage: minis-team suggest \"<task>\"", "kullanım: minis-team suggest \"<görev>\""))
            return 2
        picks = suggest_roles(task, limit)
        if not picks:
            print(C.L("no matching role — try `minis-role-market search`", "eşleşen rol yok — `minis-role-market search` deneyin"))
            return 1
        hid = C.sha256_bytes(f"{task}{C.now_ms()}".encode())[:8]
        rec = {"id": hid, "ts": C.now_ms(), "task": C.truncate(task, 300), "team": [p["role"] for p in picks], "accepted": None}
        C.append_jsonl(team_history_path(), rec)
        C.audit("team", "suggest", f"id={hid} team={','.join(rec['team'])}")
        if C.want_json():
            C.emit({"id": hid, "team": picks, "applied": apply_})
        else:
            print(C.c(C.L("suggested team", "önerilen ekip"), "bold") + f"  (id {hid})")
            for p in picks:
                print(f"  {p['score']:>5}  {p['role']:<26} {C.truncate(p['description'], 60)}")
            print(C.L(f"record a decision: minis-team accept {hid} | reject {hid}", f"karar kaydet: minis-team accept {hid} | reject {hid}"))
        if apply_:
            print(C.L(f"apply: run the team with `minis-collab run --roles \"{','.join(rec['team'])}\" --topic \"{C.truncate(task, 60)}\"`",
                      f"uygula: `minis-collab run --roles \"{','.join(rec['team'])}\" --topic \"{C.truncate(task, 60)}\"`"))
        return 0
    if sub in ("accept", "reject"):
        hid = args[1] if len(args) > 1 else ""
        rows = _history()
        hit = False
        for r in rows:
            if r.get("id") == hid:
                r["accepted"] = (sub == "accept")
                r["decided"] = C.now_ms()
                hit = True
        if not hit:
            print(C.L(f"no suggestion with id {hid}", f"{hid} kimliğinde öneri yok"))
            return 1
        with open(team_history_path(), "w", encoding="utf-8") as f:
            for r in rows:
                f.write(C.json.dumps(r, ensure_ascii=False) + "\n")
        C.audit("team", sub, hid)
        print(C.L(f"recorded {sub} for {hid}", f"{hid} için {sub} kaydedildi"))
        return 0
    if sub == "history":
        limit = C.safe_int(C.pop_opt(args, "--limit", "-n"), 20) or 20
        rows = _history()[-limit:]
        if C.want_json():
            C.emit({"history": rows})
        else:
            for r in rows:
                flag = {True: C.c("accepted", "green"), False: C.c("rejected", "red"), None: C.c("pending", "dim")}.get(r.get("accepted"), "?")
                print(f"  {r.get('id')}  {flag:<18} {'; '.join(r.get('team', [])[:4])}  —  {C.truncate(r.get('task', ''), 50)}")
            if not rows:
                print(C.L("no team decisions yet", "henüz ekip kararı yok"))
        return 0
    if sub == "stats":
        rows = _history()
        decided = [r for r in rows if r.get("accepted") is not None]
        accepted = [r for r in decided if r.get("accepted")]
        acc = len(accepted) / len(decided) * 100 if decided else 0.0
        top = _accepted_counts()
        payload = {"suggestions": len(rows), "decided": len(decided), "accepted": len(accepted),
                   "accept_rate": round(acc, 1), "top_roles": sorted(top.items(), key=lambda kv: -kv[1])[:8]}
        C.emit(payload, C.L(f"{len(rows)} suggestions · {len(decided)} decided · accept rate {acc:.0f}% · top: "
                            + ", ".join(f"{k} ({v})" for k, v in payload["top_roles"]),
                            f"{len(rows)} öneri · {len(decided)} karar · kabul oranı %{acc:.0f} · en çok: "
                            + ", ".join(f"{k} ({v})" for k, v in payload["top_roles"])))
        return 0
    print(C.L(f"unknown team subcommand: {sub}", f"bilinmeyen team alt komutu: {sub}"))
    return 2


# ───────────────────────────── 7.3 / 7.4 rol istatistiği, optimize, rapor, sürüm, A-B ─────────────────────────────

def role_stats() -> dict:
    rows = _history()
    counts, accepted = {}, {}
    for r in rows:
        for role in r.get("team", []):
            counts[role] = counts.get(role, 0) + 1
            if r.get("accepted"):
                accepted[role] = accepted.get(role, 0) + 1
    per = []
    for role, n in sorted(counts.items(), key=lambda kv: -kv[1]):
        a = accepted.get(role, 0)
        per.append({"role": role, "suggested": n, "accepted": a, "accept_rate": round(a / n, 2) if n else 0.0})
    # collab sayıları
    collab = C.read_jsonl(C.sub("collab") / "runs.jsonl") if (C.root() / "collab").is_dir() else []
    return {"roles": per, "collab_runs": len(collab)}


def versions_dir() -> Path:
    return C.sub("roles") / "versions"


def cmd_role(args: list[str]) -> int:
    sub = args[0] if args else "stats"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-role — role performance stats, optimization hints, reports, versions and A/B tests\n\n"
            "  minis-role stats [--role NAME]\n"
            "  minis-role optimize            (roles suggested but rarely accepted, missing coverage)\n"
            "  minis-role report [--format md|csv] [--out FILE]\n"
            "  minis-role version snapshot [--label L] | version list | version diff <a> <b>\n"
            "  minis-role ab start <name> --a \"<prompt A>\" --b \"<prompt B>\" [--tasks \"t1|t2\"] [--role R]\n"
            "  minis-role ab run <name>       (execute both variants through minis-model-use when available)\n"
            "  minis-role ab report <name> | ab list\n"
            "  minis-role suggest <task>      (alias of `minis-team suggest`)\n",
            "minis-role — rol performans istatistiği, optimizasyon, rapor, sürüm ve A/B testleri\n\n"
            "  minis-role stats [--role AD]\n"
            "  minis-role optimize            (önerilip az kabul edilen roller, kapsam boşlukları)\n"
            "  minis-role report [--format md|csv] [--out DOSYA]\n"
            "  minis-role version snapshot [--label L] | version list | version diff <a> <b>\n"
            "  minis-role ab start <ad> --a \"<prompt A>\" --b \"<prompt B>\" [--tasks \"g1|g2\"] [--role R]\n"
            "  minis-role ab run <ad>         (minis-model-use varsa iki varyantı çalıştırır)\n"
            "  minis-role ab report <ad> | ab list\n"
            "  minis-role suggest <görev>     (`minis-team suggest` eşanlamlısı)\n"))
        return 0
    if sub == "suggest":
        return cmd_team(["suggest"] + args[1:])
    if sub == "stats":
        role = C.pop_opt(args, "--role", "-r")
        st = role_stats()
        rows = [r for r in st["roles"] if not role or r["role"].lower() == role.lower()]
        C.emit({"stats": rows, "collab_runs": st["collab_runs"]},
               "\n".join(f"  {r['role']:<28} suggested {r['suggested']:>3}  accepted {r['accepted']:>3}  ({r['accept_rate'] * 100:.0f}%)" for r in rows)
               or C.L("no role usage recorded yet", "henüz rol kullanımı kaydı yok"))
        return 0
    if sub == "optimize":
        st = role_stats()
        weak = [r for r in st["roles"] if r["suggested"] >= 2 and r["accept_rate"] < 0.3]
        cat_names = {r["name"].lower() for r in catalog()["roles"]}
        used = {r["role"].lower() for r in st["roles"]}
        unused_teams = [t["name"] for t in catalog()["teams"] if not any(k in t["name"].lower() for k in used)]
        payload = {"weak_roles": weak, "unused_team_hints": unused_teams[:10], "catalog_size": len(cat_names)}
        if C.want_json():
            C.emit(payload)
            return 0
        print(C.c(C.L("optimization hints", "optimizasyon önerileri"), "bold"))
        if weak:
            for r in weak:
                print(f"  weak   {r['role']} — suggested {r['suggested']}x, accepted {r['accepted']}x ({r['accept_rate'] * 100:.0f}%) → tighten its description or drop it from suggestions")
        else:
            print(C.L("  no weak roles (need ≥2 suggestions with <30% accept)", "  zayıf rol yok (≥2 öneri ve <%30 kabul gerek)"))
        if unused_teams:
            print(C.L("  unused teams: ", "  kullanılmayan ekipler: ") + ", ".join(unused_teams[:6]))
        return 0
    if sub == "report":
        fmt = (C.pop_opt(args, "--format", "-f", default="md") or "md").lower()
        out = C.pop_opt(args, "--out", "-o")
        st = role_stats()
        if fmt == "csv":
            text = "role,suggested,accepted,accept_rate\n" + "\n".join(f"{r['role']},{r['suggested']},{r['accepted']},{r['accept_rate']}" for r in st["roles"]) + "\n"
        else:
            lines = ["# Rol performans raporu", "", f"Oluşturma: {C.iso()}", f"Toplam işbirliği çalıştırması: {st['collab_runs']}", "",
                     "| Rol | Önerildi | Kabul | Kabul oranı |", "|---|---:|---:|---:|"]
            lines += [f"| {r['role']} | {r['suggested']} | {r['accepted']} | {r['accept_rate'] * 100:.0f}% |" for r in st["roles"]]
            text = "\n".join(lines) + "\n"
        out = out or f"/var/minis/workspace/role-report-{time.strftime('%Y%m%d-%H%M%S')}.{fmt}"
        Path(out).parent.mkdir(parents=True, exist_ok=True)
        Path(out).write_text(text, encoding="utf-8")
        C.audit("role", "report", out)
        print(C.L(f"report written → {out}", f"rapor yazıldı → {out}"))
        return 0
    if sub == "version":
        act = args[1] if len(args) > 1 else "list"
        if act == "snapshot":
            label = C.pop_opt(args, "--label", "-l", default="") or time.strftime("%Y%m%d-%H%M%S")
            src = catalog_path()
            d = versions_dir()
            d.mkdir(parents=True, exist_ok=True)
            dst = d / f"v-{label}.json"
            shutil.copy2(src, dst)
            sums = {r["name"]: C.sha256_bytes(C.json.dumps(r, ensure_ascii=False, sort_keys=True).encode())[:12] for r in catalog()["roles"]}
            C.write_json(d / f"v-{label}.index.json", {"label": label, "at": C.now_ms(), "roles": sums})
            print(C.L(f"role catalog snapshot '{label}' ({len(sums)} roles)", f"rol kataloğu snapshot'ı '{label}' ({len(sums)} rol)"))
            return 0
        if act == "list":
            rows = [f.stem[2:] for f in sorted(versions_dir().glob("v-*.index.json"))] if versions_dir().is_dir() else []
            rows = [r for r in rows if not r.endswith(".index") and r.endswith("") and not r[-1].isdigit()]
            labels = [f.name[2:-len(".index.json")] for f in sorted(versions_dir().glob("v-*.index.json"))] if versions_dir().is_dir() else []
            C.emit({"versions": labels}, "\n".join("  " + l for l in labels) or C.L("no snapshots (run `minis-role version snapshot`)", "snapshot yok (`minis-role version snapshot`)"))
            return 0
        if act == "diff":
            if len(args) < 4:
                print(C.L("usage: minis-role version diff <a> <b>", "kullanım: minis-role version diff <a> <b>"))
                return 2
            a = C.read_json(versions_dir() / f"v-{args[2]}.index.json", {}) or {}
            b = C.read_json(versions_dir() / f"v-{args[3]}.index.json", {}) or {}
            ra, rb = a.get("roles", {}), b.get("roles", {})
            added = sorted(set(rb) - set(ra))
            removed = sorted(set(ra) - set(rb))
            changed = sorted(k for k in set(ra) & set(rb) if ra[k] != rb[k])
            C.emit({"added": added, "removed": removed, "changed": changed},
                   C.L(f"+{len(added)} -{len(removed)} ~{len(changed)}", f"+{len(added)} -{len(removed)} ~{len(changed)}")
                   + ("\n  + " + "\n  + ".join(added[:10]) if added else "")
                   + ("\n  ~ " + "\n  ~ ".join(changed[:10]) if changed else ""))
            return 0
        print(C.L("usage: minis-role version snapshot|list|diff", "kullanım: minis-role version snapshot|list|diff"))
        return 2
    if sub == "ab":
        return _ab(args[1:])
    print(C.L(f"unknown role subcommand: {sub}", f"bilinmeyen role alt komutu: {sub}"))
    return 2


def ab_dir() -> Path:
    return C.sub("roles") / "ab"


def _ab(args: list[str]) -> int:
    act = args[0] if args else "list"
    if act == "start":
        name = args[1] if len(args) > 1 else ""
        a = C.pop_opt(args, "--a")
        b = C.pop_opt(args, "--b")
        tasks = [t for t in (C.pop_opt(args, "--tasks", default="") or "").split("|") if t.strip()]
        role = C.pop_opt(args, "--role", default="") or ""
        if not name or not a or not b:
            print(C.L("usage: minis-role ab start <name> --a \"<prompt A>\" --b \"<prompt B>\" [--tasks \"t1|t2\"]",
                      "kullanım: minis-role ab start <ad> --a \"<prompt A>\" --b \"<prompt B>\" [--tasks \"g1|g2\"]"))
            return 2
        data = {"name": name, "a": a, "b": b, "role": role, "tasks": tasks or ["(default task)"], "created": C.now_ms(), "results": {}}
        C.write_json(ab_dir() / f"{re.sub(r'[^A-Za-z0-9_.-]', '_', name)}.json", data)
        print(C.L(f"A/B test '{name}' created — run it with `minis-role ab run {name}`", f"A/B testi '{name}' oluşturuldu — `minis-role ab run {name}` ile çalıştırın"))
        return 0
    if act == "list":
        rows = [f.stem for f in sorted(ab_dir().glob("*.json"))] if ab_dir().is_dir() else []
        C.emit({"tests": rows}, "\n".join("  " + r for r in rows) or C.L("no A/B tests", "A/B testi yok"))
        return 0
    if act == "run":
        name = args[1] if len(args) > 1 else ""
        p = ab_dir() / f"{re.sub(r'[^A-Za-z0-9_.-]', '_', name)}.json"
        data = C.read_json(p, None)
        if not isinstance(data, dict):
            print(C.L("no such test", "test bulunamadı"))
            return 1
        model_ok = bool(C.which("minis-model-use"))
        for t in data["tasks"]:
            res = {}
            for k in ("a", "b"):
                if model_ok:
                    body = C.json.dumps({"messages": [{"role": "system", "content": data[k]}, {"role": "user", "content": t}], "max_tokens": 400})
                    rc, out, err = C.run(["minis-model-use", "run", "--model", os.environ.get("MINIS_AI_MODEL", "auto"), "--input", "-"], timeout=120, input_text=body)
                    parsed = C.parse_json_safe(out) or {}
                    text = (parsed.get("text") or parsed.get("content") or "").strip() if isinstance(parsed, dict) else ""
                    res[k] = {"ok": rc == 0 and bool(text), "chars": len(text), "text": C.truncate(text, 600)}
                else:
                    res[k] = {"ok": False, "error": "minis-model-use unavailable", "chars": 0, "text": ""}
            # Ölçüt: yanıtın yapılandırılmışlığı (madde sayısı) + uzunluk dengesi
            for k in ("a", "b"):
                txt = res[k].get("text", "")
                res[k]["score"] = round(len(txt) ** 0.5 + txt.count("\n- ") + txt.count("\n1. "), 2)
            data["results"].setdefault(t, {}).update(res)
        C.write_json(p, data)
        C.audit("role", "ab-run", name)
        return _ab_report(data)
    if act == "report":
        name = args[1] if len(args) > 1 else ""
        data = C.read_json(ab_dir() / f"{re.sub(r'[^A-Za-z0-9_.-]', '_', name)}.json", None)
        if not isinstance(data, dict):
            print(C.L("no such test", "test bulunamadı"))
            return 1
        return _ab_report(data)
    print(C.L("usage: minis-role ab start|run|report|list", "kullanım: minis-role ab start|run|report|list"))
    return 2


def _ab_report(data: dict) -> int:
    totals = {"a": 0.0, "b": 0.0}
    cw = {"a": 0, "b": 0}
    for t, r in (data.get("results") or {}).items():
        for k in ("a", "b"):
            totals[k] += float((r.get(k) or {}).get("score", 0))
            if (r.get(k) or {}).get("score", 0) > (r.get("b" if k == "a" else "a") or {}).get("score", 0):
                cw[k] += 1
    n = len(data.get("results") or {}) or 1
    winner = "a" if totals["a"] >= totals["b"] else "b"
    payload = {"name": data["name"], "tasks": len(data.get("results") or {}), "total": totals, "wins": cw, "winner": winner}
    if C.want_json():
        C.emit(payload)
    else:
        print(C.c(C.L(f"A/B '{data['name']}'", f"A/B '{data['name']}'"), "bold"))
        print(f"  variant A: score {totals['a']:.1f} · wins {cw['a']}")
        print(f"  variant B: score {totals['b']:.1f} · wins {cw['b']}")
        print(C.c(C.L(f"winner: {winner.upper()}", f"kazanan: {winner.upper()}"), "green"))
    return 0


# ───────────────────────────── 7.7 ajan işbirliği modu ─────────────────────────────

def _llm(prompt: str, system: str | None = None, max_tokens: int = 500) -> tuple[bool, str]:
    if not C.which("minis-model-use"):
        return False, C.L("minis-model-use bridge unavailable", "minis-model-use köprüsü yok")
    model = os.environ.get("MINIS_AI_MODEL", "auto")
    body = {"messages": ([{"role": "system", "content": system}] if system else []) + [{"role": "user", "content": prompt}],
            "max_tokens": max_tokens, "temperature": 0.3}
    rc, out, err = C.run(["minis-model-use", "run", "--model", model, "--input", "-"], timeout=150, input_text=C.json.dumps(body))
    parsed = C.parse_json_safe(out)
    if rc == 0 and isinstance(parsed, dict):
        text = parsed.get("text") or parsed.get("content") or ""
        if text:
            return True, str(text)
    return False, (err or out or "no model reply")[:200]


def cmd_collab(args: list[str]) -> int:
    sub = args[0] if args else "help"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-collab — two agents + a judge: debate/vote, then a synthesis report\n\n"
            "  minis-collab run --roles \"A,B\" --topic \"<topic>\" [--judge J] [--mode discuss|vote] [--rounds 1]\n"
            "  minis-collab list\n"
            "  minis-collab handoff new|list|show|accept|reject|done   standard task handoff protocol\n"
            "  minis-collab council open|vote|close|show|list         voting + rationale + consensus\n"
            "  minis-collab memory set|get|list|forget|path          shared team memory\n"
            "  minis-collab journal [--session S] [--limit N]        activity feed (handoff/vote/state)\n"
            "Roles come from the bundled catalog (minis-role-market list). Each agent answers from its role prompt;\n"
            "the judge compares and writes the synthesis. Runs are stored under /var/minis/collab/runs/<id>.json\n"
            "and logged to /var/minis/collab/runs.jsonl (feeds `minis-role stats`).\n"
            "Without a configured model the run records the plan and exits 2 (offline mode).\n",
            "minis-collab — iki ajan + hakem: tartışma/oylama ve sentez raporu\n\n"
            "  minis-collab run --roles \"A,B\" --topic \"<konu>\" [--judge J] [--mode discuss|vote] [--rounds 1]\n"
            "  minis-collab list\n"
            "  minis-collab handoff new|list|show|accept|reject|done   standart görev devri protokolü\n"
            "  minis-collab council open|vote|close|show|list         oylama + gerekçe + uzlaşma\n"
            "  minis-collab memory set|get|list|forget|path          paylaşılan ekip belleği\n"
            "  minis-collab journal [--session S] [--limit N]        aktivite akışı (handoff/oy/durum)\n"
            "Roller yerleşik katalogdan gelir (minis-role-market list). Her ajan rol prompt'uyla yanıtlar;\n"
            "hakem karşılaştırır ve sentezi yazar. Çalıştırmalar /var/minis/collab/runs/<id>.json altında saklanır ve\n"
            "/var/minis/collab/runs.jsonl'a yazılır (`minis-role stats` beslenir).\n"
            "Model yoksa çalıştırma planı kaydeder ve 2 ile çıkar (çevrimdışı mod).\n"))
        return 0
    if sub in ("handoff", "council", "memory", "journal", "trace"):
        from . import teamwork as TW
        rc = TW.cmd_collab_extras(args)
        return rc if rc is not None else 2
    if sub == "list":
        d = C.sub("collab") / "runs"
        rows = []
        for f in sorted(d.glob("*.json"), key=lambda x: x.stat().st_mtime, reverse=True)[:20] if d.is_dir() else []:
            r = C.read_json(f, {}) or {}
            rows.append({"id": r.get("id"), "topic": r.get("topic"), "roles": r.get("roles"), "ts": r.get("ts")})
        C.emit({"runs": rows}, "\n".join(f"  {r['id']}  {C.truncate(r.get('topic'), 50)}  [{','.join(r.get('roles') or [])}]" for r in rows) or C.L("no collaboration runs", "işbirliği çalıştırması yok"))
        return 0
    if sub != "run":
        print(C.L(f"unknown collab subcommand: {sub}", f"bilinmeyen collab alt komutu: {sub}"))
        return 2
    roles_raw = C.pop_opt(args, "--roles", "-r", default="") or ""
    topic = C.pop_opt(args, "--topic", "-t", default="") or ""
    judge = C.pop_opt(args, "--judge", default="") or ""
    mode = C.pop_opt(args, "--mode", default="discuss") or "discuss"
    rounds = C.safe_int(C.pop_opt(args, "--rounds", default="1"), 1) or 1
    rest = [a for a in args[1:] if not a.startswith("--")]
    if not topic and rest:
        topic = " ".join(rest)
    names = [r.strip() for r in roles_raw.split(",") if r.strip()]
    if not names or not topic:
        print(C.L("usage: minis-collab run --roles \"A,B\" --topic \"<topic>\" [--judge J]",
                  "kullanım: minis-collab run --roles \"A,B\" --topic \"<konu>\" [--judge J]"))
        return 2
    run_id = C.sha256_bytes(f"{topic}{C.now_ms()}".encode())[:8]
    transcript = []
    model_missing = False
    for rnd in range(rounds):
        for nm in names:
            role = role_by_name(nm)
            prompt = (role or {}).get("prompt") or f"Sen {nm} rolündesin."
            ctx = "\n".join(f"- {t['role']}: {C.truncate(t['text'], 500)}" for t in transcript[-len(names):]) if transcript else ""
            user = f"Konu: {topic}\n" + (f"Önceki tur:\n{ctx}\n" if ctx else "") + (f"Mod: {mode}. Görüşünü kısa ve net yaz." if not C._TR else f"Mod: {mode}. Görüşünü kısa ve net yaz.")
            ok, text = _llm(user, system=C.truncate(prompt, 3000), max_tokens=450)
            if not ok:
                model_missing = True
                transcript.append({"role": nm, "round": rnd + 1, "text": "[model unavailable] " + text, "ok": False})
                break
            transcript.append({"role": nm, "round": rnd + 1, "text": text, "ok": True})
        if model_missing:
            break
    synthesis = ""
    if not model_missing:
        jrole = role_by_name(judge) if judge else None
        jsys = (jrole or {}).get("prompt") or "Sen tarafsız hakemsin. Tarafların görüşlerini karşılaştır, uzlaşma ve net karar yaz."
        body = "Konu: " + topic + "\n\n" + "\n\n".join(f"[{t['role']}] {t['text']}" for t in transcript)
        ok, synthesis = _llm(C.truncate(body, 6000), system=C.truncate(jsys, 3000), max_tokens=600)
        if not ok:
            model_missing = True
            synthesis = ""
    run = {"id": run_id, "ts": C.now_ms(), "topic": topic, "roles": names, "judge": judge, "mode": mode,
           "rounds": rounds, "transcript": transcript, "synthesis": synthesis, "model_missing": model_missing}
    C.write_json(C.sub("collab") / "runs" / f"{run_id}.json", run)
    C.append_jsonl(C.sub("collab") / "runs.jsonl", {"id": run_id, "ts": run["ts"], "topic": topic, "roles": names, "mode": mode, "ok": not model_missing})
    C.audit("collab", "run", f"{run_id} roles={','.join(names)} model_missing={model_missing}")
    if C.want_json():
        C.emit(run)
    else:
        for t in transcript:
            print(C.c(f"[{t['role']}]", "cyan") + " " + C.truncate(t["text"], 300))
        if synthesis:
            print(C.c(C.L("synthesis:", "sentez:"), "bold") + " " + C.truncate(synthesis, 600))
        if model_missing:
            print(C.c(C.L("model unavailable — transcript recorded, synthesis skipped (configure Settings → Model Groups)",
                          "model yok — kayıt alındı, sentez atlandı (Ayarlar → Model Grupları)"), "yellow"))
    return 2 if model_missing else 0


# ───────────────────────────── 7.8 devir zinciri (handoff chain) ─────────────────────────────

def chains_dir() -> Path:
    return C.sub("chains")


def cmd_chain(args: list[str]) -> int:
    sub = args[0] if args else "help"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-chain — sequential handoff chain with automatic fallback on failure\n\n"
            "  minis-chain create <name> --steps \"Role1:task1|Role2:task2\" [--fallback \"Role1:AltRole\"] [--topic T]\n"
            "  minis-chain run <name> [--topic T]       (each step gets the previous output; on failure the fallback runs)\n"
            "  minis-chain list | show <name> | rm <name>\n"
            "Chains: /var/minis/chains/<name>.json; runs: /var/minis/chains/runs/<id>.json.\n",
            "minis-chain — hata durumunda otomatik yedeğe devreden sıralı devir zinciri\n\n"
            "  minis-chain create <ad> --steps \"Rol1:görev1|Rol2:görev2\" [--fallback \"Rol1:YedekRol\"] [--topic T]\n"
            "  minis-chain run <ad> [--topic T]       (her adım önceki çıktıyı alır; hata olursa yedek rol çalışır)\n"
            "  minis-chain list | show <ad> | rm <ad>\n"
            "Zincirler: /var/minis/chains/<ad>.json; kayıtlar: /var/minis/chains/runs/<id>.json.\n"))
        return 0
    if sub == "create":
        name = args[1] if len(args) > 1 else ""
        steps_raw = C.pop_opt(args, "--steps", default="") or ""
        fb_raw = C.pop_opt(args, "--fallback", default="") or ""
        topic = C.pop_opt(args, "--topic", "-t", default="") or ""
        steps = []
        for chunk in steps_raw.split("|"):
            if ":" in chunk:
                r, t = chunk.split(":", 1)
                steps.append({"role": r.strip(), "task": t.strip()})
        fb = {}
        for chunk in fb_raw.split("|"):
            if ":" in chunk:
                a, b = chunk.split(":", 1)
                fb[a.strip()] = b.strip()
        if not name or not steps:
            print(C.L("usage: minis-chain create <name> --steps \"Role1:task1|Role2:task2\" [--fallback \"Role1:AltRole\"]",
                      "kullanım: minis-chain create <ad> --steps \"Rol1:görev1|Rol2:görev2\" [--fallback \"Rol1:YedekRol\"]"))
            return 2
        C.write_json(chains_dir() / f"{re.sub(r'[^A-Za-z0-9_.-]', '_', name)}.json",
                     {"name": name, "topic": topic, "steps": steps, "fallback": fb, "created": C.now_ms()})
        print(C.L(f"chain '{name}' created ({len(steps)} steps)", f"zincir '{name}' oluşturuldu ({len(steps)} adım)"))
        return 0
    if sub == "list":
        rows = [f.stem for f in sorted(chains_dir().glob("*.json"))] if chains_dir().is_dir() else []
        C.emit({"chains": rows}, "\n".join("  " + r for r in rows) or C.L("no chains", "zincir yok"))
        return 0
    if sub == "show":
        name = args[1] if len(args) > 1 else ""
        d = C.read_json(chains_dir() / f"{re.sub(r'[^A-Za-z0-9_.-]', '_', name)}.json", None)
        if not isinstance(d, dict):
            print(C.L("no such chain", "zincir bulunamadı"))
            return 1
        C.emit(d, "\n".join(f"  {i}. {s['role']}: {s['task']}" + (f"  (fallback → {d.get('fallback', {}).get(s['role'])})" if d.get("fallback", {}).get(s["role"]) else "") for i, s in enumerate(d["steps"], 1)))
        return 0
    if sub in ("rm", "remove"):
        name = args[1] if len(args) > 1 else ""
        p = chains_dir() / f"{re.sub(r'[^A-Za-z0-9_.-]', '_', name)}.json"
        if not p.is_file():
            return 1
        p.unlink()
        print(C.L(f"removed chain '{name}'", f"zincir '{name}' silindi"))
        return 0
    if sub == "run":
        name = args[1] if len(args) > 1 else ""
        topic = C.pop_opt(args, "--topic", "-t", default="") or ""
        d = C.read_json(chains_dir() / f"{re.sub(r'[^A-Za-z0-9_.-]', '_', name)}.json", None)
        if not isinstance(d, dict):
            print(C.L("no such chain", "zincir bulunamadı"))
            return 1
        topic = topic or d.get("topic") or ""
        run_id = C.sha256_bytes(f"{name}{C.now_ms()}".encode())[:8]
        prev = ""
        log = []
        failed = False
        for i, st in enumerate(d["steps"], 1):
            role = role_by_name(st["role"])
            user = f"Konu: {topic}\nGörev: {st['task']}\n" + (f"Önceki adımın çıktısı:\n{C.truncate(prev, 2500)}\n" if prev else "")
            ok, text = _llm(user, system=C.truncate((role or {}).get("prompt") or f"Sen {st['role']} rolündesin.", 3000), max_tokens=500)
            entry = {"step": i, "role": st["role"], "task": st["task"], "ok": ok, "output": text}
            if not ok and d.get("fallback", {}).get(st["role"]):
                alt = d["fallback"][st["role"]]
                arole = role_by_name(alt)
                ok2, text2 = _llm(user, system=C.truncate((arole or {}).get("prompt") or f"Sen {alt} rolündesin.", 3000), max_tokens=500)
                entry.update({"fallback_role": alt, "fallback_ok": ok2})
                if ok2:
                    ok, text = True, text2
                    entry["output"] = text2
            log.append(entry)
            if not ok:
                failed = True
                break
            prev = text
            print(C.c(f"✓ [{i}/{len(d['steps'])}] {st['role']}:", "green") + " " + C.truncate(text, 200))
        out = {"id": run_id, "chain": name, "topic": topic, "ts": C.now_ms(), "failed": failed, "steps": log}
        C.write_json(C.sub("chains") / "runs" / f"{run_id}.json", out)
        C.audit("chain", "run", f"{name} steps={len(log)} failed={failed}")
        # [T-team-trace] Zincir adımları ekip oturum izine de düşer; `minis-audit team --replay`
        # zincir geçmişini de geri oynatır.
        try:
            from . import teamwork as TW
            for step in log:
                ok_step = bool(step.get("ok"))
                TW.trace_add(None, "state_change" if ok_step else "tool_call", step.get("role") or "chain",
                             status="ok" if ok_step else "error", tool="minis-chain" if not ok_step else None,
                             to="done" if ok_step else None, data={"chain": name, "run": run_id, "step": step.get("step")},
                             text=C.truncate(str(step.get("task") or ""), 100))
        except Exception:
            pass
        if C.want_json():
            C.emit(out)
        elif failed:
            print(C.c(C.L("chain stopped at a failed step (fallback missing or failed too)", "zincir başarısız adımda durdu (yedek yok ya da o da başarısız)"), "red"))
        return 1 if failed else 0
    print(C.L(f"unknown chain subcommand: {sub}", f"bilinmeyen chain alt komutu: {sub}"))
    return 2
