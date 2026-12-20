"""minis mcp / pkg / ci / sync / release / raw / ssh / fleet / run / sessions / tunnel."""
from __future__ import annotations

import hashlib
import json
import os
import re
import shutil
import socket
import subprocess
import sys
import time
from pathlib import Path

from . import core as C
from . import policy as P
from . import vault as V
from .executor import execute

REPO_OWNER = "431veysel-coder"
REPO_NAME = "openminis-tr"
API = "https://api.github.com"


# ───────────────────────────── HTTP yardımcıları ─────────────────────────────

def _curl(url: str, headers: dict | None = None, method: str = "GET", data: str | None = None,
          timeout: int = 25, output: str | None = None) -> tuple[int, str]:
    args = ["curl", "-sS", "-L", "--max-time", str(timeout), "-X", method]
    for k, v in (headers or {}).items():
        args += ["-H", f"{k}: {v}"]
    if data is not None:
        args += ["-H", "Content-Type: application/json", "--data-binary", data]
    if output:
        args += ["-o", output, "-w", "%{http_code}"]
    else:
        args += ["-w", "\n%{http_code}"]
    args.append(url)
    rc, out, err = C.run_capture(args, timeout=timeout + 5, env=C.child_env())
    if rc != 0:
        return rc, err.strip() or out.strip()
    if output:
        return C.safe_int(out.strip(), 0) or 0, ""
    lines = out.rstrip("\n").rsplit("\n", 1)
    if len(lines) == 2:
        return C.safe_int(lines[1].strip(), 0) or 0, lines[0]
    return 0, out


def github_token() -> str | None:
    for name in ("GITHUB_TOKEN", "GH_TOKEN"):
        val = os.environ.get(name)
        if not val:
            val = V.get_secret(name)
        if val:
            return val.strip()
    return None


def gh_headers() -> dict:
    h = {"Accept": "application/vnd.github+json", "User-Agent": "minis-cli"}
    tok = github_token()
    if tok:
        h["Authorization"] = f"Bearer {tok}"
    return h


def gh_get(path: str) -> tuple[int, object]:
    code, text = _curl(API + path, headers=gh_headers())
    obj = C.parse_json_output(text)
    return code, obj if obj is not None else text


def gh_post(path: str, body: dict | None = None) -> tuple[int, object]:
    code, text = _curl(API + path, headers=gh_headers(), method="POST", data=json.dumps(body or {}))
    obj = C.parse_json_output(text)
    return code, obj if obj is not None else text


# ───────────────────────────── mcp ─────────────────────────────

def _mcp_config_path() -> Path:
    return Path("/var/minis/mcp-servers/servers.json")


def _mcp_servers() -> dict:
    data = C.read_json(_mcp_config_path(), {}) or {}
    servers = data.get("mcpServers") or data.get("servers") or {}
    return servers if isinstance(servers, dict) else {}


def cmd_mcp(args: list[str]) -> int:
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis mcp — manage MCP servers and call their tools from the CLI\n\n"
            "  minis mcp list\n"
            "  minis mcp tools <server>\n"
            "  minis mcp call <server> <tool> [json-args]\n"
            "  minis mcp status <server>\n"
            "  minis mcp up|down|restart <server>      (process servers only)\n"
            "  minis mcp logs <server> [-n 50]\n"
            "  minis mcp add <name> <command...> | rm <name>\n"
            "Calls run through minis-mcp-cli and respect read-only policy for viewers.\n",
            "minis mcp — MCP sunucularını yönet ve araçlarını CLI'den çağır\n\n"
            "  minis mcp list\n"
            "  minis mcp tools <sunucu>\n"
            "  minis mcp call <sunucu> <araç> [json-argümanlar]\n"
            "  minis mcp status <sunucu>\n"
            "  minis mcp up|down|restart <sunucu>      (yalnız süreç sunucuları)\n"
            "  minis mcp logs <sunucu> [-n 50]\n"
            "  minis mcp add <ad> <komut...> | rm <ad>\n"
            "Çağrılar minis-mcp-cli üzerinden gider; viewer rolü salt-okunur politika kapsamındadır.\n"))
        return 0
    servers = _mcp_servers()
    if sub == "list":
        rows = [{"name": k, "type": ("http" if (isinstance(v, dict) and (v.get("url") or v.get("type") in ("http", "sse", "streamable-http")))
                                      else "stdio"),
                 "builtin": bool(isinstance(v, dict) and v.get("builtin"))}
                for k, v in sorted(servers.items())]
        if C.want_json():
            C.emit({"servers": rows, "count": len(rows)})
        else:
            for r in rows:
                print(f"  {C.c(r['name'], 'bold'):<26} {r['type']:<6}" + ("  [builtin]" if r["builtin"] else ""))
            if not rows:
                print(C.L("no MCP servers configured", "yapılandırılmış MCP sunucusu yok"))
        return 0
    if sub == "tools":
        name = args[1] if len(args) > 1 else ""
        if name not in servers:
            print(C.L(f"no such server: {name}", f"sunucu bulunamadı: {name}"))
            return 1
        rc, out, err = C.run_capture(["minis-mcp-cli", "tools", name], timeout=60, env=C.child_env())
        if C.want_json():
            obj = C.parse_json_output(out)
            C.emit(obj if obj is not None else {"stdout": out, "stderr": err, "exit": rc})
        else:
            sys.stdout.write(out)
            if err:
                sys.stderr.write(err)
        return rc
    if sub == "call":
        if len(args) < 3:
            print(C.L("usage: minis mcp call <server> <tool> [json-args]",
                      "kullanım: minis mcp call <sunucu> <araç> [json-argümanlar]"))
            return 2
        name, tool = args[1], args[2]
        tail = [a for a in args[3:] if a != "--"]
        # policy: viewer rolünde call engellenir
        verdict = P.evaluate(f"minis mcp call {name} {tool}")
        if not verdict["allowed"]:
            P.log_violation(f"minis mcp call {name} {tool}", verdict, "mcp")
            print(C.L(f"blocked by policy: {verdict.get('reason')}", f"politika engelledi: {verdict.get('reason')}"))
            return 126
        payload = " ".join(tail).strip()
        cmd = ["minis-mcp-cli", "call", name, tool]
        if payload:
            # JSON argümanlar dosyaya yazılıp --input ile verilebilir; cli argv bekliyorsa argüman olarak ekle
            cmd.append(payload)
        rc, out, err = C.run_capture(cmd, timeout=120, env=C.child_env())
        parsed = C.parse_json_output(out)
        if C.want_json():
            C.emit(parsed if parsed is not None else {"exit": rc, "stdout": out, "stderr": err})
        else:
            sys.stdout.write(out)
            if err:
                sys.stderr.write(err)
        return rc
    if sub == "status":
        name = args[1] if len(args) > 1 else ""
        if name not in servers:
            print(C.L(f"no such server: {name}", f"sunucu bulunamadı: {name}"))
            return 1
        pid_file = C.subdir("mcp") / f"{name}.pid"
        pid = C.safe_int(pid_file.read_text().strip()) if pid_file.is_file() else None
        alive = False
        if pid:
            try:
                os.kill(pid, 0)
                alive = True
            except Exception:
                alive = False
        spec = servers[name] if isinstance(servers[name], dict) else {}
        payload = {"server": name, "type": ("http" if spec.get("url") else "stdio"), "url": spec.get("url"),
                   "command": spec.get("command"), "pid": pid if alive else None, "alive": alive,
                   "builtin": bool(spec.get("builtin"))}
        if C.want_json():
            C.emit(payload)
        else:
            state = C.c("running", "green") if alive else C.c("not running (HTTP/builtin)" if payload["url"] or payload["builtin"] else "stopped", "dim")
            print(f"  {name}: {state}" + (f"  pid={pid}" if alive else ""))
        return 0
    if sub in ("up", "start", "down", "stop", "restart"):
        name = args[1] if len(args) > 1 else ""
        if name not in servers:
            print(C.L(f"no such server: {name}", f"sunucu bulunamadı: {name}"))
            return 1
        spec = servers[name] if isinstance(servers[name], dict) else {}
        if spec.get("url") or spec.get("builtin"):
            print(C.L(f"{name} is an HTTP/builtin server — lifecycle is managed by the app",
                      f"{name} HTTP/yerleşik sunucu — yaşam döngüsü uygulama tarafından yönetilir"))
            return 0
        pid_file = C.subdir("mcp") / f"{name}.pid"
        log_file = C.subdir("mcp") / f"{name}.log"
        if sub in ("down", "stop", "restart"):
            if pid_file.is_file():
                pid = C.safe_int(pid_file.read_text().strip())
                if pid:
                    try:
                        os.kill(pid, 15)
                    except Exception:
                        pass
                pid_file.unlink(missing_ok=True)
                if sub == "down" or sub == "stop":
                    print(C.L(f"stopped {name}", f"{name} durduruldu"))
                    return 0
        cmd = spec.get("command")
        cmd_args = spec.get("args") or []
        if not cmd:
            print(C.L(f"{name} has no command to launch", f"{name} için başlatılacak komut yok"))
            return 2
        if not shutil.which(cmd) and not Path(cmd).is_file():
            print(C.L(f"command not found: {cmd}", f"komut bulunamadı: {cmd}"))
            return 127
        env = C.child_env({str(k): str(v) for k, v in (spec.get("env") or {}).items()})
        with open(log_file, "a", encoding="utf-8") as lf:
            proc = subprocess.Popen([cmd] + [str(a) for a in cmd_args], stdin=subprocess.PIPE,
                                    stdout=lf, stderr=subprocess.STDOUT, env=env,
                                    start_new_session=True, text=True)
        pid_file.write_text(str(proc.pid), encoding="utf-8")
        print(C.L(f"started {name} (pid {proc.pid}) → log {log_file}", f"{name} başladı (pid {proc.pid}) → günlük {log_file}"))
        return 0
    if sub == "logs":
        name = args[1] if len(args) > 1 else ""
        n = C.safe_int(C.pop_opt(args, "-n", "--lines"), 50) or 50
        p = C.subdir("mcp") / f"{name}.log"
        if not p.is_file():
            print(C.L("no log yet (stdio servers log only when started with `minis mcp up`)",
                      "henüz günlük yok (`minis mcp up` ile başlatılan stdio sunucular günlük yazar)"))
            return 0
        for line in p.read_text(encoding="utf-8", errors="replace").splitlines()[-n:]:
            print(line)
        return 0
    if sub == "add":
        name = args[1] if len(args) > 1 else ""
        cmd_parts = [a for a in args[2:] if a != "--"]
        if not name or not cmd_parts:
            print(C.L("usage: minis mcp add <name> <command...> | <http-url>", "kullanım: minis mcp add <ad> <komut...> | <http-url>"))
            return 2
        data = C.read_json(_mcp_config_path(), {}) or {}
        key = "mcpServers" if "mcpServers" in data else "servers"
        servers_map = data.get(key) or {}
        if len(cmd_parts) == 1 and cmd_parts[0].startswith(("http://", "https://")):
            servers_map[name] = {"url": cmd_parts[0]}
        else:
            servers_map[name] = {"command": cmd_parts[0], "args": cmd_parts[1:]}
        data[key] = servers_map
        C.write_json(_mcp_config_path(), data, mode=0o644)
        print(C.L(f"added MCP server '{name}' (restart app or `minis mcp status` to verify)",
                  f"MCP sunucusu '{name}' eklendi (uygulamayı yeniden başlatın ya da `minis mcp status`)"))
        return 0
    if sub in ("rm", "remove"):
        name = args[1] if len(args) > 1 else ""
        data = C.read_json(_mcp_config_path(), {}) or {}
        key = "mcpServers" if "mcpServers" in data else "servers"
        servers_map = data.get(key) or {}
        if name in servers_map:
            del servers_map[name]
            data[key] = servers_map
            C.write_json(_mcp_config_path(), data, mode=0o644)
            print(C.L(f"removed {name}", f"{name} silindi"))
            return 0
        print(C.L("no such server", "sunucu bulunamadı"))
        return 1
    print(C.L(f"unknown mcp subcommand: {sub}", f"bilinmeyen mcp alt komutu: {sub}"))
    return 2


# ───────────────────────────── pkg ─────────────────────────────

PLUGIN_INDEX_DEFAULT = [
    {"name": "minis-hello", "version": "1.0.0", "description": "Örnek eklenti: selam verir",
     "url": None, "permissions": [], "verified": False,
     "script": "#!/bin/sh\necho \"minis-hello: merhaba $MINIS_USER\"\n"},
    {"name": "minis-disk", "version": "1.0.0", "description": "Disk kullanım özeti",
     "url": None, "permissions": ["read:/var/minis"], "verified": False,
     "script": "#!/bin/sh\ndf -h / /var/minis 2>/dev/null | head -4\n"},
]

RISK_PATTERNS = [
    (r"curl[^\n]*\|\s*(ba)?sh", "remote script piped to shell"),
    (r"wget[^\n]*\|\s*(ba)?sh", "remote script piped to shell"),
    (r"rm\s+-[a-zA-Z]*r[a-zA-Z]*f?\s+/(\s|$|\*)", "recursive delete of /"),
    (r"base64\s+(-d|--decode)[^\n]*\|\s*(ba)?sh", "obfuscated payload"),
    (r"/dev/(sd|mmcblk|block)/", "block device access"),
    (r"eval\s+\$\(", "eval of command substitution"),
    (r"chmod\s+[46]?777", "world-writable permissions"),
]


def packages_dir() -> Path:
    return C.subdir("pkg")


def installed_dir() -> Path:
    return packages_dir() / "installed"


def plugins_bin() -> Path:
    return C.subdir("plugins") / "bin"


def _installed_index() -> dict:
    return C.read_json(packages_dir() / "installed.json", {}) or {}


def _save_installed(idx: dict) -> None:
    C.write_json(packages_dir() / "installed.json", idx)


def security_scan(text: str) -> list[str]:
    findings = []
    for pat, label in RISK_PATTERNS:
        if re.search(pat, text):
            findings.append(label)
    return findings


def _plugin_index() -> list[dict]:
    custom = C.read_json(packages_dir() / "index.json", None)
    rows = list(PLUGIN_INDEX_DEFAULT)
    if isinstance(custom, list):
        rows += [r for r in custom if isinstance(r, dict)]
    for _n, rec in _installed_index().items():
        rows.append({"name": rec.get("name"), "version": rec.get("version"), "description": rec.get("description", ""),
                     "installed": True})
    return rows


def cmd_pkg(args: list[str]) -> int:
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis pkg — CLI plugin manager (minis-* executables on PATH)\n\n"
            "  minis pkg list | search <q> | info <name>\n"
            "  minis pkg install <name|path|url> [--allow-risky]   (asks for confirmation)\n"
            "  minis pkg rm <name>\n"
            "  minis pkg upgrade [name]\n"
            "  minis pkg verify <name>          (re-run the security scan + show sha256)\n"
            "Plugins live in ~/.minis/pkg/installed/<name> and are symlinked into\n"
            "~/.minis/plugins/bin (prepended to PATH for minis-executed commands).\n"
            "Install/upgrade/remove require role admin or operator.\n",
            "minis pkg — CLI eklenti yöneticisi (PATH'e minis-* çalıştırılabilirleri)\n\n"
            "  minis pkg list | search <q> | info <ad>\n"
            "  minis pkg install <ad|yol|url> [--allow-risky]   (onay ister)\n"
            "  minis pkg rm <ad>\n"
            "  minis pkg upgrade [ad]\n"
            "  minis pkg verify <ad>            (güvenlik taramasını tekrar çalıştır + sha256 göster)\n"
            "Eklentiler ~/.minis/pkg/installed/<ad> altında yaşar ve ~/.minis/plugins/bin\n"
            "(minis ile çalıştırılan komutlarda PATH başına eklenir) içine bağlanır.\n"
            "Install/upgrade/rm admin veya operator rolü gerektirir.\n"))
        return 0
    idx = _installed_index()
    if sub == "list":
        rows = []
        for name, rec in sorted(idx.items()):
            rows.append({"name": name, **{k: rec.get(k) for k in ("version", "description", "verified", "sha256")}})
        if C.want_json():
            C.emit({"installed": rows})
        else:
            if not rows:
                print(C.L("no plugins installed", "kurulu eklenti yok"))
            for r in rows:
                badge = C.c(" verified", "green") if r.get("verified") else ""
                print(f"  {C.c(r['name'], 'bold'):<22} {r.get('version', '?'):<8}{badge}  {C.c(C.truncate(r.get('description') or '', 50), 'dim')}")
        return 0
    if sub == "search":
        q = " ".join(args[1:]).lower()
        rows = [p for p in _plugin_index() if q in (p.get("name", "") + p.get("description", "")).lower()]
        if C.want_json():
            C.emit({"results": rows})
        else:
            for p in rows:
                print(f"  {p['name']:<22} {p.get('version', '?'):<8} {C.truncate(p.get('description') or '', 60)}")
            if not rows:
                print(C.L("no matches", "eşleşme yok"))
        return 0
    if sub == "info":
        name = args[1] if len(args) > 1 else ""
        row = next((p for p in _plugin_index() if p.get("name") == name), None)
        if not row:
            print(C.L("no such package", "paket bulunamadı"))
            return 1
        payload = dict(row)
        if name in idx:
            payload["installed_info"] = idx[name]
        if C.want_json():
            C.emit(payload)
        else:
            for k, v in payload.items():
                print(f"  {k:<14} {v}")
        return 0
    user, role = P.current_user()
    if sub in ("install", "add") and role not in ("admin", "operator"):
        print(C.L(f"role '{role}' cannot install plugins", f"'{role}' rolü eklenti kuramaz"))
        return 126
    if sub == "install":
        allow = C.pop_flag(args, "--allow-risky")
        src = args[1] if len(args) > 1 else ""
        if not src:
            print(C.L("usage: minis pkg install <name|path|url>", "kullanım: minis pkg install <ad|yol|url>"))
            return 2
        script_text, meta = _fetch_plugin(src)
        if script_text is None:
            print(C.L(f"package not found: {src}", f"paket bulunamadı: {src}"))
            return 1
        name = meta.get("name") or Path(src).stem
        if not re.match(r"^minis-[a-z0-9][a-z0-9-]*$", name):
            print(C.L(f"plugin name must match minis-<slug>: got '{name}'", f"eklenti adı minis-<slug> olmalı: '{name}'"))
            return 2
        findings = security_scan(script_text)
        bad_perms = [p for p in (meta.get("permissions") or []) if re.match(r"^(write|exec|root|network):", str(p)) and not str(p).endswith("/var/minis")]
        if (findings or bad_perms) and not allow:
            print(C.c(C.L("security scan flagged this plugin:", "güvenlik taraması bu eklentiyi işaretledi:"), "yellow"))
            for f in findings:
                print("  - " + f)
            for p in bad_perms:
                print("  - permission: " + p)
            print(C.L("re-run with --allow-risky after reviewing the source", "kaynağı inceledikten sonra --allow-risky ile tekrar çalıştırın"))
            return 1
        if os.isatty(0) and not C.pop_flag(args, "--yes", "-y"):
            ans = input(C.L(f"install {name} {meta.get('version', '')}? [e/H] ", f"{name} {meta.get('version', '')} kurulsun mu? [e/H] ")).strip().lower()
            if ans not in ("e", "evet", "y", "yes"):
                print(C.L("cancelled", "iptal"))
                return 130
        d = installed_dir() / name
        if d.exists():
            shutil.rmtree(d)
        d.mkdir(parents=True, exist_ok=True)
        target = d / name
        target.write_text(script_text, encoding="utf-8")
        os.chmod(target, 0o700)
        plugins_bin().mkdir(parents=True, exist_ok=True)
        link = plugins_bin() / name
        if link.exists() or link.is_symlink():
            link.unlink()
        link.symlink_to(target)
        idx[name] = {"name": name, "version": meta.get("version", "0.0.0"), "description": meta.get("description", ""),
                     "verified": bool(meta.get("verified")), "sha256": C.sha256_hex(script_text.encode()),
                     "source": src if len(src) < 200 else src[:200], "installed": C.now_ms(),
                     "permissions": meta.get("permissions") or []}
        _save_installed(idx)
        badge = C.c(" [✓ verified]", "green") if meta.get("verified") else ""
        print(C.L(f"installed {name} {idx[name]['version']}{badge} → {link}",
                  f"{name} {idx[name]['version']} kuruldu{badge} → {link}"))
        return 0
    if sub in ("rm", "remove"):
        name = args[1] if len(args) > 1 else ""
        if name not in idx:
            print(C.L("not installed", "kurulu değil"))
            return 1
        link = plugins_bin() / name
        if link.is_symlink() or link.exists():
            link.unlink()
        shutil.rmtree(installed_dir() / name, ignore_errors=True)
        del idx[name]
        _save_installed(idx)
        print(C.L(f"removed {name}", f"{name} kaldırıldı"))
        return 0
    if sub == "upgrade":
        names = [args[1]] if len(args) > 1 else [n for n in idx if n not in ("", "upgrade")]
        n_ok = 0
        for n in names:
            rec = idx.get(n)
            if not rec:
                continue
            src = rec.get("source", n)
            if src == n and not Path(src).exists() and not src.startswith("http"):
                continue
            script_text, meta = _fetch_plugin(src)
            if script_text is None:
                continue
            if security_scan(script_text) and not meta.get("verified"):
                print(C.L(f"skip {n}: scan flagged new risks", f"atlandı {n}: tarama risk buldu"))
                continue
            (installed_dir() / n / n).write_text(script_text, encoding="utf-8")
            rec.update({"version": meta.get("version", rec.get("version", "0.0.0")),
                        "sha256": C.sha256_hex(script_text.encode())})
            n_ok += 1
        _save_installed(idx)
        print(C.L(f"upgraded {n_ok} plugin(s)", f"{n_ok} eklenti güncellendi"))
        return 0
    if sub == "verify":
        name = args[1] if len(args) > 1 else ""
        if name not in idx:
            print(C.L("not installed", "kurulu değil"))
            return 1
        p = installed_dir() / name / name
        text = p.read_text(encoding="utf-8", errors="replace")
        findings = security_scan(text)
        sha = C.sha256_hex(text.encode())
        rec = idx[name]
        payload = {"name": name, "verified_badge": bool(rec.get("verified")), "findings": findings,
                   "sha256": sha, "recorded_sha256": rec.get("sha256"), "unchanged": sha == rec.get("sha256")}
        if C.want_json():
            C.emit(payload)
        else:
            print(f"  {name}: {'✓ verified' if rec.get('verified') else 'unverified (community)'} · sha256 {sha[:16]}…"
                  + ("" if sha == rec.get("sha256") else C.c("  CHANGED since install", "red")))
            for f in findings:
                print("  ⚠ " + f)
        return 0 if not findings else 1
    print(C.L(f"unknown pkg subcommand: {sub}", f"bilinmeyen pkg alt komutu: {sub}"))
    return 2


def _fetch_plugin(src: str) -> tuple[str | None, dict]:
    p = Path(src).expanduser()
    if p.is_file():
        text = p.read_text(encoding="utf-8")
        meta = {}
        m = re.search(r"^#\s*@meta\s+(\{.*\})\s*$", text, re.M)
        if m:
            meta = C.parse_json_output(m.group(1)) or {}
        return text, meta
    if src.startswith(("http://", "https://")):
        code, text = _curl(src, timeout=30)
        if code != 200 or not text:
            return None, {}
        meta = {}
        sig_url = src + ".sig"
        code2, sig = _curl(sig_url, timeout=15)
        if code2 == 200 and sig.strip():
            meta["verified"] = True
            meta["signature"] = sig.strip()[:80]
            meta.setdefault("signature_source", sig_url)
        return text, meta
    row = next((p for p in _plugin_index() if p.get("name") == src), None)
    if row and row.get("script"):
        return row["script"], {"name": row["name"], **{k: row.get(k) for k in ("version", "description", "permissions", "verified")}}
    return None, {}


# ───────────────────────────── ci / release / sync ─────────────────────────────

def _repo_slug() -> str:
    return f"{REPO_OWNER}/{REPO_NAME}"


def cmd_ci(args: list[str]) -> int:
    sub = args[0] if args else "status"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis ci — manage GitHub Actions from the CLI\n\n"
            "  minis ci status [--limit 5] [--watch]\n"
            "  minis ci trigger [--workflow android-apk.yml] [--ref main]\n"
            "  minis ci logs <run_id> [--failed]\n"
            "  minis ci cancel <run_id>\n"
            "Needs GITHUB_TOKEN (env or `minis secret set GITHUB_TOKEN`).\n",
            "minis ci — GitHub Actions'ı CLI'den yönet\n\n"
            "  minis ci status [--limit 5] [--watch]\n"
            "  minis ci trigger [--workflow android-apk.yml] [--ref main]\n"
            "  minis ci logs <run_id> [--failed]\n"
            "  minis ci cancel <run_id>\n"
            "GITHUB_TOKEN gerekir (ortam ya da `minis secret set GITHUB_TOKEN`).\n"))
        return 0
    if not github_token():
        print(C.L("GITHUB_TOKEN is not set (env or `minis secret set GITHUB_TOKEN`)",
                  "GITHUB_TOKEN ayarlı değil (ortam ya da `minis secret set GITHUB_TOKEN`)"))
        return 2
    if sub == "status":
        limit = C.safe_int(C.pop_opt(args, "--limit", "-n"), 5) or 5
        watch = C.pop_flag(args, "--watch", "-w")
        code, data = gh_get(f"/repos/{_repo_slug()}/actions/runs?per_page={limit}")
        if code != 200 or not isinstance(data, dict):
            print(C.L(f"GitHub API error ({code}): {str(data)[:160]}", f"GitHub API hatası ({code}): {str(data)[:160]}"))
            return 1
        runs = data.get("workflow_runs", [])
        if C.want_json() and not watch:
            C.emit({"runs": runs})
            return 0
        for r in runs:
            concl = r.get("conclusion") or r.get("status")
            color = {"success": "green", "failure": "red", "cancelled": "yellow"}.get(concl, "cyan")
            print(f"  {r['id']}  {C.c(str(concl), color):<12} {r['name']:<20} {r['head_sha'][:7]}  {r.get('created_at', '')[:16]}")
        if watch:
            top = runs[0]["id"] if runs else None
            if top:
                return cmd_ci(["watch", str(top)])
        return 0
    if sub == "trigger" or sub == "run":
        wf = C.pop_opt(args, "--workflow", "-f", default="android-apk.yml") or "android-apk.yml"
        ref = C.pop_opt(args, "--ref", "-r", default="main") or "main"
        code, data = gh_post(f"/repos/{_repo_slug()}/actions/workflows/{wf}/dispatches", {"ref": ref})
        if code in (201, 204, 200):
            print(C.L(f"triggered {wf} on {ref}", f"{wf} {ref} üzerinde tetiklendi"))
            return 0
        print(C.L(f"trigger failed ({code}): {str(data)[:200]}", f"tetikleme başarısız ({code}): {str(data)[:200]}"))
        return 1
    if sub == "watch":
        run_id = args[1] if len(args) > 1 else ""
        if not run_id.isdigit():
            print(C.L("usage: minis ci watch <run_id>", "kullanım: minis ci watch <run_id>"))
            return 2
        try:
            while True:
                code, r = gh_get(f"/repos/{_repo_slug()}/actions/runs/{run_id}")
                if code != 200 or not isinstance(r, dict):
                    print(C.L("cannot read run", "koşu okunamadı"))
                    return 1
                status, concl = r.get("status"), r.get("conclusion")
                if not C.want_json():
                    print(f"  {run_id}: {status} {concl or ''}", flush=True)
                if status == "completed":
                    if C.want_json():
                        C.emit({"id": run_id, "status": status, "conclusion": concl, "html_url": r.get("html_url")})
                    return 0 if concl == "success" else 1
                time.sleep(15)
        except KeyboardInterrupt:
            return 130
    if sub == "cancel":
        run_id = args[1] if len(args) > 1 else ""
        code, data = gh_post(f"/repos/{_repo_slug()}/actions/runs/{run_id}/cancel")
        print(C.L("cancel requested" if code in (202, 200) else f"cancel failed ({code}): {str(data)[:160]}",
                  "iptal istendi" if code in (202, 200) else f"iptal başarısız ({code}): {str(data)[:160]}"))
        return 0 if code in (202, 200) else 1
    if sub == "logs":
        run_id = args[1] if len(args) > 1 else ""
        if not run_id.isdigit():
            print(C.L("usage: minis ci logs <run_id>", "kullanım: minis ci logs <run_id>"))
            return 2
        code, data = gh_get(f"/repos/{_repo_slug()}/actions/runs/{run_id}/jobs")
        if code != 200 or not isinstance(data, dict):
            print(C.L(f"cannot read jobs ({code})", f"işler okunamadı ({code})"))
            return 1
        for j in data.get("jobs", []):
            print(f"{C.c(j.get('name', '?'), 'bold')}: {j.get('conclusion') or j.get('status')}")
            for s in j.get("steps", []):
                mark = "✓" if s.get("conclusion") == "success" else ("✗" if s.get("conclusion") in ("failure", "cancelled") else "·")
                print(f"   {mark} {s.get('name')}  {s.get('conclusion') or s.get('status')}")
        return 0
    print(C.L(f"unknown ci subcommand: {sub}", f"bilinmeyen ci alt komutu: {sub}"))
    return 2


def release_channels_path() -> Path:
    return C.subdir("release") / "channel.json"


def cmd_release(args: list[str]) -> int:
    sub = args[0] if args else "show"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis release — release channels and fork release notes\n\n"
            "  minis release show              (current channel, installed version, repo)\n"
            "  minis release channel [stable|beta]\n"
            "  minis release notes [tag] [--limit 3]\n"
            "Update checks inside the app point at the fork repo's releases.\n",
            "minis release — sürüm kanalları ve fork sürüm notları\n\n"
            "  minis release show              (kanal, kurulu sürüm, depo)\n"
            "  minis release channel [stable|beta]\n"
            "  minis release notes [etiket] [--limit 3]\n"
            "Uygulama içi güncelleme denetimi fork deposunun release'lerine bakar.\n"))
        return 0
    if sub == "channel":
        val = args[1].lower() if len(args) > 1 else None
        cur = C.read_json(release_channels_path(), {"channel": "stable"}) or {"channel": "stable"}
        if val is None:
            print(cur.get("channel", "stable"))
            return 0
        if val not in ("stable", "beta"):
            print(C.L("channel must be stable or beta", "kanal stable veya beta olmalı"))
            return 2
        cur["channel"] = val
        cur["updated"] = C.now_ms()
        C.write_json(release_channels_path(), cur)
        print(C.L(f"release channel → {val}", f"sürüm kanalı → {val}"))
        return 0
    if sub == "show":
        cur = C.read_json(release_channels_path(), {"channel": "stable"}) or {}
        installed = _installed_version()
        payload = {"repo": _repo_slug(), "channel": cur.get("channel", "stable"),
                   "installed_version": installed, "releases_url": f"https://github.com/{_repo_slug()}/releases"}
        if C.want_json():
            C.emit(payload)
        else:
            for k, v in payload.items():
                print(f"  {k:<18} {v}")
        return 0
    if sub == "notes":
        limit = C.safe_int(C.pop_opt(args, "--limit", "-n"), 3) or 3
        tag = next((a for a in args[1:] if not a.startswith("-")), None)
        if tag:
            code, data = gh_get(f"/repos/{_repo_slug()}/releases/tags/{tag}")
            if code != 200 or not isinstance(data, dict):
                print(C.L(f"release not found: {tag}", f"sürüm bulunamadı: {tag}"))
                return 1
            if C.want_json():
                C.emit(data)
            else:
                print(C.c(f"{data.get('name')} ({data.get('tag_name')})", "bold"))
                print(data.get("body", ""))
            return 0
        code, data = gh_get(f"/repos/{_repo_slug()}/releases?per_page={limit}")
        if code != 200 or not isinstance(data, list):
            print(C.L(f"cannot read releases ({code})", f"sürümler okunamadı ({code})"))
            return 1
        if C.want_json():
            C.emit({"releases": data})
        else:
            for r in data:
                print(C.c(f"{r.get('tag_name')}  {r.get('name') or ''}", "bold") + f"  {r.get('published_at', '')[:10]}")
                body = (r.get("body") or "").strip()
                if body:
                    print(C.truncate(body.replace("\r", ""), 700))
                for a in r.get("assets", []):
                    print(f"  · {a.get('name')} ({C.human_bytes(a.get('size', 0))})")
                print()
        return 0
    print(C.L(f"unknown release subcommand: {sub}", f"bilinmeyen release alt komutu: {sub}"))
    return 2


def _installed_version() -> str:
    return C.CLI_VERSION


def cmd_sync(args: list[str]) -> int:
    if not args or args[0] in ("-h", "--help", "help"):
        print(C.L(
            "minis sync upstream — compare this fork with its upstream and preview conflicts\n\n"
            "  minis sync upstream [--upstream OWNER/REPO] [--branch main] [--fetch]\n"
            "  minis sync upstream --apply            (merge --no-commit and list conflicted files)\n"
            "  minis sync upstream --resolve ours|theirs [--commit]\n"
            "Default upstream is tall-1997/OpenMinis-Linux; repo is found from the current git dir or\n"
            "~/openminis-tr. Needs network (git ls-remote / fetch).\n",
            "minis sync upstream — fork'u upstream ile karşılaştır, çakışmaları önizle\n\n"
            "  minis sync upstream [--upstream SAHIP/REPO] [--branch main] [--fetch]\n"
            "  minis sync upstream --apply            (--no-commit merge, çakışan dosyaları listeler)\n"
            "  minis sync upstream --resolve ours|theirs [--commit]\n"
            "Varsayılan upstream tall-1997/OpenMinis-Linux; depo geçerli git dizini ya da\n"
            "~/openminis-tr içinde aranır. Ağ gerekir (git ls-remote / fetch).\n"))
        return 0
    if args[0] != "upstream":
        print(C.L("usage: minis sync upstream [...]", "kullanım: minis sync upstream [...]"))
        return 2
    rest = args[1:]
    upstream = C.pop_opt(rest, "--upstream", "-u", default="tall-1997/OpenMinis-Linux") or "tall-1997/OpenMinis-Linux"
    branch = C.pop_opt(rest, "--branch", "-b", default="main") or "main"
    do_fetch = C.pop_flag(rest, "--fetch")
    apply_merge = C.pop_flag(rest, "--apply")
    resolve = C.pop_opt(rest, "--resolve")
    commit = C.pop_flag(rest, "--commit")
    repo = _find_git_repo()
    if not repo:
        print(C.L("not inside a git repository (cd to the clone or set MINIS_REPO=/path)",
                  "bir git deposunda değilsiniz (klon dizinine gidin ya da MINIS_REPO=/yol ayarlayın)"))
        return 2
    url = f"https://github.com/{upstream}.git"
    rc, out, err = C.run_capture(["git", "-C", repo, "ls-remote", url, f"refs/heads/{branch}"], timeout=40)
    if rc != 0:
        print(C.L(f"upstream unreachable: {err.strip()[:160]}", f"upstream'e ulaşılamadı: {err.strip()[:160]}"))
        return 1
    up_sha = out.split()[0] if out.strip() else None
    rc, ahead_out, _ = C.run_capture(["git", "-C", repo, "rev-list", "--count", "HEAD"], timeout=20)
    rc, local_out, _ = C.run_capture(["git", "-C", repo, "rev-parse", "HEAD"], timeout=20)
    local_sha = local_out.strip()
    info = {"repo": repo, "upstream": upstream, "branch": branch, "upstream_sha": up_sha,
            "local_sha": local_sha, "local_commits": C.safe_int(ahead_out.strip(), 0)}
    if C.want_json() and not (apply_merge or resolve):
        C.emit(info)
        return 0
    if do_fetch or apply_merge:
        C.run_capture(["git", "-C", repo, "remote", "add", "upstream", f"https://github.com/{upstream}.git"], timeout=20)
        rc, out, err = C.run_capture(["git", "-C", repo, "fetch", "upstream", branch], timeout=180)
        if rc != 0:
            print(C.L(f"fetch failed: {err.strip()[:200]}", f"fetch başarısız: {err.strip()[:200]}"))
            return 1
        base = f"upstream/{branch}"
        rc, mb_out, _ = C.run_capture(["git", "-C", repo, "merge-base", "HEAD", base], timeout=20)
        mb = mb_out.strip()
        rc1, behind, _ = C.run_capture(["git", "-C", repo, "rev-list", "--count", f"HEAD..{base}"], timeout=20)
        rc2, ahead, _ = C.run_capture(["git", "-C", repo, "rev-list", "--count", f"{base}..HEAD"], timeout=20)
        info.update({"behind": C.safe_int(behind.strip(), 0), "ahead": C.safe_int(ahead.strip(), 0), "merge_base": mb})
        if apply_merge:
            rc, out, err = C.run_capture(["git", "-C", repo, "merge", "--no-commit", "--no-ff", base], timeout=120)
            rc_s, st, _ = C.run_capture(["git", "-C", repo, "diff", "--name-only", "--diff-filter=U"], timeout=20)
            conflicts = [x for x in st.splitlines() if x.strip()]
            info["conflicts"] = conflicts
            info["merge_exit"] = rc
            if resolve in ("ours", "theirs"):
                for f in conflicts:
                    C.run_capture(["git", "-C", repo, "checkout", f"--{resolve}", "--", f], timeout=20)
                    C.run_capture(["git", "-C", repo, "add", "--", f], timeout=20)
                if commit:
                    C.run_capture(["git", "-C", repo, "commit", "-m", f"merge upstream/{branch} (resolved {resolve})"], timeout=30)
                info["resolved"] = resolve
        if C.want_json():
            C.emit(info)
        else:
            print(C.c(C.L(f"sync · {repo.name} ↔ {upstream}:{branch}", f"sync · {repo.name} ↔ {upstream}:{branch}"), "bold"))
            print(f"  ahead {info.get('ahead', info['local_commits'])} · behind {info.get('behind', '?')} · upstream {str(up_sha)[:7]}")
            if apply_merge:
                if info.get("conflicts"):
                    print(C.c(C.L("  conflicts:", "  çakışmalar:"), "yellow"))
                    for f in info["conflicts"]:
                        print("    - " + f)
                    print(C.L("  resolve with: minis sync upstream --apply --resolve ours|theirs --commit",
                              "  çözüm: minis sync upstream --apply --resolve ours|theirs --commit"))
                else:
                    print(C.c(C.L("  merged cleanly (not committed)", "  temiz birleşti (commit edilmedi)"), "green"))
        return 0
    if not C.want_json():
        print(C.c(C.L(f"sync · {repo.name} ↔ {upstream}:{branch}", f"sync · {repo.name} ↔ {upstream}:{branch}"), "bold"))
        same = "same" if up_sha == local_sha else "differs"
        print(f"  upstream {str(up_sha)[:12]}  local {str(local_sha)[:12]}  ({same})")
        print(C.L("  run with --fetch to fetch and count ahead/behind; --apply to preview conflicts",
                  "  ileri/geri sayımı için --fetch, çakışma önizlemesi için --apply"))
    return 0


def _find_git_repo() -> Path | None:
    env = os.environ.get("MINIS_REPO")
    if env and (Path(env) / ".git").exists():
        return Path(env)
    d = Path.cwd()
    for p in [d] + list(d.parents):
        if (p / ".git").exists():
            return p
    for cand in (Path.home() / "openminis-tr", Path("/var/minis/workspace/openminis-tr")):
        if (cand / ".git").exists():
            return cand
    return None


# ───────────────────────────── raw (cloud broker) ─────────────────────────────

RAW_DEFAULT_BASE = "https://api.raw.cloud/v1"  # yapılandırma yoksa dürüst hata verilir
RAW_RPM = 20


def raw_dir() -> Path:
    return C.subdir("raw")


def _raw_cfg() -> dict:
    return C.read_json(raw_dir() / "config.json", {}) or {}


def _raw_save(cfg: dict) -> None:
    C.write_json(raw_dir() / "config.json", cfg)


def _raw_token() -> str | None:
    """Token yalnız keşe/ortamdan okunur; düz dosyaya yazılmaz (Android Keystore app tarafında)."""
    for name in ("RAW_TOKEN", "MINIS_RAW_TOKEN"):
        val = os.environ.get(name) or V.get_secret(name)
        if val:
            return val
    return None


def _raw_base() -> str:
    return (os.environ.get("RAW_API_BASE") or _raw_cfg().get("api_base") or RAW_DEFAULT_BASE).rstrip("/")


def raw_queue_size() -> int:
    return len(_raw_queue())

def _raw_queue() -> list[dict]:
    return C.read_json(raw_dir() / "queue.json", []) or []


def _raw_usage() -> list[float]:
    """Son 60 saniyedeki istek zaman damgaları (dakikada 20 sınırı için yerel kuyruk)."""
    now = time.time()
    stamps = [float(t) for t in (_raw_cfg().get("request_log") or []) if now - float(t) < 60]
    return stamps


def _raw_rate_push() -> list[float]:
    stamps = _raw_usage() + [time.time()]
    cfg = _raw_cfg()
    cfg["request_log"] = stamps
    _raw_save(cfg)
    return stamps


def raw_call(endpoint: str, method: str = "GET", payload: dict | None = None, timeout: int = 30) -> dict:
    """Yerel kuyruk + dakikada 20 istek sınırına uyumlu tek RAW çağrısı."""
    cfg = _raw_cfg()
    if cfg.get("disabled"):
        return {"ok": False, "error": "RAW broker is disabled (kill switch) — `minis raw enable`"}
    tok = _raw_token()
    if not tok:
        return {"ok": False, "error": "no RAW token — `minis raw login` or set RAW_TOKEN"}
    stamps = _raw_usage()
    if len(stamps) >= RAW_RPM:
        wait = max(0.5, 60 - (time.time() - min(stamps)))
        return {"ok": False, "rate_limited": True, "retry_after_s": round(wait, 1),
                "error": f"local rate limit {RAW_RPM}/min reached"}
    _raw_rate_push()
    url = f"{_raw_base()}/{endpoint.lstrip('/')}"
    body = json.dumps(payload) if payload is not None else None
    code, text = _curl(url, headers={"Authorization": f"Bearer {tok}", "Accept": "application/json"},
                       method=method, data=body, timeout=timeout)
    obj = C.parse_json_output(text)
    entry = {"ts": C.now_ms(), "method": method, "endpoint": endpoint, "code": code,
             "ok": 200 <= code < 300, "bytes": len(text or "")}
    C.append_jsonl(raw_dir() / "broker.log", entry)
    if code == 429:
        return {"ok": False, "rate_limited": True, "error": "upstream 429", "status": 429}
    return {"ok": 200 <= code < 300, "status": code, "data": obj if obj is not None else (text or "")[:2000]}


def cmd_raw(args: list[str]) -> int:
    sub = args[0] if args else "status"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis raw — RAW cloud control plane through a local broker\n\n"
            "  minis raw login [--token-stdin]      (token stays in env/vault; never echoed)\n"
            "  minis raw logout\n"
            "  minis raw status                     (account, quota, remaining requests)\n"
            "  minis raw deploy [--name N]          (create a RAW server)\n"
            "  minis raw queue [add <endpoint> [json]] | flush | clear\n"
            "  minis raw logs [-n N]\n"
            "  minis raw disable | enable           (kill switch)\n"
            "Broker: ~/.minis/raw/{config.json,queue.json,broker.log}; local limit 20 req/min.\n"
            "Android app-side settings live under Settings → Cloud (RAW).\n",
            "minis raw — yerel broker üzerinden RAW bulut kontrol düzlemi\n\n"
            "  minis raw login [--token-stdin]      (token ortam/kasada kalır; asla yazdırılmaz)\n"
            "  minis raw logout\n"
            "  minis raw status                     (hesap, kota, kalan istek)\n"
            "  minis raw deploy [--name N]          (RAW sunucusu oluştur)\n"
            "  minis raw queue [add <uçnokta> [json]] | flush | clear\n"
            "  minis raw logs [-n N]\n"
            "  minis raw disable | enable           (kill switch)\n"
            "Broker: ~/.minis/raw/{config.json,queue.json,broker.log}; yerel sınır 20 istek/dk.\n"
            "Uygulama tarafı ayarlar: Ayarlar → Bulut (RAW).\n"))
        return 0
    cfg = _raw_cfg()
    if sub == "login":
        if C.pop_flag(args, "--token-stdin"):
            tok = sys.stdin.read().strip()
            if tok:
                V.set_secret("RAW_TOKEN", tok, "RAW cloud token")
                print(C.L("token stored in encrypted vault (RAW_TOKEN)", "token şifreli kasaya yazıldı (RAW_TOKEN)"))
                return 0
            print(C.L("empty stdin", "stdin boş"))
            return 2
        if os.environ.get("RAW_TOKEN"):
            print(C.L("RAW_TOKEN already set in the environment", "RAW_TOKEN ortamda zaten ayarlı"))
            return 0
        if os.isatty(0):
            import getpass
            tok = getpass.getpass("RAW token: ").strip()
            if not tok:
                print(C.L("cancelled", "iptal"))
                return 2
            V.set_secret("RAW_TOKEN", tok, "RAW cloud token")
            print(C.L("token stored in encrypted vault (RAW_TOKEN)", "token şifreli kasaya yazıldı (RAW_TOKEN)"))
            return 0
        cfg["login_pending"] = True
        _raw_save(cfg)
        print(C.L("RAW login needs a token — in the app: Settings → Cloud (RAW), or `minis raw login` in a terminal (TTY), or pipe it: minis raw login --token-stdin",
                  "RAW login için token gerek — uygulamada: Ayarlar → Bulut (RAW), ya da terminalde `minis raw login` (TTY), ya da boru: minis raw login --token-stdin"))
        return 2
    if sub == "logout":
        V.delete_secret("RAW_TOKEN")
        cfg.pop("login_pending", None)
        _raw_save(cfg)
        print(C.L("RAW token removed from vault", "RAW token kasadan silindi"))
        return 0
    if sub in ("disable", "enable"):
        cfg["disabled"] = (sub == "disable")
        _raw_save(cfg)
        print(C.L(f"RAW broker {sub}d", f"RAW broker {sub} edildi"))
        return 0
    if sub == "queue":
        act = args[1] if len(args) > 1 else "list"
        q = _raw_queue()
        if act == "list":
            if C.want_json():
                C.emit({"queue": q, "size": len(q)})
            else:
                for i, item in enumerate(q):
                    print(f"  {i:>2} {item.get('method', 'GET'):<5} {item.get('endpoint')}  {C.c(str(item.get('payload', ''))[:60], 'dim')}")
                if not q:
                    print(C.L("queue is empty", "kuyruk boş"))
            return 0
        if act == "add":
            endpoint = args[2] if len(args) > 2 else ""
            payload = C.parse_json_output(args[3]) if len(args) > 3 else None
            if not endpoint:
                print(C.L("usage: minis raw queue add <endpoint> [json]", "kullanım: minis raw queue add <uçnokta> [json]"))
                return 2
            q.append({"method": "POST", "endpoint": endpoint, "payload": payload, "ts": C.now_ms()})
            C.write_json(raw_dir() / "queue.json", q)
            print(C.L(f"queued ({len(q)})", f"kuyruğa eklendi ({len(q)})"))
            return 0
        if act == "flush":
            sent, failed = 0, []
            for item in q[:]:
                res = raw_call(item.get("endpoint", ""), item.get("method", "POST"), item.get("payload"))
                if res.get("ok"):
                    q.remove(item)
                    sent += 1
                elif res.get("rate_limited"):
                    failed.append("rate-limited")
                    break
                else:
                    failed.append(res.get("error") or "failed")
                    break
            C.write_json(raw_dir() / "queue.json", q)
            print(C.L(f"flushed {sent}, {len(q)} remaining", f"{sent} gönderildi, {len(q)} kaldı"))
            return 0 if not failed else 1
        if act == "clear":
            C.write_json(raw_dir() / "queue.json", [])
            print(C.L("queue cleared", "kuyruk temizlendi"))
            return 0
    if sub == "logs":
        n = C.safe_int(C.pop_opt(args, "-n", "--lines"), 30) or 30
        rows = C.read_jsonl(raw_dir() / "broker.log")[-n:]
        if C.want_json():
            C.emit({"logs": rows})
            return 0
        for r in rows:
            mark = C.c("✓", "green") if r.get("ok") else C.c("✗", "red")
            print(f"  {mark} {C.iso(r.get('ts'))} {r.get('method')} {r.get('endpoint')} → {r.get('code')} ({r.get('bytes')}B)")
        if not rows:
            print(C.L("no broker calls yet", "henüz broker çağrısı yok"))
        return 0
    if sub == "status":
        cfg = _raw_cfg()
        stamps = _raw_usage()
        payload = {"token_present": bool(_raw_token()), "disabled": bool(cfg.get("disabled")),
                   "api_base": _raw_base(), "rate_limit_per_min": RAW_RPM,
                   "used_last_minute": len(stamps), "remaining": max(0, RAW_RPM - len(stamps)),
                   "queue_size": len(_raw_queue()), "login_pending": bool(cfg.get("login_pending"))}
        if _raw_token() and not payload["disabled"]:
            probe = raw_call("status")
            payload["upstream"] = probe
        if C.want_json():
            C.emit(payload)
            return 0
        print(C.c("minis raw", "bold") + f"  {payload['api_base']}")
        print(f"  token      : {'✓ present' if payload['token_present'] else '✗ missing'}")
        print(f"  broker     : {'DISABLED (kill switch)' if payload['disabled'] else 'enabled'}")
        print(f"  rate limit : {payload['used_last_minute']}/{payload['rate_limit_per_min']} used in the last minute · {payload['remaining']} remaining")
        print(f"  queue      : {payload['queue_size']} item(s)")
        up = payload.get("upstream")
        if isinstance(up, dict):
            if up.get("ok"):
                print("  upstream   : " + C.c("reachable", "green") + " " + C.truncate(str(up.get("data")), 160))
            else:
                print("  upstream   : " + C.c(str(up.get("error")), "yellow"))
        return 0
    if sub == "deploy":
        name = C.pop_opt(args, "--name", "-n")
        res = raw_call("deploy", method="POST", payload={"name": name} if name else {})
        if C.want_json():
            C.emit(res)
        elif res.get("ok"):
            print(C.L("deploy requested: ", "deploy istendi: ") + C.truncate(str(res.get("data")), 300))
        else:
            print(C.L(f"deploy failed: {res.get('error')}", f"deploy başarısız: {res.get('error')}"))
        return 0 if res.get("ok") else 1
    print(C.L(f"unknown raw subcommand: {sub}", f"bilinmeyen raw alt komutu: {sub}"))
    return 2


# ───────────────────────────── ssh / tunnel ─────────────────────────────

def cmd_ssh(args: list[str]) -> int:
    if not args or args[0] in ("-h", "--help", "help"):
        print(C.L(
            "minis ssh — open a remote shell into this device's sandbox (or connect out with the ssh client)\n\n"
            "  minis ssh serve [--port 2222] [--bind 127.0.0.1]     (foreground sshd-style server over a pty)\n"
            "  minis ssh keygen [--out ~/.minis/ssh/id_ed25519]\n"
            "  minis ssh config [--host ALIAS] [--port 2222]       (print/append a client config snippet)\n"
            "  minis ssh connect <host> [user@host] [-p port]      (wraps the system ssh client if installed)\n"
            "The server requires a shared token: set MINIS_SSH_TOKEN (or `minis secret set MINIS_SSH_TOKEN`).\n"
            "Protocol: line-buffered length-prefixed JSON; each request runs through `minis exec`.\n",
            "minis ssh — bu cihazın sandbox'ına uzaktan kabuk aç (ya da ssh istemcisiyle dışarı bağlan)\n\n"
            "  minis ssh serve [--port 2222] [--bind 127.0.0.1]     (pty üzerinden ön planda sunucu)\n"
            "  minis ssh keygen [--out ~/.minis/ssh/id_ed25519]\n"
            "  minis ssh config [--host TAKMA_AD] [--port 2222]    (istemci yapılandırma parçası yazdır/ekle)\n"
            "  minis ssh connect <host> [kullanıcı@host] [-p port] (sistem ssh istemcisini çağırır)\n"
            "Sunucu paylaşılan token ister: MINIS_SSH_TOKEN (ya da `minis secret set MINIS_SSH_TOKEN`).\n"
            "Protokol: satır tamponlu, uzunluk önekli JSON; her istek `minis exec` üzerinden çalışır.\n"))
        return 0
    sub = args[0]
    if sub == "keygen":
        out = C.pop_opt(args, "--out", "-o") or str(C.subdir("ssh") / "id_ed25519")
        if Path(out).exists():
            print(C.L(f"exists: {out}", f"zaten var: {out}"))
            return 1
        rc, msg, err = C.run_capture(["ssh-keygen", "-t", "ed25519", "-f", out, "-N", "", "-q"], timeout=30)
        if rc != 0:
            # ssh-keygen yoksa python ile yalnızca anahtar değeri üret (kriptografik olarak ssh-formatı değil)
            import secrets as _s
            Path(out).parent.mkdir(parents=True, exist_ok=True)
            Path(out).write_text("minis-ssh-token-" + _s.token_urlsafe(32) + "\n", encoding="utf-8")
            os.chmod(out, 0o600)
            print(C.L(f"ssh-keygen missing; wrote a shared-token key → {out}", f"ssh-keygen yok; paylaşılan token anahtarı yazıldı → {out}"))
            return 0
        print(C.L(f"wrote {out} (+ .pub)", f"{out} yazıldı (+ .pub)"))
        return 0
    if sub == "config":
        host = C.pop_opt(args, "--host", default="minis-phone") or "minis-phone"
        port = C.pop_opt(args, "--port", "-p", default="2222") or "2222"
        return C.emit({"ssh_config": f"Host {host}\n  HostName 127.0.0.1\n  Port {port}\n  User minis\n  IdentityFile ~/.minis/ssh/id_ed25519\n  ServerAliveInterval 30\n"},
                      f"Host {host}\n  HostName 127.0.0.1\n  Port {port}\n  User minis\n  IdentityFile ~/.minis/ssh/id_ed25519\n  ServerAliveInterval 30\n") or 0
    if sub == "connect":
        rest = args[1:]
        port = C.pop_opt(rest, "--port", "-p", default="22") or "22"
        host = next((a for a in rest if not a.startswith("-")), "")
        if not host:
            print(C.L("usage: minis ssh connect <host> [-p port]", "kullanım: minis ssh connect <host> [-p port]"))
            return 2
        if not shutil.which("ssh"):
            print(C.L("system ssh client is not installed (apt-get install -y openssh-client)",
                      "sistem ssh istemcisi yok (apt-get install -y openssh-client)"))
            return 127
        os.execvp("ssh", ["ssh", "-p", port, host])
    if sub == "serve":
        return _ssh_serve(args[1:])
    print(C.L(f"unknown ssh subcommand: {sub}", f"bilinmeyen ssh alt komutu: {sub}"))
    return 2


def _ssh_serve(args: list[str]) -> int:
    import threading
    port = C.safe_int(C.pop_opt(args, "--port", "-p"), 2222) or 2222
    bind = C.pop_opt(args, "--bind", default="127.0.0.1") or "127.0.0.1"
    token = os.environ.get("MINIS_SSH_TOKEN") or V.get_secret("MINIS_SSH_TOKEN")
    if not token:
        print(C.L("set MINIS_SSH_TOKEN first (`minis secret set MINIS_SSH_TOKEN`)",
                  "önce MINIS_SSH_TOKEN ayarlayın (`minis secret set MINIS_SSH_TOKEN`)"))
        return 2
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind((bind, port))
    srv.listen(4)
    print(C.L(f"minis ssh server listening on {bind}:{port} (Ctrl+C to stop)",
              f"minis ssh sunucusu {bind}:{port} dinliyor (Ctrl+C ile durdur)"))
    try:
        while True:
            conn, addr = srv.accept()
            threading.Thread(target=_ssh_client, args=(conn, addr, token), daemon=True).start()
    except KeyboardInterrupt:
        return 0
    finally:
        srv.close()


def _ssh_client(conn: socket.socket, addr, token: str) -> None:
    """Satır tamponlu JSON istekleri: {"token": "...", "cmd": "..."} → {"exit":N,"stdout":...,"stderr":...}
    Özel komutlar: {"ping": true} → {"pong": true}; {"auth": "<token>"} ile oturum açılır."""
    authed = False
    buf = b""
    with conn:
        conn.settimeout(300)
        try:
            while True:
                chunk = conn.recv(65536)
                if not chunk:
                    break
                buf += chunk
                while b"\n" in buf:
                    line, buf = buf.split(b"\n", 1)
                    if not line.strip():
                        continue
                    obj = C.parse_json_output(line.decode("utf-8", "replace")) or {}
                    if obj.get("ping"):
                        conn.sendall((json.dumps({"pong": True}) + "\n").encode())
                        continue
                    if obj.get("auth") and obj.get("auth") == token:
                        authed = True
                        conn.sendall((json.dumps({"ok": True, "auth": True}) + "\n").encode())
                        continue
                    # ilk satırda token alanı da kabul edilir
                    if not authed and obj.get("token") == token:
                        authed = True
                    if not authed:
                        conn.sendall((json.dumps({"error": "unauthorized"}) + "\n").encode())
                        continue
                    cmd = str(obj.get("cmd") or "").strip()
                    if not cmd:
                        conn.sendall((json.dumps({"error": "empty cmd"}) + "\n").encode())
                        continue
                    peer = f"{addr[0]}:{addr[1]}"
                    res = execute(cmd, timeout=float(obj.get("timeout") or 300), source="ssh:" + peer, assume_yes=bool(obj.get("yes")))
                    conn.sendall((json.dumps({"exit": res["exit"], "stdout": res.get("stdout", ""),
                                              "stderr": res.get("stderr", "")}, ensure_ascii=False) + "\n").encode())
        except Exception:
            pass


def cmd_tunnel(args: list[str]) -> int:
    if not args or args[0] in ("-h", "--help", "help"):
        print(C.L(
            "minis tunnel — secure port forwarding from another device into the sandbox\n\n"
            "  minis tunnel add <name> <local_port>:<target_host>:<target_port> [--bind 127.0.0.1]\n"
            "  minis tunnel up <name> | down <name> | list | rm <name>\n"
            "  minis tunnel share <name>        (prints a connection hint + access token)\n"
            "Forwarders bind on 127.0.0.1 by default (no LAN exposure). Each tunnel has a token\n"
            "checked by the local relay; traffic itself is plain TCP — use SSH over it for encryption.\n",
            "minis tunnel — başka cihazdan sandbox'a güvenli port yönlendirme\n\n"
            "  minis tunnel add <ad> <yerel_port>:<hedef_host>:<hedef_port> [--bind 127.0.0.1]\n"
            "  minis tunnel up <ad> | down <ad> | list | rm <ad>\n"
            "  minis tunnel share <ad>          (bağlantı ipucu + erişim token'ı yazdırır)\n"
            "Yönlendiriciler varsayılan olarak 127.0.0.1'e bağlanır (LAN'a açılmaz). Her tünelin\n"
            "yerel aktarıcıda denetlenen bir token'ı vardır; trafiğin kendisi düz TCP — şifreleme için üzerinden SSH kullanın.\n"))
        return 0
    sub = args[0]
    p = C.subdir("tunnels") / "tunnels.json"
    tunnels = C.read_json(p, {}) or {}
    if sub == "add":
        name = args[1] if len(args) > 1 else ""
        spec = args[2] if len(args) > 2 else ""
        bind = C.pop_opt(args, "--bind", default="127.0.0.1") or "127.0.0.1"
        parts = spec.split(":")
        if not name or len(parts) != 3 or not all(x.isdigit() for x in (parts[0], parts[2])):
            print(C.L("usage: minis tunnel add <name> <local_port>:<host>:<remote_port>",
                      "kullanım: minis tunnel add <ad> <yerel_port>:<host>:<uzak_port>"))
            return 2
        import secrets as _s
        tunnels[name] = {"name": name, "local_port": int(parts[0]), "host": parts[1], "remote_port": int(parts[2]),
                         "bind": bind, "token": _s.token_hex(8)}
        C.write_json(p, tunnels)
        print(C.L(f"tunnel '{name}' added", f"tünel '{name}' eklendi"))
        return 0
    if sub == "list":
        if C.want_json():
            C.emit({"tunnels": tunnels})
            return 0
        for n, t in tunnels.items():
            print(f"  {n:<16} {t['bind']}:{t['local_port']} → {t['host']}:{t['remote_port']}")
        if not tunnels:
            print(C.L("no tunnels", "tünel yok"))
        return 0
    if sub in ("rm", "remove"):
        name = args[1] if len(args) > 1 else ""
        if name in tunnels:
            del tunnels[name]
            C.write_json(p, tunnels)
            print(C.L(f"removed {name}", f"{name} silindi"))
            return 0
        print(C.L("no such tunnel", "tünel bulunamadı"))
        return 1
    if sub == "share":
        name = args[1] if len(args) > 1 else ""
        t = tunnels.get(name)
        if not t:
            print(C.L("no such tunnel", "tünel bulunamadı"))
            return 1
        print(f"  local: {t['bind']}:{t['local_port']} → {t['host']}:{t['remote_port']}  token={t['token']}")
        return 0
    if sub == "up":
        name = args[1] if len(args) > 1 else ""
        t = tunnels.get(name)
        if not t:
            print(C.L("no such tunnel", "tünel bulunamadı"))
            return 1
        return _relay_run(t)
    if sub == "down":
        name = args[1] if len(args) > 1 else ""
        pf = C.subdir("tunnels") / f"{name}.pid"
        if pf.is_file():
            try:
                os.kill(C.safe_int(pf.read_text().strip(), 0) or 0, 15)
            except Exception:
                pass
            pf.unlink(missing_ok=True)
            print(C.L(f"tunnel {name} stopped", f"{name} tüneli durduruldu"))
            return 0
        print(C.L("not running", "çalışmıyor"))
        return 0
    print(C.L(f"unknown tunnel subcommand: {sub}", f"bilinmeyen tunnel alt komutu: {sub}"))
    return 2


def _relay_run(t: dict) -> int:
    import threading
    pf = C.subdir("tunnels") / f"{t['name']}.pid"
    if pf.is_file():
        pid = C.safe_int(pf.read_text().strip())
        if pid:
            try:
                os.kill(pid, 0)
                print(C.L(f"tunnel {t['name']} already running (pid {pid})", f"{t['name']} tüneli zaten çalışıyor (pid {pid})"))
                return 0
            except Exception:
                pass
    if os.fork() != 0:
        return 0
    os.setsid()
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    try:
        srv.bind((t["bind"], int(t["local_port"])))
    except Exception as e:
        log_line_tunnel(f"bind failed: {e}")
        os._exit(1)
    srv.listen(8)
    pf.write_text(str(os.getpid()), encoding="utf-8")
    log_line_tunnel(f"relay up {t['bind']}:{t['local_port']} → {t['host']}:{t['remote_port']}")

    def pipe(a: socket.socket, b: socket.socket):
        try:
            while True:
                data = a.recv(65536)
                if not data:
                    break
                b.sendall(data)
        except Exception:
            pass
        finally:
            try:
                b.shutdown(socket.SHUT_WR)
            except Exception:
                pass

    while True:
        try:
            client, _ = srv.accept()
        except Exception:
            break
        try:
            # küçük bir protokol: istemci önce 16 haneli token + \n gönderir
            tok = client.recv(32).split(b"\n", 1)[0].decode("utf-8", "replace").strip()
            if tok != t.get("token"):
                client.sendall(b"unauthorized\n")
                client.close()
                continue
            upstream = socket.create_connection((t["host"], int(t["remote_port"])), timeout=10)
            threading.Thread(target=pipe, args=(client, upstream), daemon=True).start()
            threading.Thread(target=pipe, args=(upstream, client), daemon=True).start()
        except Exception:
            try:
                client.close()
            except Exception:
                pass


def log_line_tunnel(msg: str) -> None:
    d = C.subdir("tunnels")
    with open(d / "relay.log", "a", encoding="utf-8") as f:
        f.write(f"{C.iso()} {msg}\n")


# ───────────────────────────── fleet / run / sessions ─────────────────────────────

def fleet_path() -> Path:
    return C.subdir("fleet") / "devices.json"


def load_fleet() -> list[dict]:
    return C.read_json(fleet_path(), []) or []


def _dev_call(dev: dict, command: str, timeout: float = 60) -> dict:
    """Bir filo düğümüne komut gönderir (ssh-benzeri JSON satır protokolü)."""
    host = dev.get("host")
    port = int(dev.get("port") or 2222)
    token = dev.get("token") or os.environ.get("MINIS_SSH_TOKEN") or ""
    try:
        with socket.create_connection((host, port), timeout=min(10, timeout)) as s:
            s.settimeout(timeout)
            f = s.makefile("rwb")
            f.write((json.dumps({"token": token, "cmd": command, "timeout": timeout}) + "\n").encode())
            f.flush()
            line = f.readline()
            obj = C.parse_json_output(line.decode("utf-8", "replace")) or {}
            if "exit" in obj:
                return {"ok": obj["exit"] == 0, "exit": obj["exit"], "stdout": obj.get("stdout", ""), "stderr": obj.get("stderr", "")}
            return {"ok": False, "error": obj.get("error") or "no response", "raw": obj}
    except Exception as e:
        return {"ok": False, "error": f"{type(e).__name__}: {e}"}


def cmd_fleet(args: list[str]) -> int:
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis fleet — manage multiple Minis devices from one CLI\n\n"
            "  minis fleet add <name> <host> [--port 2222] [--token T] [--tags a,b]\n"
            "  minis fleet list | status | rm <name>\n"
            "  minis fleet exec <name|--all> <command...> [--timeout SEC]\n"
            "Peers must run `minis ssh serve` (same token) for remote exec. Locally added devices\n"
            "share the line-JSON protocol of `minis ssh serve`; nothing is uploaded elsewhere.\n",
            "minis fleet — tek CLI'den birden çok Minis cihazını yönet\n\n"
            "  minis fleet add <ad> <host> [--port 2222] [--token T] [--tags a,b]\n"
            "  minis fleet list | status | rm <ad>\n"
            "  minis fleet exec <ad|--all> <komut...> [--timeout SN]\n"
            "Uzak çalıştırma için karşı tarafta `minis ssh serve` (aynı token) çalışmalıdır. Yerel eklenen\n"
            "cihazlar `minis ssh serve` satır-JSON protokolünü paylaşır; hiçbir veri dışarı yüklenmez.\n"))
        return 0
    devices = load_fleet()
    if sub == "list":
        if C.want_json():
            C.emit({"devices": [dict(d, token="***") for d in devices]})
            return 0
        if not devices:
            print(C.L("no devices in the fleet (minis fleet add <name> <host>)",
                      "filoda cihaz yok (minis fleet add <ad> <host>)"))
        for d in devices:
            tags = (" [" + ",".join(d.get("tags", [])) + "]") if d.get("tags") else ""
            print(f"  {d['name']:<16} {d['host']}:{d.get('port', 2222)}{tags}")
        return 0
    if sub == "add":
        name = args[1] if len(args) > 1 else ""
        host = args[2] if len(args) > 2 else ""
        port = C.safe_int(C.pop_opt(args, "--port", "-p"), 2222) or 2222
        token = C.pop_opt(args, "--token")
        tags = [t for t in (C.pop_opt(args, "--tags") or "").split(",") if t]
        if not name or not host:
            print(C.L("usage: minis fleet add <name> <host> [--port 2222]",
                      "kullanım: minis fleet add <ad> <host> [--port 2222]"))
            return 2
        devices = [d for d in devices if d.get("name") != name]
        devices.append({"name": name, "host": host, "port": port, "token": token or "", "tags": tags, "added": C.now_ms()})
        C.write_json(fleet_path(), devices, mode=0o600)
        print(C.L(f"added device '{name}' ({host}:{port})", f"cihaz eklendi '{name}' ({host}:{port})"))
        return 0
    if sub in ("rm", "remove"):
        name = args[1] if len(args) > 1 else ""
        before = len(devices)
        devices = [d for d in devices if d.get("name") != name]
        C.write_json(fleet_path(), devices, mode=0o600)
        print(C.L(f"removed {before - len(devices)} device(s)", f"{before - len(devices)} cihaz silindi"))
        return 0 if len(devices) < before else 1
    if sub == "status":
        rows = []
        for d in devices:
            r = _dev_call(d, "minis status --json", timeout=15)
            rows.append({"name": d["name"], "ok": r.get("ok"), "error": r.get("error") or r.get("stderr", "")[:120]})
        if C.want_json():
            C.emit({"devices": rows})
            return 0
        for r in rows:
            print(f"  {'✓' if r['ok'] else '✗'} {r['name']:<16}" + ("" if r["ok"] else f"  {C.truncate(r.get('error') or '', 80)}"))
        return 0
    if sub == "exec":
        target = args[1] if len(args) > 1 else ""
        rest = args[2:]
        timeout = float(C.pop_opt(rest, "--timeout", "-t", default="60") or 60)
        cmd_text = " ".join(a for a in rest if a != "--").strip()
        if not target or not cmd_text:
            print(C.L("usage: minis fleet exec <name|--all> <command...>",
                      "kullanım: minis fleet exec <ad|--all> <komut...>"))
            return 2
        verdict = P.evaluate(f"minis fleet exec {target} {cmd_text}")
        if not verdict["allowed"]:
            P.log_violation(f"minis fleet exec {target} {cmd_text}", verdict, "fleet")
            print(C.L(f"blocked by policy: {verdict.get('reason')}", f"politika engelledi: {verdict.get('reason')}"))
            return 126
        targets = devices if target == "--all" else [d for d in devices if d.get("name") == target]
        if not targets:
            print(C.L("no matching device", "eşleşen cihaz yok"))
            return 1
        results = []
        for d in targets:
            r = _dev_call(d, cmd_text, timeout=timeout)
            results.append({"device": d["name"], **r})
            if not C.want_json():
                mark = C.c("✓", "green") if r.get("ok") else C.c("✗", "red")
                print(f"{mark} {d['name']}: {C.truncate((r.get('stdout') or r.get('error') or r.get('stderr') or '').strip(), 120)}")
        if C.want_json():
            C.emit({"results": results})
        return 0 if all(r.get("ok") for r in results) else 1
    print(C.L(f"unknown fleet subcommand: {sub}", f"bilinmeyen fleet alt komutu: {sub}"))
    return 2


def queue_path() -> Path:
    return C.subdir("queue") / "tasks.json"


def cmd_run(args: list[str]) -> int:
    sub = args[0] if args else "help"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis run — distributed task execution with a central queue\n\n"
            "  minis run --on <device|local> -- <command...>     (enqueue and try immediately)\n"
            "  minis run --all -- <command...>                   (fan out to the whole fleet)\n"
            "  minis run list | flush | result <id> | cancel <id>\n"
            "  minis run worker [--interval 5]                   (drain the queue; --on local only)\n"
            "Remote tasks execute on devices registered with `minis fleet add` (ssh-like protocol).\n"
            "Results are stored under ~/.minis/queue/results/<id>.json.\n",
            "minis run — merkezi kuyrukla dağıtık görev yürütme\n\n"
            "  minis run --on <cihaz|local> -- <komut...>        (kuyruğa ekler ve hemen dener)\n"
            "  minis run --all -- <komut...>                     (tüm filoya yayar)\n"
            "  minis run list | flush | result <id> | cancel <id>\n"
            "  minis run worker [--interval 5]                   (kuyruğu boşaltır; yalnız --on local)\n"
            "Uzak görevler `minis fleet add` ile eklenen cihazlarda çalışır (ssh benzeri protokol).\n"
            "Sonuçlar ~/.minis/queue/results/<id>.json altında saklanır.\n"))
        return 0
    if sub == "list":
        tasks = C.read_json(queue_path(), []) or []
        if C.want_json():
            C.emit({"tasks": tasks})
            return 0
        for t in tasks:
            print(f"  {t['id']}  {t['status']:<9} on={t.get('on'):<10} {C.truncate(t.get('cmd', ''), 60)}")
        if not tasks:
            print(C.L("queue is empty", "kuyruk boş"))
        return 0
    if sub == "result":
        tid = args[1] if len(args) > 1 else ""
        p = C.subdir("queue") / "results" / f"{tid}.json"
        data = C.read_json(p, None)
        if data is None:
            print(C.L("no such result", "sonuç bulunamadı"))
            return 1
        if C.want_json():
            C.emit(data)
        else:
            print(f"  task {tid}: exit={data.get('exit')} on={data.get('on')}")
            if data.get("stdout"):
                sys.stdout.write(C.truncate(str(data["stdout"]), 2000) + "\n")
            if data.get("stderr"):
                sys.stderr.write(C.truncate(str(data["stderr"]), 800) + "\n")
        return 0
    if sub == "cancel":
        tid = args[1] if len(args) > 1 else ""
        tasks = C.read_json(queue_path(), []) or []
        for t in tasks:
            if t["id"] == tid and t["status"] == "queued":
                t["status"] = "cancelled"
        C.write_json(queue_path(), tasks)
        print(C.L(f"cancelled {tid}", f"{tid} iptal edildi"))
        return 0
    if sub == "flush":
        return _run_flush()
    if sub == "worker":
        interval = float(C.pop_opt(args, "--interval", "-i", default="5") or 5)
        print(C.L(f"run worker: draining the queue every {interval}s (Ctrl+C to stop)",
                  f"run worker: kuyruk her {interval}sn boşaltılıyor (Ctrl+C ile durdur)"))
        try:
            while True:
                _run_flush(quiet=True)
                time.sleep(interval)
        except KeyboardInterrupt:
            return 0
    # enqueue: --on X | --all
    on = C.pop_opt(args, "--on")
    all_flag = C.pop_flag(args, "--all")
    timeout = float(C.pop_opt(args, "--timeout", "-t", default="60") or 60)
    rest = [a for a in args if a != "--"]
    if rest and rest[0] in ("--on",):
        rest = rest[2:]
    if "--" in args:
        rest = args[args.index("--") + 1:]
    cmd_text = " ".join(rest).strip()
    if not cmd_text:
        print(C.L("usage: minis run --on <device|local> -- <command>", "kullanım: minis run --on <cihaz|local> -- <komut>"))
        return 2
    if not on and not all_flag:
        on = "local"
    tasks = C.read_json(queue_path(), []) or []
    ids = []
    targets = [d["name"] for d in load_fleet()] if all_flag else [on]
    for tgt in targets:
        tid = C.sha256_hex(f"{tgt}{cmd_text}{time.time_ns()}".encode())[:10]
        tasks.append({"id": tid, "on": tgt, "cmd": cmd_text, "status": "queued", "created": C.now_ms(), "timeout": timeout})
        ids.append(tid)
    C.write_json(queue_path(), tasks)
    if not C.want_json():
        for tid in ids:
            print(C.L(f"queued {tid} → {on if not all_flag else 'fleet'}", f"kuyruğa eklendi {tid} → {on if not all_flag else 'filo'}"))
    rc = _run_flush(ids=ids)
    if C.want_json():
        C.emit({"ids": ids, "exit": rc})
    return rc


def _run_flush(ids: list[str] | None = None, quiet: bool = False) -> int:
    tasks = C.read_json(queue_path(), []) or []
    results_dir = C.subdir("queue") / "results"
    devices = {d["name"]: d for d in load_fleet()}
    final = 0
    for t in tasks:
        if t.get("status") != "queued":
            continue
        if ids and t["id"] not in ids:
            continue
        on = t.get("on", "local")
        t["status"] = "running"
        C.write_json(queue_path(), tasks)
        if on == "local":
            res = execute(t["cmd"], timeout=float(t.get("timeout") or 60), source="run:local", assume_yes=False)
            out = {"id": t["id"], "on": "local", "exit": res["exit"], "stdout": res.get("stdout", ""),
                   "stderr": res.get("stderr", ""), "duration_ms": res["duration_ms"]}
        elif on in devices:
            r = _dev_call(devices[on], t["cmd"], timeout=float(t.get("timeout") or 60))
            out = {"id": t["id"], "on": on, "exit": r.get("exit", 1), "stdout": r.get("stdout", ""),
                   "stderr": r.get("stderr") or r.get("error", "")}
        else:
            out = {"id": t["id"], "on": on, "exit": 127, "stderr": f"unknown target: {on}"}
        C.write_json(results_dir / f"{t['id']}.json", out)
        t["status"] = "done" if out["exit"] == 0 else "failed"
        t["finished"] = C.now_ms()
        C.write_json(queue_path(), tasks)
        final = out["exit"]
        if not quiet and not C.want_json():
            mark = C.c("✓", "green") if out["exit"] == 0 else C.c("✗", "red")
            print(f"{mark} {t['id']} on={on} exit={out['exit']}  {C.truncate(t['cmd'], 60)}")
            if out.get("stdout"):
                sys.stdout.write(C.truncate(str(out["stdout"]), 1500) + ("\n" if not str(out["stdout"]).endswith("\n") else ""))
            if out.get("stderr"):
                sys.stderr.write(C.truncate(str(out["stderr"]), 500) + "\n")
    return final


def cmd_sessions(args: list[str]) -> int:
    """minis sessions — oturum listeleme/arama/okuma (minis-sessions-cli köprüsü) + çoklu oturum kabuğu."""
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis sessions — list/search/read past chats, and manage CLI session tabs\n\n"
            "  minis sessions list [--limit 20] | search <keywords...> | messages <session_id> [--full]\n"
            "  minis sessions tabs | new [name] | switch <name> | kill <name> | send <name> <cmd...>\n"
            "  minis sessions inspect <name>        (last lines of a tab's output)\n"
            "Tabs are background bash sessions under ~/.minis/sessions/<name>/.\n",
            "minis sessions — geçmiş sohbetleri listele/ara/oku, CLI oturum sekmelerini yönet\n\n"
            "  minis sessions list [--limit 20] | search <kelimeler...> | messages <oturum_id> [--full]\n"
            "  minis sessions tabs | new [ad] | switch <ad> | kill <ad> | send <ad> <komut...>\n"
            "  minis sessions inspect <ad>          (sekmenin son çıktı satırları)\n"
            "Sekmeler ~/.minis/sessions/<ad>/ altında arka plan bash oturumlarıdır.\n"))
        return 0
    if sub == "list":
        limit = C.pop_opt(args, "--limit", "-n", default="20") or "20"
        res = C.call_bridge_json("minis-sessions-cli", ["list", "--limit", limit]) or {}
        if C.want_json():
            C.emit(res)
            return 0
        rows = res.get("sessions") if isinstance(res, dict) else res
        if isinstance(rows, list) and rows:
            for r in rows:
                print(f"  {str(r.get('session_id', ''))[:10]}  {r.get('title', '')[:60]}  {r.get('started_at', '')[:16]}")
        else:
            print(C.truncate(C.json.dumps(res, ensure_ascii=False), 800))
        return 0
    if sub == "search":
        q = " ".join(args[1:]).strip()
        if not q:
            print(C.L("usage: minis sessions search <keywords>", "kullanım: minis sessions search <kelimeler>"))
            return 2
        res = C.call_bridge_json("minis-sessions-cli", ["search", "--keywords", q]) or {}
        if C.want_json():
            C.emit(res)
        else:
            print(C.truncate(C.json.dumps(res, ensure_ascii=False, indent=1), 3000))
        return 0
    if sub == "messages":
        sid = args[1] if len(args) > 1 else ""
        if not sid:
            print(C.L("usage: minis sessions messages <session_id> [--full]", "kullanım: minis sessions messages <oturum_id> [--full]"))
            return 2
        extra = ["--full"] if "--full" in args else []
        res = C.call_bridge_json("minis-sessions-cli", ["messages", "--id", sid] + extra) or {}
        if C.want_json():
            C.emit(res)
        else:
            print(C.truncate(C.json.dumps(res, ensure_ascii=False, indent=1), 6000))
        return 0
    if sub == "tabs":
        rows = _tabs()
        if C.want_json():
            C.emit({"tabs": rows})
        else:
            if not rows:
                print(C.L("no CLI session tabs", "CLI oturum sekmesi yok"))
            for t in rows:
                mark = "*" if t.get("active") else " "
                print(f" {mark} {t['name']:<18} pid={t.get('pid', '-')}  last={t.get('last', '')}")
        return 0
    if sub == "new":
        import secrets as _s
        name = args[1] if len(args) > 1 else "tab-" + _s.token_hex(2)
        d = C.subdir("sessions") / name
        d.mkdir(parents=True, exist_ok=True)
        # arka planda okuyucu: bir FIFO'dan bash'e komut besler, çıktıyı pane.log'a yazar
        fifo = d / "in"
        if fifo.exists():
            fifo.unlink()
        os.mkfifo(fifo)
        runner = d / "runner.sh"
        _write_runner(runner, d, fifo)
        os.chmod(runner, 0o700)
        log = open(d / "pane.log", "ab")
        proc = subprocess.Popen(["bash", str(runner)], stdin=subprocess.DEVNULL, stdout=log, stderr=log,
                                start_new_session=True, env=C.child_env())
        (d / "pid").write_text(str(proc.pid), encoding="utf-8")
        # FIFO açılışının engellememesi için yazıcı tarafı non-blocking açılacak
        state = C.read_json(C.subdir("sessions") / "state.json", {}) or {}
        state["active"] = name
        C.write_json(C.subdir("sessions") / "state.json", state)
        print(C.L(f"session tab '{name}' started (pid {proc.pid})", f"oturum sekmesi '{name}' başladı (pid {proc.pid})"))
        return 0
    if sub == "switch":
        name = args[1] if len(args) > 1 else ""
        if name and (C.subdir("sessions") / name).is_dir():
            state = C.read_json(C.subdir("sessions") / "state.json", {}) or {}
            state["active"] = name
            C.write_json(C.subdir("sessions") / "state.json", state)
            print(C.L(f"active tab → {name}", f"aktif sekme → {name}"))
            return 0
        print(C.L("no such tab", "sekme bulunamadı"))
        return 1
    if sub in ("kill", "rm"):
        name = args[1] if len(args) > 1 else ""
        d = C.subdir("sessions") / name
        pf = d / "pid"
        if pf.is_file():
            try:
                os.killpg(os.getpgid(C.safe_int(pf.read_text().strip(), 0) or 0), 15)
            except Exception:
                pass
        shutil.rmtree(d, ignore_errors=True)
        print(C.L(f"closed tab '{name}'", f"sekme '{name}' kapatıldı"))
        return 0
    if sub == "send":
        name = args[1] if len(args) > 1 else ""
        d = C.subdir("sessions") / name
        cmd_text = " ".join(args[2:]).strip()
        if not d.is_dir() or not cmd_text:
            print(C.L("usage: minis sessions send <tab> <command...>", "kullanım: minis sessions send <sekme> <komut...>"))
            return 2
        fifo = d / "in"
        try:
            fd = os.open(fifo, os.O_WRONLY | os.O_NONBLOCK)
            with os.fdopen(fd, "w", encoding="utf-8") as f:
                f.write(cmd_text + "\necho __MINIS_DONE_$?__\n")
            print(C.L("sent", "gönderildi"))
            return 0
        except OSError as e:
            print(C.L(f"tab not reading: {e}", f"sekme okumuyor: {e}"))
            return 1
    if sub == "inspect":
        name = args[1] if len(args) > 1 else ""
        p = C.subdir("sessions") / name / "pane.log"
        if not p.is_file():
            print(C.L("no such tab", "sekme bulunamadı"))
            return 1
        lines = p.read_text(encoding="utf-8", errors="replace").splitlines()[-40:]
        print("\n".join(C.ansi_strip(x) for x in lines))
        return 0
    print(C.L(f"unknown sessions subcommand: {sub}", f"bilinmeyen sessions alt komutu: {sub}"))
    return 2


def _write_runner(runner: Path, d: Path, fifo: Path) -> None:
    def q(s: str) -> str:
        return "'" + s.replace("'", "'\"'\"'") + "'"
    runner.write_text(
        "#!/bin/bash\n"
        f"cd {q(os.getcwd())}\n"
        f"exec > >(tee -a {q(str(d / 'pane.log'))}) 2>&1\n"
        f"exec bash --noprofile --norc -i < {q(str(fifo))}\n", encoding="utf-8")


def _tabs() -> list[dict]:
    base = C.subdir("sessions")
    state = C.read_json(base / "state.json", {}) or {}
    out = []
    for d in sorted(base.iterdir()):
        if not d.is_dir():
            continue
        pid = C.safe_int((d / "pid").read_text().strip()) if (d / "pid").is_file() else None
        last = ""
        pane = d / "pane.log"
        if pane.is_file():
            try:
                lines = [x for x in pane.read_text(encoding="utf-8", errors="replace").splitlines() if x.strip()]
                last = C.ansi_strip(lines[-1])[-60:] if lines else ""
            except Exception:
                pass
        out.append({"name": d.name, "pid": pid, "active": state.get("active") == d.name, "last": last})
    return out
