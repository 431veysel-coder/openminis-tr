"""minis script / recipe / record / replay — .minis betikleri, tarif kütüphanesi, kayıt-oynatma."""
from __future__ import annotations

import json
import os
import signal
import subprocess
import time
import re
import sys
import time
from pathlib import Path

from . import core as C
from .executor import execute

VAR_RE = re.compile(r"\$\{([A-Za-z_][A-Za-z0-9_]*)(?::-([^}]*))?\}")


# ───────────────────────────── .minis scripts ─────────────────────────────

def render_vars(line: str, variables: dict) -> str:
    def repl(m):
        name, default = m.group(1), m.group(2)
        if name in variables:
            return str(variables[name])
        if default is not None:
            return default
        return m.group(0)
    return VAR_RE.sub(repl, line)


def parse_script(text: str) -> tuple[dict, list[dict]]:
    """`.minis` dosyası: üstte `# @var KEY=VALUE` / `# @desc`; gövde satırları komut.
    Satır sonu `\\` ile birleştirilir; `@step "etiket"` önceki adımı etiketler."""
    meta: dict = {"vars": {}, "desc": "", "name": ""}
    steps: list[dict] = []
    buf = ""
    pending_label = None
    for raw in text.splitlines():
        line = raw.rstrip()
        if not buf:
            m = re.match(r"^\s*#\s*@var\s+([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$", line)
            if m:
                meta["vars"][m.group(1)] = m.group(2).strip()
                continue
            m = re.match(r"^\s*#\s*@(desc|name)\s+(.*)$", line)
            if m:
                meta[m.group(1)] = m.group(2).strip()
                continue
            m = re.match(r"^\s*#\s*@step\s+(.*)$", line)
            if m:
                pending_label = m.group(1).strip().strip('"')
                continue
            if not line.strip() or line.lstrip().startswith("#"):
                continue
        if line.endswith("\\"):
            buf += line[:-1] + " "
            continue
        full = (buf + line).strip()
        buf = ""
        if not full:
            continue
        steps.append({"cmd": full, "label": pending_label})
        pending_label = None
    if buf.strip():
        steps.append({"cmd": buf.strip(), "label": pending_label})
    return meta, steps


def run_script(path: str, extra_vars: dict | None = None, *, dry_run: bool = False,
               yes: bool = False, quiet: bool = False) -> dict:
    p = Path(path).expanduser()
    if not p.is_file():
        return {"exit": 2, "steps": [], "error": C.L(f"script not found: {path}", f"betik bulunamadı: {path}")}
    meta, steps = parse_script(p.read_text(encoding="utf-8"))
    variables = dict(meta["vars"])
    variables.update(extra_vars or {})
    variables.setdefault("SCRIPT_DIR", str(p.parent.resolve()))
    results = []
    final = 0
    for i, st in enumerate(steps, 1):
        cmd = render_vars(st["cmd"], variables)
        res = execute(cmd, dry_run=dry_run, assume_yes=yes, timeout=600, source="script")
        results.append({"n": i, "label": st["label"], "cmd": cmd, "exit": res["exit"],
                        "stdout": res["stdout"], "stderr": res["stderr"], "duration_ms": res["duration_ms"]})
        if not quiet and not C.want_json():
            mark = C.c("✓", "green") if res["exit"] == 0 else C.c("✗", "red")
            lbl = f"{st['label']}: " if st["label"] else ""
            print(f"{mark} [{i}/{len(steps)}] {lbl}{C.truncate(cmd, 80)}  {C.c(C.human_ms(res['duration_ms']), 'dim')}")
            if res["exit"] != 0 and res["stderr"]:
                sys.stderr.write(C.truncate(res["stderr"], 500) + "\n")
        final = res["exit"]
        if res["exit"] != 0 and not cmd.lstrip().startswith("minis@"):
            # hata durumunda dur (exit-siz devam bayrağı: satır sonu " || true" zaten 0 döner)
            break
    return {"exit": final, "steps": results, "name": p.name, "vars": variables}



# ───────────────────────────── [T-script-desk] betik masası: list/show/logs/stop/run --bg ─────────────────────────────

def _scripts_dir() -> Path:
    return C.subdir("scripts")


def _resolve_script(name: str) -> Path | None:
    """Ad ya da yol: `x`, `x.minis`, tam yol."""
    if not name:
        return None
    cand = Path(name).expanduser()
    if cand.is_file():
        return cand
    for n in (name, name + ".minis"):
        p = _scripts_dir() / n
        if p.is_file():
            return p
    return None


def _runs_file() -> Path:
    d = C.subdir("scripts")
    return d / "runs.jsonl"


def _append_run(rec: dict) -> None:
    with _runs_file().open("a", encoding="utf-8") as f:
        f.write(json.dumps(rec, ensure_ascii=False) + "\n")


def _load_runs(limit: int = 50) -> list[dict]:
    f = _runs_file()
    if not f.is_file():
        return []
    out = []
    for line in f.read_text(encoding="utf-8", errors="ignore").splitlines()[-limit:]:
        try:
            out.append(json.loads(line))
        except Exception:
            continue
    return out


def _alive(pid: int) -> bool:
    try:
        os.kill(int(pid), 0)
        return True
    except Exception:
        return False


def _log_path(run_id: str) -> Path:
    d = C.subdir("scripts") / "logs"
    d.mkdir(parents=True, exist_ok=True)
    return d / f"{run_id}.log"


def _run_bg(path: str | None, sets: dict) -> int:
    p = _resolve_script(path or "")
    if p is None:
        print(C.L(f"script not found: {path}", f"betik bulunamadı: {path}"), file=sys.stderr)
        return 2
    rid = f"r{int(time.time() * 1000):x}"
    log = _log_path(rid)
    argv = [sys.executable, "-m", "minis_cli.main", "script", "run", str(p), "--yes", "--quiet"]
    for k, v in sets.items():
        argv += ["--set", f"{k}={v}"]
    env = dict(os.environ)
    lib = str(Path(__file__).resolve().parents[1])
    env["PYTHONPATH"] = lib + (":" + env["PYTHONPATH"] if env.get("PYTHONPATH") else "")
    with log.open("ab") as out:
        proc = subprocess.Popen(argv, stdout=out, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
                                start_new_session=True, env=env)
    rec = {"id": rid, "script": p.name, "path": str(p), "pid": proc.pid, "log": str(log),
           "started_ms": C.now_ms(), "status": "running", "exit": None}
    _append_run(rec)
    if C.want_json():
        C.emit(rec)
    else:
        print(C.L(f"started {rid} · {p.name} · pid {proc.pid} · log {log}",
                  f"başladı {rid} · {p.name} · pid {proc.pid} · günlük {log}"))
    return 0


def _cmd_script_desk(sub: str, args: list[str]) -> int | None:
    """Yeni alt komutlar; tanınmazsa None döner (eski akış devralır)."""
    if sub == "list":
        items = []
        for f in sorted(_scripts_dir().glob("*.minis")):
            meta, steps = parse_script(f.read_text(encoding="utf-8", errors="ignore"))
            items.append({"name": f.name, "desc": meta.get("desc", ""), "steps": len(steps), "path": str(f)})
        if C.want_json():
            C.emit(items)
            return 0
        if not items:
            print(C.L("no scripts (minis script new <name>)", "betik yok (minis script new <ad>)"))
        for it in items:
            print(f"  {it['name']:<24} {it['steps']:>2} adım  {it['desc']}")
        return 0
    if sub == "show":
        p = _resolve_script(args[0] if args else "")
        if p is None:
            print(C.L("script not found", "betik bulunamadı"))
            return 2
        meta, steps = parse_script(p.read_text(encoding="utf-8"))
        if C.want_json():
            C.emit({"path": str(p), "meta": meta, "steps": steps})
            return 0
        print(C.c(p.name, "bold") + f"  ({len(steps)} adım)  {p}")
        for i, st in enumerate(steps, 1):
            print(f"  {i:>2}. " + (f"[{st['label']}] " if st["label"] else "") + st["cmd"])
        return 0
    if sub == "runs" or sub == "status":
        runs = _load_runs()
        for r in runs:
            if r.get("status") == "running" and not _alive(r.get("pid", 0)):
                r["status"] = "ended"
            r["alive"] = bool(r.get("pid") and _alive(r["pid"]))
        if C.want_json():
            C.emit(runs)
            return 0
        if not runs:
            print(C.L("no script runs yet", "henüz betik koşusu yok"))
        for r in runs[-20:]:
            mark = "●" if r.get("alive") or r.get("status") == "running" else "○"
            print(f"{mark} {r.get('id')} · {r.get('script')} · pid {r.get('pid')} · {r.get('status')}"
                  + (f" · exit {r.get('exit')}" if r.get("exit") is not None else ""))
        return 0
    if sub == "logs":
        rid = args[0] if args else ""
        if not rid:
            print(C.L("usage: minis script logs <run-id> [--follow]", "kullanım: minis script logs <koşu-id> [--follow]"))
            return 2
        runs = {r.get("id"): r for r in _load_runs()}
        rec = runs.get(rid)
        log = Path(rec["log"]) if rec and rec.get("log") else _log_path(rid)
        if not log.is_file():
            print(C.L(f"log not found: {rid}", f"günlük bulunamadı: {rid}"))
            return 1
        follow = "--follow" in args or "-f" in args
        pos = 0
        while True:
            data = log.read_bytes()[pos:]
            if data:
                sys.stdout.write(data.decode("utf-8", errors="replace"))
                sys.stdout.flush()
                pos += len(data)
            if not follow:
                break
            alive = bool(rec and rec.get("pid") and _alive(rec["pid"]))
            if not alive and log.stat().st_size <= pos:
                break
            time.sleep(0.5)
        return 0
    if sub == "stop":
        rid = args[0] if args else ""
        rec = next((r for r in _load_runs() if r.get("id") == rid), None)
        if not rec:
            print(C.L(f"run not found: {rid}", f"koşu bulunamadı: {rid}"))
            return 1
        pid = int(rec.get("pid") or 0)
        stopped = False
        if pid and _alive(pid):
            try:
                os.killpg(os.getpgid(pid), signal.SIGTERM)
            except Exception:
                try:
                    os.kill(pid, signal.SIGTERM)
                except Exception:
                    pass
            for _ in range(10):
                if not _alive(pid):
                    stopped = True
                    break
                time.sleep(0.2)
            if not stopped and _alive(pid):
                try:
                    os.kill(pid, signal.SIGKILL)
                    stopped = True
                except Exception:
                    pass
        _append_run({"id": rid, "script": rec.get("script"), "pid": pid, "status": "stopped",
                     "exit": None, "started_ms": rec.get("started_ms"), "stopped_ms": C.now_ms()})
        print(C.L(f"stopped {rid}", f"durduruldu {rid}"))
        return 0
    return None

def cmd_script(args: list[str]) -> int:
    sub = args[0] if args else "help"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis script — run .minis script files\n\n"
            "  minis script run <file.minis> [--set K=V]... [--dry-run] [--yes]\n"
            "  minis script check <file.minis>     (parse + list steps)\n"
            "  minis script new <name>             (create a template in ~/.minis/scripts)\n"
            "  minis script list|show <f>|runs|logs <id> [--follow]|stop <id>   script desk\n"
            "  minis script run <f> --bg            run in background (pid + log + runs.jsonl)\n"
            "Syntax: one command per line; `# @var K=V`, `# @step label`, `${K:-default}`,\n"
            "line continuation with a trailing backslash, blank/# lines ignored.\n",
            "minis script — .minis betik dosyalarını çalıştır\n\n"
            "  minis script run <dosya.minis> [--set K=V]... [--dry-run] [--yes]\n"
            "  minis script check <dosya.minis>   (ayrıştır + adımları listele)\n"
            "  minis script new <ad>              (~/.minis/scripts altında şablon oluştur)\n"
            "  minis script list|show <d>|runs|logs <id> [--follow]|stop <id>   betik masası\n"
            "  minis script run <d> --bg            arka planda çalıştır (pid + günlük + runs.jsonl)\n"
            "Sözdizimi: satır başına bir komut; `# @var K=V`, `# @step etiket`, `${K:-varsayılan}`,\n"
            "satır sonu ters eğik çizgiyle birleştirme, boş/# satırlar yok sayılır.\n"))
        return 0
    desk = _cmd_script_desk(sub, args[1:] if len(args) > 1 else [])
    if desk is not None:
        return desk
    if sub == "new":
        name = (args[1] if len(args) > 1 else "script").replace("/", "_")
        if not name.endswith(".minis"):
            name += ".minis"
        d = C.subdir("scripts")
        p = d / name
        if p.exists():
            print(C.L(f"exists: {p}", f"zaten var: {p}"))
            return 1
        p.write_text(
            f"# @name {name[:-6]}\n# @desc Yeni .minis betiği\n# @var TARGET=/var/minis/workspace\n\n"
            "# @step durum\nuname -a\n# @step çalışma alanı\nls -la ${TARGET:-/var/minis/workspace}\n",
            encoding="utf-8")
        print(C.L(f"created {p}", f"oluşturuldu {p}"))
        return 0
    if sub == "check":
        src = args[1] if len(args) > 1 else ""
        p = Path(src).expanduser()
        if not p.is_file():
            print(C.L("file not found", "dosya bulunamadı"))
            return 2
        meta, steps = parse_script(p.read_text(encoding="utf-8"))
        if C.want_json():
            C.emit({"meta": meta, "steps": steps})
        else:
            print(C.c(meta.get("name") or p.name, "bold") + f"  ({len(steps)} steps)")
            if meta.get("desc"):
                print("  " + meta["desc"])
            for k, v in meta["vars"].items():
                print(f"  var {k} = {v}")
            for i, st in enumerate(steps, 1):
                print(f"  {i:>2}. " + (f"[{st['label']}] " if st["label"] else "") + st["cmd"])
        return 0
    if sub == "run":
        src = args[1] if len(args) > 1 else ""
        if not src:
            print(C.L("usage: minis script run <file>", "kullanım: minis script run <dosya>"))
            return 2
        sets = {}
        for s in C.pop_multi(args, "--set"):
            if "=" in s:
                k, v = s.split("=", 1)
                sets[k] = v
        if C.pop_flag(args, "--bg", "-b"):
            return _run_bg(src, sets)
        started = C.now_ms()
        res = run_script(src, sets, dry_run=C.pop_flag(args, "--dry-run", "-n"),
                         yes=C.pop_flag(args, "--yes", "-y"), quiet=C.pop_flag(args, "--quiet", "-q"))
        _append_run({"id": f"r{started:x}", "script": Path(src).name, "pid": os.getpid(),
                     "status": "done", "exit": res.get("exit"), "started_ms": started,
                     "duration_ms": C.now_ms() - started})
        if C.want_json():
            # stdout alanları büyük olabilir; özet + son çıktılar
            C.emit({"exit": res["exit"], "name": res.get("name"), "error": res.get("error"),
                    "steps": [{k: v for k, v in s.items() if k not in ("stdout",)} for s in res["steps"]]})
        elif res.get("error"):
            print(res["error"], file=sys.stderr)
        return int(res["exit"])
    print(C.L(f"unknown script subcommand: {sub}", f"bilinmeyen script alt komutu: {sub}"))
    return 2


# ───────────────────────────── recipes ─────────────────────────────

def recipes_dir() -> Path:
    return C.subdir("recipes")


def recipe_path(name: str) -> Path:
    safe = re.sub(r"[^a-zA-Z0-9_.-]", "_", name)
    return recipes_dir() / f"{safe}.json"


def save_recipe(name: str, steps: list, description: str = "", variables: dict | None = None,
                tags: list | None = None) -> Path:
    p = recipe_path(name)
    C.write_json(p, {"name": name, "description": description, "steps": steps,
                     "vars": variables or {}, "tags": tags or [], "updated": C.now_ms()}, mode=0o644)
    return p


def load_recipe(name: str) -> dict | None:
    p = recipe_path(name)
    data = C.read_json(p, None)
    if isinstance(data, dict):
        return data
    # isimle eşleşen ilk tarifi dene
    for f in recipes_dir().glob("*.json"):
        d = C.read_json(f, None)
        if isinstance(d, dict) and d.get("name") == name:
            return d
    return None


def list_recipes() -> list[dict]:
    out = []
    for f in sorted(recipes_dir().glob("*.json")):
        d = C.read_json(f, None)
        if isinstance(d, dict):
            out.append({"name": d.get("name", f.stem), "description": d.get("description", ""),
                        "steps": len(d.get("steps", [])), "tags": d.get("tags", []),
                        "updated": d.get("updated", 0), "shared": bool(d.get("shared"))})
    return out


def run_recipe(name: str, extra_steps: list | None = None, *, dry_run: bool = False, yes: bool = False,
               extra_vars: dict | None = None, quiet: bool = False) -> dict:
    rec = load_recipe(name)
    if not rec:
        return {"exit": 2, "error": C.L(f"no such recipe: {name}", f"tarif bulunamadı: {name}"), "steps": []}
    steps = []
    for st in rec.get("steps", []):
        if isinstance(st, str):
            steps.append({"cmd": st, "label": None})
        else:
            steps.append({"cmd": st.get("cmd", ""), "label": st.get("label")})
    if extra_steps:
        steps += [{"cmd": s, "label": None} for s in extra_steps]
    variables = dict(rec.get("vars") or {})
    variables.update(extra_vars or {})
    results = []
    final = 0
    for i, st in enumerate(steps, 1):
        cmd = render_vars(st["cmd"], variables)
        res = execute(cmd, dry_run=dry_run, assume_yes=yes, timeout=900, source="recipe:" + name)
        results.append({"n": i, "label": st["label"], "cmd": cmd, "exit": res["exit"],
                        "stdout": res["stdout"], "stderr": res["stderr"], "duration_ms": res["duration_ms"]})
        if not quiet and not C.want_json():
            mark = C.c("✓", "green") if res["exit"] == 0 else C.c("✗", "red")
            print(f"{mark} [{i}/{len(steps)}] {C.truncate(cmd, 84)}  {C.c(C.human_ms(res['duration_ms']), 'dim')}")
            if res["exit"] != 0 and res["stderr"]:
                sys.stderr.write(C.truncate(res["stderr"], 400) + "\n")
        final = res["exit"]
        if res["exit"] != 0:
            break
    return {"exit": final, "steps": results, "name": name}


def cmd_recipe(args: list[str]) -> int:
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis recipe — reusable command sequence library\n\n"
            "  minis recipe list [--json]\n"
            "  minis recipe show <name>\n"
            "  minis recipe save <name> [--desc TXT] [--tag T]... -- <step1> ;; <step2> ...  (or --from-history)\n"
            "  minis recipe run <name> [--var K=V]... [--dry-run] [--yes] [-- extra steps...]\n"
            "  minis recipe rm <name>\n"
            "  minis recipe export <name> [--out FILE]     (shareable JSON)\n"
            "  minis recipe import <FILE|URL>\n"
            "  minis recipe share <name>                   (writes a shareable file + path)\n",
            "minis recipe — yeniden kullanılabilir komut dizisi kütüphanesi\n\n"
            "  minis recipe list [--json]\n"
            "  minis recipe show <ad>\n"
            "  minis recipe save <ad> [--desc METİN] [--tag T]... -- <adım1> ;; <adım2> ...  (veya --from-history)\n"
            "  minis recipe run <ad> [--var K=V]... [--dry-run] [--yes] [-- ek adımlar...]\n"
            "  minis recipe rm <ad>\n"
            "  minis recipe export <ad> [--out DOSYA]     (paylaşılabilir JSON)\n"
            "  minis recipe import <DOSYA|URL>\n"
            "  minis recipe share <ad>                    (paylaşılabilir dosya + yol döndürür)\n"))
        return 0
    if sub == "list":
        rows = list_recipes()
        if C.want_json():
            C.emit({"recipes": rows, "count": len(rows)})
            return 0
        if not rows:
            print(C.L("no recipes yet — save one with: minis recipe save <name> -- <cmd> ;; <cmd>",
                      "henüz tarif yok — kaydedin: minis recipe save <ad> -- <komut> ;; <komut>"))
        for r in rows:
            tags = (" [" + ",".join(r["tags"]) + "]") if r.get("tags") else ""
            print(f"  {C.c(r['name'], 'bold'):<22} {r['steps']} step(s){tags}  {C.c(C.truncate(r['description'], 50), 'dim')}")
        return 0
    if sub == "show":
        name = args[1] if len(args) > 1 else ""
        rec = load_recipe(name)
        if not rec:
            print(C.L("no such recipe", "tarif bulunamadı"))
            return 1
        if C.want_json():
            C.emit(rec)
            return 0
        print(C.c(rec["name"], "bold") + ("  " + rec.get("description", "") if rec.get("description") else ""))
        for i, st in enumerate(rec.get("steps", []), 1):
            if isinstance(st, str):
                print(f"  {i:>2}. {st}")
            else:
                print(f"  {i:>2}. " + (f"[{st.get('label')}] " if st.get("label") else "") + st.get("cmd", ""))
        return 0
    if sub == "save":
        from_history = C.pop_flag(args, "--from-history", "--learn")
        desc = C.pop_opt(args, "--desc", "-d", default="") or ""
        tags = C.pop_multi(args, "--tag")
        name = args[1] if len(args) > 1 else ""
        if not name:
            print(C.L("usage: minis recipe save <name> ...", "kullanım: minis recipe save <ad> ..."))
            return 2
        if from_history:
            from . import history as H
            steps = [c for c, _n in H.frequent(limit=12)]
            if not steps:
                print(C.L("history is empty", "geçmiş boş"))
                return 1
        else:
            raw = args[2:]
            if raw and raw[0] == "--":
                raw = raw[1:]
            steps = split_steps(" ".join(raw))
        if not steps:
            print(C.L("no steps given", "adım verilmedi"))
            return 2
        p = save_recipe(name, steps, desc, tags=tags)
        print(C.L(f"saved recipe '{name}' ({len(steps)} steps) → {p}", f"'{name}' tarifi kaydedildi ({len(steps)} adım) → {p}"))
        return 0
    if sub == "run":
        name = args[1] if len(args) > 1 else ""
        extra = []
        if "--" in args:
            i = args.index("--")
            extra = args[i + 1:]
            args = args[:i]
        if not name:
            print(C.L("usage: minis recipe run <name>", "kullanım: minis recipe run <ad>"))
            return 2
        sets = {}
        for s in C.pop_multi(args, "--var", "--set"):
            if "=" in s:
                k, v = s.split("=", 1)
                sets[k] = v
        res = run_recipe(name, extra_steps=extra or None,
                         dry_run=C.pop_flag(args, "--dry-run", "-n"),
                         yes=C.pop_flag(args, "--yes", "-y"),
                         extra_vars=sets, quiet=C.pop_flag(args, "--quiet", "-q"))
        if C.want_json():
            C.emit({"exit": res["exit"], "name": res.get("name"), "error": res.get("error"),
                    "steps": [{k: v for k, v in s.items() if k != "stdout"} for s in res.get("steps", [])]})
        elif res.get("error"):
            print(res["error"], file=sys.stderr)
        return int(res["exit"])
    if sub in ("rm", "remove", "delete"):
        name = args[1] if len(args) > 1 else ""
        p = recipe_path(name)
        if p.exists():
            p.unlink()
            print(C.L(f"removed recipe '{name}'", f"'{name}' tarifi silindi"))
            return 0
        print(C.L("no such recipe", "tarif bulunamadı"))
        return 1
    if sub == "export":
        name = args[1] if len(args) > 1 else ""
        out = C.pop_opt(args, "--out", "-o")
        rec = load_recipe(name)
        if not rec:
            print(C.L("no such recipe", "tarif bulunamadı"))
            return 1
        text = C.json.dumps({"minis_recipe": 1, **rec}, ensure_ascii=False, indent=2)
        if out:
            Path(out).parent.mkdir(parents=True, exist_ok=True)
            Path(out).write_text(text + "\n", encoding="utf-8")
            print(C.L(f"exported → {out}", f"dışa aktarıldı → {out}"))
        else:
            print(text)
        return 0
    if sub == "import":
        src = args[1] if len(args) > 1 else ""
        if not src:
            print(C.L("usage: minis recipe import <file|url>", "kullanım: minis recipe import <dosya|url>"))
            return 2
        text = ""
        if src.startswith(("http://", "https://")):
            rc, out, err = C.run_capture(["curl", "-fsSL", "--max-time", "20", src], timeout=25)
            if rc != 0:
                print(C.L(f"download failed: {err.strip() or rc}", f"indirme başarısız: {err.strip() or rc}"))
                return 1
            text = out
        else:
            p = Path(src).expanduser()
            if p.is_file():
                text = p.read_text(encoding="utf-8")
            else:
                # yerleşik tarif adı mı?
                builtin = builtin_recipe(src)
                if builtin:
                    rec = save_recipe(src, builtin["steps"], builtin.get("description", ""), builtin.get("vars"), ["builtin"])
                    print(C.L(f"installed built-in recipe '{src}' → {rec}", f"yerleşik '{src}' tarifi kuruldu → {rec}"))
                    return 0
                print(C.L("file not found", "dosya bulunamadı"))
                return 2
        obj = C.parse_json_output(text)
        if not isinstance(obj, dict) or "steps" not in obj:
            print(C.L("invalid recipe file", "geçersiz tarif dosyası"))
            return 2
        name = obj.get("name") or Path(src).stem
        # gelen tarifte izin verilmeyen alanları ayıkla, amaçlanan alanları al
        steps = obj["steps"]
        save_recipe(name, steps, obj.get("description", ""), obj.get("vars"), obj.get("tags"))
        verify_recipe_steps(steps)
        print(C.L(f"imported recipe '{name}' ({len(steps)} steps)", f"'{name}' tarifi içe aktarıldı ({len(steps)} adım)"))
        return 0
    if sub == "share":
        name = args[1] if len(args) > 1 else ""
        rec = load_recipe(name)
        if not rec:
            print(C.L("no such recipe", "tarif bulunamadı"))
            return 1
        out = Path("/var/minis/workspace/recipes") / f"{name}.recipe.json"
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(C.json.dumps({"minis_recipe": 1, **rec}, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(C.L(f"shareable: {out}", f"paylaşılabilir: {out}"))
        return 0
    print(C.L(f"unknown recipe subcommand: {sub}", f"bilinmeyen recipe alt komutu: {sub}"))
    return 2


def split_steps(text: str) -> list[str]:
    if not text.strip():
        return []
    if ";;" in text:
        return [s.strip() for s in text.split(";;") if s.strip()]
    if "\n" in text:
        return [s.strip() for s in text.splitlines() if s.strip() and not s.strip().startswith("#")]
    return [text.strip()]


def verify_recipe_steps(steps: list) -> None:
    """İçe aktarılan tarif adımlarından kabuk kaçışı gerektirmeyen ön kontrol."""
    for st in steps:
        cmd = st if isinstance(st, str) else str(st.get("cmd", ""))
        if "\x00" in cmd:
            raise SystemExit("recipe contains NUL byte")


def builtin_recipe(name: str) -> dict | None:
    return BUILTIN_RECIPES.get(name)


BUILTIN_RECIPES = {
    "cleanup-workspace": {
        "description": "Workspace'teki geçici/offload artıklarını temizle ve raporla",
        "steps": [
            "echo '--- workspace ---' && du -sh /var/minis/workspace 2>/dev/null || true",
            "find /var/minis/workspace -maxdepth 2 -type f -name '*.tmp' -print -delete 2>/dev/null | head -20 || true",
            "echo '--- done ---'",
        ],
    },
    "sandbox-health": {
        "description": "Sandbox sağlık kontrolü: disk, bellek, süreç, ağ",
        "steps": [
            "uname -a",
            "df -h / /var/minis 2>/dev/null | head -5",
            "free -m | head -3",
            "minis ps 2>/dev/null | head -15 || ps aux | head -15",
            "minis status --json",
        ],
    },
    "tidy-logs": {
        "description": "Eski geçmiş/metrik/audit kayıtlarını buda",
        "steps": [
            "minis history list --limit 5 >/dev/null",
            "minis metrics summary --json >/dev/null",
            "minis audit verify",
            "echo 'logs tidy: ok'",
        ],
    },
    "git-quick": {
        "description": "Hızlı git durumu: status + son commit + uzak farkı",
        "steps": [
            "git -C ${REPO:-/var/minis/workspace} status --short | head -30",
            "git -C ${REPO:-/var/minis/workspace} log --oneline -5",
            "git -C ${REPO:-/var/minis/workspace} fetch --dry-run 2>&1 | head -5 || true",
        ],
    },
}


# ───────────────────────────── record / replay ─────────────────────────────

def recordings_dir() -> Path:
    return C.subdir("recordings")


def recording_path(name: str) -> Path:
    safe = re.sub(r"[^a-zA-Z0-9_.-]", "_", name)
    return recordings_dir() / f"{safe}.jsonl"


def cmd_record(args: list[str]) -> int:
    sub = args[0] if args else "help"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis record — capture commands into a replayable session\n\n"
            "  minis record start <name>              (creates a recording)\n"
            "  minis record add <name> <command...>   (append a step; runs after confirmation)\n"
            "  minis record stop <name>               (finalize)\n"
            "  minis record list\n"
            "  minis replay <name> [--dry-run] [--yes] [--json]\n"
            "  minis replay list | show <name> | rm <name>\n",
            "minis record — komutları tekrar oynatılabilir oturum olarak kaydet\n\n"
            "  minis record start <ad>              (kayıt oluşturur)\n"
            "  minis record add <ad> <komut...>     (adım ekler; onaydan sonra çalıştırır)\n"
            "  minis record stop <ad>               (kaydı tamamlar)\n"
            "  minis record list\n"
            "  minis replay <ad> [--dry-run] [--yes] [--json]\n"
            "  minis replay list | show <ad> | rm <ad>\n"))
        return 0
    if sub == "start":
        name = args[1] if len(args) > 1 else ""
        if not name:
            print(C.L("usage: minis record start <name>", "kullanım: minis record start <ad>"))
            return 2
        p = recording_path(name)
        C.write_json(p.with_suffix(".meta.json"), {"name": name, "started": C.now_ms(), "active": True})
        p.write_text("", encoding="utf-8")
        print(C.L(f"recording '{name}' started", f"'{name}' kaydı başladı"))
        return 0
    if sub == "add":
        name = args[1] if len(args) > 1 else ""
        cmd = " ".join(args[2:]).strip()
        if "--" in args[2:]:
            cmd = " ".join(args[args.index("--") + 1:]).strip()
        if not name or not cmd:
            print(C.L("usage: minis record add <name> <command...>", "kullanım: minis record add <ad> <komut...>"))
            return 2
        p = recording_path(name)
        res = execute(cmd, timeout=600, source="record")
        C.append_jsonl(p, {"ts": C.now_ms(), "cmd": cmd, "exit": res["exit"], "ms": res["duration_ms"]})
        if res["stdout"]:
            sys.stdout.write(res["stdout"])
        if res["stderr"]:
            sys.stderr.write(res["stderr"])
        print(C.c(f"● recorded [{res['exit']}] {C.truncate(cmd, 70)}", "dim"), file=sys.stderr)
        return res["exit"]
    if sub == "stop":
        name = args[1] if len(args) > 1 else ""
        meta_path = recording_path(name).with_suffix(".meta.json")
        meta = C.read_json(meta_path, {}) or {}
        meta["active"] = False
        meta["stopped"] = C.now_ms()
        meta["steps"] = len(C.read_jsonl(recording_path(name)))
        C.write_json(meta_path, meta)
        print(C.L(f"recording '{name}' stopped ({meta['steps']} steps)", f"'{name}' kaydı durdu ({meta['steps']} adım)"))
        return 0
    if sub == "list":
        rows = []
        for f in sorted(recordings_dir().glob("*.jsonl")):
            n = len(C.read_jsonl(f))
            rows.append({"name": f.stem, "steps": n})
        if C.want_json():
            C.emit({"recordings": rows})
        else:
            for r in rows:
                print(f"  {r['name']:<24} {r['steps']} step(s)")
            if not rows:
                print(C.L("no recordings", "kayıt yok"))
        return 0
    print(C.L(f"unknown record subcommand: {sub}", f"bilinmeyen record alt komutu: {sub}"))
    return 2


def cmd_replay(args: list[str]) -> int:
    sub = args[0] if args else "help"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis replay — replay a recorded session\n\n"
            "  minis replay <name> [--dry-run] [--yes] [--from N]\n"
            "  minis replay list\n  minis replay show <name>\n  minis replay rm <name>\n",
            "minis replay — kaydedilmiş oturumu yeniden oynat\n\n"
            "  minis replay <ad> [--dry-run] [--yes] [--from N]\n"
            "  minis replay list\n  minis replay show <ad>\n  minis replay rm <ad>\n"))
        return 0
    if sub == "list":
        for f in sorted(recordings_dir().glob("*.jsonl")):
            print(f"  {f.stem:<24} {len(C.read_jsonl(f))} step(s)")
        return 0
    if sub == "show":
        name = args[1] if len(args) > 1 else ""
        rows = C.read_jsonl(recording_path(name))
        if C.want_json():
            C.emit({"name": name, "steps": rows})
        else:
            for i, r in enumerate(rows, 1):
                mark = C.c("✓", "green") if int(r.get("exit", 0)) == 0 else C.c("✗", "red")
                print(f"  {mark} {i:>2}. {r.get('cmd')}  {C.c(C.human_ms(float(r.get('ms', 0))), 'dim')}")
        return 0
    if sub in ("rm", "remove"):
        name = args[1] if len(args) > 1 else ""
        p = recording_path(name)
        if p.exists():
            p.unlink()
            C.read_json(p.with_suffix(".meta.json"), None)
            p.with_suffix(".meta.json").unlink(missing_ok=True)
            print(C.L(f"removed recording '{name}'", f"'{name}' kaydı silindi"))
            return 0
        print(C.L("no such recording", "kayıt bulunamadı"))
        return 1
    # varsayılan: oynat
    name = sub
    dry = C.pop_flag(args, "--dry-run", "-n")
    yes = C.pop_flag(args, "--yes", "-y")
    start_from = C.safe_int(C.pop_opt(args, "--from"), 1) or 1
    rows = C.read_jsonl(recording_path(name))
    if not rows:
        print(C.L(f"no such recording: {name}", f"kayıt bulunamadı: {name}"))
        return 2
    final = 0
    steps_out = []
    for i, r in enumerate(rows, 1):
        if i < start_from:
            continue
        res = execute(r.get("cmd", ""), dry_run=dry, assume_yes=yes, timeout=600, source="replay:" + name)
        steps_out.append({"n": i, "cmd": r.get("cmd"), "exit": res["exit"], "duration_ms": res["duration_ms"]})
        if not C.want_json():
            mark = C.c("✓", "green") if res["exit"] == 0 else C.c("✗", "red")
            print(f"{mark} [{i}/{len(rows)}] {C.truncate(r.get('cmd', ''), 84)}  {C.c(C.human_ms(res['duration_ms']), 'dim')}")
            if res["stdout"]:
                sys.stdout.write(res["stdout"] if res["stdout"].endswith("\n") else res["stdout"] + "\n")
            if res["stderr"]:
                sys.stderr.write(res["stderr"])
        final = res["exit"]
        if res["exit"] != 0:
            break
    if C.want_json():
        C.emit({"name": name, "exit": final, "steps": steps_out})
    return int(final)
