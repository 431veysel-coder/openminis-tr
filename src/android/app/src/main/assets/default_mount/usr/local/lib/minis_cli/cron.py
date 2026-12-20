"""minis cron / watch — zamanlanmış CLI görevleri ve olay tetikleyicileri."""
from __future__ import annotations

import os
import re
import shlex
import sys
import time
from pathlib import Path

from . import core as C
from .executor import execute


def jobs_path() -> Path:
    return C.subdir("cron") / "jobs.json"


def load_jobs() -> list[dict]:
    data = C.read_json(jobs_path(), None)
    if isinstance(data, dict):
        data = data.get("jobs", [])
    return data if isinstance(data, list) else []


def save_jobs(jobs: list[dict]) -> None:
    C.write_json(jobs_path(), {"jobs": jobs})


def parse_schedule(expr: str) -> dict:
    """@hourly|@daily|@weekly ya da `*/5 * * * *` (5 alan) → {"kind":"cron","cron":expr}."""
    e = expr.strip()
    m = {"@hourly": "0 * * * *", "@daily": "0 0 * * *", "@midnight": "0 0 * * *",
         "@weekly": "0 0 * * 0", "@monthly": "0 0 1 * *", "@yearly": "0 0 1 1 *"}.get(e)
    if m:
        return {"kind": "cron", "cron": m}
    if e.startswith("every:"):
        return {"kind": "every", "every_s": max(30, int(e.split(":", 1)[1] or "60"))}
    if re.match(r"^\d{2}:\d{2}$", e):
        return {"kind": "daily_at", "at": e}
    parts = e.split()
    if len(parts) == 5:
        return {"kind": "cron", "cron": e}
    raise ValueError("schedule must be @daily, HH:MM, '*/N * * * *', '0 3 * * *' or every:SECONDS")


def _cron_field_match(field: str, value: int, low: int, high: int) -> bool:
    for part in field.split(","):
        part = part.strip()
        step = 1
        if "/" in part:
            part, step_s = part.split("/", 1)
            step = int(step_s)
        if part == "*":
            rng = range(low, high + 1)
        elif "-" in part:
            a, b = part.split("-", 1)
            rng = range(int(a), int(b) + 1)
        else:
            rng = range(int(part), int(part) + 1)
        if value in rng and (value - rng[0]) % step == 0:
            return True
    return False


def cron_due(spec: dict, now: float | None = None) -> bool:
    t = time.localtime(now if now is not None else time.time())
    kind = spec.get("kind")
    if kind == "every":
        last = float(spec.get("last_run", 0))
        return (time.time() - last) >= float(spec.get("every_s", 60))
    if kind == "daily_at":
        hh, mm = spec.get("at", "00:00").split(":")
        key = f"{t.tm_hour:02d}:{t.tm_min:02d}"
        return key == f"{int(hh):02d}:{int(mm):02d}" and spec.get("last_minute") != key + time.strftime("%Y-%m-%d", t)
    if kind == "cron":
        f = spec["cron"].split()
        minute, hour, dom, mon, dow = f
        last_dow = 7 if dow.split("-")[-1] == "7" else 6
        return (_cron_field_match(minute, t.tm_min, 0, 59) and _cron_field_match(hour, t.tm_hour, 0, 23)
                and _cron_field_match(dom, t.tm_mday, 1, 31) and _cron_field_match(mon, t.tm_mon, 1, 12)
                and _cron_field_match(dow, (t.tm_wday + 1) % 7, 0, last_dow))
    return False


def run_job(job: dict) -> dict:
    res = execute(job["command"], timeout=900, source="cron:" + job["id"], assume_yes=job.get("yes", False),
                  dry_run=False)
    out_dir = C.subdir("cron") / "out"
    out_dir.mkdir(parents=True, exist_ok=True)
    log = out_dir / f"{job['id']}.log"
    with open(log, "a", encoding="utf-8") as f:
        f.write(f"--- {C.iso()} exit={res['exit']} ms={res['duration_ms']}\n")
        f.write((res.get("stdout") or "")[:4000])
        if res.get("stderr"):
            f.write("\n[stderr] " + res["stderr"][:2000])
        f.write("\n")
    return res


def sync_to_app(job: dict) -> dict:
    """İşi uygulamanın AlarmManager tabanlı zamanlanmış görevine bağlar (minis-scheduled)."""
    if job.get("kind") == "every":
        return {"ok": False, "reason": "app scheduler supports clock times, not intervals"}
    if job.get("kind") == "cron":
        spec = job.get("cron", "").split()
        if len(spec) == 5 and spec[0].isdigit() and spec[1].isdigit() and spec[2] == "*" and spec[3] == "*":
            hh, mm = int(spec[1]), int(spec[0])
        else:
            return {"ok": False, "reason": "unsupported cron pattern for app scheduler"}
    else:
        hh, mm = job.get("at", "00:00").split(":")
        hh, mm = int(hh), int(mm)
    prompt = (C.L("Run this scheduled CLI job with shell_execute and report the exit code and the last lines:\n",
                  "Bu zamanlanmış CLI işini shell_execute ile çalıştır; çıkış kodunu ve son satırları raporla:\n")
              + f"minis cron run --id {job['id']}")
    rc, out, err = C.run_capture(["minis-scheduled", "create", "--time", f"{hh:02d}:{mm:02d}",
                                  "--label", f"minis cron: {job['id']}", "--prompt", prompt,
                                  "--repeat", "daily"], timeout=30, env=C.child_env())
    return {"ok": rc == 0, "stdout": out.strip()[:300], "stderr": err.strip()[:200]}


def cmd_cron(args: list[str]) -> int:
    sub = args[0] if args else "list"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis cron — scheduled CLI jobs\n\n"
            "  minis cron list\n"
            "  minis cron add <name> -- <command...>  --schedule '@daily'|'HH:MM'|'*/5 * * * *'|'every:300'\n"
            "  minis cron rm <name|id> | enable <name> | disable <name>\n"
            "  minis cron run --id <id>        (run one job now)\n"
            "  minis cron run-due              (run all jobs whose schedule is due — call from a loop)\n"
            "  minis cron daemon [--interval 30]   (foreground loop while the app is alive)\n"
            "  minis cron sync                 (mirror jobs into the app's AlarmManager scheduler)\n"
            "  minis cron install-crontab      (write ~/.minis/cron/crontab.txt for busybox crond)\n"
            "Note: when the app is suspended, a foreground daemon pauses; `cron sync` is the\n"
            "durable path because the app scheduler wakes up via AlarmManager.\n",
            "minis cron — zamanlanmış CLI görevleri\n\n"
            "  minis cron list\n"
            "  minis cron add <ad> -- <komut...>  --schedule '@daily'|'SS:DD'|'*/5 * * * *'|'every:300'\n"
            "  minis cron rm <ad|id> | enable <ad> | disable <ad>\n"
            "  minis cron run --id <id>        (bir işi şimdi çalıştır)\n"
            "  minis cron run-due              (zamanı gelen işleri çalıştır — döngüden çağır)\n"
            "  minis cron daemon [--interval 30]   (uygulama açıkken ön planda döngü)\n"
            "  minis cron sync                 (işleri uygulamanın AlarmManager zamanlayıcısına kopyalar)\n"
            "  minis cron install-crontab      ~/.minis/cron/crontab.txt dosyasını yazar\n"
            "Not: uygulama askıya alınınca ön plandaki daemon duraklar; kalıcı yol `cron sync`tir\n"
            "çünkü uygulama zamanlayıcısı AlarmManager ile uyanır.\n"))
        return 0
    jobs = load_jobs()
    if sub == "list":
        if C.want_json():
            C.emit({"jobs": jobs})
            return 0
        if not jobs:
            print(C.L("no cron jobs", "cron işi yok"))
        for j in jobs:
            state = C.c("on", "green") if j.get("enabled", True) else C.c("off", "dim")
            print(f"  {j['id']:<10} {state:<10} {j['name']:<18} {j.get('schedule'):<16} {C.truncate(j['command'], 60)}")
        return 0
    if sub == "add":
        name = args[1] if len(args) > 1 else ""
        sched = C.pop_opt(args, "--schedule", "-s", default="")
        schedule_arg = sched or "@daily"
        cmd_text = ""
        if "--" in args:
            i = args.index("--")
            cmd_text = " ".join(args[i + 1:]).strip()
            args = args[:i]
        else:
            cmd_text = " ".join(args[2:]).strip()
        if not name or not cmd_text:
            print(C.L("usage: minis cron add <name> -- <command...> --schedule '@daily'",
                      "kullanım: minis cron add <ad> -- <komut...> --schedule '@daily'"))
            return 2
        try:
            kind = parse_schedule(schedule_arg)
        except Exception as e:
            print(C.L(f"invalid schedule: {e}", f"geçersiz zamanlama: {e}"))
            return 2
        jid = C.sha256_hex(f"{name}{C.now_ms()}".encode())[:8]
        job = {"id": jid, "name": name, "command": cmd_text, "schedule": schedule_arg,
               "enabled": True, "created": C.now_ms(), "last_run": 0, "runs": 0, **kind}
        jobs.append(job)
        save_jobs(jobs)
        print(C.L(f"added cron job '{name}' [{jid}] schedule={schedule_arg}",
                  f"cron işi eklendi '{name}' [{jid}] zamanlama={schedule_arg}"))
        return 0
    if sub in ("rm", "remove", "delete"):
        key = args[1] if len(args) > 1 else ""
        before = len(jobs)
        jobs = [j for j in jobs if j["id"] != key and j["name"] != key]
        save_jobs(jobs)
        print(C.L(f"removed {before - len(jobs)} job(s)", f"{before - len(jobs)} iş silindi"))
        return 0 if len(jobs) < before else 1
    if sub in ("enable", "disable"):
        key = args[1] if len(args) > 1 else ""
        for j in jobs:
            if j["id"] == key or j["name"] == key:
                j["enabled"] = (sub == "enable")
        save_jobs(jobs)
        print(C.L(f"{sub}d {key}", f"{key} {sub}"))
        return 0
    if sub == "run":
        key = C.pop_opt(args, "--id", default="") or (args[1] if len(args) > 1 else "")
        for j in jobs:
            if j["id"] == key or j["name"] == key:
                res = run_job(j)
                j["last_run"] = time.time()
                j["runs"] = int(j.get("runs", 0)) + 1
                save_jobs(jobs)
                if not C.want_json() and res.get("stdout"):
                    sys.stdout.write(res["stdout"])
                if C.want_json():
                    C.emit({"job": j["id"], "exit": res["exit"], "duration_ms": res["duration_ms"]})
                return res["exit"]
        print(C.L("no such job", "iş bulunamadı"))
        return 1
    if sub == "run-due":
        ran = 0
        for j in jobs:
            if not j.get("enabled", True):
                continue
            if j.get("kind") == "cron":
                if cron_due(dict(j)):
                    stamp = time.strftime("%Y%m%d%H%M")
                    if j.get("last_stamp") == stamp:
                        continue
                    j["last_stamp"] = stamp
                    run_job(j)
                    j["last_run"] = time.time()
                    j["runs"] = int(j.get("runs", 0)) + 1
                    ran += 1
            elif j.get("kind") == "every":
                if cron_due(dict(j)):
                    run_job(j)
                    j["last_run"] = time.time()
                    j["runs"] = int(j.get("runs", 0)) + 1
                    ran += 1
            elif j.get("kind") == "daily_at":
                hh, mm = j.get("at", "00:00").split(":")
                now = time.localtime()
                key = f"{now.tm_hour:02d}:{now.tm_min:02d}:{time.strftime('%Y-%m-%d')}"
                if now.tm_hour == int(hh) and now.tm_min == int(mm) and j.get("last_key") != key:
                    j["last_key"] = key
                    run_job(j)
                    j["last_run"] = time.time()
                    j["runs"] = int(j.get("runs", 0)) + 1
                    ran += 1
        save_jobs(jobs)
        if C.want_json():
            C.emit({"ran": ran})
        else:
            print(C.L(f"ran {ran} due job(s)", f"{ran} zamanı gelen iş çalıştı"))
        return 0
    if sub == "daemon":
        interval = C.safe_int(C.pop_opt(args, "--interval", "-i"), 30) or 30
        print(C.L(f"cron daemon: checking every {interval}s (Ctrl+C to stop)",
                  f"cron daemon: her {interval}sn kontrol (Ctrl+C ile durdur)"))
        try:
            while True:
                cmd_cron(["run-due"])
                time.sleep(interval)
        except KeyboardInterrupt:
            return 0
    if sub == "sync":
        out = []
        for j in jobs:
            if j.get("enabled", True):
                out.append({"job": j["id"], **sync_to_app(j)})
        if C.want_json():
            C.emit({"synced": out})
        else:
            for r in out:
                print(("✓ " if r.get("ok") else "✗ ") + r["job"]
                      + ("" if r.get("ok") else f"  ({r.get('reason') or r.get('stderr')})"))
        return 0
    if sub == "install-crontab":
        lines = ["SHELL=/bin/bash", "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"]
        for j in jobs:
            if not j.get("enabled", True):
                continue
            if j.get("kind") == "cron":
                lines.append(f"{j['cron']} /usr/local/bin/minis cron run --id {j['id']} >/dev/null 2>&1")
            elif j.get("kind") == "daily_at":
                hh, mm = j["at"].split(":")
                lines.append(f"{int(mm)} {int(hh)} * * * /usr/local/bin/minis cron run --id {j['id']} >/dev/null 2>&1")
        p = C.subdir("cron") / "crontab.txt"
        p.write_text("\n".join(lines) + "\n", encoding="utf-8")
        print(C.L(f"wrote {p}", f"{p} yazıldı"))
        return 0
    print(C.L(f"unknown cron subcommand: {sub}", f"bilinmeyen cron alt komutu: {sub}"))
    return 2


# ───────────────────────────── watch ─────────────────────────────

WATCHABLE_EVENTS = ["battery_low", "battery_ok", "doze_enter", "doze_exit", "network_available", "network_lost"]


def cmd_watch(args: list[str]) -> int:
    sub = args[0] if args else "help"
    if sub in ("-h", "--help", "help"):
        print(C.L(
            "minis watch — event triggers for CLI commands\n\n"
            "  minis watch file <path> --run <cmd...> [--interval 2] [--once] [--debounce 1]\n"
            "  minis watch event <battery_low|network_lost|...> --run <cmd...>   (host event via minis-on-event)\n"
            "  minis watch battery --below 20 --run <cmd...>                     (poll android-device)\n"
            "  minis watch list | rm <name>\n"
            "  minis watch run <name>                                            (fire a hook manually)\n"
            "Watchers run in the foreground; `watch event` registers a durable hook under\n"
            "/var/minis/hooks so the app can execute it when the event fires.\n",
            "minis watch — CLI komutları için olay tetikleyicileri\n\n"
            "  minis watch file <yol> --run <komut...> [--interval 2] [--once] [--debounce 1]\n"
            "  minis watch event <battery_low|network_lost|...> --run <komut...>   (minis-on-event ile host olayı)\n"
            "  minis watch battery --below 20 --run <komut...>                     (android-device yoklaması)\n"
            "  minis watch list | rm <ad>\n"
            "  minis watch run <ad>                                                (kancayı elle ateşle)\n"
            "Ön planda çalışır; `watch event` /var/minis/hooks altına kalıcı kanca kaydeder ki\n"
            "olay oluştuğunda uygulama çalıştırabilsin.\n"))
        return 0
    if sub == "list":
        hooks = _list_hooks()
        if C.want_json():
            C.emit({"hooks": hooks})
        else:
            for h in hooks:
                print(f"  {h['event']:<20} → {h['script']}")
            if not hooks:
                print(C.L("no event hooks", "olay kancası yok"))
        return 0
    if sub == "run":
        name = args[1] if len(args) > 1 else ""
        script = Path("/var/minis/hooks") / f"{name}.sh"
        if not script.is_file():
            print(C.L(f"no hook: {name}", f"kanca yok: {name}"))
            return 1
        rc, out, err = C.run_capture(["bash", str(script)], timeout=600, env=C.child_env())
        sys.stdout.write(out)
        sys.stderr.write(err)
        return rc
    if sub == "rm":
        name = args[1] if len(args) > 1 else ""
        hooks = _list_hooks()
        for h in hooks:
            if h["event"] == name or Path(h["script"]).stem == name:
                C.run_capture(["minis-on-event", "unregister", h["event"]], timeout=15, env=C.child_env())
        p = C.subdir("watch") / "watchers.json"
        rows = C.read_json(p, []) or []
        rows = [r for r in rows if r.get("name") != name]
        C.write_json(p, rows)
        print(C.L(f"removed watcher {name}", f"{name} izleyicisi silindi"))
        return 0
    if sub in ("file", "path"):
        return _watch_file(args[1:])
    if sub == "event":
        return _watch_event(args[1:])
    if sub == "battery":
        rest = args[1:]
        below = C.safe_int(C.pop_opt(rest, "--below", default="20"), 20) or 20
        interval = C.safe_int(C.pop_opt(rest, "--interval", "-i", default="60"), 60) or 60
        cmd_text = _extract_run(rest)
        if not cmd_text:
            print(C.L("usage: minis watch battery --below 20 --run <cmd>",
                      "kullanım: minis watch battery --below 20 --run <komut>"))
            return 2
        last_state = None
        print(C.L(f"watching battery (action below {below}%), every {interval}s",
                  f"pil izleniyor (%{below} altında tetik), her {interval}sn"))
        try:
            while True:
                info = C.call_bridge_json("android-device", ["battery"]) or {}
                pct = info.get("percentage") or info.get("level") or info.get("battery")
                low = isinstance(pct, (int, float)) and pct <= below
                if low and last_state is not True:
                    res = execute(cmd_text, timeout=600, source="watch:battery")
                    print(C.L(f"[battery {pct}%] ran → exit {res['exit']}", f"[pil %{pct}] çalıştı → çıkış {res['exit']}"))
                last_state = low
                time.sleep(interval)
        except KeyboardInterrupt:
            return 0
    print(C.L(f"unknown watch subcommand: {sub}", f"bilinmeyen watch alt komutu: {sub}"))
    return 2


def _extract_run(rest: list[str]) -> str:
    if "--run" in rest:
        i = rest.index("--run")
        tail = rest[i + 1:]
        out = []
        for a in tail:
            if a.startswith("--") and not out:
                break
            out.append(shlex.quote(a) if (" " in a or ";" in a) else a)
        return " ".join(out).strip()
    return ""


def _watch_file(args: list[str]) -> int:
    path = args[0] if args else ""
    interval = 2.0
    debounce = 0.0
    once = False
    cmd_parts = []
    i = 1
    while i < len(args):
        a = args[i]
        if a == "--interval":
            interval = float(args[i + 1]); i += 2; continue
        if a == "--debounce":
            debounce = float(args[i + 1]); i += 2; continue
        if a == "--once":
            once = True; i += 1; continue
        if a == "--run":
            cmd_parts = args[i + 1:]; break
        i += 1
    cmd_text = " ".join(shlex.quote(a) if (" " in a or ";" in a) else a for a in cmd_parts).strip()
    if not path or not cmd_text:
        print(C.L("usage: minis watch file <path> --run <cmd...>", "kullanım: minis watch file <yol> --run <komut...>"))
        return 2
    target = Path(path).expanduser()
    p = C.subdir("watch") / "watchers.json"
    rows = C.read_json(p, []) or []
    rows.append({"name": target.name, "kind": "file", "path": str(target), "command": cmd_text, "interval": interval})
    C.write_json(p, rows)

    def stamp():
        try:
            st = target.stat()
            return (st.st_mtime_ns, st.st_size)
        except FileNotFoundError:
            return None

    prev = stamp()
    print(C.L(f"watching {target} (every {interval}s) — Ctrl+C to stop",
              f"{target} izleniyor ({interval}sn) — Ctrl+C ile durdur"))
    last_fire = 0.0
    try:
        while True:
            time.sleep(interval)
            cur = stamp()
            if cur != prev:
                prev = cur
                now = time.time()
                if debounce and (now - last_fire) < debounce:
                    continue
                last_fire = now
                res = execute(cmd_text, timeout=900, source="watch:file")
                print(C.L(f"[changed] exit={res['exit']} {C.human_ms(res['duration_ms'])}",
                          f"[değişti] çıkış={res['exit']} {C.human_ms(res['duration_ms'])}"))
                if res.get("stdout"):
                    sys.stdout.write(C.truncate(res["stdout"], 400) + "\n")
                if once:
                    return res["exit"]
    except KeyboardInterrupt:
        return 0


def _hook_script(event: str, cmd_text: str) -> Path:
    hooks = Path("/var/minis/hooks")
    hooks.mkdir(parents=True, exist_ok=True)
    safe_event = re.sub(r"[^a-z0-9_]", "_", event.lower())
    script = hooks / f"minis-watch-{safe_event}.sh"
    script.write_text(
        "#!/bin/bash\n"
        "# generated by `minis watch event` — executes through the policy/audit layer\n"
        f"exec /usr/local/bin/minis exec --yes -- {shlex.quote(cmd_text)}\n",
        encoding="utf-8")
    try:
        os.chmod(script, 0o700)
    except Exception:
        pass
    return script


def _list_hooks() -> list[dict]:
    res = C.call_bridge_json("minis-on-event", ["list"]) or {}
    out = []
    if isinstance(res, dict):
        data = res.get("hooks") if isinstance(res.get("hooks"), dict) else res
        for k, v in data.items():
            if k.startswith("_") or k in ("ok", "exit"):
                continue
            if isinstance(v, (str, list, dict)):
                out.append({"event": k, "script": v if isinstance(v, str) else C.json.dumps(v, ensure_ascii=False)})
    return out


def _watch_event(args: list[str]) -> int:
    event = args[0] if args else ""
    if event not in WATCHABLE_EVENTS:
        print(C.L(f"event must be one of: {', '.join(WATCHABLE_EVENTS)}",
                  f"olay şunlardan biri olmalı: {', '.join(WATCHABLE_EVENTS)}"))
        return 2
    cmd_text = _extract_run(args[1:])
    if not cmd_text:
        print(C.L("usage: minis watch event <event> --run <cmd...>", "kullanım: minis watch event <olay> --run <komut...>"))
        return 2
    script = _hook_script(event, cmd_text)
    res = C.call_bridge_json("minis-on-event", ["register", event, str(script)], timeout=20) or {}
    ok = res.get("_exit", 0) == 0 and "error" not in str(res).lower()[:120]
    print(C.L(f"registered {event} → {script} ({'ok' if ok else 'FAILED: ' + str(res)[:120]})",
              f"{event} kaydedildi → {script} ({'tamam' if ok else 'BAŞARISIZ: ' + str(res)[:120]})"))
    return 0 if ok else 1
