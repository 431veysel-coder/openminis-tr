"""minis init / plan / apply / drift — bildirimsel ortam tanımı (minis.yaml)."""
from __future__ import annotations

import os
import re
import shutil
import sys
from pathlib import Path

from . import core as C
from . import policy as P
from .executor import execute

DEFAULT_FILE = "minis.yaml"


# ───────────────────────────── YAML alt kümesi ─────────────────────────────
# PyYAML varsa o kullanılır; yoksa bu küçük ayrıştırıcı: harita, blok liste,
# satır içi [a, b] / {k: v}, tırnaklı dizeler, yorumlar.

def _coerce_scalar(s: str):
    s = s.strip()
    if not s:
        return ""
    if (s.startswith('"') and s.endswith('"')) or (s.startswith("'") and s.endswith("'")):
        return s[1:-1]
    low = s.lower()
    if low in ("true", "yes"):
        return True
    if low in ("false", "no"):
        return False
    if low in ("null", "~"):
        return None
    try:
        return int(s)
    except ValueError:
        pass
    try:
        return float(s)
    except ValueError:
        pass
    if s.startswith("[") and s.endswith("]"):
        inner = s[1:-1].strip()
        if not inner:
            return []
        return [_coerce_scalar(x) for x in _split_inline(inner)]
    if s.startswith("{") and s.endswith("}"):
        inner = s[1:-1].strip()
        out = {}
        for part in _split_inline(inner):
            if ":" in part:
                k, v = part.split(":", 1)
                out[str(_coerce_scalar(k))] = _coerce_scalar(v)
        return out
    return s


def _split_inline(s: str) -> list[str]:
    out, buf, quote, depth = [], "", None, 0
    for ch in s:
        if quote:
            buf += ch
            if ch == quote:
                quote = None
            continue
        if ch in ("'", '"'):
            quote = ch
            buf += ch
        elif ch in "[{":
            depth += 1
            buf += ch
        elif ch in "]}":
            depth -= 1
            buf += ch
        elif ch == "," and depth == 0:
            out.append(buf.strip())
            buf = ""
        else:
            buf += ch
    if buf.strip():
        out.append(buf.strip())
    return out


def _strip_comment(line: str) -> str:
    quote = None
    for i, ch in enumerate(line):
        if quote:
            if ch == quote:
                quote = None
        elif ch in ("'", '"'):
            quote = ch
        elif ch == "#" and (i == 0 or line[i - 1].isspace()):
            return line[:i]
    return line


def mini_yaml_load(text: str) -> dict:
    try:
        import yaml  # type: ignore
        obj = yaml.safe_load(text)
        return obj if isinstance(obj, dict) else {}
    except Exception:
        pass
    lines = []
    for raw in text.splitlines():
        if not raw.strip() or raw.lstrip().startswith("#"):
            continue
        cleaned = _strip_comment(raw).rstrip()
        if cleaned.strip():
            lines.append((len(cleaned) - len(cleaned.lstrip(" ")), cleaned.strip()))
    root: dict = {}
    stack: list[tuple[int, object]] = [(-1, root)]
    i = 0
    while i < len(lines):
        indent, content = lines[i]
        while len(stack) > 1 and indent <= stack[-1][0]:
            stack.pop()
        parent = stack[-1][1]
        if content.startswith("- "):
            # liste öğesi: parent bir liste olmalı
            if isinstance(parent, dict):
                # anahtarsız liste (nadir) — yoksay
                i += 1
                continue
            parent.append(_coerce_scalar(content[2:].strip()))
            i += 1
            continue
        if ":" in content:
            key, _, rest = content.partition(":")
            key = str(_coerce_scalar(key))
            rest = rest.strip()
            if not isinstance(parent, dict):
                i += 1
                continue
            if rest == "":
                # alt blok: sonraki satır "- " ile başlıyorsa liste, değilse harita
                if i + 1 < len(lines) and lines[i + 1][0] > indent and lines[i + 1][1].startswith("- "):
                    parent[key] = []
                    stack.append((indent, parent[key]))
                elif i + 1 < len(lines) and lines[i + 1][0] > indent:
                    parent[key] = {}
                    stack.append((indent, parent[key]))
                else:
                    parent[key] = {}
                i += 1
                continue
            parent[key] = _coerce_scalar(rest)
            i += 1
            continue
        i += 1
    return root


# ───────────────────────────── .env ve değişkenler ─────────────────────────────

def load_dotenv(path: Path) -> dict:
    out = {}
    if not path.is_file():
        return out
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        out[k.strip().removeprefix("export ").strip()] = v.strip().strip('"').strip("'")
    return out


def expand_vars(obj, variables: dict):
    if isinstance(obj, str):
        return C.VAR_RE.sub(lambda m: str(variables.get(m.group(1), m.group(2) if m.group(2) is not None else m.group(0))), obj)
    if isinstance(obj, dict):
        return {k: expand_vars(v, variables) for k, v in obj.items()}
    if isinstance(obj, list):
        return [expand_vars(v, variables) for v in obj]
    return obj


def find_descriptor(explicit: str | None) -> Path | None:
    if explicit:
        p = Path(explicit).expanduser()
        return p if p.is_file() else None
    for cand in (Path.cwd() / DEFAULT_FILE, Path("/var/minis/workspace") / DEFAULT_FILE):
        if cand.is_file():
            return cand
    return None


def load_descriptor(path: Path, sets: list[str] | None = None) -> tuple[dict, dict]:
    raw = mini_yaml_load(path.read_text(encoding="utf-8"))
    variables = load_dotenv(path.parent / ".env")
    for k, v in (raw.get("vars") or {}).items():
        variables.setdefault(str(k), v)
    for pair in sets or []:
        if "=" in pair:
            k, v = pair.split("=", 1)
            variables[k] = v
    return expand_vars(raw, variables), variables


# ───────────────────────────── durum tespiti ─────────────────────────────

_STATE = {}


def _pkg_installed(pkg: str) -> bool:
    cache = _STATE.setdefault("pkg", {})
    if pkg in cache:
        return cache[pkg]
    rc, _, _ = C.run_capture(["dpkg-query", "-W", "-f=${Status}", pkg], timeout=10)
    ok = rc == 0
    if not ok:
        # dpkg yoksa (hafif ortam) which ile dene
        rc2, _, _ = C.run_capture(["bash", "-c", f"command -v {shlex_quote(pkg)} >/dev/null 2>&1"], timeout=5)
        ok = rc2 == 0
    cache[pkg] = ok
    return ok


def shlex_quote(s: str) -> str:
    return "'" + s.replace("'", "'\"'\"'") + "'"


def _pip_installed(pkg: str) -> bool:
    mod = pkg.split("[")[0].replace("-", "_")
    rc, _, _ = C.run_capture(["python3", "-c", f"import {mod}"], timeout=15)
    if rc == 0:
        return True
    rc, out, _ = C.run_capture(["python3", "-m", "pip", "show", pkg.split("[")[0]], timeout=20)
    return rc == 0 and "Name:" in out


def _npm_installed(pkg: str) -> bool:
    rc, out, _ = C.run_capture(["bash", "-c", f"npm ls -g --depth=0 2>/dev/null | grep -q ' {shlex_quote(pkg)}@'"], timeout=20)
    return rc == 0


def _skill_present(name: str) -> bool:
    for base in (Path("/var/minis/skills"), C.home() / "skills"):
        if (base / name / "SKILL.md").is_file() or (base / f"{name}.md").is_file():
            return True
    return False


def _mcp_servers() -> dict:
    data = C.read_json(Path("/var/minis/mcp-servers/servers.json"), {}) or {}
    servers = data.get("mcpServers") or data.get("servers") or {}
    return servers if isinstance(servers, dict) else {}


def _state_env_path() -> Path:
    return C.subdir("env") / "applied.json"


def _applied_env() -> dict:
    return C.read_json(_state_env_path(), {}) or {}


def _aliases_flat() -> dict:
    from . import aliases as AL
    d = AL._load()
    out = {}
    for p in d.get("profiles", {}).values():
        out.update(p.get("aliases", {}))
    return out


def compute_plan(doc: dict) -> list[dict]:
    """Tanımdaki her kaynağı mevcut durumla karşılaştırır; action=create|noop|update."""
    actions = []
    sandbox = doc.get("sandbox") or {}
    for pkg in sandbox.get("packages") or []:
        actions.append({"kind": "apt", "name": str(pkg), "action": "noop" if _pkg_installed(str(pkg)) else "create"})
    for pkg in sandbox.get("python") or []:
        actions.append({"kind": "pip", "name": str(pkg), "action": "noop" if _pip_installed(str(pkg)) else "create"})
    for pkg in sandbox.get("node") or []:
        actions.append({"kind": "npm", "name": str(pkg), "action": "noop" if _npm_installed(str(pkg)) else "create"})
    for cmd in sandbox.get("setup") or []:
        actions.append({"kind": "setup", "name": str(cmd), "action": "run"})
    for name in doc.get("skills") or []:
        actions.append({"kind": "skill", "name": str(name), "action": "noop" if _skill_present(str(name)) else "missing"})
    servers = _mcp_servers()
    for name, spec in (doc.get("mcp") or {}).items():
        present = name in servers
        actions.append({"kind": "mcp", "name": str(name), "action": "noop" if present else
                        ("app-settings" if isinstance(spec, dict) and spec.get("builtin") else "missing")})
    current_aliases = _aliases_flat()
    for name, cmd in (doc.get("aliases") or {}).items():
        have = current_aliases.get(str(name))
        actions.append({"kind": "alias", "name": str(name), "value": str(cmd),
                        "action": "noop" if have == str(cmd) else ("update" if have else "create")})
    wanted_env = {str(k): str(v) for k, v in (doc.get("env") or {}).items()}
    applied = _applied_env()
    for k, v in wanted_env.items():
        if applied.get(k) is None:
            actions.append({"kind": "env", "name": k, "value": v, "action": "create"})
        elif str(applied.get(k)) != v:
            actions.append({"kind": "env", "name": k, "value": v, "action": "update"})
        else:
            actions.append({"kind": "env", "name": k, "value": v, "action": "noop"})
    pol = P.load_policy()
    existing = {str(r.get("match")) for r in pol.get("require_approval", [])}
    for pat in ((doc.get("permissions") or {}).get("confirm") or []):
        actions.append({"kind": "policy", "name": str(pat), "action": "noop" if str(pat) in existing else "create"})
    for pat in ((doc.get("permissions") or {}).get("allow") or []):
        actions.append({"kind": "policy-allow", "name": str(pat), "action": "note"})
    return actions


def _apply_action(a: dict, yes: bool, quiet: bool) -> dict:
    kind, name = a["kind"], a["name"]
    if a["action"] in ("noop", "run", "note"):
        if kind == "setup":
            res = execute(name, assume_yes=yes, timeout=1800, source="apply")
            return {"exit": res["exit"], "stderr": C.truncate(res.get("stderr", ""), 300)}
        return {"exit": 0}
    if kind == "apt":
        C.run_capture(["bash", "-c", "[ -x /usr/local/bin/minis-mirror ] && /usr/local/bin/minis-mirror auto >/dev/null 2>&1 || true"], timeout=60)
        res = execute(f"DEBIAN_FRONTEND=noninteractive apt-get install -y {shlex_quote(name)}", assume_yes=yes, timeout=1800, source="apply:apt")
        return {"exit": res["exit"], "stderr": C.truncate(res.get("stderr", ""), 400)}
    if kind == "pip":
        res = execute(f"python3 -m pip install --break-system-packages {shlex_quote(name)}", assume_yes=yes, timeout=1800, source="apply:pip")
        return {"exit": res["exit"], "stderr": C.truncate(res.get("stderr", ""), 400)}
    if kind == "npm":
        res = execute(f"npm install -g {shlex_quote(name)}", assume_yes=yes, timeout=1800, source="apply:npm")
        return {"exit": res["exit"], "stderr": C.truncate(res.get("stderr", ""), 400)}
    if kind == "alias":
        from . import aliases as AL
        AL.add_alias(name, a.get("value", ""), None, "minis.yaml")
        return {"exit": 0}
    if kind == "env":
        applied = _applied_env()
        applied[name] = a.get("value", "")
        C.write_json(_state_env_path(), applied)
        return {"exit": 0}
    if kind == "policy":
        pol = P.load_policy()
        pol.setdefault("require_approval", []).append({"match": name, "reason": "minis.yaml permissions.confirm"})
        C.write_json(P.policy_path(), pol)
        return {"exit": 0}
    if kind == "skill":
        return {"exit": 1, "stderr": "skill not installed; add via Settings → Skills or skill import"}
    if kind == "mcp":
        return {"exit": 1, "stderr": "MCP server needs configuration in Settings → MCP"}
    return {"exit": 0}


def _print_actions(actions: list[dict], prefix: str) -> None:
    icons = {"noop": C.c("=", "dim"), "create": C.c("+", "green"), "update": C.c("~", "yellow"),
             "run": C.c("▶", "cyan"), "missing": C.c("!", "red"), "app-settings": C.c("!", "yellow"),
             "note": C.c("·", "dim"), "delete": C.c("-", "red")}
    for a in actions:
        icon = icons.get(a["action"], "?")
        val = f" = {C.truncate(a['value'], 40)}" if a.get("value") else ""
        extra = ""
        if a["action"] in ("missing", "app-settings"):
            extra = "  " + C.c(a["action"], "red" if a["action"] == "missing" else "yellow")
        print(f"  {icon} {a['kind']:<12} {a['name']}{val}{extra}")


def cmd_iac(args: list[str]) -> int:
    """`minis plan|apply|drift|init` giriş noktası — cmd, args[0] alt komuttur."""
    sub = args[0] if args else "plan"
    rest = args[1:]
    if "-h" in rest or "--help" in rest:
        return _iac_help(sub)
    if sub == "init":
        return _cmd_init(rest)
    f = C.pop_opt(rest, "--file", "-f")
    sets = C.pop_multi(rest, "--set")
    path = find_descriptor(f)
    if not path:
        print(C.L("no minis.yaml found (run `minis init` or pass -f FILE)",
                  "minis.yaml bulunamadı (`minis init` çalıştırın ya da -f DOSYA verin)"))
        return 2
    doc, variables = load_descriptor(path, sets)
    if sub == "plan":
        actions = compute_plan(doc)
        if C.want_json():
            C.emit({"file": str(path), "name": doc.get("name"), "actions": actions})
            return 0
        print(C.c(C.L(f"plan · {path} ({doc.get('name', '?')})", f"plan · {path} ({doc.get('name', '?')})"), "bold"))
        _print_actions(actions, "plan")
        todo = [a for a in actions if a["action"] not in ("noop", "note")]
        print(C.L(f"{len(todo)} change(s) pending · `minis apply` to converge", f"{len(todo)} değişiklik bekliyor · yakınsamak için `minis apply`"))
        return 0
    if sub == "apply":
        dry = C.pop_flag(rest, "--dry-run", "-n")
        yes = C.pop_flag(rest, "--yes", "-y", "--auto")
        quiet = C.pop_flag(rest, "--quiet", "-q")
        actions = compute_plan(doc)
        todo = [a for a in actions if a["action"] not in ("noop", "note")]
        if not todo:
            print(C.L("environment already matches the descriptor", "ortam tanımla zaten uyumlu"))
            return 0
        if dry:
            for a in todo:
                print(C.L(f"[dry-run] would {a['action']} {a['kind']} {a['name']}", f"[dry-run] yapılacaktı: {a['action']} {a['kind']} {a['name']}"))
            return 0
        failed = 0
        results = []
        for a in todo:
            if not quiet:
                print(f"→ {a['action']} {a['kind']} {a['name']} …", flush=True)
            r = _apply_action(a, yes, quiet)
            results.append({"kind": a["kind"], "name": a["name"], "exit": r["exit"], "stderr": r.get("stderr", "")})
            if r["exit"] != 0:
                failed += 1
                if not quiet and r.get("stderr"):
                    sys.stderr.write("  " + C.truncate(r["stderr"], 300) + "\n")
        if C.want_json():
            C.emit({"file": str(path), "applied": len(results), "failed": failed, "results": results})
        else:
            print(C.L(f"applied {len(results)} action(s), {failed} failed", f"{len(results)} eylem uygulandı, {failed} başarısız"))
        return 0 if failed == 0 else 1
    if sub == "drift":
        fix = C.pop_flag(rest, "--fix")
        actions = compute_plan(doc)
        drift = [a for a in actions if a["action"] not in ("noop", "note", "run")]
        if C.want_json():
            C.emit({"file": str(path), "in_sync": not drift, "drift": drift})
            return 0 if not drift else 1
        if not drift:
            print(C.c(C.L("no drift — runtime matches minis.yaml", "fark yok — çalışma ortamı minis.yaml ile uyumlu"), "green"))
            return 0
        print(C.c(C.L(f"drift detected ({len(drift)})", f"fark tespit edildi ({len(drift)})"), "yellow"))
        _print_actions(drift, "drift")
        if fix:
            failed = 0
            for a in drift:
                r = _apply_action(a, True, False)
                print(("✓ " if r["exit"] == 0 else "✗ ") + f"{a['action']} {a['kind']} {a['name']}")
                failed += 1 if r["exit"] != 0 else 0
            return 0 if failed == 0 else 1
        print(C.c(C.L("run `minis drift --fix` to converge", "yakınsamak için `minis drift --fix`"), "dim"))
        return 1
    print(C.L(f"unknown iac subcommand: {sub}", f"bilinmeyen iac alt komutu: {sub}"))
    return 2


def _iac_help(sub: str) -> int:
    texts = {
        "init": (
            "minis init [--template devstack|python-node|web|data-science] [--out minis.yaml] [--force]\n"
            "Writes a declarative minis.yaml in the current directory.",
            "minis init [--template devstack|python-node|web|data-science] [--out minis.yaml] [--force]\n"
            "Bulunduğunuz dizine bildirimsel minis.yaml yazar."),
        "plan": (
            "minis plan [-f minis.yaml] [--set K=V]...\nShows which declared resources exist and which are pending.",
            "minis plan [-f minis.yaml] [--set K=V]...\nTanımlı kaynaklardan hangileri var, hangileri bekliyor gösterir."),
        "apply": (
            "minis apply [-f minis.yaml] [--dry-run] [--yes] [--quiet]\nConverges the sandbox to the descriptor.",
            "minis apply [-f minis.yaml] [--dry-run] [--yes] [--quiet]\nOrtamı tanıma yakınsatır."),
        "drift": (
            "minis drift [-f minis.yaml] [--fix]\nReports differences between the descriptor and the live environment.",
            "minis drift [-f minis.yaml] [--fix]\nTanım ile canlı ortam arasındaki farkları raporlar."),
    }
    en, tr = texts.get(sub, ("minis: declarative IaC commands: init, plan, apply, drift", "minis: bildirimsel IaC komutları: init, plan, apply, drift"))
    print(C.L(en, tr))
    return 0


def _cmd_init(rest: list[str]) -> int:
    tpl = C.pop_opt(rest, "--template", "-t")
    out = C.pop_opt(rest, "--out", "-o") or DEFAULT_FILE
    force = C.pop_flag(rest, "--force", "-f")
    p = Path(out).expanduser()
    if p.exists() and not force:
        print(C.L(f"{p} exists (use --force to overwrite)", f"{p} zaten var (üzerine yazmak için --force)"))
        return 1
    if tpl:
        from . import ai as AI
        text = AI.template_yaml(tpl)
        if not text:
            print(C.L(f"unknown template: {tpl} (devstack, python-node, web, data-science)",
                      f"bilinmeyen şablon: {tpl} (devstack, python-node, web, data-science)"))
            return 2
    else:
        text = ("version: 1\nname: " + re.sub(r"[^a-z0-9]+", "-", p.parent.name.lower()) + "\n"
                "vars:\n  WORKSPACE: /var/minis/workspace\n"
                "env:\n  MINIS_LANG: auto\n"
                "sandbox:\n  packages: []\n  python: []\n  node: []\n  setup: []\n"
                "skills: []\n"
                "mcp: {}\n"
                "aliases: {}\n"
                "permissions:\n  confirm: []\n")
    p.write_text(text, encoding="utf-8")
    print(C.L(f"wrote {p} — next: minis plan -f {p}", f"{p} yazıldı — sonra: minis plan -f {p}"))
    return 0
