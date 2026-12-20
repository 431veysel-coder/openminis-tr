"""minis logs / debug / simulate / profile — günlük akışı, izleme, hata ayıklama, profilleme."""
from __future__ import annotations

import os
import re
import shlex
import sys
import time
from pathlib import Path

from . import core as C
from .executor import execute

LEVELS = {"debug": 10, "info": 20, "warn": 30, "warning": 30, "error": 40, "fatal": 50}
LEVEL_RE = re.compile(r"\b(DEBUG|INFO|WARN|WARNING|ERROR|FATAL)\b", re.I)


# ───────────────────────────── logs ─────────────────────────────

def cli_log_dir() -> Path:
    return C.subdir("logs")


def sources() -> dict[str, Path]:
    out = {
        "cli": cli_log_dir() / "minis.log",
        "events": Path("/run/android-events.jsonl"),
        "host": Path("/run/minis-host-status.json"),
    }
    wlog = Path("/var/minis/logs")
    if wlog.is_dir():
        for p in sorted(wlog.glob("*.log")):
            out[f"workspace:{p.name}"] = p
    syslog = Path("/var/log/syslog")
    if syslog.is_file():
        out["syslog"] = syslog
    return out


def log_line(level: str, msg: str, source: str = "cli") -> None:
    """Yapılandırılmış CLI günlüğü yazar."""
    p = cli_log_dir() / "minis.log"
    p.parent.mkdir(parents=True, exist_ok=True)
    lv = level.upper() if level.upper() in ("DEBUG", "INFO", "WARN", "ERROR", "FATAL") else "INFO"
    line = f"{C.iso()} {lv:<5} [{source}] {C.truncate(msg, 2000)}"
    with open(p, "a", encoding="utf-8") as f:
        f.write(line + "\n")


def read_log_lines(path: Path, limit: int | None = None) -> list[str]:
    try:
        if path.is_file():
            lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
            return lines[-limit:] if limit else lines
    except Exception:
        pass
    return []


def _line_level(line: str, source: str) -> str:
    if source == "events":
        try:
            obj = C.parse_json_output(line) or {}
            return str(obj.get("event") or obj.get("type") or "info").lower()
        except Exception:
            return "info"
    m = LEVEL_RE.search(line)
    if m:
        lv = m.group(1).lower()
        if lv == "warning":
            lv = "warn"
        return lv
    low = line.lower()
    if "error" in low or "fail" in low or "exception" in low:
        return "error"
    if "warn" in low:
        return "warn"
    return "info"


def filter_lines(lines: list[tuple[str, str]], level: str | None, grep: str | None) -> list[tuple[str, str]]:
    min_lv = LEVELS.get((level or "").lower(), 0)
    out = []
    for src, line in lines:
        lv = _line_level(line, src)
        if min_lv and LEVELS.get(lv, 20) < min_lv:
            if not (level and level.lower() in ("warn", "warning") and lv == "warn"):
                continue
        if grep and not re.search(grep, line, re.I):
            continue
        out.append((src, line))
    return out


def _color_line(src: str, line: str) -> str:
    lv = _line_level(line, src)
    color = {"error": "red", "fatal": "red", "warn": "yellow", "warning": "yellow", "debug": "dim"}.get(lv, "")
    builtin = {"network_available", "battery_low", "battery_ok", "doze_enter", "doze_exit", "network_lost"}
    if src == "events":
        color = "cyan" if lv in builtin else "magenta"
    return f"{C.c(src, 'dim')} {C.c(line, color) if color else line}"


def cmd_logs(args: list[str]) -> int:
    sub = args[0] if args else ""
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis logs — live log stream across CLI, sandbox events, host status and workspace logs\n\n"
            "  minis logs [--level debug|info|warn|error] [--grep REGEX] [--source cli|events|host|workspace:FILE]\n"
            "  minis logs -f                  (follow, default 1s poll)\n"
            "  minis logs -n 100              (last N lines, default 50)\n"
            "  minis logs --tui               (interactive tabbed log explorer)\n"
            "  minis logs --sources           (list log sources)\n"
            "  minis logs add <level> <message...>   (append to the CLI log)\n"
            "  minis logs prune [--older-than 7d] [--dry-run]\n",
            "minis logs — CLI, sandbox olayları, host durumu ve workspace loglarında canlı akış\n\n"
            "  minis logs [--level debug|info|warn|error] [--grep REGEX] [--source cli|events|host|workspace:DOSYA]\n"
            "  minis logs -f                  (takip et, varsayılan 1sn yoklama)\n"
            "  minis logs -n 100              (son N satır, varsayılan 50)\n"
            "  minis logs --tui               (sekmeli etkileşimli günlük gezgini)\n"
            "  minis logs --sources           (günlük kaynaklarını listele)\n"
            "  minis logs add <seviye> <mesaj...>   (CLI günlüğüne ekle)\n"
            "  minis logs prune [--older-than 7d] [--dry-run]\n"))
        return 0
    if sub == "add":
        if len(args) < 3:
            print(C.L("usage: minis logs add <level> <message...>", "kullanım: minis logs add <seviye> <mesaj...>"))
            return 2
        log_line(args[1], " ".join(args[2:]))
        return 0
    if sub == "prune":
        days = 7
        ot = C.pop_opt(args, "--older-than")
        if ot:
            m = re.match(r"^(\d+)([dhm])$", ot.strip().lower())
            if m:
                days = int(m.group(1)) / (24 if m.group(2) == "d" else 24 * 60 if m.group(2) == "h" else 24 * 60 * 60)
        dry = C.pop_flag(args, "--dry-run", "-n")
        cutoff = time.time() - days * 86400
        removed = []
        for p in list(cli_log_dir().glob("*.log")) + list(cli_log_dir().glob("*.jsonl")):
            try:
                if p.stat().st_mtime < cutoff:
                    removed.append(str(p))
                    if not dry:
                        p.unlink()
            except Exception:
                pass
        if C.want_json():
            C.emit({"removed": removed, "dry_run": dry})
        else:
            print(C.L(f"{'would remove' if dry else 'removed'} {len(removed)} file(s)",
                      f"{len(removed)} dosya {'kaldırılacaktı' if dry else 'kaldırıldı'}"))
        return 0
    if C.pop_flag(args, "--sources"):
        srcs = sources()
        if C.want_json():
            C.emit({"sources": {k: str(v) for k, v in srcs.items()}})
        else:
            for k, v in srcs.items():
                exists = "✓" if v.exists() else "·"
                print(f"  {exists} {k:<26} {v}")
        return 0
    if C.pop_flag(args, "--tui"):
        try:
            from . import tui as T
            return T.logs_tui(level=C.pop_opt(args, "--level"), grep=C.pop_opt(args, "--grep"))
        except Exception as e:
            print(C.L(f"TUI unavailable: {e}", f"TUI kullanılamıyor: {e}"))
            return 1
    follow = C.pop_flag(args, "-f", "--follow")
    lines_n = C.safe_int(C.pop_opt(args, "-n", "--lines", "--tail"), 50) or 50
    level = C.pop_opt(args, "--level", "-l")
    grep = C.pop_opt(args, "--grep", "-g")
    src_filter = C.pop_opt(args, "--source", "-s")
    interval = float(C.pop_opt(args, "--interval", "-i", default="1") or 1)
    srcs = sources()
    if src_filter:
        wanted = src_filter if src_filter in srcs else ("workspace:" + src_filter if ("workspace:" + src_filter) in srcs else None)
        if not wanted:
            # doğrudan dosya yolu kabul et
            p = Path(src_filter).expanduser()
            if p.is_file():
                srcs = {p.name: p}
            else:
                print(C.L(f"unknown source: {src_filter} (see --sources)", f"bilinmeyen kaynak: {src_filter} (--sources)"))
                return 2
        else:
            srcs = {wanted: srcs[wanted]}
    all_lines: list[tuple[str, str]] = []
    for name, p in srcs.items():
        if name == "host":
            continue  # JSON anlık görüntü — satır akışı değil
        for ln in read_log_lines(p, lines_n):
            all_lines.append((name, ln))
    filtered = filter_lines(all_lines, level, grep)
    if C.want_json() and not follow:
        C.emit({"lines": [{"source": s, "line": l} for s, l in filtered[-lines_n:]]})
        return 0
    for s, l in filtered[-lines_n:]:
        print(_color_line(s, l) if sys.stdout.isatty() else f"{s} {l}")
    if not follow:
        return 0
    offsets = {name: (p.stat().st_size if p.exists() else 0) for name, p in srcs.items() if name != "host"}
    try:
        while True:
            time.sleep(interval)
            for name, p in srcs.items():
                if name == "host":
                    continue
                try:
                    if not p.exists():
                        continue
                    size = p.stat().st_size
                    if size < offsets.get(name, 0):
                        offsets[name] = 0
                    if size > offsets.get(name, 0):
                        with open(p, "r", encoding="utf-8", errors="replace") as f:
                            f.seek(offsets[name])
                            new = f.read().splitlines()
                        offsets[name] = size
                        for ln in filter_lines([(name, x) for x in new], level, grep):
                            print(_color_line(*ln) if sys.stdout.isatty() else f"{ln[0]} {ln[1]}", flush=True)
                except Exception:
                    continue
    except KeyboardInterrupt:
        return 0


# ───────────────────────────── debug ─────────────────────────────

def cmd_debug(args: list[str]) -> int:
    if not args or args[0] in ("-h", "--help", "help"):
        print(C.L(
            "minis debug — trace a command: policy verdict, timing, tool/bridge calls, exit and output\n\n"
            "  minis debug <command...>            (runs with full trace, bypassing confirm prompts only with --yes)\n"
            "  minis debug --last                  (re-explain the last history entry with trace data)\n"
            "  minis debug --env                   (dump the CLI environment that commands see)\n"
            "  minis debug --bridges               (probe which host bridges respond)\n"
            "  minis debug --model <ask|do> \"...\"  (show the raw model reply)\n",
            "minis debug — komutu izle: politika kararı, süre, araç/köprü çağrıları, çıkış ve çıktı\n\n"
            "  minis debug <komut...>              (tam izle çalıştır; onay atlama yalnız --yes ile)\n"
            "  minis debug --last                  (geçmişteki son kaydı iz verisiyle açıkla)\n"
            "  minis debug --env                   (komutların gördüğü CLI ortamını dök)\n"
            "  minis debug --bridges               (hangi host köprüleri yanıt veriyor yokla)\n"
            "  minis debug --model <ask|do> \"...\"  (ham model yanıtını göster)\n"))
        return 0
    if C.pop_flag(args, "--env"):
        env = C.child_env()
        safe_keys = [k for k in sorted(env) if not re.search(r"KEY|TOKEN|SECRET|PASS|AUTH", k, re.I)]
        if C.want_json():
            C.emit({"env": {k: env[k] for k in safe_keys}, "redacted": [k for k in env if k not in safe_keys]})
        else:
            for k in safe_keys:
                print(f"  {k}={C.truncate(env[k], 100)}")
        return 0
    if C.pop_flag(args, "--bridges"):
        names = ["minis-ps", "minis-ps?json", "android-device", "android-weather", "minis-scheduled", "minis-sessions-cli",
                 "minis-model-use", "minis-on-event", "android-speak", "android-speech", "minis-notify", "android-clipboard",
                 "minis-firewall", "minis-doze", "minis-config", "minis-browser-use", "android-a11y-cli", "android-su"]
        rows = []
        for n in names:
            exe = n.split("?")[0]
            path = C.bridge(exe)
            reachable = False
            if path:
                probe = [exe, "--help"]
                rc, out, err = C.run_capture(probe, timeout=8, env=C.child_env())
                reachable = bool((out or err).strip()) or rc in (0, 2)
            rows.append({"bridge": exe, "path": path, "reachable": reachable})
        if C.want_json():
            C.emit({"bridges": rows})
        else:
            for r in rows:
                print(f"  {'✓' if r['reachable'] else '✗'} {r['bridge']:<24} {r['path'] or '-'}")
        return 0
    if C.pop_flag(args, "--last"):
        return _debug_last()
    mode = C.pop_opt(args, "--model")
    if mode:
        from . import ai as AI
        text = " ".join(a for a in args if not a.startswith("--")).strip()
        system = AI.ASK_SYSTEM if mode == "ask" else AI.DO_SYSTEM
        ok, reply = AI.llm(text, system=system)
        print(C.c("model reply:", "cyan"))
        print(reply if ok else C.c("ERROR: " + reply, "red"))
        return 0 if ok else 1
    cmd_args = [a for a in args if a != "--yes" and a != "-y"]
    yes = "--yes" in args or "-y" in args
    command = " ".join(shlex.quote(a) if (" " in a or ";" in a) else a for a in cmd_args).strip()
    if not command:
        print(C.L("usage: minis debug <command...>", "kullanım: minis debug <komut...>"))
        return 2
    from . import policy as P
    verdict = P.evaluate(command)
    trace = {"command": command, "decision": verdict["decision"], "reason": verdict.get("reason")}
    if not C.want_json():
        print(C.c(C.L("trace", "iz"), "bold"))
        print(f"  policy : {verdict['decision']}" + (f" — {verdict.get('reason')}" if verdict.get("reason") else ""))
    if not verdict["allowed"]:
        print(C.c(C.L("blocked", "engellendi"), "red"))
        return 126
    if not C.want_json():
        print("  exec   : running …", flush=True)
    res = execute(command, assume_yes=yes, timeout=900, source="debug")
    trace.update({"exit": res["exit"], "duration_ms": res["duration_ms"], "decision": res["decision"],
                  "stdout": C.truncate(res.get("stdout", ""), 2000), "stderr": C.truncate(res.get("stderr", ""), 1500)})
    if C.want_json():
        C.emit(trace)
        return int(res["exit"])
    print(f"  timing : {C.human_ms(res['duration_ms'])}")
    print(f"  exit   : {res['exit']}" + ("" if res["exit"] == 0 else "  " + C.c("(failed)", "red")))
    if res.get("stdout"):
        print(C.c(C.L("  ── stdout ──", "  ── stdout ──"), "dim"))
        sys.stdout.write(C.truncate(res["stdout"], 1500) + ("\n" if not res["stdout"].endswith("\n") else ""))
    if res.get("stderr"):
        print(C.c("  ── stderr ──", "dim"))
        sys.stderr.write(C.truncate(res["stderr"], 1200) + "\n")
    if res["exit"] != 0:
        from . import ai as AI
        info = AI.explain_text(command, res["exit"], res.get("stderr", ""), use_model=True)
        if info.get("causes"):
            print(C.c(C.L("  hint   :", "  ipucu  :"), "yellow") + " " + info["causes"][0])
            for s in info["suggestions"][:2]:
                print("           → " + s)
        if info.get("model_explanation"):
            print("           " + C.c(info["model_explanation"], "dim"))
    return int(res["exit"])


def _debug_last() -> int:
    from . import history as H
    rows = H.load_history()
    if not rows:
        print(C.L("history is empty", "geçmiş boş"))
        return 1
    last = rows[-1]
    if C.want_json():
        C.emit(last)
        return 0
    print(f"  cmd    : {last.get('cmd')}")
    print(f"  exit   : {last.get('exit')}  ·  {C.human_ms(float(last.get('ms', 0)))}  ·  {C.iso(last.get('ts'))}")
    print(f"  cwd    : {last.get('cwd', '-')}")
    return 0


# ───────────────────────────── simulate ─────────────────────────────

def cmd_simulate(args: list[str]) -> int:
    if not args or args[0] in ("-h", "--help", "help"):
        print(C.L(
            "minis simulate — dry-run a command in a sandboxed virtual view and report side effects\n\n"
            "  minis simulate <command...>\n"
            "Shows: policy verdict, filesystem writes (redirections, touch/mkdir/rm/cp/mv targets),\n"
            "process kills, package installs and network calls that the command would make — nothing runs.\n"
            "Tip: `minis exec --dry-run -- <cmd>` is the strict policy-only preview.\n",
            "minis simulate — komutu sanal görünümde deneme, yan etkileri raporla\n\n"
            "  minis simulate <komut...>\n"
            "Gösterir: politika kararı, dosya sistemi yazımları (yönlendirme, touch/mkdir/rm/cp/mv hedefleri),\n"
            "süreç öldürmeler, paket kurulumları ve ağ çağrıları — hiçbir şey çalışmaz.\n"
            "İpucu: katı politika önizlemesi için `minis exec --dry-run -- <komut>`.\n"))
        return 0
    if len(args) == 1:
        command = args[0].strip()
    else:
        command = " ".join(shlex.quote(a) if (" " in a or ";" in a) else a for a in args).strip()
    from . import policy as P
    verdict = P.evaluate(command)
    effects = analyze_effects(command)
    payload = {"command": command, "policy": verdict, "effects": effects, "executed": False}
    if C.want_json():
        C.emit(payload)
        return 0
    label = {"allow": ("ALLOW", "İZİN", "green"), "confirm": ("CONFIRM", "ONAY", "yellow"),
             "deny": ("DENY", "RED", "red")}[verdict["decision"]]
    print(C.c(C.L("simulation (nothing executed)", "simülasyon (hiçbir şey çalışmadı)"), "bold"))
    print(f"  policy : {C.c(label[0] if not C._TR else label[1], label[2])}" + (f" — {verdict.get('reason')}" if verdict.get("reason") else ""))
    if not effects:
        print(C.L("  effects: none detected", "  yan etki: algılanan yok"))
    for e in effects:
        print(f"  {e['kind']:<9} {e['detail']}")
    return 0


def analyze_effects(command: str) -> list[dict]:
    effects = []
    # yeniden yönlendirmeler
    for m in re.finditer(r"(?<![0-9&>])>{1,2}\s*([^\s;|&<>]+)", command):
        target = m.group(1)
        if target and not target.startswith("&"):
            effects.append({"kind": "write", "detail": target})
    tokens = re.split(r"\s*(?:&&|\|\||\||;)\s*", command)
    for seg in tokens:
        t = seg.strip()
        if not t:
            continue
        try:
            argv = shlex.split(t)
        except ValueError:
            argv = t.split()
        if not argv:
            continue
        exe = os.path.basename(argv[0]) if argv else ""
        args_ = argv[1:]
        if exe in ("rm", "rmdir", "unlink", "shred"):
            targets = [a for a in args_ if not a.startswith("-")]
            effects.append({"kind": "delete", "detail": ", ".join(targets) or "(no target)"})
        elif exe in ("touch", "mkdir", "truncate"):
            targets = [a for a in args_ if not a.startswith("-")]
            effects.append({"kind": "create", "detail": ", ".join(targets) or "(no target)"})
        elif exe in ("cp", "mv", "install"):
            paths = [a for a in args_ if not a.startswith("-")]
            if len(paths) >= 2:
                effects.append({"kind": "copy" if exe == "cp" else "move", "detail": f"{paths[0]} → {paths[-1]}"})
        elif exe in ("kill", "pkill", "killall"):
            effects.append({"kind": "process", "detail": " ".join(args_)})
        elif exe in ("apt", "apt-get") and "install" in args_:
            pkgs = [a for a in args_[args_.index("install") + 1:] if not a.startswith("-")]
            effects.append({"kind": "package", "detail": "apt install " + " ".join(pkgs)})
        elif exe in ("pip", "pip3") and "install" in args_:
            effects.append({"kind": "package", "detail": "pip install " + " ".join(a for a in args_[args_.index("install") + 1:] if not a.startswith("-"))})
        elif exe in ("curl", "wget"):
            urls = [a for a in args_ if a.startswith("http")]
            effects.append({"kind": "network", "detail": ", ".join(urls) or exe})
        elif exe == "git" and args_:
            effects.append({"kind": "git", "detail": "git " + " ".join(args_[:3])})
        elif exe == "minis" and args_:
            effects.append({"kind": "minis", "detail": "minis " + " ".join(args_[:3])})
    return effects


# ───────────────────────────── profile ─────────────────────────────

def cmd_profile(args: list[str]) -> int:
    if not args or args[0] in ("-h", "--help", "help"):
        print(C.L(
            "minis profile — measure a command's wall time, CPU and peak memory (via /usr/bin/time or python)\n\n"
            "  minis profile <command...> [--trace] [--repeat N] [--json]\n"
            "  minis profile --top [--limit 10]    (slowest recorded commands from metrics)\n"
            "  minis profile --slow [--threshold 2000]  (list runs above threshold ms)\n"
            "Reports: real/user/sys time, max RSS (KB), exit code; --trace adds per-step timing for pipelines.\n",
            "minis profile — komutun duvar saati, CPU ve tepe belleğini ölç\n\n"
            "  minis profile <komut...> [--trace] [--repeat N] [--json]\n"
            "  minis profile --top [--limit 10]    (metriklerdeki en yavaş komutlar)\n"
            "  minis profile --slow [--threshold 2000]  (eşik ms üzerindeki çalıştırmalar)\n"
            "Rapor: real/user/sys süre, tepe RSS (KB), çıkış kodu; --trace ardışık komutlarda adım süresi ekler.\n"))
        return 0
    from . import metrics as M
    if C.pop_flag(args, "--top"):
        limit = C.safe_int(C.pop_opt(args, "--limit", "-n"), 10) or 10
        runs = sorted(M.load_runs(), key=lambda r: float(r.get("ms", 0)), reverse=True)[:limit]
        if C.want_json():
            C.emit({"top": runs})
        else:
            for r in runs:
                print(f"  {C.human_ms(float(r.get('ms', 0))):>8}  exit={r.get('exit')}  {C.truncate(str(r.get('cmd')), 80)}")
        return 0
    if C.pop_flag(args, "--slow"):
        th = float(C.pop_opt(args, "--threshold", default="2000") or 2000)
        runs = [r for r in M.load_runs() if float(r.get("ms", 0)) >= th]
        if C.want_json():
            C.emit({"slow": runs, "threshold_ms": th})
        else:
            for r in runs[-50:]:
                print(f"  {C.human_ms(float(r.get('ms', 0))):>8}  exit={r.get('exit')}  {C.truncate(str(r.get('cmd')), 80)}")
            if not runs:
                print(C.L(f"no runs above {th:.0f}ms", f"{th:.0f}ms üzerinde çalıştırma yok"))
        return 0
    trace = C.pop_flag(args, "--trace")
    repeat = C.safe_int(C.pop_opt(args, "--repeat", "-r"), 1) or 1
    command = " ".join(shlex.quote(a) if (" " in a or ";" in a) else a for a in args if not a.startswith("--")).strip()
    if not command:
        print(C.L("usage: minis profile <command...>", "kullanım: minis profile <komut...>"))
        return 2
    samples = []
    for _n in range(repeat):
        samples.append(_time_command(command))
    out = {"command": command, "runs": samples}
    if trace:
        out["trace"] = _trace_pipeline(command)
    if C.want_json():
        C.emit(out)
        return int(samples[-1].get("exit", 0))
    worst = max(samples, key=lambda s: float(s.get("real_s", 0)))
    print(C.c(C.L("profile", "profil"), "bold") + f"  {C.truncate(command, 70)}")
    print(f"  real {C.c(C.human_ms(float(worst['real_s']) * 1000), 'cyan')}  ·  user {worst['user_s']}s  ·  sys {worst['sys_s']}s"
          f"  ·  max RSS {int(worst.get('maxrss_kb', 0)) // 1024} MB  ·  exit {worst.get('exit')}")
    if len(samples) > 1:
        avg = sum(float(s["real_s"]) for s in samples) / len(samples)
        print(C.L(f"  average over {len(samples)} runs: {C.human_ms(avg * 1000)}", f"  {len(samples)} çalıştırma ortalaması: {C.human_ms(avg * 1000)}"))
    if trace and out.get("trace"):
        print(C.c(C.L("  per-step trace:", "  adım izi:"), "cyan"))
        for step in out["trace"]:
            print(f"    {C.human_ms(float(step['real_s']) * 1000):>8}  exit={step['exit']}  {C.truncate(step['cmd'], 70)}")
    return int(samples[-1].get("exit", 0))


def _time_command(command: str) -> dict:
    """python3 subprocess + resource.getrusage(RUSAGE_CHILDREN) ile süre/CPU/RSS ölçer."""
    code = r'''
import json, resource, subprocess, sys, time
cmd = sys.argv[1]
t0 = time.time()
p = subprocess.run(["bash", "-c", cmd], capture_output=True)
wall = time.time() - t0
ru = resource.getrusage(resource.RUSAGE_CHILDREN)
print(json.dumps({"real_s": round(wall, 3), "user_s": round(ru.ru_utime, 3), "sys_s": round(ru.ru_stime, 3),
                  "maxrss_kb": int(ru.ru_maxrss), "exit": p.returncode,
                  "stdout": p.stdout.decode("utf-8", "replace")[:4000], "stderr": p.stderr.decode("utf-8", "replace")[:2000]}))
'''
    rc, out, err = C.run_capture(["python3", "-c", code, command], timeout=1800, env=C.child_env())
    obj = C.parse_json_output(out)
    if isinstance(obj, dict):
        return obj
    return {"real_s": 0.0, "user_s": 0.0, "sys_s": 0.0, "maxrss_kb": 0, "exit": rc if rc else 1,
            "stdout": out[:1000], "stderr": (err or "profile failed")[:500]}


def _trace_pipeline(command: str) -> list[dict]:
    steps = []
    if re.search(r"(&&|\|\||;|\|)", command):
        parts = re.split(r"\s*(?:&&|\|\||\||;)\s*", command)
    else:
        parts = [command]
    for part in parts:
        if not part.strip():
            continue
        s = _time_command(part)
        steps.append({"cmd": part, "real_s": s["real_s"], "exit": s["exit"]})
    return steps
