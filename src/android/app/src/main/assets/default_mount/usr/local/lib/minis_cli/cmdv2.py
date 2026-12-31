"""minis CLI — v2 komutları: capabilities, doctor, plugins, restore, bench.

[cli-01-sozlesme] Sözleşme: cli-araci-atolye/02-sozlesme/01-komut-katalogu-v2.md §3.
Her komut SPEC'e `register()` ile eklenir (tek kayıt: commands.SPEC).
"""
from __future__ import annotations

import os
import shutil
import time
from pathlib import Path

from . import core as C
from . import envelope as E

FEATURES = [
    "envelope", "json-legacy", "exit-codes", "error-codes",
    "help-json", "cwd-guard", "rbac-json",
]


# ── capabilities ────────────────────────────────────────────────────────────

def cmd_capabilities(args: list[str]) -> int:
    from .commands import GROUPS, SPEC
    names = sorted(k for k in SPEC)
    by_group: dict[str, list[str]] = {}
    for k in names:
        g = (SPEC[k].get("group") or "core")
        by_group.setdefault(g, []).append(k)
    payload = {
        "commands": names,
        "groups": {g: sorted(v) for g, v in sorted(by_group.items())},
        "version": C.CLI_VERSION,
        "features": list(FEATURES),
        "exitCodes": dict(E.EXIT),
    }
    if C.want_json():
        C.emit(payload)
        return 0
    print(C.c("minis capabilities", "bold") + f"  v{C.CLI_VERSION}")
    print("  " + C.L("commands", "komutlar") + f" : {len(names)}  ·  {C.L('groups', 'gruplar')} : {len(by_group)}")
    print("  features : " + " ".join(FEATURES))
    return 0


# ── doctor ──────────────────────────────────────────────────────────────────

def _doctor_checks() -> list[dict]:
    from . import audit as A
    from . import policy as P
    checks: list[dict] = []

    def add(name: str, ok: bool, detail: str = "") -> None:
        checks.append({"name": name, "ok": bool(ok), "detail": detail})

    add("python3", bool(C.which("python3")), str(C.which("python3") or "missing"))
    add("apt", bool(C.which("apt-get")), str(C.which("apt-get") or "missing"))
    try:
        home = C.home()
        home.mkdir(parents=True, exist_ok=True)
        ok = os.access(home, os.W_OK)
        add("home_writable", ok, str(home))
    except Exception as e:  # noqa: BLE001
        add("home_writable", False, str(e))
    bridges = {b: bool(C.bridge(b)) for b in
               ("minis-sessions-cli", "minis-model-use", "minis-scheduled", "android-device")}
    add("bridges", sum(bridges.values()) > 0, ", ".join(f"{k}={'ok' if v else 'x'}" for k, v in bridges.items()))
    try:
        ok, n, err = A.verify()
        add("audit_chain", ok, f"{n} entries" + (f" · {err}" if err else ""))
    except Exception as e:  # noqa: BLE001
        add("audit_chain", False, str(e))
    try:
        pol = P.load_policy() or {}
        rules = sum(len(pol.get(k) or []) for k in ("deny", "require_approval"))
        add("policy_rules", rules > 0, f"{rules} rules · v{pol.get('version', 1)}")
    except Exception as e:  # noqa: BLE001
        add("policy_rules", False, str(e))
    try:
        free_mb = int(shutil.disk_usage(str(C.home())).free // (1024 * 1024))
        add("disk_free", free_mb >= 50, f"{free_mb} MB")
    except Exception as e:  # noqa: BLE001
        add("disk_free", False, str(e))
    try:
        from . import vault as V
        add("vault", True, "v2 " + ("present" if getattr(V, "vault_path", None) and Path(V.vault_path()).is_file() else "empty"))
    except Exception as e:  # noqa: BLE001
        add("vault", False, str(e))
    return checks


def cmd_doctor(args: list[str]) -> int:
    checks = _doctor_checks()
    failed = [c for c in checks if not c["ok"]]
    payload = {
        "ok": not failed,
        "checks": checks,
        "summary": {"ok": len(checks) - len(failed), "fail": len(failed)},
    }
    if C.want_json():
        C.emit(payload)
        return E.EXIT["OK"] if not failed else E.EXIT["FAIL"]
    print(C.c("minis doctor", "bold"))
    for c in checks:
        mark = C.c("✓", "green") if c["ok"] else C.c("✗", "red")
        print(f"  {mark} {c['name']:<14} {c['detail']}")
    print(f"  {payload['summary']['ok']}/{len(checks)} " + C.L("checks ok", "kontrol tamam"))
    return E.EXIT["OK"] if not failed else E.EXIT["FAIL"]


# ── plugins ─────────────────────────────────────────────────────────────────

def _plugin_dir_entries() -> list[dict]:
    pfx = C.plugin_path_prefix() + os.pathsep + os.environ.get("PATH", "")
    seen: dict[str, dict] = {}
    for d in pfx.split(os.pathsep):
        if not d or not os.path.isdir(d):
            continue
        try:
            for n in sorted(os.listdir(d)):
                if not n.startswith("minis-") or n in seen:
                    continue
                p = os.path.join(d, n)
                if os.path.isfile(p) and os.access(p, os.X_OK):
                    seen[n] = {"name": n, "path": p}
        except Exception:
            continue
    return [seen[k] for k in sorted(seen)]


def cmd_plugins(args: list[str]) -> int:
    rows = _plugin_dir_entries()
    for r in rows:
        try:
            r["bytes"] = os.path.getsize(r["path"])
            r["mtime"] = int(os.path.getmtime(r["path"]))
        except Exception:
            pass
    payload = {"plugins": rows, "count": len(rows)}
    if C.want_json():
        C.emit(payload)
        return 0
    print(C.c("minis plugins", "bold") + f"  ({len(rows)})")
    for r in rows:
        print(f"  {r['name']:<28} {r['path']}")
    if not rows:
        print("  " + C.L("no minis-* plugin found on PATH", "PATH üzerinde minis-* eklentisi yok"))
    return 0


# ── restore (basit anlık görüntü deposu) ────────────────────────────────────

def _snap_dir() -> Path:
    return C.subdir("snapshots")


def cmd_restore(args: list[str]) -> int:
    """`minis restore save <ad> <yol...>` · `minis restore list` · `minis restore <ad> [--dry-run]`.

    sync/apply için anlık görüntü üreticisi henüz yok; restore kendi
    kaydettiği dosya anlık görüntüsünü geri yükler (hedef yoksa oluşturur).
    """
    import json

    d = _snap_dir()
    d.mkdir(parents=True, exist_ok=True)
    sub = args[0] if args else ""
    if sub in ("save", "kaydet"):
        if len(args) < 3:
            return E.fail("INVALID_ARGS", "usage: minis restore save <name> <path...>")
        name, paths = args[1], args[2:]
        items = []
        for p in paths:
            src = Path(C.VAR_RE.sub(lambda m: os.environ.get(m.group(1), m.group(2) or ""), p)).expanduser()
            if not src.is_file():
                return E.fail("NOT_FOUND", f"file not found: {p}")
            items.append({"path": str(src), "content": src.read_text(errors="replace")})
        blob = {"name": name, "at": int(time.time()), "files": items}
        (d / f"{name}.json").write_text(json.dumps(blob, ensure_ascii=False))
        os.chmod(d / f"{name}.json", 0o600)
        payload = {"restored": 0, "saved": len(items), "name": name}
        if C.want_json():
            C.emit(payload)
        else:
            print(C.L(f"saved snapshot {name} ({len(items)} file(s))", f"anlık görüntü kaydedildi: {name} ({len(items)} dosya)"))
        return 0
    if sub in ("list", "ls", ""):
        rows = sorted(x.name[:-5] for x in d.glob("*.json"))
        payload = {"snapshots": rows}
        if C.want_json():
            C.emit(payload)
        else:
            print(C.c("minis restore — snapshots", "bold"))
            for r in rows:
                print("  " + r)
            if not rows:
                print("  " + C.L("(none)", "(boş)"))
        return 0
    name = sub
    f = d / f"{name}.json"
    if not f.is_file():
        return E.fail("NOT_FOUND", f"snapshot not found: {name}")
    blob = json.loads(f.read_text())
    dry = "--dry-run" in args or "-n" in args
    restored = 0
    for it in blob.get("files", []):
        if dry:
            restored += 1
            continue
        p = Path(it["path"])
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(it.get("content", ""))
        restored += 1
    payload = {"restored": restored, "from": name, "target": "files", "dryRun": dry}
    if C.want_json():
        C.emit(payload)
    else:
        print(C.L(f"restored {restored} file(s) from {name}", f"{name} anlık görüntüsünden {restored} dosya geri yüklendi") + (" (dry-run)" if dry else ""))
    return 0


# ── bench ───────────────────────────────────────────────────────────────────

def _percentile(sorted_vals: list[float], p: float) -> float:
    if not sorted_vals:
        return 0.0
    k = (len(sorted_vals) - 1) * p
    lo, hi = int(k), min(int(k) + 1, len(sorted_vals) - 1)
    return round(sorted_vals[lo] + (sorted_vals[hi] - sorted_vals[lo]) * (k - lo), 1)


def cmd_bench(args: list[str]) -> int:
    from . import metrics as M
    runs_n = C.pop_opt(args, "--runs", default="200")
    filt = C.pop_opt(args, "--command")
    try:
        limit = max(1, min(5000, int(runs_n or 200)))
    except ValueError:
        return E.fail("INVALID_ARGS", "--runs must be an integer")
    runs = M.load_runs(limit=5000) or []
    if filt:
        runs = [r for r in runs if filt in str(r.get("command", "")) or filt == str(r.get("kind", ""))]
    runs = runs[-limit:]
    vals = sorted(float(r.get("ms", 0) or 0) for r in runs)
    p50, p95 = _percentile(vals, 0.50), _percentile(vals, 0.95)
    payload = {
        "runs": len(vals),
        "p50_ms": p50,
        "p95_ms": p95,
        "count": len(vals),
        "max_ms": round(vals[-1], 1) if vals else 0.0,
        "filter": filt,
    }
    if C.want_json():
        C.emit(payload)
        return 0
    print(C.c("minis bench", "bold") + f"  n={payload['count']}")
    print(f"  p50 {p50} ms  ·  p95 {p95} ms  ·  max {payload['max_ms']} ms")
    return 0


# ── kayıt ───────────────────────────────────────────────────────────────────

def register(spec: dict) -> None:
    spec.setdefault("capabilities", {
        "fn": cmd_capabilities, "group": "core",
        "en": "machine-readable capability list: commands, groups, version, features",
        "tr": "makine okunur yetenek listesi: komutlar, gruplar, sürüm, özellikler",
        "examples": ["minis capabilities --json"],
        "mistakes": ["Use this instead of scraping `minis help` output"],
    })
    spec.setdefault("doctor", {
        "fn": cmd_doctor, "group": "core",
        "en": "environment diagnosis: python3, bridges, disk, audit chain, policy, vault",
        "tr": "ortam tanısı: python3, köprüler, disk, denetim zinciri, politika, vault",
        "examples": ["minis doctor", "minis doctor --json"],
        "mistakes": ["Exit code 1 means at least one check failed — read the checks array"],
    })
    spec.setdefault("plugins", {
        "fn": cmd_plugins, "group": "ecosystem",
        "en": "list minis-* plugins found on PATH",
        "tr": "PATH üzerindeki minis-* eklentilerini listeler",
        "examples": ["minis plugins", "minis plugins --json"],
        "mistakes": ["A plugin is only visible when it is executable on PATH"],
    })
    spec.setdefault("restore", {
        "fn": cmd_restore, "group": "fork", "mutating": True,
        "en": "save/list/restore file snapshots (minis restore save <name> <paths...>)",
        "tr": "dosya anlık görüntüsü kaydet/listele/geri yükle (minis restore save <ad> <yollar...>)",
        "examples": ["minis restore list", "minis restore <name> --dry-run", "minis restore --json"],
        "mistakes": ["There is no sync/apply snapshot producer yet — only snapshots saved by `restore save`"],
    })
    spec.setdefault("bench", {
        "fn": cmd_bench, "group": "observability",
        "en": "command duration percentiles (p50/p95) from the metrics log",
        "tr": "komut süre yüzdelikleri (p50/p95) — metrik günlüğünden",
        "examples": ["minis bench", "minis bench --command exec --json"],
        "mistakes": ["Empty result until some commands have run (metrics log is empty)"],
    })
