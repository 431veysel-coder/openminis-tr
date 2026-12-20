"""Bölüm 3 — sandbox ortamı: snapshot/fork, paket kilidi, fs-policy, enclave, apt-cache, health, ws export/sync."""
from __future__ import annotations

import base64
import hashlib
import json
import os
import re
import shutil
import signal
import sys
import time
import threading
import urllib.parse
import urllib.request
from pathlib import Path

from . import core as C


# ───────────────────────────── 3.1 snapshot / fork ─────────────────────────────

def snap_root() -> Path:
    return C.sub("snapshots")


def snap_dir(name: str) -> Path:
    safe = re.sub(r"[^A-Za-z0-9_.-]", "_", name)
    return snap_root() / safe


def _dpkg_selections() -> list[dict]:
    rc, out, _ = C.run(["dpkg-query", "-W", "-f=${Package}\t${Version}\t${Status}\n"], timeout=30)
    rows = []
    if rc == 0:
        for line in out.splitlines():
            f = line.split("\t")
            if len(f) >= 3 and "install ok installed" in f[2]:
                rows.append({"name": f[0], "version": f[1]})
    return rows


def _workspace_for(ws: str | None) -> Path:
    if ws and ws not in ("workspace", "default", "_default"):
        p = Path(ws).expanduser()
        if p.is_dir():
            return p
        q = C.root() / "workspaces" / ws
        if q.is_dir():
            return q
        raise SystemExit(C.L(f"workspace not found: {ws}", f"workspace bulunamadı: {ws}"))
    return C.root() / "workspace"


def _manifest_for(ws_dir: Path, include_pkgs: bool = True, include_env: bool = True, extra: dict | None = None) -> dict:
    files = []
    for p in C.list_tree(ws_dir):
        with_suppress = False
        try:
            rel = str(p.relative_to(ws_dir))
            files.append({"path": rel, "size": p.stat().st_size, "sha256": C.sha256_file(p)})
        except Exception:
            if with_suppress:
                continue
    env = {}
    if include_env:
        for k in sorted(os.environ):
            if re.search(r"(KEY|TOKEN|SECRET|PASS|AUTH|CREDENTIAL)", k, re.I):
                continue
            env[k] = os.environ[k]
    m = {
        "version": 1, "created": C.now_ms(), "workspace": str(ws_dir),
        "archive": f"workspace.tar.{C.archive_format()}",
        "file_count": len(files), "total_bytes": sum(f["size"] for f in files),
        "files": files, "env": env, "path": os.environ.get("PATH", ""),
        "mounts": _mounts(), "format": C.archive_format(),
    }
    if include_pkgs:
        m["packages"] = _dpkg_selections()
    if extra:
        m.update(extra)
    return m


def _mounts() -> list[str]:
    out = []
    try:
        for line in Path("/proc/self/mountinfo").read_text(errors="replace").splitlines():
            parts = line.split(" - ")
            if len(parts) == 2:
                f = parts[0].split()
                if len(f) >= 5:
                    out.append(f"{f[4]} ({parts[1].split()[0]})")
    except Exception:
        pass
    return out[:200]


def snapshot_create(name: str, ws: str | None = None, note: str = "", quiet: bool = False) -> dict:
    t0 = time.time()
    ws_dir = _workspace_for(ws)
    d = snap_dir(name)
    if (d / "manifest.json").exists():
        raise SystemExit(C.L(f"snapshot already exists: {name} (use another name or delete it)", f"snapshot zaten var: {name}"))
    d.mkdir(parents=True, exist_ok=True)
    manifest = _manifest_for(ws_dir, extra={"name": name, "note": note})
    archive = d / manifest["archive"]
    C.write_tar_archive(ws_dir, archive)
    manifest["archive_bytes"] = archive.stat().st_size
    manifest["created"] = C.now_ms()
    C.write_json(d / "manifest.json", manifest, 0o600)
    dur = time.time() - t0
    C.audit("snapshot", "create", f"{name} ws={ws_dir} files={manifest['file_count']} bytes={manifest['archive_bytes']} in {dur:.1f}s")
    if not quiet:
        C.emit({"snapshot": name, "files": manifest["file_count"], "bytes": manifest["archive_bytes"],
                "seconds": round(dur, 2), "workspace": str(ws_dir)},
               C.L(f"snapshot '{name}' created: {manifest['file_count']} file(s), {C.human_bytes(manifest['archive_bytes'])}, {dur:.1f}s → {d}",
                   f"snapshot '{name}' oluşturuldu: {manifest['file_count']} dosya, {C.human_bytes(manifest['archive_bytes'])}, {dur:.1f}s → {d}"))
    return manifest


def snapshot_restore(name: str, ws: str | None = None, force: bool = False) -> dict:
    t0 = time.time()
    d = snap_dir(name)
    manifest = C.read_json(d / "manifest.json", None)
    if not isinstance(manifest, dict):
        raise SystemExit(C.L(f"no such snapshot: {name}", f"snapshot bulunamadı: {name}"))
    ws_dir = _workspace_for(ws) if ws else Path(manifest.get("workspace") or (C.root() / "workspace"))
    # pre-restore snapshot (otomatik geri dönüş noktası)
    pre = f"pre-restore-{time.strftime('%Y%m%d-%H%M%S')}"
    try:
        snapshot_create(pre, str(ws_dir), note=f"auto before restoring {name}", quiet=True)
    except SystemExit:
        pass
    archive = d / manifest["archive"]
    if not archive.is_file():
        raise SystemExit(C.L(f"archive missing: {archive}", f"arşiv eksik: {archive}"))
    tmp = ws_dir.parent / f".{ws_dir.name}.restore-{os.getpid()}"
    if tmp.exists():
        shutil.rmtree(tmp)
    C.extract_tar_archive(archive, tmp)
    old = ws_dir.parent / f".{ws_dir.name}.old-{os.getpid()}"
    if ws_dir.exists():
        ws_dir.rename(old)
    tmp.rename(ws_dir)
    shutil.rmtree(old, ignore_errors=True)
    dur = time.time() - t0
    C.audit("snapshot", "restore", f"{name} → {ws_dir} pre={pre} in {dur:.1f}s")
    C.emit({"restored": name, "workspace": str(ws_dir), "pre_restore": pre, "seconds": round(dur, 2)},
           C.L(f"restored '{name}' → {ws_dir} ({dur:.1f}s) · rollback point: '{pre}'",
               f"'{name}' geri yüklendi → {ws_dir} ({dur:.1f}s) · geri dönüş noktası: '{pre}'"))
    return {"restored": name, "pre": pre}


def snapshot_list() -> list[dict]:
    rows = []
    for d in sorted(snap_root().iterdir()) if snap_root().is_dir() else []:
        m = C.read_json(d / "manifest.json", None)
        if isinstance(m, dict):
            rows.append({"name": m.get("name", d.name), "created": m.get("created"), "files": m.get("file_count"),
                         "bytes": m.get("archive_bytes"), "workspace": m.get("workspace"), "note": m.get("note", "")})
    return rows


def snapshot_diff(a: str, b: str) -> dict:
    ma = C.read_json(snap_dir(a) / "manifest.json", None)
    mb = C.read_json(snap_dir(b) / "manifest.json", None)
    if not isinstance(ma, dict) or not isinstance(mb, dict):
        raise SystemExit(C.L("both snapshots must exist", "iki snapshot da var olmalı"))
    fa = {f["path"]: f for f in ma.get("files", [])}
    fb = {f["path"]: f for f in mb.get("files", [])}
    added = sorted(set(fb) - set(fa))
    removed = sorted(set(fa) - set(fb))
    changed = sorted(k for k in set(fa) & set(fb) if fa[k].get("sha256") != fb[k].get("sha256"))
    pa = {p["name"]: p["version"] for p in ma.get("packages", [])}
    pb = {p["name"]: p["version"] for p in mb.get("packages", [])}
    pkg_added = sorted(set(pb) - set(pa))
    pkg_removed = sorted(set(pa) - set(pb))
    pkg_changed = sorted(k for k in set(pa) & set(pb) if pa[k] != pb[k])
    env_a, env_b = ma.get("env", {}), mb.get("env", {})
    env_changed = sorted(k for k in set(env_a) | set(env_b) if env_a.get(k) != env_b.get(k))
    return {"a": a, "b": b, "files": {"added": added, "removed": removed, "changed": changed},
            "packages": {"added": pkg_added, "removed": pkg_removed, "changed": pkg_changed},
            "env_changed": env_changed}


def cmd_snapshot(args: list[str]) -> int:
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-snapshot — freeze/restore/fork a workspace\n\n"
            "  minis-snapshot create <name> [--workspace DIR] [--note TXT]\n"
            "  minis-snapshot restore <name> [--workspace DIR]\n"
            "  minis-snapshot list | diff <a> <b> | delete <name> | fork <name> <new-name> [--into DIR]\n"
            "Stores: /var/minis/snapshots/<name>/{manifest.json, workspace.tar.{zst|xz}}.\n"
            "Manifest: file hashes + dpkg selections + env (secrets filtered) + PATH + mounts.\n"
            "restore takes an automatic pre-restore snapshot; every action is logged to /var/minis/audit/snapshot-*.log.\n",
            "minis-snapshot — workspace'i dondur/geri yükle/çatalla\n\n"
            "  minis-snapshot create <ad> [--workspace DİZİN] [--note METİN]\n"
            "  minis-snapshot restore <ad> [--workspace DİZİN]\n"
            "  minis-snapshot list | diff <a> <b> | delete <ad> | fork <ad> <yeni-ad> [--into DİZİN]\n"
            "Depolama: /var/minis/snapshots/<ad>/{manifest.json, workspace.tar.{zst|xz}}.\n"
            "Manifest: dosya hash'leri + dpkg seçimleri + ortam (sırlar filtrelenir) + PATH + mount'lar.\n"
            "restore otomatik pre-restore snapshot'ı alır; her işlem /var/minis/audit/snapshot-*.log'a yazılır.\n"))
        return 0
    if sub == "create":
        ws = C.pop_opt(args, "--workspace", "-w")
        note = C.pop_opt(args, "--note", "-m", default="") or ""
        name = args[1] if len(args) > 1 else ""
        if not name:
            print(C.L("usage: minis-snapshot create <name>", "kullanım: minis-snapshot create <ad>"))
            return 2
        snapshot_create(name, ws, note)
        return 0
    if sub == "restore":
        ws = C.pop_opt(args, "--workspace", "-w")
        name = args[1] if len(args) > 1 else ""
        if not name:
            print(C.L("usage: minis-snapshot restore <name>", "kullanım: minis-snapshot restore <ad>"))
            return 2
        snapshot_restore(name, ws)
        return 0
    if sub == "list":
        rows = snapshot_list()
        C.emit({"snapshots": rows},
               "\n".join(f"  {r['name']:<26} {C.iso(r['created'])[:16]}  {r['files']:>6} files  {C.human_bytes(r['bytes'] or 0):>9}  {r.get('note', '')}" for r in rows) or C.L("no snapshots", "snapshot yok"))
        return 0
    if sub == "diff":
        if len(args) < 3:
            print(C.L("usage: minis-snapshot diff <a> <b>", "kullanım: minis-snapshot diff <a> <b>"))
            return 2
        d = snapshot_diff(args[1], args[2])
        if C.want_json():
            C.emit(d)
        else:
            f = d["files"]
            print(f"files: +{len(f['added'])} -{len(f['removed'])} ~{len(f['changed'])}")
            for x in f["added"][:20]:
                print("  + " + x)
            for x in f["removed"][:20]:
                print("  - " + x)
            for x in f["changed"][:20]:
                print("  ~ " + x)
            p = d["packages"]
            print(f"packages: +{len(p['added'])} -{len(p['removed'])} ~{len(p['changed'])}")
            for x in p["changed"][:20]:
                print("  ~ " + x)
            if d["env_changed"]:
                print("env: " + ", ".join(d["env_changed"][:20]))
        return 0
    if sub == "delete":
        name = args[1] if len(args) > 1 else ""
        d = snap_dir(name)
        if not (d / "manifest.json").exists():
            print(C.L(f"no such snapshot: {name}", f"snapshot bulunamadı: {name}"))
            return 1
        shutil.rmtree(d)
        C.audit("snapshot", "delete", name)
        print(C.L(f"deleted snapshot '{name}'", f"'{name}' snapshot'ı silindi"))
        return 0
    if sub == "fork":
        name = args[1] if len(args) > 1 else ""
        new = args[2] if len(args) > 2 else ""
        into = C.pop_opt(args, "--into", default=str(C.root() / "workspaces")) or str(C.root() / "workspaces")
        d = snap_dir(name)
        m = C.read_json(d / "manifest.json", None)
        if not isinstance(m, dict) or not new:
            print(C.L("usage: minis-snapshot fork <snapshot> <new-name>", "kullanım: minis-snapshot fork <snapshot> <yeni-ad>"))
            return 2
        target = Path(into) / re.sub(r"[^A-Za-z0-9_.-]", "_", new)
        if target.exists():
            print(C.L(f"target exists: {target}", f"hedef zaten var: {target}"))
            return 1
        C.extract_tar_archive(d / m["archive"], target)
        C.audit("snapshot", "fork", f"{name} → {target}")
        C.emit({"fork": new, "path": str(target)},
               C.L(f"forked '{name}' → {target} (independent copy)", f"'{name}' çatallandı → {target} (bağımsız kopya)"))
        return 0
    print(C.L(f"unknown snapshot subcommand: {sub}", f"bilinmeyen snapshot alt komutu: {sub}"))
    return 2


# ───────────────────────────── 3.2 paket kilitleme ─────────────────────────────

def lock_file(ws: str | None = None) -> Path:
    base = C.root() / "workspaces" / (ws or "_default")
    base.mkdir(parents=True, exist_ok=True)
    return base / ".minis-lock.json"


def _load_lock(ws: str | None) -> dict:
    return C.read_json(lock_file(ws), {"packages": {}, "profile": "", "updated": 0}) or {"packages": {}}


def _save_lock(ws: str | None, data: dict) -> None:
    data["updated"] = C.now_ms()
    C.write_json(lock_file(ws), data, 0o644)


def _pkg_version(pkg: str) -> str | None:
    rc, out, _ = C.run(["dpkg-query", "-W", "-f=${Version}", pkg], timeout=10)
    return out.strip() if rc == 0 and out.strip() else None


def _apt_mark(flag: str, pkgs: list[str]) -> None:
    if C.which("apt-mark") and pkgs:
        C.run(["apt-mark", flag] + pkgs, timeout=30)


def cmd_lock(args: list[str]) -> int:
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-lock — per-workspace apt package lock profiles (apt-mark hold backed)\n\n"
            "  minis-lock hold <pkg>... | release <pkg>... | list | diff\n"
            "  minis-lock profile save <name> | profile apply <name> | profile list\n"
            "  minis-lock check            (simulate the next upgrade: which packages would move?)\n"
            "  minis-lock guard-upgrade    (run apt-get upgrade only for unlocked packages)\n"
            "Profile: /var/minis/workspaces/<ws>/.minis-lock.json  (--workspace <ws> selects the file; default _default).\n",
            "minis-lock — workspace başına apt paket kilit profili (apt-mark hold tabanlı)\n\n"
            "  minis-lock hold <paket>... | release <paket>... | list | diff\n"
            "  minis-lock profile save <ad> | profile apply <ad> | profile list\n"
            "  minis-lock check            (sonraki yükseltmeyi simüle et: hangi paketler oynar?)\n"
            "  minis-lock guard-upgrade    (yalnız kilitli olmayan paketler için apt-get upgrade)\n"
            "Profil: /var/minis/workspaces/<ws>/.minis-lock.json  (--workspace <ws> seçer; varsayılan _default).\n"))
        return 0
    ws = C.pop_opt(args, "--workspace", "-w")
    data = _load_lock(ws)
    pkgs = data.setdefault("packages", {})
    if sub == "hold":
        names = [a for a in args[1:] if not a.startswith("-")]
        if not names:
            print(C.L("usage: minis-lock hold <package...>", "kullanım: minis-lock hold <paket...>"))
            return 2
        for n in names:
            pkgs[n] = {"version": _pkg_version(n), "held": True, "at": C.now_ms()}
        _apt_mark("hold", names)
        _save_lock(ws, data)
        C.audit("lock", "hold", " ".join(names))
        print(C.L(f"held: {', '.join(names)}", f"kilitlendi: {', '.join(names)}"))
        return 0
    if sub == "release":
        names = [a for a in args[1:] if not a.startswith("-")]
        for n in names:
            pkgs.pop(n, None)
        _apt_mark("unhold", names)
        _save_lock(ws, data)
        C.audit("lock", "release", " ".join(names))
        print(C.L(f"released: {', '.join(names) or '(none)'}", f"serbest bırakıldı: {', '.join(names) or '(yok)'}"))
        return 0
    if sub == "list":
        rows = [{"name": k, **v} for k, v in sorted(pkgs.items())]
        C.emit({"packages": rows, "profile": data.get("profile", "")},
               "\n".join(f"  {r['name']:<28} {str(r.get('version')):<22} {'held' if r.get('held') else '-'}" for r in rows) or C.L("no locked packages", "kilitli paket yok"))
        return 0
    if sub == "profile":
        act = args[1] if len(args) > 1 else "list"
        pdir = C.sub("locks")
        if act == "save":
            name = args[2] if len(args) > 2 else (data.get("profile") or "")
            if not name:
                print(C.L("usage: minis-lock profile save <name>", "kullanım: minis-lock profile save <ad>"))
                return 2
            C.write_json(pdir / f"{name}.json", {"name": name, "packages": pkgs, "saved": C.now_ms()})
            data["profile"] = name
            _save_lock(ws, data)
            print(C.L(f"profile '{name}' saved ({len(pkgs)} packages)", f"'{name}' profili kaydedildi ({len(pkgs)} paket)"))
            return 0
        if act == "apply":
            name = args[2] if len(args) > 2 else ""
            prof = C.read_json(pdir / f"{name}.json", None)
            if not isinstance(prof, dict):
                print(C.L(f"no such profile: {name}", f"profil bulunamadı: {name}"))
                return 1
            data["packages"] = prof.get("packages", {})
            data["profile"] = name
            _save_lock(ws, data)
            _apt_mark("hold", list(data["packages"].keys()))
            C.audit("lock", "profile-apply", name)
            print(C.L(f"applied profile '{name}' ({len(data['packages'])} packages held)", f"'{name}' profili uygulandı ({len(data['packages'])} paket kilitli)"))
            return 0
        if act == "list":
            rows = []
            for f in sorted(pdir.glob("*.json")) if pdir.is_dir() else []:
                d = C.read_json(f, {}) or {}
                rows.append({"name": d.get("name", f.stem), "packages": len(d.get("packages", {}))})
            C.emit({"profiles": rows}, "\n".join(f"  {r['name']:<20} {r['packages']} packages" for r in rows) or C.L("no lock profiles", "kilit profili yok"))
            return 0
        print(C.L("usage: minis-lock profile save|apply|list", "kullanım: minis-lock profile save|apply|list"))
        return 2
    if sub == "diff":
        rows = []
        for n, rec in sorted(pkgs.items()):
            cur = _pkg_version(n)
            if cur != rec.get("version"):
                rows.append({"package": n, "locked": rec.get("version"), "installed": cur})
        C.emit({"diff": rows},
               "\n".join(f"  {r['package']:<28} locked={r['locked']} installed={r['installed']}" for r in rows) or C.L("no drift between lock and installed versions", "kilit ile kurulu sürümler arasında fark yok"))
        return 0
    if sub == "check":
        rc, out, err = C.run(["apt-get", "-s", "upgrade"], timeout=120)
        movable = []
        for line in out.splitlines():
            m = re.match(r"^Inst (\S+) \[([^\]]+)\] \((\S+) ", line)
            if m:
                movable.append({"package": m.group(1), "from": m.group(2), "to": m.group(3)})
        held = set(pkgs)
        blocked = [m for m in movable if m["package"] in held]
        allowed = [m for m in movable if m["package"] not in held]
        C.emit({"would_upgrade": allowed, "held_blocked": blocked},
               C.L(f"upgrade simulation: {len(allowed)} package(s) can move, {len(blocked)} held",
                   f"yükseltme simülasyonu: {len(allowed)} paket ilerleyebilir, {len(blocked)} kilitli"))
        for m in blocked[:20]:
            print(f"  held  {m['package']} {m['from']} → {m['to']}")
        return 0
    if sub == "guard-upgrade":
        rc, out, err = C.run(["apt-get", "-s", "upgrade"], timeout=120)
        movable = []
        for line in out.splitlines():
            m = re.match(r"^Inst (\S+) \[", line)
            if m:
                movable.append(m.group(1))
        held = set(pkgs)
        allowed = [p for p in movable if p not in held]
        skipped = [p for p in movable if p in held]
        if not allowed:
            print(C.L(f"nothing to upgrade (held: {len(skipped)})", f"yükseltilecek paket yok (kilitli: {len(skipped)})"))
            return 0
        rc, out, err = C.run(["apt-get", "install", "-y", "--only-upgrade"] + allowed, timeout=1800)
        C.audit("lock", "guard-upgrade", f"allowed={len(allowed)} skipped={len(skipped)} exit={rc}")
        print(C.L(f"upgraded {len(allowed)} package(s), skipped {len(skipped)} held (exit {rc})",
                  f"{len(allowed)} paket yükseltildi, {len(skipped)} kilitli atlandı (çıkış {rc})"))
        return rc
    print(C.L(f"unknown lock subcommand: {sub}", f"bilinmeyen lock alt komutu: {sub}"))
    return 2


# ───────────────────────────── 3.4 fs-policy ─────────────────────────────

def fs_policy_file() -> Path:
    return C.sub("security") / "fs-policy.json"


def fs_policy_load() -> dict:
    d = C.read_json(fs_policy_file(), None)
    if not isinstance(d, dict):
        d = {"allow": [str(C.root())], "deny": ["/system", "/vendor", "/data/app", "/data/dalvik-cache"]}
    d.setdefault("allow", [])
    d.setdefault("deny", [])
    return d


def fs_policy_check(path: str) -> tuple[bool, str]:
    raw = os.path.abspath(os.path.expanduser(path))
    pol = fs_policy_load()
    for d in pol["deny"]:
        if raw == d or raw.startswith(d.rstrip("/") + "/"):
            return False, f"deny:{d}"
    for a in pol["allow"]:
        if raw == a or raw.startswith(a.rstrip("/") + "/"):
            return True, f"allow:{a}"
    return False, C.L("outside allowed roots", "izinli köklerin dışında")


def cmd_fs_policy(args: list[str]) -> int:
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-fs-policy — allow/deny roots for file tools outside /var/minis\n\n"
            "  minis-fs-policy allow <dir> | deny <dir> | remove <dir> | list | check <path>\n"
            "  minis-fs-policy exec -- <command...>   (env MINIS_FS_STRICT=1 + fs-policy check wrapper)\n"
            "Policy file: /var/minis/security/fs-policy.json. Tools/scripts should call `minis-fs-policy check <path>`.\n",
            "minis-fs-policy — /var/minis dışındaki dosya erişimi için izin/ret kökleri\n\n"
            "  minis-fs-policy allow <dizin> | deny <dizin> | remove <dizin> | list | check <yol>\n"
            "  minis-fs-policy exec -- <komut...>   (MINIS_FS_STRICT=1 + fs-policy denetimli sarmalayıcı)\n"
            "Politika dosyası: /var/minis/security/fs-policy.json. Araçlar/betikler `minis-fs-policy check <yol>` çağırmalı.\n"))
        return 0
    pol = fs_policy_load()
    if sub == "list":
        C.emit(pol, "allow:\n  " + "\n  ".join(pol["allow"]) + "\ndeny:\n  " + "\n  ".join(pol["deny"]))
        return 0
    if sub in ("allow", "deny"):
        d = os.path.abspath(os.path.expanduser(args[1])) if len(args) > 1 else ""
        if not d:
            return 2
        other = "deny" if sub == "allow" else "allow"
        if d in pol[other]:
            pol[other].remove(d)
        if d not in pol[sub]:
            pol[sub].append(d)
        C.write_json(fs_policy_file(), pol)
        C.audit("fs-policy", sub, d)
        print(f"{sub} {d}")
        return 0
    if sub in ("remove", "rm"):
        d = os.path.abspath(os.path.expanduser(args[1])) if len(args) > 1 else ""
        for k in ("allow", "deny"):
            if d in pol[k]:
                pol[k].remove(d)
        C.write_json(fs_policy_file(), pol)
        print(f"removed {d}")
        return 0
    if sub == "check":
        p = " ".join(args[1:])
        ok, why = fs_policy_check(p)
        C.emit({"path": p, "allowed": ok, "reason": why}, f"{'ALLOW' if ok else 'DENY'} {p}  ({why})")
        return 0 if ok else 1
    if sub == "exec":
        cmd = args[args.index("--") + 1:] if "--" in args else args[1:]
        env = os.environ.copy()
        env["MINIS_FS_STRICT"] = "1"
        rc, out, err = C.run(cmd, timeout=600, env=env)
        sys.stdout.write(out)
        sys.stderr.write(err)
        return rc
    print(C.L(f"unknown fs-policy subcommand: {sub}", f"bilinmeyen fs-policy alt komutu: {sub}"))
    return 2


def cmd_firewall_ws(args: list[str]) -> int:
    """`minis-firewall --workspace <ws> set ...` sarmalayıcısı: profil dosyası + host köprüsü."""
    if not args or args[0] in ("-h", "--help", "help"):
        print(C.L(
            "minis-firewall-ws — per-workspace network profiles on top of minis-firewall\n\n"
            "  minis-firewall --workspace <ws> set allow|wifi-only|deny [--strict]\n"
            "  minis-firewall --workspace <ws> status | cut | log\n"
            "Profile: /var/minis/workspaces/<ws>/.firewall.json ; applied via host `minis-firewall set`.\n",
            "minis-firewall-ws — minis-firewall üzerine workspace bazlı ağ profilleri\n\n"
            "  minis-firewall --workspace <ws> set allow|wifi-only|deny [--strict]\n"
            "  minis-firewall --workspace <ws> status | cut | log\n"
            "Profil: /var/minis/workspaces/<ws>/.firewall.json ; host `minis-firewall set` ile uygulanır.\n"))
        return 0
    ws = C.pop_opt(args, "--workspace", "-w") or "_default"
    f = C.root() / "workspaces" / ws / ".firewall.json"
    sub = args[0] if args else "status"
    if sub == "set":
        mode = args[1] if len(args) > 1 else ""
        if mode not in ("allow", "wifi-only", "log", "deny"):
            print(C.L("mode must be allow|wifi-only|log|deny", "mod allow|wifi-only|log|deny olmalı"))
            return 2
        C.write_json(f, {"workspace": ws, "mode": mode, "strict": "--strict" in args, "updated": C.now_ms()})
        C.audit("firewall", "set", f"ws={ws} mode={mode}")
        host = C.which("minis-firewall")
        if host:
            rc, out, err = C.run([host, "set", mode] + (["--strict"] if "--strict" in args else []), timeout=20)
            C.emit({"workspace": ws, "mode": mode, "host_exit": rc, "host_out": out.strip()[:300]},
                   C.L(f"workspace '{ws}' firewall → {mode} (host exit {rc})", f"'{ws}' workspace firewall → {mode} (host çıkış {rc})"))
        else:
            C.emit({"workspace": ws, "mode": mode, "host_exit": None}, C.L("profile saved (host bridge missing)", "profil kaydedildi (host köprüsü yok)"))
        return 0
    if sub == "status":
        prof = C.read_json(f, {"workspace": ws, "mode": "allow (default)"})
        host = C.json.loads(C.run([C.which("minis-firewall") or "true", "status"], timeout=15)[1] or "{}") if C.which("minis-firewall") else None
        C.emit({"profile": prof, "host": host}, f"workspace={ws} mode={prof.get('mode')}  host={C.truncate(str(host), 160)}")
        return 0
    if sub == "cut":
        host = C.which("minis-firewall")
        if host:
            rc, out, err = C.run([host, "cut"], timeout=15)
            print(out.strip() or err.strip())
            return rc
        print(C.L("host minis-firewall not available", "host minis-firewall yok"))
        return 1
    if sub == "log":
        host = C.which("minis-firewall")
        rc, out, err = C.run([host, "log"], timeout=15) if host else (1, "", "missing")
        print((out or err).strip())
        return 0
    print(C.L(f"unknown firewall subcommand: {sub}", f"bilinmeyen firewall alt komutu: {sub}"))
    return 2


# ───────────────────────────── 3.5 enclave ─────────────────────────────

def enclave_dir(name: str) -> Path:
    return C.sub("enclaves") / re.sub(r"[^A-Za-z0-9_.-]", "_", name)


def _enclave_key(name: str) -> bytes:
    env = os.environ.get("MINIS_ENCLAVE_KEY")
    if env:
        return hashlib.sha256(env.encode()).digest()
    kp = C.subhome("enclave") / "enclave.key"
    if kp.is_file():
        raw = kp.read_bytes()
        if len(raw) >= 32:
            return raw[:32]
    key = os.urandom(32)
    kp.parent.mkdir(parents=True, exist_ok=True)
    kp.write_bytes(key)
    os.chmod(kp, 0o600)
    return key


def _openssl_encrypt(key: bytes, data: bytes) -> bytes:
    """openssl enc -aes-256-cbc -pbkdf2; anahtar PBKDF2 parolası olarak kullanılır (ikili çıktı)."""
    salt = os.urandom(16)
    pass_phrase = base64.urlsafe_b64encode(key).decode()
    rc, out, err = C.run_bytes(["openssl", "enc", "-aes-256-cbc", "-pbkdf2", "-iter", "200000", "-S", salt.hex(),
                                "-pass", "pass:" + pass_phrase], input_bytes=data, timeout=180)
    if rc != 0:
        raise RuntimeError("openssl encrypt failed: " + err.decode("utf-8", "replace")[:200])
    return b"MINISENC1:" + salt.hex().encode() + b":" + base64.b64encode(out)


def _openssl_decrypt(key: bytes, blob: bytes) -> bytes:
    if not blob.startswith(b"MINISENC1:"):
        raise RuntimeError("bad enclave blob")
    _, salt_hex, b64 = blob.split(b":", 2)
    pass_phrase = base64.urlsafe_b64encode(key).decode()
    raw = base64.b64decode(b64)
    rc, out, err = C.run_bytes(["openssl", "enc", "-d", "-aes-256-cbc", "-pbkdf2", "-iter", "200000", "-S", salt_hex.decode(),
                                "-pass", "pass:" + pass_phrase], input_bytes=raw, timeout=180)
    if rc != 0:
        raise RuntimeError("openssl decrypt failed: " + err.decode("utf-8", "replace")[:200])
    return out


def enclave_state(name: str) -> dict:
    d = enclave_dir(name)
    st = C.read_json(d / "state.json", {"name": name, "locked": True, "mounted": False}) or {}
    st.setdefault("locked", True)
    st.setdefault("mounted", False)
    return st


def _set_state(name: str, **kw) -> dict:
    d = enclave_dir(name)
    d.mkdir(parents=True, exist_ok=True)
    st = enclave_state(name)
    st.update(kw)
    C.write_json(d / "state.json", st, 0o600)
    return st


def _enclave_vault(name: str) -> Path:
    return enclave_dir(name) / "data.enc"


def enclave_unlock(name: str, idle_minutes: int = 15) -> int:
    d = enclave_dir(name)
    if not (d / "state.json").is_file():
        print(C.L(f"no such enclave: {name} (create first)", f"enclave bulunamadı: {name} (önce create)"))
        return 1
    plain = d / "plain"
    if not plain.exists():
        vault = _enclave_vault(name)
        plain.mkdir(parents=True, exist_ok=True)
        if vault.is_file():
            try:
                raw = _openssl_decrypt(_enclave_key(name), vault.read_bytes())
                if raw:
                    tmp = d / "plain.tar"
                    tmp.write_bytes(raw)
                    C.extract_tar_archive(tmp, plain)
                    tmp.unlink()
            except Exception as e:
                print(C.L(f"unlock failed: {e}", f"kilit açma başarısız: {e}"))
                shutil.rmtree(plain, ignore_errors=True)
                return 1
    _set_state(name, locked=False, mounted=True, unlocked_at=C.now_ms(), idle_minutes=idle_minutes)
    C.audit("enclave", "unlock", name)
    print(C.L(f"enclave '{name}' unlocked → {plain} (auto-lock after {idle_minutes}m idle)",
              f"'{name}' enclave'i açıldı → {plain} ({idle_minutes} dk hareketsizlikte otomatik kilit)"))
    return 0


def enclave_lock(name: str) -> int:
    d = enclave_dir(name)
    if not (d / "state.json").is_file():
        print(C.L(f"no such enclave: {name}", f"enclave bulunamadı: {name}"))
        return 1
    plain = d / "plain"
    if plain.is_dir():
        tmp = d / "plain.tar"
        C.write_tar_archive(plain, tmp, level=3)
        blob = _openssl_encrypt(_enclave_key(name), tmp.read_bytes())
        _enclave_vault(name).write_bytes(blob)
        os.chmod(_enclave_vault(name), 0o600)
        tmp.unlink(missing_ok=True)
        shutil.rmtree(plain)
    _set_state(name, locked=True, mounted=False, locked_at=C.now_ms())
    C.audit("enclave", "lock", name)
    print(C.L(f"enclave '{name}' locked (data sealed)", f"'{name}' enclave'i kilitlendi (veri mühürlendi)"))
    return 0


def enclave_autolock_tick() -> None:
    for d in C.sub("enclaves").iterdir() if (C.root() / "enclaves").is_dir() else []:
        if not d.is_dir():
            continue
        st = C.read_json(d / "state.json", None)
        if isinstance(st, dict) and not st.get("locked", True):
            idle = float(st.get("idle_minutes", 15)) * 60
            last = st.get("unlocked_at", 0) / 1000.0
            plain = d / "plain"
            latest = last
            if plain.is_dir():
                for p in plain.rglob("*"):
                    with C.contextlib.suppress(Exception):
                        latest = max(latest, p.stat().st_mtime)
            if time.time() - latest > idle:
                with C.contextlib.suppress(Exception):
                    shutil.rmtree(plain)
                _set_state(d.name, locked=True, mounted=False, locked_at=C.now_ms())
                C.audit("enclave", "autolock", d.name)


def enclave_authorize(skill: str, enclave: str) -> bool:
    """SKILL.md içindeki `enclave: <ad>` beyanına bakar; yetkisiz skill reddedilir."""
    for base in (Path("/var/minis/skills"), C.home() / "skills"):
        sd = base / skill
        md = sd / "SKILL.md"
        if md.is_file():
            text = md.read_text(encoding="utf-8", errors="replace")
            return bool(re.search(r"^enclave:\s*" + re.escape(enclave) + r"\b", text, re.M)) or bool(
                re.search(r"enclave:\s*" + re.escape(enclave) + r"\b", text))
    return False


def cmd_enclave(args: list[str]) -> int:
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-enclave — encrypted sub-area inside the workspace; only SKILL.md with `enclave: <name>` may access\n\n"
            "  minis-enclave create <name> | unlock <name> [--idle 15] | lock <name> | mount <name>\n"
            "  minis-enclave list | status <name> | autolock | write <name> <file> < input\n"
            "  minis-enclave read <name> <file> [--skill <skill>] · exec <name> --skill <s> -- <cmd...>\n"
            "Crypto: openssl enc AES-256-CBC + PBKDF2(200k) with a 32-byte key in ~/.minis/enclave/enclave.key\n"
            "(override with MINIS_ENCLAVE_KEY). Plaintext exists only while unlocked; `lock` seals it.\n"
            "Auto-lock after idle minutes is enforced by `minis-enclave autolock` (run from a loop/event).\n",
            "minis-enclave — workspace içinde şifreli alt alan; yalnız SKILL.md'sinde `enclave: <ad>` olan skill erişir\n\n"
            "  minis-enclave create <ad> | unlock <ad> [--idle 15] | lock <ad> | mount <ad>\n"
            "  minis-enclave list | status <ad> | autolock | write <ad> <dosya> < girdi\n"
            "  minis-enclave read <ad> <dosya> [--skill <skill>] · exec <ad> --skill <s> -- <komut...>\n"
            "Şifreleme: openssl enc AES-256-CBC + PBKDF2(200k); 32 baytlık anahtar ~/.minis/enclave/enclave.key\n"
            "(MINIS_ENCLAVE_KEY ile geçersiz kılınır). Düz metin yalnız kilit açıkken vardır; `lock` mühürler.\n"
            "Hareketsizlikte otomatik kilidi `minis-enclave autolock` uygular (döngü/olaydan çalıştırın).\n"))
        return 0
    if sub == "create":
        name = args[1] if len(args) > 1 else ""
        if not name:
            return 2
        d = enclave_dir(name)
        d.mkdir(parents=True, exist_ok=True)
        _enclave_vault(name).write_bytes(_openssl_encrypt(_enclave_key(name), b""))
        _set_state(name, locked=True, mounted=False, created=C.now_ms())
        C.audit("enclave", "create", name)
        print(C.L(f"enclave '{name}' created (locked)", f"'{name}' enclave'i oluşturuldu (kilitli)"))
        return 0
    if sub == "list":
        rows = []
        for d in sorted((C.root() / "enclaves").iterdir()) if (C.root() / "enclaves").is_dir() else []:
            if d.is_dir():
                st = enclave_state(d.name)
                rows.append({"name": d.name, "locked": st.get("locked", True)})
        C.emit({"enclaves": rows}, "\n".join(f"  {r['name']:<22} {'locked' if r['locked'] else 'UNLOCKED'}" for r in rows) or C.L("no enclaves", "enclave yok"))
        return 0
    if sub == "unlock":
        name = args[1] if len(args) > 1 else ""
        idle = C.safe_int(C.pop_opt(args, "--idle"), 15) or 15
        return enclave_unlock(name, idle)
    if sub == "lock":
        return enclave_lock(args[1] if len(args) > 1 else "")
    if sub == "autolock":
        enclave_autolock_tick()
        return 0
    if sub == "status":
        name = args[1] if len(args) > 1 else ""
        st = enclave_state(name)
        C.emit(st, f"{name}: {'locked' if st.get('locked') else 'unlocked'} · mounted={st.get('mounted')}")
        return 0
    if sub in ("mount", "write", "read", "exec"):
        name = args[1] if len(args) > 1 else ""
        skill = C.pop_opt(args, "--skill")
        if skill and not enclave_authorize(skill, name):
            C.audit("enclave", "denied", f"{name} skill={skill}")
            print(C.L(f"skill '{skill}' is not authorized for enclave '{name}' (declare `enclave: {name}` in its SKILL.md)",
                      f"'{skill}' skill'i '{name}' enclave'i için yetkili değil (SKILL.md'de `enclave: {name}` bildirin)"))
            return 1
        if enclave_state(name).get("locked", True):
            if sub == "mount":
                print(C.L("locked — unlock first", "kilitli — önce unlock"))
                return 1
            if enclave_unlock(name) != 0:
                return 1
        plain = enclave_dir(name) / "plain"
        if sub == "mount":
            print(str(plain))
            return 0
        if sub == "write":
            rel = args[2] if len(args) > 2 else ""
            if not rel or ".." in Path(rel).parts:
                return 2
            target = (plain / rel)
            target.parent.mkdir(parents=True, exist_ok=True)
            data = sys.stdin.buffer.read()
            target.write_bytes(data)
            C.audit("enclave", "write", f"{name}/{rel} bytes={len(data)}")
            print(C.L(f"wrote {len(data)} bytes → {target}", f"{len(data)} bayt yazıldı → {target}"))
            return 0
        if sub == "read":
            rel = args[2] if len(args) > 2 else ""
            target = (plain / rel)
            if not target.is_file():
                print(C.L("file not found", "dosya bulunamadı"))
                return 1
            sys.stdout.buffer.write(target.read_bytes())
            return 0
        # exec
        cmd = args[args.index("--") + 1:] if "--" in args else args[2:]
        env = os.environ.copy()
        env["MINIS_ENCLAVE_DIR"] = str(plain)
        rc, out, err = C.run(cmd, timeout=600, env=env)
        sys.stdout.write(out)
        sys.stderr.write(err)
        return rc
    print(C.L(f"unknown enclave subcommand: {sub}", f"bilinmeyen enclave alt komutu: {sub}"))
    return 2


# ───────────────────────────── 3.6 apt-cache ─────────────────────────────

def apt_cache_dir() -> Path:
    return C.sub("cache") / "apt"


def apt_cache_limit_mb() -> int:
    cfg = C.read_json(C.sub("cache") / "cache.json", {}) or {}
    return int(cfg.get("apt_limit_mb", 2048))


def cmd_apt_cache(args: list[str]) -> int:
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-apt-cache — offline .deb cache under /var/minis/cache/apt (default limit 2 GB)\n\n"
            "  minis-apt-cache warm <pkg>...   (download + dependencies into the cache via apt-get --download-only)\n"
            "  minis-apt-cache list | size | clean [--older-than 30d] | limit <MB>\n"
            "  minis-apt-cache install <pkg>...  (try cache first: dpkg -i cached debs, fall back to apt-get)\n",
            "minis-apt-cache — /var/minis/cache/apt altında çevrimdışı .deb önbelleği (varsayılan 2 GB sınır)\n\n"
            "  minis-apt-cache warm <paket>...   (bağımlılıklarla indirir: apt-get --download-only)\n"
            "  minis-apt-cache list | size | clean [--older-than 30d] | limit <MB>\n"
            "  minis-apt-cache install <paket>...  (önce önbelleği dener: dpkg -i, olmazsa apt-get)\n"))
        return 0
    d = apt_cache_dir()
    if sub == "limit":
        mb = C.safe_int(args[1] if len(args) > 1 else "", None)
        if mb is None:
            print(apt_cache_limit_mb())
            return 0
        C.write_json(C.sub("cache") / "cache.json", {"apt_limit_mb": mb})
        print(C.L(f"limit → {mb} MB", f"sınır → {mb} MB"))
        return 0
    if sub == "size":
        files = list(d.glob("*.deb")) if d.is_dir() else []
        total = sum(f.stat().st_size for f in files)
        limit = apt_cache_limit_mb() * 1024 * 1024
        C.emit({"files": len(files), "bytes": total, "limit_bytes": limit},
               f"{len(files)} deb · {C.human_bytes(total)} / {C.human_bytes(limit)}")
        return 0
    if sub == "list":
        rows = [{"file": f.name, "bytes": f.stat().st_size} for f in sorted(d.glob("*.deb"))] if d.is_dir() else []
        C.emit({"debs": rows}, "\n".join(f"  {r['file']:<48} {C.human_bytes(r['bytes'])}" for r in rows) or C.L("cache is empty", "önbellek boş"))
        return 0
    if sub == "clean":
        ot = C.pop_opt(args, "--older-than")
        cutoff = time.time() - (30 * 86400)
        if ot and ot[:-1].isdigit():
            n, unit = int(ot[:-1]), ot[-1]
            cutoff = time.time() - n * {"d": 86400, "h": 3600, "m": 60}.get(unit, 86400)
        removed = 0
        for f in d.glob("*.deb") if d.is_dir() else []:
            if f.stat().st_mtime < cutoff:
                f.unlink()
                removed += 1
        print(C.L(f"removed {removed} cached deb(s)", f"{removed} önbellek deb'i silindi"))
        return 0
    if sub == "warm":
        pkgs = [a for a in args[1:] if not a.startswith("-")]
        if not pkgs:
            print(C.L("usage: minis-apt-cache warm <pkg...>", "kullanım: minis-apt-cache warm <paket...>"))
            return 2
        d.mkdir(parents=True, exist_ok=True)
        rc, out, err = C.run(["apt-get", "-o", "Dir::Cache::archives=" + str(d), "install", "--download-only", "-y"] + pkgs, timeout=1800)
        C.audit("apt-cache", "warm", " ".join(pkgs), exit=rc)
        total = sum(f.stat().st_size for f in d.glob("*.deb"))
        limit = apt_cache_limit_mb() * 1024 * 1024
        if total > limit:
            # en eski deb'leri at
            for f in sorted(d.glob("*.deb"), key=lambda x: x.stat().st_mtime):
                if total <= limit:
                    break
                total -= f.stat().st_size
                f.unlink()
        print(C.L(f"warmed cache for {', '.join(pkgs)} (exit {rc}) · {C.human_bytes(total)} in {d}",
                  f"{', '.join(pkgs)} için önbellek hazırlandı (çıkış {rc}) · {d} içinde {C.human_bytes(total)}"))
        if rc != 0 and err.strip():
            sys.stderr.write(err[-500:] + "\n")
        return rc
    if sub == "install":
        pkgs = [a for a in args[1:] if not a.startswith("-")]
        debs = [str(d / f"{p}.deb") for p in pkgs if (d / f"{p}.deb").is_file()]
        remaining = [p for p in pkgs if not (d / f"{p}.deb").is_file()]
        rc = 0
        if debs:
            rc, out, err = C.run(["dpkg", "-i"] + debs, timeout=900)
        if remaining or rc != 0:
            rc2, out2, err2 = C.run(["apt-get", "install", "-y"] + remaining + pkgs, timeout=1800)
            rc = rc2
        C.audit("apt-cache", "install", " ".join(pkgs), exit=rc)
        print(C.L(f"install finished (exit {rc})", f"kurulum tamamlandı (çıkış {rc})"))
        return rc
    print(C.L(f"unknown apt-cache subcommand: {sub}", f"bilinmeyen apt-cache alt komutu: {sub}"))
    return 2


# ───────────────────────────── 3.7 health ─────────────────────────────

def _health_checks(quick: bool = False) -> list[dict]:
    out = []

    def add(name, ok, detail, fix=None, severity="warn"):
        out.append({"check": name, "ok": bool(ok), "detail": detail, "fix": fix, "severity": severity})

    rc, o, e = C.run(["dpkg", "--audit"], timeout=60)
    add("dpkg-audit", rc == 0 and not o.strip(), C.truncate(o.strip() or e.strip() or "clean", 200), "dpkg --configure -a", "error")
    rc, o, e = C.run(["bash", "-c", "df -P / | tail -1 | awk '{print $5}'"], timeout=10)
    used = C.safe_int((o.strip() or "0").rstrip("%"), 0)
    add("disk-root", used < 92, f"/ used {used}%", "minis logs prune; apt-get clean; minis-apt-cache clean", "error")
    rc, o, e = C.run(["bash", "-c", "df -P /var/minis | tail -1 | awk '{print $5}'"], timeout=10)
    used2 = C.safe_int((o.strip() or "0").rstrip("%"), 0)
    add("disk-var-minis", used2 < 95, f"/var/minis used {used2}%", "minis-apt-cache clean --older-than 7d", "warn")
    if not quick:
        sl = Path("/etc/apt/sources.list")
        valid = True
        detail = "ok"
        if sl.is_file():
            txt = sl.read_text(errors="replace")
            lines = [x.strip() for x in txt.splitlines() if x.strip() and not x.strip().startswith("#")]
            bad = [x for x in lines if not re.match(r"^(deb|deb-src)\s+(\[.*\]\s+)?(https?://|file:)", x)]
            valid = not bad
            detail = "ok" if valid else f"invalid lines: {bad[:2]}"
        add("apt-sources", valid, detail, "minis-mirror auto", "warn")
        rc, o, e = C.run(["bash", "-c", "getent hosts $(awk '/^nameserver/{print $2; exit}' /etc/resolv.conf) | head -1"], timeout=10)
        add("dns", rc == 0 and bool(o.strip()), C.truncate(o.strip() or "no resolver", 120), "check /etc/resolv.conf · minis-mirror auto", "warn")
        lock_dir = Path("/var/lib/dpkg/lock-frontend")
        lock_free = True
        if lock_dir.exists():
            rc2, _, _ = C.run(["fuser", str(lock_dir)], timeout=5)
            lock_free = rc2 != 0
        add("dpkg-lock", lock_free, "free" if lock_free else "held by another process", "wait or remove stale lock", "warn")
        p = C.root() / "workspace"
        w = os.access(p, os.W_OK) if p.exists() else False
        add("workspace-writable", w, str(p), f"chmod u+w {p}", "error")
        rootfs = Path("/etc/os-release")
        add("rootfs", rootfs.is_file(), "ubuntu rootfs present" if rootfs.is_file() else "missing", "reinstall sandbox", "error")
    return out


def cmd_health(args: list[str]) -> int:
    sub = args[0] if args else "check"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-health — sandbox health check and self-repair\n\n"
            "  minis-health check [--quick] | fix [--auto] | report [--json]\n"
            "Checks: dpkg --audit, disk, apt sources, DNS, dpkg lock, /var/minis writability, rootfs.\n"
            "fix --auto: dpkg --configure -a · apt-get -f install · stale dpkg lock cleanup.\n",
            "minis-health — sandbox sağlık kontrolü ve kendi kendini onarma\n\n"
            "  minis-health check [--quick] | fix [--auto] | report [--json]\n"
            "Kontroller: dpkg --audit, disk, apt kaynakları, DNS, dpkg kilidi, /var/minis yazılabilirliği, rootfs.\n"
            "fix --auto: dpkg --configure -a · apt-get -f install · bayat dpkg kilidi temizliği.\n"))
        return 0
    quick = C.pop_flag(args, "--quick")
    if sub in ("check", "report"):
        checks = _health_checks(quick)
        bad = [c for c in checks if not c["ok"]]
        payload = {"ok": not bad, "checks": checks, "failed": len(bad)}
        if C.want_json():
            C.emit(payload)
            return 0
        for c in checks:
            mark = "✓" if c["ok"] else ("✗" if c["severity"] == "error" else "!")
            print(f"  {mark} {c['check']:<20} {c['detail']}" + (f"  → {c['fix']}" if not c["ok"] and c.get("fix") else ""))
        print(C.L(f"{len(checks) - len(bad)}/{len(checks)} checks passed", f"{len(checks) - len(bad)}/{len(checks)} kontrol geçti"))
        C.audit("health", "check", f"failed={len(bad)}", exit=0 if not bad else 1)
        if bad and C.which("minis-notify") and not quick:
            C.notify(C.L("minis-health", "minis-health"), C.L(f"{len(bad)} problem(s): {bad[0]['check']}", f"{len(bad)} sorun: {bad[0]['check']}"))
        return 0 if not bad else 1
    if sub == "fix":
        auto = C.pop_flag(args, "--auto", "-y")
        checks = _health_checks(quick=False)
        bad = [c for c in checks if not c["ok"]]
        if not bad:
            print(C.L("nothing to fix", "onarılacak bir şey yok"))
            return 0
        steps = []
        for c in bad:
            if c["check"] in ("dpkg-audit",):
                steps.append(["dpkg", "--configure", "-a"])
            elif c["check"] == "dpkg-lock":
                rc, o, _ = C.run(["bash", "-c", "fuser /var/lib/dpkg/lock-frontend 2>/dev/null | tr -s ' ' | cut -d: -f2"], timeout=10)
                for pid in o.split():
                    if C.safe_int(pid):
                        C.run(["kill", "-TERM", pid], timeout=5)
                steps.append(["bash", "-c", "rm -f /var/lib/dpkg/lock /var/lib/dpkg/lock-frontend /var/cache/apt/archives/lock"])
            elif c["check"] == "disk-root":
                steps.append(["bash", "-c", "apt-get clean"])
            elif c["check"] == "apt-sources":
                steps.append(["bash", "-c", "[ -x /usr/local/bin/minis-mirror ] && minis-mirror auto || true"])
        if any("dpkg-audit" in " ".join(s) for s in steps):
            steps.append(["bash", "-c", "DEBIAN_FRONTEND=noninteractive apt-get -f install -y"])
        if not auto:
            print(C.L("would run:", "çalıştırılacaktı:"))
            for s in steps:
                print("  $ " + " ".join(s))
            print(C.L("re-run with --auto to apply", "uygulamak için --auto ile tekrar çalıştırın"))
            return 0
        rc_all = 0
        for s in steps:
            rc, o, e = C.run(s, timeout=900)
            print(f"  $ {' '.join(s)} → exit {rc}")
            rc_all = rc if rc != 0 else rc_all
        C.audit("health", "fix", f"steps={len(steps)} exit={rc_all}", exit=rc_all)
        return rc_all
    print(C.L(f"unknown health subcommand: {sub}", f"bilinmeyen health alt komutu: {sub}"))
    return 2


# ───────────────────────────── 3.8 / 7.9 workspace export / import / sync / share ─────────────────────────────

def _ws_manifest(ws_dir: Path) -> dict:
    files = []
    for p in C.list_tree(ws_dir):
        with C.contextlib.suppress(Exception):
            files.append({"path": str(p.relative_to(ws_dir)), "size": p.stat().st_size, "sha256": C.sha256_file(p), "mtime": int(p.stat().st_mtime)})
    return {"version": 1, "created": C.now_ms(), "files": files, "workspace": ws_dir.name}


def cmd_ws(args: list[str]) -> int:
    sub = args[0] if args else "help"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis-ws — export/import a workspace as a single .minisws bundle; P2P sync between devices\n\n"
            "  minis-ws export <workspace> --output <file.minisws> [--encrypt]\n"
            "  minis-ws import <file.minisws> --name <newname> [--into DIR]\n"
            "  minis-ws sync <workspace> --peer <host:port> [--token T] [--push|--pull]\n"
            "  minis-ws serve [--port 8765] [--token T] [--dir DIR]     (HTTP receiver for sync)\n"
            "  minis-ws share <workspace> --with <host:port>... [--readonly] [--token T]\n"
            "Conflicts: last-writer-wins by mtime; the newer side's file is kept and the overwritten copy\n"
            "is saved under .minis-conflicts/<epoch>/ for manual review.\n"
            "TLS is optional on the sync channel (use inside a VPN/tunnel for transport encryption).\n",
            "minis-ws — workspace'i tek .minisws paketi olarak dışa/içe aktar; cihazlar arası P2P senkron\n\n"
            "  minis-ws export <workspace> --output <dosya.minisws> [--encrypt]\n"
            "  minis-ws import <dosya.minisws> --name <yeni-ad> [--into DİZİN]\n"
            "  minis-ws sync <workspace> --peer <host:port> [--token T] [--push|--pull]\n"
            "  minis-ws serve [--port 8765] [--token T] [--dir DİZİN]     (senkron için HTTP alıcı)\n"
            "  minis-ws share <workspace> --with <host:port>... [--readonly] [--token T]\n"
            "Çakışma: mtime'a göre son değiştiren kazanır; ezilen kopya .minis-conflicts/<epoch>/ altına kaydedilir.\n"
            "Aktarımda TLS isteğe bağlıdır (taşıma şifrelemesi için VPN/tünel içinde kullanın).\n"))
        return 0
    if sub == "export":
        ws = args[1] if len(args) > 1 else ""
        out = C.pop_opt(args, "--output", "-o")
        enc = C.pop_flag(args, "--encrypt")
        if not ws or not out:
            print(C.L("usage: minis-ws export <workspace> --output <file.minisws>", "kullanım: minis-ws export <workspace> --output <dosya.minisws>"))
            return 2
        ws_dir = _workspace_for(ws)
        bundle = C.root() / "shared" / "ws-bundles" / Path(out).name
        bundle.parent.mkdir(parents=True, exist_ok=True)
        tmp = bundle.with_suffix(".tar")
        C.write_tar_archive(ws_dir, tmp, level=3)
        manifest = _ws_manifest(ws_dir)
        payload = C.json.dumps({"minisws": 1, "manifest": manifest, "archive": base64.b64encode(tmp.read_bytes()).decode()})
        tmp.unlink()
        data = payload.encode()
        if enc:
            data = enclave_style_encrypt(data)
        Path(out).write_bytes(data)
        C.audit("ws", "export", f"{ws_dir} → {out} files={len(manifest['files'])} enc={enc}")
        C.emit({"workspace": str(ws_dir), "output": out, "files": len(manifest["files"]), "bytes": len(data), "encrypted": enc},
               C.L(f"exported {ws_dir} → {out} ({len(manifest['files'])} files, {C.human_bytes(len(data))}{', encrypted' if enc else ''})",
                   f"{ws_dir} dışa aktarıldı → {out} ({len(manifest['files'])} dosya, {C.human_bytes(len(data))}{', şifreli' if enc else ''})"))
        return 0
    if sub == "import":
        src = args[1] if len(args) > 1 else ""
        name = C.pop_opt(args, "--name", default="") or ""
        into = C.pop_opt(args, "--into", default=str(C.root() / "workspaces")) or str(C.root() / "workspaces")
        p = Path(src).expanduser()
        if not p.is_file():
            print(C.L("file not found", "dosya bulunamadı"))
            return 2
        raw = p.read_bytes()
        if raw.startswith(b"MINISENC1:"):
            raw = enclave_style_decrypt(raw)
        obj = C.parse_json_safe(raw.decode("utf-8", "replace"))
        if not isinstance(obj, dict) or obj.get("minisws") != 1:
            print(C.L("invalid .minisws bundle", "geçersiz .minisws paketi"))
            return 2
        target = Path(into) / re.sub(r"[^A-Za-z0-9_.-]", "_", name or obj["manifest"].get("workspace") or p.stem)
        if target.exists():
            print(C.L(f"target exists: {target}", f"hedef zaten var: {target}"))
            return 1
        tmp = C.sub("tmp") / f"ws-import-{os.getpid()}.tar"
        tmp.write_bytes(base64.b64decode(obj["archive"]))
        C.extract_tar_archive(tmp, target)
        tmp.unlink(missing_ok=True)
        C.audit("ws", "import", f"{src} → {target}")
        print(C.L(f"imported → {target} ({len(obj['manifest']['files'])} files)", f"içe aktarıldı → {target} ({len(obj['manifest']['files'])} dosya)"))
        return 0
    if sub == "serve":
        return _ws_serve(args[1:])
    if sub in ("sync", "share"):
        ws = args[1] if len(args) > 1 else ""
        peers = [a for a in args[2:] if not a.startswith("-") and ":" in a]
        peer_opt = C.pop_opt(args, "--peer", "-p")
        if peer_opt:
            peers.append(peer_opt)
        token = C.pop_opt(args, "--token", default="") or ""
        mode = "push" if C.pop_flag(args, "--push") else ("pull" if C.pop_flag(args, "--pull") else "both")
        readonly = C.pop_flag(args, "--readonly")
        ws_dir = _workspace_for(ws)
        if not peers:
            print(C.L("usage: minis-ws sync <workspace> --peer <host:port> [...]", "kullanım: minis-ws sync <workspace> --peer <host:port> [...]"))
            return 2
        results = []
        for peer in peers:
            res = _ws_sync_peer(ws_dir, peer, token, mode, readonly)
            results.append({"peer": peer, **res})
        C.emit({"results": results}, "\n".join(f"  {r['peer']}: {'ok' if r.get('ok') else 'failed'} {r.get('detail', '')}" for r in results))
        return 0 if all(r.get("ok") for r in results) else 1
    if sub == "list":
        base = C.root() / "workspaces"
        rows = [d.name for d in base.iterdir() if d.is_dir()] if base.is_dir() else []
        C.emit({"workspaces": rows}, "\n".join("  " + r for r in rows) or C.L("no workspaces yet", "henüz workspace yok"))
        return 0
    print(C.L(f"unknown ws subcommand: {sub}", f"bilinmeyen ws alt komutu: {sub}"))
    return 2


def enclave_style_encrypt(data: bytes) -> bytes:
    key = _enclave_key("ws")
    salt = os.urandom(16)
    pass_phrase = base64.urlsafe_b64encode(key).decode()
    rc, out, err = C.run_bytes(["openssl", "enc", "-aes-256-cbc", "-pbkdf2", "-iter", "200000", "-S", salt.hex(),
                                "-pass", "pass:" + pass_phrase], input_bytes=data, timeout=180)
    if rc != 0:
        raise SystemExit("encrypt failed: " + err.decode("utf-8", "replace")[:120])
    return b"MINISENC1:" + salt.hex().encode() + b":" + base64.b64encode(out)


def enclave_style_decrypt(blob: bytes) -> bytes:
    if not blob.startswith(b"MINISENC1:"):
        raise SystemExit("decrypt failed: not a MINISENC1 blob")
    _, salt_hex, b64 = blob.split(b":", 2)
    key = _enclave_key("ws")
    pass_phrase = base64.urlsafe_b64encode(key).decode()
    rc, out, err = C.run_bytes(["openssl", "enc", "-d", "-aes-256-cbc", "-pbkdf2", "-iter", "200000", "-S", salt_hex.decode(),
                                "-pass", "pass:" + pass_phrase], input_bytes=base64.b64decode(b64), timeout=180)
    if rc != 0:
        raise SystemExit("decrypt failed: " + err.decode("utf-8", "replace")[:120])
    return out


def _ws_serve(args: list[str]) -> int:
    from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
    port = C.safe_int(C.pop_opt(args, "--port", "-p"), 8765) or 8765
    token = C.pop_opt(args, "--token", default=os.environ.get("MINIS_WS_TOKEN", "")) or ""
    base_dir = Path(C.pop_opt(args, "--dir", default=str(C.root() / "workspaces")) or str(C.root() / "workspaces"))
    base_dir.mkdir(parents=True, exist_ok=True)

    class H(BaseHTTPRequestHandler):
        def log_message(self, fmt, *a):
            C.append_jsonl(C.sub("ws") / "sync.log", {"ts": C.now_ms(), "peer": self.client_address[0], "msg": fmt % a})

        def _auth(self) -> bool:
            if not token:
                return True
            return self.headers.get("X-Minis-Token", "") == token

        def do_GET(self):
            if not self._auth():
                self.send_response(403); self.end_headers(); return
            from urllib.parse import urlparse, parse_qs
            q = parse_qs(urlparse(self.path).query)
            ws = re.sub(r"[^A-Za-z0-9_.-]", "_", (q.get("ws") or [""])[0])
            d = base_dir / ws
            if not d.is_dir():
                self.send_response(404); self.end_headers(); return
            if urlparse(self.path).path == "/file":
                rel = (q.get("path") or [""])[0]
                if not rel or ".." in Path(rel).parts:
                    self.send_response(400); self.end_headers(); return
                fp = d / rel
                if not fp.is_file():
                    self.send_response(404); self.end_headers(); return
                data = fp.read_bytes()
                self.send_response(200)
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)
                return
            man = _ws_manifest(d)
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.end_headers()
            self.wfile.write(C.json.dumps(man).encode())

        def do_PUT(self):
            if not self._auth():
                self.send_response(403); self.end_headers(); return
            from urllib.parse import urlparse, parse_qs
            q = parse_qs(urlparse(self.path).query)
            ws = re.sub(r"[^A-Za-z0-9_.-]", "_", (q.get("ws") or ["incoming"])[0])
            length = int(self.headers.get("Content-Length", "0"))
            body = self.rfile.read(length)
            d = base_dir / ws
            incoming = base_dir / f".incoming-{ws}-{os.getpid()}"
            tmp = incoming.with_suffix(".tar")
            tmp.write_bytes(body)
            if incoming.exists():
                shutil.rmtree(incoming)
            C.extract_tar_archive(tmp, incoming)
            tmp.unlink(missing_ok=True)
            C.audit("ws", "receive", f"{self.client_address[0]} → {d}")
            merged = _merge_lww(d, incoming)
            shutil.rmtree(incoming, ignore_errors=True)
            self.send_response(200)
            self.end_headers()
            self.wfile.write(C.json.dumps({"ok": True, **merged}).encode())

        def do_POST(self):
            # dosya bazlı gönderim: /file?ws=..&path=..&mtime=..
            if not self._auth():
                self.send_response(403); self.end_headers(); return
            from urllib.parse import urlparse, parse_qs
            q = parse_qs(urlparse(self.path).query)
            ws = re.sub(r"[^A-Za-z0-9_.-]", "_", (q.get("ws") or ["incoming"])[0])
            rel = (q.get("path") or [""])[0]
            if not rel or ".." in Path(rel).parts:
                self.send_response(400); self.end_headers(); return
            length = int(self.headers.get("Content-Length", "0"))
            body = self.rfile.read(length)
            d = base_dir / ws
            target = d / rel
            target.parent.mkdir(parents=True, exist_ok=True)
            if target.is_file() and target.stat().st_mtime > time.time():
                pass
            target.write_bytes(body)
            self.send_response(200); self.end_headers()
            self.wfile.write(b'{"ok":true}')

    srv = ThreadingHTTPServer(("0.0.0.0", port), H)
    print(C.L(f"minis-ws server listening on :{port} dir={base_dir} token={'set' if token else 'none'}",
              f"minis-ws sunucusu :{port} dinliyor dir={base_dir} token={'var' if token else 'yok'}"))
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        return 0


def _merge_lww(local: Path, incoming: Path) -> dict:
    """Yerel ile gelen ağacı birleştir: yeni mtime kazanır, ezilen kopya .minis-conflicts altına."""
    kept, added, conflicts = 0, 0, []
    epoch = str(int(time.time()))
    for p in C.list_tree(incoming):
        rel = p.relative_to(incoming)
        dst = local / rel
        dst.parent.mkdir(parents=True, exist_ok=True)
        if not dst.exists():
            shutil.copy2(p, dst)
            added += 1
            continue
        try:
            mt_in, mt_loc = p.stat().st_mtime, dst.stat().st_mtime
        except Exception:
            continue
        if C.sha256_file(p) == C.sha256_file(dst):
            continue
        if mt_in > mt_loc:
            cdir = local / ".minis-conflicts" / epoch / rel
            cdir.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(dst, cdir)
            shutil.copy2(p, dst)
            conflicts.append(str(rel))
            kept += 1
        else:
            cdir = incoming.parent / ".minis-conflicts" / epoch / rel
            cdir.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(p, cdir)
            conflicts.append(str(rel))
    return {"added": added, "updated": kept, "conflicts": conflicts}


def _ws_sync_peer(ws_dir: Path, peer: str, token: str, mode: str, readonly: bool) -> dict:
    """HTTP tabanlı P2P: yerel manifest ile peer manifest karşılaştır, yeni dosyaları iki yönde taşı."""
    import urllib.request
    base = f"http://{peer}"
    headers = {"X-Minis-Token": token} if token else {}
    name = ws_dir.name

    def get_manifest():
        try:
            req = urllib.request.Request(f"{base}/manifest?ws={name}", headers=headers)
            with urllib.request.urlopen(req, timeout=15) as r:
                return C.json.loads(r.read().decode())
        except Exception:
            return None

    remote = get_manifest()
    if remote is None:
        return {"ok": False, "detail": "peer unreachable (start `minis-ws serve` there)"}
    local = _ws_manifest(ws_dir)
    lmap = {f["path"]: f for f in local["files"]}
    rmap = {f["path"]: f for f in remote.get("files", [])}
    conflicts = []
    pushed = pulled = 0
    # pull: remote newer or local missing
    for rel, rf in rmap.items():
        lf = lmap.get(rel)
        local_path = ws_dir / rel
        if lf and lf["sha256"] == rf["sha256"]:
            continue
        if lf and lf.get("mtime", 0) > rf.get("mtime", 0):
            conflicts.append(rel)
            continue
        if mode in ("pull", "both"):
            try:
                req = urllib.request.Request(f"{base}/file?ws={name}&path={urllib.parse.quote(rel)}", headers=headers)
                with urllib.request.urlopen(req, timeout=30) as r:
                    if local_path.exists():
                        cdir = ws_dir / ".minis-conflicts" / str(int(time.time())) / rel
                        cdir.parent.mkdir(parents=True, exist_ok=True)
                        shutil.copy2(local_path, cdir)
                    local_path.parent.mkdir(parents=True, exist_ok=True)
                    local_path.write_bytes(r.read())
                    pulled += 1
            except Exception as e:
                conflicts.append(f"{rel} ({e})")
    # push: local newer or remote missing
    if mode in ("push", "both") and not readonly:
        for rel, lf in lmap.items():
            rf = rmap.get(rel)
            if rf and rf["sha256"] == lf["sha256"]:
                continue
            if rf and rf.get("mtime", 0) >= lf.get("mtime", 0):
                conflicts.append(rel)
                continue
            try:
                data = (ws_dir / rel).read_bytes()
                req = urllib.request.Request(f"{base}/file?ws={name}&path={urllib.parse.quote(rel)}", data=data,
                                             headers=headers, method="POST")
                with urllib.request.urlopen(req, timeout=30) as r:
                    r.read()
                pushed += 1
            except Exception as e:
                conflicts.append(f"{rel} ({e})")
    C.audit("ws", "sync", f"{ws_dir.name} ↔ {peer} pushed={pushed} pulled={pulled} conflicts={len(conflicts)}")
    return {"ok": True, "pushed": pushed, "pulled": pulled, "conflicts": conflicts,
            "detail": f"pushed {pushed} · pulled {pulled} · {len(conflicts)} conflict(s)" + (f" — see .minis-conflicts/: {conflicts[:3]}" if conflicts else "")}
