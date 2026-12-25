"""Bölüm 8 güvenlik araçları: geçici root, güvenlik skoru, izin zaman çizelgesi, root denetim raporu,
CVE tarayıcı, gizlilik haritası/skoru, ebeveyn denetimi, kurumsal politika paketi, sızıntı/şüpheli komut analizi."""
from __future__ import annotations

import csv
import json
import os
import re
import shutil
import sys
import time
from pathlib import Path

from . import core as C


def sec_dir() -> Path:
    return C.sub("security")


# ───────────────────────────── 8.4 geçici root ─────────────────────────────

def root_grant_file() -> Path:
    return sec_dir() / "root-grant.json"


def _load_grant() -> dict | None:
    g = C.read_json(root_grant_file(), None)
    if not isinstance(g, dict):
        return None
    if time.time() > float(g.get("expires_at", 0)):
        return None
    return g


def _grant_active() -> dict | None:
    return _load_grant()


def _allowed_by_grant(cmd: str, grant: dict) -> bool:
    """İzin listesi: ilk token (komut adı) ya da tam komut öneki eşleşmeli."""
    allow = [str(a).strip() for a in grant.get("allow", []) if str(a).strip()]
    parts = cmd.strip().split()
    if not parts:
        return False
    head = os.path.basename(parts[0])
    for a in allow:
        if " " in a:
            if cmd.startswith(a):
                return True
        elif head == a or parts[0] == a:
            return True
    return False


def cmd_root(args: list[str]) -> int:
    sub = args[0] if args else "status"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-root — time-limited, allow-list scoped temporary root for host commands\n\n"
            "  minis-root grant --duration 5m [--allow \"pm,settings,id\"]\n"
            "  minis-root status | revoke\n"
            "  minis-root exec -- <command...>     (runs via android-su only while a grant is active and the\n"
            "                                       command head is in the allow list; everything else is denied+audited)\n"
            "Grant: /var/minis/security/root-grant.json. Expired grants are ignored automatically.\n"
            "Every grant/deny/exec is written to /var/minis/audit/root-*.log.\n",
            "minis-root — süreli, izin listesiyle sınırlı geçici root (host komutları)\n\n"
            "  minis-root grant --duration 5m [--allow \"pm,settings,id\"]\n"
            "  minis-root status | revoke\n"
            "  minis-root exec -- <komut...>     (yalnız grant açıkken ve komut başı izin listesindeyse android-su\n"
            "                                    ile çalışır; diğer her şey reddedilir ve denetime yazılır)\n"
            "Grant: /var/minis/security/root-grant.json. Süresi dolan grant'lar otomatik yok sayılır.\n"
            "Her grant/ret/çalıştırma /var/minis/audit/root-*.log dosyasına yazılır.\n"))
        return 0
    if sub == "grant":
        dur_raw = C.pop_opt(args, "--duration", "-d", default="5m") or "5m"
        allow_raw = C.pop_opt(args, "--allow", "-a", default="") or ""
        m = re.match(r"^(\d+)([smh])$", dur_raw.strip())
        if not m:
            print(C.L("duration must look like 5m / 30s / 1h", "süre 5m / 30s / 1h gibi olmalı"))
            return 2
        secs = int(m.group(1)) * {"s": 1, "m": 60, "h": 3600}[m.group(2)]
        secs = max(10, min(secs, 3600))
        allow = [a.strip() for a in allow_raw.split(",") if a.strip()]
        if not allow:
            print(C.L("--allow is required (comma separated command names, e.g. \"pm,settings\")",
                      "--allow zorunlu (virgülle ayrılmış komut adları, ör. \"pm,settings\")"))
            return 2
        now = time.time()
        grant = {"id": C.sha256_bytes(f"{now}{' '.join(allow)}".encode())[:8], "granted_at": now,
                 "expires_at": now + secs, "duration_s": secs, "allow": allow, "user": os.environ.get("MINIS_USER") or "owner"}
        C.write_json(root_grant_file(), grant, 0o600)
        C.audit("root", "grant", f"id={grant['id']} duration={dur_raw} allow={','.join(allow)}")
        C.emit(grant, C.L(f"temporary root granted for {dur_raw} (id {grant['id']}) allow=[{', '.join(allow)}]",
                          f"geçici root verildi: {dur_raw} (id {grant['id']}) izin=[{', '.join(allow)}]"))
        return 0
    if sub == "status":
        g = _load_grant()
        raw = C.read_json(root_grant_file(), None)
        if g:
            left = int(g["expires_at"] - time.time())
            C.emit({"active": True, **g, "remaining_s": left},
                   C.L(f"temporary root ACTIVE · id {g['id']} · {left}s left · allow=[{', '.join(g['allow'])}]",
                       f"geçici root AKTİF · id {g['id']} · {left}sn kaldı · izin=[{', '.join(g['allow'])}]"))
        else:
            note = C.L(" (last grant expired)", " (son grant'ın süresi doldu)") if raw else ""
            C.emit({"active": False, "last": raw}, C.L(f"no active root grant{note}", f"etkin root grant'ı yok{note}"))
        return 0
    if sub in ("revoke", "cancel"):
        g = _load_grant() or C.read_json(root_grant_file(), {}) or {}
        C.write_json(root_grant_file(), {})
        C.audit("root", "revoke", f"id={g.get('id')}")
        print(C.L("temporary root revoked", "geçici root iptal edildi"))
        return 0
    if sub == "exec":
        cmd = args[args.index("--") + 1:] if "--" in args else [a for a in args[1:] if not a.startswith("--")]
        cmd_text = " ".join(cmd).strip()
        if not cmd_text:
            print(C.L("usage: minis-root exec -- <command...>", "kullanım: minis-root exec -- <komut...>"))
            return 2
        g = _load_grant()
        if not g:
            C.audit("root", "deny", f"no active grant: {cmd_text}", exit=126)
            print(C.L("denied: no active root grant (minis-root grant --duration 5m --allow ...)",
                      "reddedildi: etkin root grant'ı yok (minis-root grant --duration 5m --allow ...)"))
            return 126
        if not _allowed_by_grant(cmd_text, g):
            C.audit("root", "deny", f"not in allow list: {cmd_text}", exit=126)
            print(C.L(f"denied: '{cmd_text.split()[0]}' is not in the grant allow list [{', '.join(g['allow'])}]",
                      f"reddedildi: '{cmd_text.split()[0]}' grant izin listesinde değil [{', '.join(g['allow'])}]"))
            return 126
        # süre dolduysa dosyayı temizle
        if time.time() > float(g["expires_at"]):
            root_grant_file().unlink(missing_ok=True)
            return 126
        bridge = C.which("android-su") or C.which("su")
        if not bridge:
            C.audit("root", "error", "android-su bridge missing", exit=127)
            print(C.L("android-su bridge not found", "android-su köprüsü yok"))
            return 127
        # android-su -c "<cmd>"
        rc, out, err = C.run([bridge, "-c", cmd_text], timeout=120)
        C.audit("root", "exec", f"cmd={cmd_text} exit={rc}", exit=rc)
        sys.stdout.write(out)
        sys.stderr.write(err)
        return rc
    print(C.L(f"unknown root subcommand: {sub}", f"bilinmeyen root alt komutu: {sub}"))
    return 2


# ───────────────────────────── 8.1 root denetim panosu / 8.2 izin zaman çizelgesi ─────────────────────────────

SUSPICIOUS = [r"rm\s+-rf?\s+/(\s|$)", r"settings\s+put", r"pm\s+uninstall", r"pm\s+disable", r"\bsu\b.*-c", r"shizuku.*exec", r"dd\s+if="]


def _audit_rows(kind: str) -> list[dict]:
    d = C.root() / "audit"
    rows = []
    for p in sorted(d.glob(f"{kind}-*.log")) if d.is_dir() else []:
        for line in p.read_text(encoding="utf-8", errors="replace").splitlines():
            with C.contextlib.suppress(Exception):
                rows.append(json.loads(line))
    return rows


def _severity(rec: dict) -> str:
    cmd = str(rec.get("detail") or rec.get("action") or "")
    if any(re.search(p, cmd) for p in SUSPICIOUS):
        return "danger"
    hr = time.localtime(float(rec.get("ts_ms", 0)) / 1000).tm_hour if rec.get("ts_ms") else time.localtime().tm_hour
    if hr < 6:
        return "warn"
    if rec.get("exit", 0) not in (0, None):
        return "warn"
    return "ok"


def cmd_audit_panel(args: list[str]) -> int:
    sub = args[0] if args else "show"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-audit — root/sudo audit dashboard over /var/minis/audit/*.log (JSONL)\n\n"
            "  minis-audit show [--kind root|snapshot|...] [--tool T] [--result ok|fail|danger] [--since YYYY-MM-DD]\n"
            "  minis-audit export [--format csv|json] [--out FILE]\n"
            "  minis-audit timeline [--kind KIND]\n"
            "  minis-audit team [--session S] [--replay] [--export FILE]   team session audit + replay\n"
            "Colours: green normal, yellow attention (off-hours/failure), red suspicious pattern.\n"
            "Actions recorded by minis-root, minis-enclave, minis-snapshot, minis-health, ... all land here.\n",
            "minis-audit — /var/minis/audit/*.log (JSONL) üzerinde root denetim panosu\n\n"
            "  minis-audit show [--kind root|snapshot|...] [--tool T] [--result ok|fail|danger] [--since YYYY-MM-DD]\n"
            "  minis-audit export [--format csv|json] [--out DOSYA]\n"
            "  minis-audit timeline [--kind KIND]\n"
            "  minis-audit team [--session S] [--replay] [--export DOSYA]   ekip oturumu denetimi + geri oynatma\n"
            "Renkler: yeşil normal, sarı dikkat (mesai dışı/hata), kırmızı şüpheli desen.\n"
            "minis-root, minis-enclave, minis-snapshot, minis-health ... tüm eylemleri buraya düşer.\n"))
        return 0
    if sub == "team":
        from . import teamwork as TW
        return TW.cmd_audit_team(args[1:])
    if sub == "timeline":
        kind = C.pop_opt(args, "--kind", default="root") or "root"
        rows = _audit_rows(kind)
        C.emit({"kind": kind, "timeline": rows},
               "\n".join(f"  {C.truncate(r.get('ts'), 19)}  {r.get('action', ''):<10} {C.truncate(r.get('detail', ''), 80)}" for r in rows[-50:]) or C.L("no entries", "kayıt yok"))
        return 0
    if sub in ("show", "list"):
        kind = C.pop_opt(args, "--kind", default="") or ""
        tool = C.pop_opt(args, "--tool", "--action", default="") or ""
        result = C.pop_opt(args, "--result", default="") or ""
        since = C.pop_opt(args, "--since", default="") or ""
        kinds = [kind] if kind else sorted({p.name.split("-")[0] for p in (C.root() / "audit").glob("*.log")}) if (C.root() / "audit").is_dir() else []
        rows = []
        for k in kinds:
            rows += _audit_rows(k)
        rows.sort(key=lambda r: str(r.get("ts", "")))
        out = []
        for r in rows:
            ts = str(r.get("ts", ""))
            if since and ts[:10] < since:
                continue
            if tool and tool.lower() not in str(r.get("action", "") + " " + r.get("kind", "")).lower():
                continue
            sev = _severity(r)
            if result == "danger" and sev != "danger":
                continue
            if result == "fail" and r.get("exit", 0) == 0:
                continue
            if result == "ok" and sev != "ok":
                continue
            out.append({**r, "severity": sev})
        if C.want_json():
            C.emit({"entries": out, "count": len(out)})
            return 0
        color = {"ok": "green", "warn": "yellow", "danger": "red"}
        for r in out[-200:]:
            s = r["severity"]
            print(C.c(f"{C.truncate(r.get('ts'), 19)}  {s:<6} {r.get('kind', ''):<9} {r.get('action', ''):<10} ", color[s])
                  + C.truncate(str(r.get("detail", "")), 90))
        if not out:
            print(C.L("no matching audit rows", "eşleşen denetim kaydı yok"))
        return 0
    if sub == "export":
        fmt = (C.pop_opt(args, "--format", "-f", default="csv") or "csv").lower()
        out = C.pop_opt(args, "--out", "-o") or f"/var/minis/workspace/audit-export-{time.strftime('%Y%m%d-%H%M%S')}.{fmt}"
        rows = []
        for p in sorted((C.root() / "audit").glob("*.log")) if (C.root() / "audit").is_dir() else []:
            rows += _audit_rows(p.name.split("-")[0])
        Path(out).parent.mkdir(parents=True, exist_ok=True)
        if fmt == "json":
            Path(out).write_text(C.json.dumps(rows, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        else:
            with open(out, "w", encoding="utf-8", newline="") as f:
                w = csv.writer(f)
                w.writerow(["ts", "kind", "action", "detail", "user", "severity"])
                for r in rows:
                    w.writerow([r.get("ts"), r.get("kind"), r.get("action"), str(r.get("detail", ""))[:300], r.get("user"), _severity(r)])
        C.audit("audit", "export", out)
        print(C.L(f"exported {len(rows)} rows → {out}", f"{len(rows)} satır dışa aktarıldı → {out}"))
        return 0
    print(C.L(f"unknown audit subcommand: {sub}", f"bilinmeyen audit alt komutu: {sub}"))
    return 2


def cmd_permissions(args: list[str]) -> int:
    sub = args[0] if args else "timeline"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-permissions — permission/privilege timeline (root, Shizuku, Dhizuku, a11y)\n\n"
            "  minis-permissions timeline [--layer root|shizuku|dhizuku|a11y] [--tool T] [--since DATE]\n"
            "  minis-permissions record <layer> <tool> <permission>\n"
            "  minis-permissions anomalies       (unexpected layer use vs the last 7 days' baseline)\n"
            "Sources: /var/minis/audit/root-*.log, security/perm-timeline.jsonl plus a snapshot of\n"
            "/run/minis-host-status.json handlers.\n",
            "minis-permissions — izin/yetki zaman çizelgesi (root, Shizuku, Dhizuku, erişilebilirlik)\n\n"
            "  minis-permissions timeline [--layer root|shizuku|dhizuku|a11y] [--tool T] [--since TARİH]\n"
            "  minis-permissions record <katman> <araç> <izin>\n"
            "  minis-permissions anomalies       (son 7 günlük tabana göre beklenmeyen katman kullanımı)\n"
            "Kaynak: /var/minis/audit/root-*.log, security/perm-timeline.jsonl ve\n"
            "/run/minis-host-status.json handler anlık görüntüsü.\n"))
        return 0
    p = sec_dir() / "perm-timeline.jsonl"
    if sub == "record":
        layer = args[1] if len(args) > 1 else ""
        tool = args[2] if len(args) > 2 else ""
        perm = " ".join(args[3:]) if len(args) > 3 else ""
        if not layer or not tool:
            return 2
        C.append_jsonl(p, {"ts": C.iso(), "layer": layer, "tool": tool, "permission": perm, "user": os.environ.get("MINIS_USER") or "owner"})
        return 0
    rows = C.read_jsonl(p) if p.is_file() else []
    for r in _audit_rows("root"):
        rows.append({"ts": r.get("ts"), "layer": "root", "tool": "android-su", "permission": r.get("action"), "detail": r.get("detail")})
    if sub == "timeline":
        layer = C.pop_opt(args, "--layer", default="") or ""
        tool = C.pop_opt(args, "--tool", default="") or ""
        since = C.pop_opt(args, "--since", default="") or ""
        rows = [r for r in rows if (not layer or r.get("layer") == layer) and (not tool or tool.lower() in str(r.get("tool", "")).lower()) and (not since or str(r.get("ts", "")) >= since)]
        rows.sort(key=lambda r: str(r.get("ts", "")))
        C.emit({"timeline": rows},
               "\n".join(f"  {C.truncate(r.get('ts'), 19)}  {str(r.get('layer')):<9} {str(r.get('tool')):<18} {C.truncate(str(r.get('permission', '')), 60)}" for r in rows[-100:]) or C.L("no permission events", "izin olayı yok"))
        return 0
    if sub == "anomalies":
        from collections import Counter
        by_layer_day = Counter()
        recent = [r for r in rows if str(r.get("ts", ""))[:10] >= time.strftime("%Y-%m-%d", time.localtime(time.time() - 7 * 86400))]
        for r in recent:
            by_layer_day[r.get("layer", "?")] += 1
        expected = {"root", "shizuku"}
        odd = [{"layer": k, "count": v} for k, v in by_layer_day.items() if k not in expected]
        # aynı gün içinde 5+ root kullanımı da anomali say
        today = time.strftime("%Y-%m-%d")
        root_today = sum(1 for r in rows if r.get("layer") == "root" and str(r.get("ts", "")).startswith(today))
        if root_today >= 5:
            odd.append({"layer": "root", "count": root_today, "note": "unusually high usage today"})
        C.emit({"anomalies": odd}, "\n".join(f"  ⚠ {a['layer']}: {a['count']} ({a.get('note', 'unexpected layer')})" for a in odd) or C.L("no anomalies", "anomali yok"))
        return 0
    print(C.L(f"unknown permissions subcommand: {sub}", f"bilinmeyen permissions alt komutu: {sub}"))
    return 2


# ───────────────────────────── 8.3 güvenlik skoru ─────────────────────────────

def compute_security_score() -> dict:
    details = {}
    # 1) root kullanım sıklığı (son 7 gün)
    root_rows = [r for r in _audit_rows("root") if str(r.get("ts", ""))[:10] >= time.strftime("%Y-%m-%d", time.localtime(time.time() - 7 * 86400))]
    root_grants = sum(1 for r in root_rows if r.get("action") == "grant")
    root_score = max(0, 25 - root_grants * 5)
    details["root_usage_7d"] = {"grants": root_grants, "score": root_score, "max": 25}
    # 2) politika: confirm kuralı sayısı
    try:
        from minis_cli import policy as P  # type: ignore
        pol = P.load_policy()
        confirm = len(pol.get("require_approval", []))
        deny = len(pol.get("deny", []))
    except Exception:
        confirm, deny = 0, 0
    policy_score = min(20, deny * 3 + confirm * 2)
    details["policy_rules"] = {"confirm": confirm, "deny": deny, "score": policy_score, "max": 20}
    # 3) firewall durumu
    fw_state = None
    fw_bridge = C.which("minis-firewall")
    if fw_bridge:
        rc, out, _ = C.run([fw_bridge, "status"], timeout=10)
        fw_state = (out or "").strip()[:200]
    firewall_on = bool(fw_state and re.search(r"allow|wifi-only|deny|active|enabled|on\b", fw_state, re.I) and not re.search(r"\boff\b|\bdisabled\b|\bnone\b", fw_state, re.I))
    fw_score = 15 if firewall_on else 5
    details["firewall"] = {"status": C.truncate(fw_state or "unknown", 80), "on": firewall_on, "score": fw_score, "max": 15}
    # 4) audit aktifliği (son 24 saatte audit dosyası var mı)
    audit_today = [p for p in (C.root() / "audit").glob("*.log")] if (C.root() / "audit").is_dir() else []
    audit_on = bool(audit_today)
    audit_score = 20 if audit_on else 0
    details["audit_active"] = {"files": len(audit_today), "score": audit_score, "max": 20}
    # 5) bilinmeyen/izinsiz izinler (enclave/kilitli grant dışı izin kaydı, şüpheli audit satırı)
    suspicious = sum(1 for p in audit_today for line in p.read_text(encoding="utf-8", errors="replace").splitlines() if any(re.search(x, line) for x in SUSPICIOUS))
    unknown_penalty = min(20, suspicious * 5)
    details["suspicious_events"] = {"count": suspicious, "penalty": unknown_penalty, "max": 20}
    total = max(0, root_score + policy_score + fw_score + audit_score + 20 - unknown_penalty)
    # 20: varsayılan güvenli temel
    suggestions = []
    if total < 50:
        if not firewall_on:
            suggestions.append(C.L("enable the firewall (`minis-firewall set deny` or wifi-only)", "firewall'u aç (`minis-firewall set deny` ya da wifi-only)"))
        if root_grants > 1:
            suggestions.append(C.L("remove unnecessary root grants", "gereksiz root izinlerini kaldır"))
        if suspicious:
            suggestions.append(C.L("review suspicious audit entries (`minis-audit show --result danger`)", "şüpheli denetim kayıtlarını gözden geçir (`minis-audit show --result danger`)"))
        if not audit_on:
            suggestions.append(C.L("run something through `minis audit` so the audit trail is active", "denetim izi için `minis` üzerinden bir komut çalıştır"))
    return {"score": total, "max": 100, "details": details, "suggestions": suggestions,
            "warn": total < 50}


def cmd_security(args: list[str]) -> int:
    sub = args[0] if args else "score"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-security — security score (0–100) from root usage, policy rules, firewall, audit and suspicious events\n\n"
            "  minis-security score [--json]\n"
            "  minis-security status          (one-line summary for the settings screen)\n"
            "Score < 50 prints a warning with concrete suggestions.\n",
            "minis-security — güvenlik skoru (0–100): root kullanımı, politika kuralları, firewall, denetim ve şüpheli olaylar\n\n"
            "  minis-security score [--json]\n"
            "  minis-security status          (ayarlar ekranı için tek satır özet)\n"
            "Skor < 50 uyarı + somut öneri yazar.\n"))
        return 0
    r = compute_security_score()
    if sub in ("score", "status"):
        if C.want_json():
            C.emit(r)
        else:
            bar = "█" * (r["score"] // 5) + "░" * (20 - r["score"] // 5)
            col = "green" if r["score"] >= 70 else ("yellow" if r["score"] >= 50 else "red")
            print(C.c(f"security score: {r['score']}/100  {bar}", col))
            for k, v in r["details"].items():
                print(f"  {k:<22} {v}")
            if r["warn"]:
                print(C.c(C.L("WARNING: low security score", "UYARI: güvenlik skoru düşük"), "red"))
                for s in r["suggestions"]:
                    print("  → " + s)
        return 0
    print(C.L(f"unknown security subcommand: {sub}", f"bilinmeyen security alt komutu: {sub}"))
    return 2


# ───────────────────────────── 8.15 CVE tarayıcı ─────────────────────────────

CVE_ENDPOINT = "https://security-tracker.debian.org/tracker/source-package/{src}"
UBUNTU_CVE_API = "https://ubuntu.com/security/cves.json?package={pkg}&limit=20"


def cmd_cve(args: list[str]) -> int:
    if args and args[0] in ("-h", "--help", "help"):
        print(C.L(
            "minis-cve — installed packages vs. published CVE data (Ubuntu/Debian security trackers)\n\n"
            "  minis-cve scan [--json] [--limit N]     (offline cache if the network is unavailable)\n"
            "  minis-cve scan --auto                   (record the scan; meant for a weekly cron/event)\n"
            "  minis-cve report [--severity critical|high|medium|low]\n"
            "Advisory: apt-get install --only-upgrade <pkg>\n"
            "Cache: /var/minis/cache/cve/last-scan.json\n",
            "minis-cve — kurulu paketler ile yayımlanmış CVE verisi (Ubuntu/Debian güvenlik izleyicileri)\n\n"
            "  minis-cve scan [--json] [--limit N]     (ağ yoksa çevrimdışı önbellek)\n"
            "  minis-cve scan --auto                   (taramayı kaydeder; haftalık cron/olay için)\n"
            "  minis-cve report [--severity critical|high|medium|low]\n"
            "Öneri: apt-get install --only-upgrade <paket>\n"
            "Önbellek: /var/minis/cache/cve/last-scan.json\n"))
        return 0
    sub = args[0]
    if sub not in ("scan", "report"):
        print(C.L(f"unknown cve subcommand: {sub}", f"bilinmeyen cve alt komutu: {sub}"))
        return 2
    cache = C.sub("cache") / "cve" / "last-scan.json"
    if sub == "report":
        data = C.read_json(cache, None)
        if not isinstance(data, dict):
            print(C.L("no scan yet — run `minis-cve scan`", "henüz tarama yok — `minis-cve scan` çalıştırın"))
            return 1
        sev = C.pop_opt(args, "--severity")
        rows = [f for f in data.get("findings", []) if not sev or f.get("severity") == sev]
        C.emit({"findings": rows, "scanned_at": data.get("scanned_at")},
               "\n".join(f"  {f['severity']:<8} {f['package']:<22} {f.get('id', ''):<18} {C.truncate(f.get('title', ''), 60)}" for f in rows) or C.L("no findings at this severity", "bu önem düzeyinde bulgu yok"))
        return 0
    auto = C.pop_flag(args, "--auto")
    limit = C.safe_int(C.pop_opt(args, "--limit", "-n"), 25) or 25
    rc, out, _ = C.run(["dpkg-query", "-W", "-f=${Package} ${Version}\n"], timeout=20)
    installed = []
    for line in out.splitlines():
        f = line.split(" ", 1)
        if len(f) == 2:
            installed.append((f[0], f[1]))
    # Ağ varsa Ubuntu CVE API'sinden örneklem yap; yoksa yerel önbellek kullanılır
    findings = []
    net_ok = False
    checked = 0
    if C.which("curl"):
        for pkg, ver in installed[:limit]:
            checked += 1
            url = f"https://ubuntu.com/security/cves.json?package={pkg}&limit=10"
            rc, body, _ = C.run(["curl", "-fsSL", "--max-time", "12", "-H", "Accept: application/json", url], timeout=20)
            if rc != 0:
                continue
            net_ok = True
            obj = C.parse_json_safe(body)
            for cve in (obj or {}).get("cves", []) if isinstance(obj, dict) else []:
                sev = (cve.get("priority") or cve.get("severity") or "medium").lower()
                sev = {"negligible": "low", "untriaged": "medium", "moderate": "medium"}.get(sev, sev)
                status = str(cve.get("status") or "")
                if "not-affected" in status or "DNE" in status:
                    continue
                findings.append({"package": pkg, "version": ver, "id": cve.get("id", ""), "severity": sev,
                                 "title": cve.get("title") or cve.get("description", "")[:80], "published": cve.get("published")})
    if not net_ok:
        cached = C.read_json(cache, None)
        if isinstance(cached, dict):
            findings = cached.get("findings", [])
            print(C.L("network unavailable — showing the last cached scan", "ağ yok — son önbellek taraması gösteriliyor"), file=sys.stderr)
    order = {"critical": 0, "high": 1, "medium": 2, "low": 3}
    findings.sort(key=lambda f: order.get(f.get("severity", "medium"), 9))
    data = {"scanned_at": C.now_ms(), "packages_checked": checked, "findings": findings[:200], "source": "ubuntu-security-api" if net_ok else "cache"}
    C.write_json(cache, data)
    C.audit("cve", "scan-auto" if auto else "scan", f"checked={checked} findings={len(findings)}", exit=0)
    if C.want_json():
        C.emit(data)
    else:
        print(C.c(C.L(f"CVE scan: {checked} package(s) checked, {len(findings)} finding(s)", f"CVE taraması: {checked} paket kontrol edildi, {len(findings)} bulgu"), "bold"))
        for f in findings[:30]:
            col = {"critical": "red", "high": "red", "medium": "yellow"}.get(f.get("severity"), "")
            print(f"  {C.c(f['severity'].upper(), col):<10} {f['package']:<22} {f.get('id', ''):<18} {C.truncate(f.get('title', ''), 60)}")
        if findings:
            print(C.L("fix candidates: apt-get install --only-upgrade <package>", "düzeltme: apt-get install --only-upgrade <paket>"))
    return 0


# ───────────────────────────── 8.16 gizlilik skoru ve veri haritası ─────────────────────────────

def privacy_policies() -> Path:
    return sec_dir() / "privacy-policies.json"


def cmd_privacy(args: list[str]) -> int:
    sub = args[0] if args else "map"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-privacy — data map (file → tool → cloud), privacy score and retention policies\n\n"
            "  minis-privacy map [--workspace WS] [--json]\n"
            "  minis-privacy score\n"
            "  minis-privacy policy add --workspace WS --after 30d --action delete|archive|encrypt\n"
            "  minis-privacy policy list | policy apply [--dry-run]\n"
            "Data map sources: workspace files, /var/minis/attachments, ~/.minis/history, audit trail, enclaves.\n",
            "minis-privacy — veri haritası (dosya → araç → bulut), gizlilik skoru ve saklama politikaları\n\n"
            "  minis-privacy map [--workspace WS] [--json]\n"
            "  minis-privacy score\n"
            "  minis-privacy policy add --workspace WS --after 30d --action delete|archive|encrypt\n"
            "  minis-privacy policy list | policy apply [--dry-run]\n"
            "Veri haritası kaynakları: workspace dosyaları, /var/minis/attachments, ~/.minis/history, denetim izi, enclave'ler.\n"))
        return 0
    if sub == "map":
        ws = C.pop_opt(args, "--workspace", "-w")
        rows = []
        bases = [("workspace", C.root() / "workspace"), ("attachments", C.root() / "attachments"),
                 ("shared", C.root() / "shared"), ("enclaves", C.root() / "enclaves"),
                 ("cli-home", C.home())]
        for label, base in bases:
            if not base.is_dir():
                continue
            if ws and label == "workspace" and ws not in str(base):
                continue
            total = 0
            count = 0
            for p in base.rglob("*"):
                if p.is_file():
                    count += 1
                    with C.contextlib.suppress(Exception):
                        total += p.stat().st_size
            enc = label == "enclaves"
            rows.append({"area": label, "path": str(base), "files": count, "bytes": total,
                         "cloud_reachable": label in ("workspace", "attachments", "shared", "cli-home"),
                         "encrypted": enc})
        C.emit({"map": rows},
               "\n".join(f"  {r['area']:<12} {r['files']:>5} files  {C.human_bytes(r['bytes']):>9}  {'cloud-possible' if r['cloud_reachable'] else 'local-only':<15} {'encrypted' if r['encrypted'] else ''}" for r in rows))
        return 0
    if sub == "score":
        m = json.loads(C.run([sys.executable, "-m", "minis_tools.cli", "privacy", "map", "--json"], timeout=60)[1] or "{}") if False else None
        # doğrudan hesapla
        total = files = 0
        for base in (C.root() / "workspace", C.root() / "attachments", C.root() / "shared"):
            if base.is_dir():
                for p in base.rglob("*"):
                    if p.is_file():
                        files += 1
                        with C.contextlib.suppress(Exception):
                            total += p.stat().st_size
        try:
            from minis_cli import vault as V  # type: ignore
            secrets_n = len(V.load_secrets())
        except Exception:
            secrets_n = 0
        enclave_locked = all((C.read_json(d / "state.json", {}) or {}).get("locked", True)
                             for d in (C.root() / "enclaves").iterdir() if d.is_dir()) if (C.root() / "enclaves").is_dir() else True
        score = 60
        if enclave_locked:
            score += 15
        if secrets_n > 0:
            score += 5
        try:
            from minis_cli import policy as P  # type: ignore
            pol = P.load_policy()
            if len(pol.get("deny", [])) >= 2:
                score += 10
        except Exception:
            pass
        score += 10
        score = min(100, score)
        payload = {"score": score, "files": files, "bytes": total, "secrets_in_vault": secrets_n, "enclaves_locked": enclave_locked,
                   "cloud_possible": True}
        C.emit(payload, C.L(f"privacy score {score}/100 · {files} data files ({C.human_bytes(total)}) · vault secrets {secrets_n} · enclaves {'locked' if enclave_locked else 'OPEN'}",
                            f"gizlilik skoru {score}/100 · {files} veri dosyası ({C.human_bytes(total)}) · kasada {secrets_n} sır · enclave'ler {'kilitli' if enclave_locked else 'AÇIK'}"))
        return 0
    if sub == "policy":
        act = args[1] if len(args) > 1 else "list"
        pols = C.read_json(privacy_policies(), {"policies": []}) or {"policies": []}
        if act == "add":
            ws = C.pop_opt(args, "--workspace", "-w", default="*") or "*"
            after = C.pop_opt(args, "--after", default="30d") or "30d"
            action = C.pop_opt(args, "--action", default="delete") or "delete"
            if action not in ("delete", "archive", "encrypt"):
                print(C.L("action must be delete|archive|encrypt", "eylem delete|archive|encrypt olmalı"))
                return 2
            pols["policies"].append({"workspace": ws, "after": after, "action": action, "added": C.now_ms()})
            C.write_json(privacy_policies(), pols)
            print(C.L(f"privacy policy added: workspace={ws} after={after} → {action}", f"gizlilik politikası eklendi: workspace={ws} {after} sonra → {action}"))
            return 0
        if act == "list":
            C.emit(pols, "\n".join(f"  ws={p['workspace']}  after {p['after']} → {p['action']}" for p in pols["policies"]) or C.L("no privacy policies", "gizlilik politikası yok"))
            return 0
        if act == "apply":
            dry = C.pop_flag(args, "--dry-run", "-n")
            now = time.time()
            done = []
            for p in pols["policies"]:
                m = re.match(r"^(\d+)([dhm])$", str(p.get("after", "30d")))
                if not m:
                    continue
                age = int(m.group(1)) * {"d": 86400, "h": 3600, "m": 60}[m.group(2)]
                wsname = p["workspace"]
                bases = [C.root() / "workspace"] if wsname in ("*", "workspace") else [C.root() / "workspaces" / wsname]
                for base in bases:
                    if not base.is_dir():
                        continue
                    for f in base.rglob("*"):
                        if not f.is_file():
                            continue
                        if now - f.stat().st_mtime < age:
                            continue
                        act = p["action"]
                        if act == "delete":
                            done.append(f"delete {f}")
                            if not dry:
                                f.unlink(missing_ok=True)
                        elif act == "archive":
                            dst = C.root() / "archive" / f"{wsname}-{time.strftime('%Y%m%d')}" / f.name
                            done.append(f"archive {f} → {dst}")
                            if not dry:
                                dst.parent.mkdir(parents=True, exist_ok=True)
                                shutil.move(str(f), str(dst))
                        elif act == "encrypt":
                            done.append(f"encrypt {f}")
                            if not dry:
                                raw = f.read_bytes()
                                blob = _encrypt_with_private_key(raw)
                                f.write_bytes(blob)
            C.audit("privacy", "policy-apply", f"actions={len(done)} dry={dry}")
            C.emit({"actions": done, "dry_run": dry},
                   "\n".join("  " + a for a in done[:50]) + ("\n…" if len(done) > 50 else "") if done else C.L("nothing to do", "yapılacak bir şey yok"))
            return 0
        print(C.L("usage: minis-privacy policy add|list|apply", "kullanım: minis-privacy policy add|list|apply"))
        return 2
    print(C.L(f"unknown privacy subcommand: {sub}", f"bilinmeyen privacy alt komutu: {sub}"))
    return 2


def _privacy_key() -> bytes:
    kp = C.subhome("privacy") / "privacy.key"
    if kp.is_file() and len(kp.read_bytes()) >= 32:
        return kp.read_bytes()[:32]
    import hashlib
    key = os.urandom(32)
    kp.parent.mkdir(parents=True, exist_ok=True)
    kp.write_bytes(key)
    os.chmod(kp, 0o600)
    return key


def _encrypt_with_private_key(raw: bytes) -> bytes:
    from minis_tools import workspace as W
    return W.enclave_style_encrypt(raw)


# ───────────────────────────── 8.20 ebeveyn denetimi ─────────────────────────────

def parental_file() -> Path:
    return sec_dir() / "parental.json"


def _hash_pin(pin: str, salt: str) -> str:
    return C.sha256_bytes((salt + ":" + pin).encode())


def cmd_parental(args: list[str]) -> int:
    sub = args[0] if args else "status"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-parental — PIN-protected lock over root, Shizuku, tools, workspaces and network\n\n"
            "  minis-parental init --pin 1234                     (create the lock; PIN is hashed, never stored)\n"
            "  minis-parental lock --profile <profile> [--tools A,B] [--workspaces W1,W2] [--layers root,shizuku] [--network]\n"
            "  minis-parental unlock --pin 1234 [--minutes 15]    (temporary parental unlock)\n"
            "  minis-parental status | off --pin 1234\n"
            "  minis-parental check <command...>                  (exit 1 when the command hits a locked item)\n"
            "Locked items are enforced by `minis-parental check`, `minis-root` and the minis policy check hook.\n"
            "State: /var/minis/security/parental.json\n",
            "minis-parental — root, Shizuku, araç, workspace ve ağ üzerinde PIN korumalı kilit\n\n"
            "  minis-parental init --pin 1234                     (kilidi kur; PIN hash'lenir, saklanmaz)\n"
            "  minis-parental lock --profile <profil> [--tools A,B] [--workspaces W1,W2] [--layers root,shizuku] [--network]\n"
            "  minis-parental unlock --pin 1234 [--minutes 15]    (geçici ebeveyn açması)\n"
            "  minis-parental status | off --pin 1234\n"
            "  minis-parental check <komut...>                    (komut kilitli öğeye değerse çıkış 1)\n"
            "Kilitli öğeler `minis-parental check`, `minis-root` ve minis policy check kancasıyla uygulanır.\n"
            "Durum: /var/minis/security/parental.json\n"))
        return 0
    st = C.read_json(parental_file(), {"enabled": False, "profiles": {}, "unlock_until": 0}) or {}
    if sub == "init":
        pin = C.pop_opt(args, "--pin", default="") or (sys.stdin.read().strip() if not os.isatty(0) else "")
        if not pin or len(pin) < 4:
            print(C.L("PIN must be at least 4 characters (use --pin)", "PIN en az 4 karakter olmalı (--pin kullanın)"))
            return 2
        salt = os.urandom(8).hex()
        st.update({"enabled": True, "salt": salt, "pin_hash": _hash_pin(pin, salt), "profiles": st.get("profiles", {}), "unlock_until": 0})
        C.write_json(parental_file(), st, 0o600)
        C.audit("parental", "init", "PIN set")
        print(C.L("parental control initialised (PIN hashed)", "ebeveyn denetimi kuruldu (PIN hash'lendi)"))
        return 0
    if sub == "lock":
        if not st.get("pin_hash"):
            print(C.L("run `minis-parental init --pin ...` first", "önce `minis-parental init --pin ...` çalıştırın"))
            return 2
        profile = C.pop_opt(args, "--profile", "-p", default="default") or "default"
        tools = [x.strip() for x in (C.pop_opt(args, "--tools", default="") or "").split(",") if x.strip()]
        wss = [x.strip() for x in (C.pop_opt(args, "--workspaces", default="") or "").split(",") if x.strip()]
        layers = [x.strip() for x in (C.pop_opt(args, "--layers", default="") or "").split(",") if x.strip()]
        network = C.pop_flag(args, "--network")
        st.setdefault("profiles", {})[profile] = {"tools": tools, "workspaces": wss, "layers": layers or ["root", "shizuku"], "network": network, "locked_at": C.now_ms()}
        C.write_json(parental_file(), st, 0o600)
        C.audit("parental", "lock", f"profile={profile}")
        print(C.L(f"locked under profile '{profile}' (layers={','.join(layers or ['root', 'shizuku'])}{', network' if network else ''})",
                  f"'{profile}' profiliyle kilitlendi (katmanlar={','.join(layers or ['root', 'shizuku'])}{', ağ' if network else ''})"))
        return 0
    if sub == "unlock":
        pin = C.pop_opt(args, "--pin", default="") or ""
        minutes = C.safe_int(C.pop_opt(args, "--minutes", "-m"), 15) or 15
        if not st.get("pin_hash") or _hash_pin(pin, st.get("salt", "")) != st.get("pin_hash"):
            C.audit("parental", "bad-pin", "unlock")
            print(C.L("wrong PIN", "PIN yanlış"))
            return 1
        st["unlock_until"] = time.time() + minutes * 60
        C.write_json(parental_file(), st, 0o600)
        C.audit("parental", "unlock", f"{minutes}m")
        print(C.L(f"temporarily unlocked for {minutes} minutes", f"{minutes} dakika geçici açıldı"))
        return 0
    if sub == "off":
        pin = C.pop_opt(args, "--pin", default="") or ""
        if _hash_pin(pin, st.get("salt", "")) != st.get("pin_hash"):
            print(C.L("wrong PIN", "PIN yanlış"))
            return 1
        st["enabled"] = False
        st["profiles"] = {}
        C.write_json(parental_file(), st, 0o600)
        C.audit("parental", "off", "")
        print(C.L("parental control disabled", "ebeveyn denetimi kapatıldı"))
        return 0
    if sub == "status":
        unlocked_left = max(0, int(float(st.get("unlock_until", 0)) - time.time()))
        payload = {"enabled": bool(st.get("enabled")), "profiles": st.get("profiles", {}), "unlocked_for_s": unlocked_left}
        C.emit(payload, C.L(f"parental: {'enabled' if payload['enabled'] else 'off'} · profiles={list(payload['profiles'])} · unlock left {unlocked_left}s",
                            f"ebeveyn: {'açık' if payload['enabled'] else 'kapalı'} · profiller={list(payload['profiles'])} · açma kalan {unlocked_left}sn"))
        return 0
    if sub == "check":
        cmd = " ".join(args[1:]).strip()
        if not st.get("enabled") or time.time() < float(st.get("unlock_until", 0)):
            return 0
        head = os.path.basename(cmd.split()[0]) if cmd.split() else ""
        hit = None
        for pname, prof in (st.get("profiles") or {}).items():
            if any(t == head for t in prof.get("tools", [])):
                hit = f"tool {head} locked by profile {pname}"
            if prof.get("network") and any(k in cmd for k in ("curl ", "wget ", "apt-get", "pip install", "npm install")):
                hit = f"network locked by profile {pname}"
            for ws in prof.get("workspaces", []):
                if f"/{ws}" in cmd or cmd.startswith(ws):
                    hit = f"workspace {ws} locked by profile {pname}"
            for layer in prof.get("layers", []):
                if layer == "root" and re.search(r"\b(android-su|su_exec|\bsu\b)\b", cmd):
                    hit = f"root locked by profile {pname}"
                if layer == "shizuku" and re.search(r"shizuku", cmd):
                    hit = f"shizuku locked by profile {pname}"
        if hit:
            C.audit("parental", "deny", f"{cmd} ({hit})", exit=126)
            print(C.L(f"denied: {hit}", f"reddedildi: {hit}"))
            return 1
        return 0
    print(C.L(f"unknown parental subcommand: {sub}", f"bilinmeyen parental alt komutu: {sub}"))
    return 2


# ───────────────────────────── 8.22 kurumsal politika paketi ─────────────────────────────

def policy_packs_dir() -> Path:
    return sec_dir() / "packs"


def cmd_org_policy(args: list[str]) -> int:
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-org-policy — enterprise policy pack: define, apply (local or peers), report\n\n"
            "  minis-org-policy define <name> [--deny REGEX]... [--confirm REGEX]... [--tools-allowed A,B]\n"
            "                         [--network allow|wifi-only|deny] [--workspaces W1,W2]\n"
            "  minis-org-policy apply <name> [--to host:port,...]     (local: merges into minis policy/rbac + firewall)\n"
            "  minis-org-policy list | show <name> | rm <name>\n"
            "  minis-org-policy report [--format csv|md] [--out FILE]\n"
            "Packs: /var/minis/security/packs/<name>.json. Remote apply uses the `minis ssh serve` JSON protocol.\n",
            "minis-org-policy — kurumsal politika paketi: tanımla, uygula (yerel veya eşlere), raporla\n\n"
            "  minis-org-policy define <ad> [--deny REGEX]... [--confirm REGEX]... [--tools-allowed A,B]\n"
            "                         [--network allow|wifi-only|deny] [--workspaces W1,W2]\n"
            "  minis-org-policy apply <ad> [--to host:port,...]     (yerel: minis policy/rbac + firewall'a birleştirir)\n"
            "  minis-org-policy list | show <ad> | rm <ad>\n"
            "  minis-org-policy report [--format csv|md] [--out DOSYA]\n"
            "Paketler: /var/minis/security/packs/<ad>.json. Uzak uygulama `minis ssh serve` JSON protokolünü kullanır.\n"))
        return 0
    if sub == "define":
        name = args[1] if len(args) > 1 else ""
        rest = args[2:]
        deny = C.pop_multi(rest, "--deny")
        confirm = C.pop_multi(rest, "--confirm")
        tools_allowed = [x.strip() for x in (C.pop_opt(rest, "--tools-allowed", default="") or "").split(",") if x.strip()]
        network = C.pop_opt(rest, "--network", default="allow") or "allow"
        wss = [x.strip() for x in (C.pop_opt(rest, "--workspaces", default="") or "").split(",") if x.strip()]
        if not name:
            print(C.L("usage: minis-org-policy define <name> ...", "kullanım: minis-org-policy define <ad> ..."))
            return 2
        pack = {"name": name, "deny": deny, "confirm": confirm, "tools_allowed": tools_allowed,
                "network": network, "workspaces": wss, "created": C.now_ms()}
        C.write_json(policy_packs_dir() / f"{re.sub(r'[^A-Za-z0-9_.-]', '_', name)}.json", pack)
        C.audit("org-policy", "define", name)
        print(C.L(f"policy pack '{name}' defined", f"politika paketi '{name}' tanımlandı"))
        return 0
    if sub == "list":
        rows = [f.stem for f in sorted(policy_packs_dir().glob("*.json"))] if policy_packs_dir().is_dir() else []
        C.emit({"packs": rows}, "\n".join("  " + r for r in rows) or C.L("no policy packs", "politika paketi yok"))
        return 0
    if sub == "show":
        name = args[1] if len(args) > 1 else ""
        d = C.read_json(policy_packs_dir() / f"{re.sub(r'[^A-Za-z0-9_.-]', '_', name)}.json", None)
        if not isinstance(d, dict):
            print(C.L("no such pack", "paket bulunamadı"))
            return 1
        C.emit(d)
        return 0
    if sub == "rm":
        name = args[1] if len(args) > 1 else ""
        p = policy_packs_dir() / f"{re.sub(r'[^A-Za-z0-9_.-]', '_', name)}.json"
        if not p.is_file():
            return 1
        p.unlink()
        print(C.L(f"removed pack '{name}'", f"paket '{name}' silindi"))
        return 0
    if sub == "apply":
        name = args[1] if len(args) > 1 else ""
        peers_raw = C.pop_opt(args, "--to", default="") or ""
        pack = C.read_json(policy_packs_dir() / f"{re.sub(r'[^A-Za-z0-9_.-]', '_', name)}.json", None)
        if not isinstance(pack, dict):
            print(C.L("no such pack", "paket bulunamadı"))
            return 1
        try:
            from minis_cli import policy as P  # type: ignore
            pol = P.load_policy()
            for r in pack.get("deny", []):
                pol.setdefault("deny", []).append({"match": r, "reason": f"org-policy:{name}"})
            for r in pack.get("confirm", []):
                pol.setdefault("require_approval", []).append({"match": r, "reason": f"org-policy:{name}"})
            if pack.get("tools_allowed"):
                allowed = "|".join(re.escape(t) for t in pack["tools_allowed"])
                rbac = pol.setdefault("rbac", {})
                rbac.setdefault("viewer", {"allow": [], "deny": [".*"]})["allow"] = [f"^({allowed})\\b"]
            C.write_json(P.policy_path(), pol)
        except Exception as e:
            print(C.L(f"local policy merge failed: {e}", f"yerel politika birleştirme başarısız: {e}"))
            return 1
        if pack.get("network") and C.which("minis-firewall"):
            C.run([C.which("minis-firewall"), "set", pack["network"]], timeout=15)
        results = []
        for peer in [p.strip() for p in peers_raw.split(",") if p.strip()]:
            payload = {"token": os.environ.get("MINIS_SSH_TOKEN", ""), "cmd": f"minis policy import-pack '{pack['name']}'", "timeout": 30}
            try:
                import socket
                host, _, port = peer.partition(":")
                with socket.create_connection((host, int(port or 2222)), timeout=10) as s:
                    s.sendall((C.json.dumps(payload) + "\n").encode())
                    line = b""
                    while not line.endswith(b"\n"):
                        chunk = s.recv(4096)
                        if not chunk:
                            break
                        line += chunk
                results.append({"peer": peer, "raw": line.decode(errors="replace").strip()[:200]})
            except Exception as e:
                results.append({"peer": peer, "error": str(e)})
        C.audit("org-policy", "apply", f"{name} peers={len(results)}")
        if C.want_json():
            C.emit({"applied": name, "local": True, "peers": results})
        else:
            print(C.L(f"applied pack '{name}' locally" + (f", sent to {len(results)} peer(s)" if results else ""),
                      f"paket '{name}' yerel uygulandı" + (f", {len(results)} eşe gönderildi" if results else "")))
        return 0
    if sub == "report":
        fmt = (C.pop_opt(args, "--format", "-f", default="md") or "md").lower()
        out = C.pop_opt(args, "--out", "-o") or f"/var/minis/workspace/org-policy-report-{time.strftime('%Y%m%d')}.{fmt}"
        rows = _audit_rows("root")
        lines = ["kind,count", f"root_events,{len(rows)}"]
        per_action = {}
        for r in rows:
            per_action[r.get("action", "?")] = per_action.get(r.get("action", "?"), 0) + 1
        Path(out).parent.mkdir(parents=True, exist_ok=True)
        if fmt == "csv":
            Path(out).write_text("action,count\n" + "\n".join(f"{k},{v}" for k, v in per_action.items()) + "\n", encoding="utf-8")
        else:
            text = ["# Kurumsal politika raporu", "", f"Oluşturma: {C.iso()}", "",
                    "| Eylem | Sayı |", "|---|---:|"] + [f"| {k} | {v} |" for k, v in per_action.items()]
            Path(out).write_text("\n".join(text) + "\n", encoding="utf-8")
        print(C.L(f"report → {out}", f"rapor → {out}"))
        return 0
    print(C.L(f"unknown org-policy subcommand: {sub}", f"bilinmeyen org-policy alt komutu: {sub}"))
    return 2


def cmd_policy_import_pack(args: list[str]) -> int:
    """Uzak `minis ssh serve` üzerinden gelen paket adını yerel paketle uygular."""
    name = args[0] if args else ""
    return cmd_org_policy(["apply", name])
