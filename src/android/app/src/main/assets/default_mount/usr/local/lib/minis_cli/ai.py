"""minis ask / do / explain / suggest / learn / synthesize — model destekli CLI yardımcıları."""
from __future__ import annotations

import json
import os
import re
import shlex
import sys
from pathlib import Path

from . import core as C
from . import history as H
from .executor import execute

DEFAULT_TIMEOUT = 120


def list_models() -> list[dict]:
    res = C.call_bridge_json("minis-model-use", ["list"], timeout=20) or {}
    models = res.get("models") if isinstance(res, dict) else None
    return models if isinstance(models, list) else []


def pick_model(models: list[dict] | None = None) -> str | None:
    env = os.environ.get("MINIS_AI_MODEL")
    if env:
        return env
    models = models if models is not None else list_models()
    for m in models:
        if not isinstance(m, dict):
            continue
        mods = m.get("modalities") or m.get("output_modalities") or m.get("outputs") or []
        if isinstance(mods, list) and ("text_output" in mods or "text" in mods or not mods):
            return m.get("id") or m.get("model_id") or m.get("name")
    if models:
        first = models[0]
        if isinstance(first, dict):
            return first.get("id") or first.get("model_id") or first.get("name")
    return None


def llm(prompt: str, system: str | None = None, model: str | None = None,
        max_tokens: int = 1024) -> tuple[bool, str]:
    """minis-model-use üzerinden tek turlu metin üretimi. (ok, text)"""
    m = model or pick_model()
    if not m:
        return False, C.L("no model configured (Settings → Model Groups) — use --offline heuristics or set MINIS_AI_MODEL",
                          "yapılandırılmış model yok (Ayarlar → Model Grupları) — çevrimdışı sezgisel modu kullanın veya MINIS_AI_MODEL ayarlayın")
    body = {"messages": ([{"role": "system", "content": system}] if system else []) + [{"role": "user", "content": prompt}],
            "max_tokens": max_tokens, "temperature": 0.2}
    rc, out, err = C.run_capture(["minis-model-use", "run", "--model", m, "--input", "-"],
                                 timeout=DEFAULT_TIMEOUT, input_text=C.json.dumps(body),
                                 env=C.child_env())
    parsed = C.parse_json_output(out)
    if isinstance(parsed, dict):
        text = parsed.get("text") or parsed.get("content") or ""
        if isinstance(parsed.get("error"), str) and not text:
            return False, parsed.get("message") or parsed["error"]
        return True, str(text)
    if rc != 0:
        return False, (err or out or f"exit {rc}").strip()[:400]
    return True, out.strip()


def _strip_code_fence(text: str) -> str:
    t = text.strip()
    m = re.search(r"```(?:json|bash|sh|shell|yaml)?\s*\n(.*?)```", t, re.S)
    if m:
        return m.group(1).strip()
    return t


def _parse_json_any(text: str):
    t = _strip_code_fence(text)
    obj = C.parse_json_output(t)
    if obj is not None:
        return obj
    # JSON array tek satırlık olabilir
    m = re.search(r"(\{.*\}|\[.*\])", t, re.S)
    if m:
        return C.parse_json_output(m.group(1))
    return None


# ───────────────────────────── ask ─────────────────────────────

ASK_SYSTEM = (
    "You translate a natural-language request into ONE safe shell command for an Android Ubuntu Linux sandbox (PRoot). "
    "You know these helpers: minis (CLI manager), minis-ps, minis-scheduled, minis-model-use, minis-sessions-cli, "
    "android-device, android-notify? (minis-notify), android-speak, android-speech, android-a11y-cli, android-location, "
    "android-weather, android-calendar, android-contacts, android-clipboard, android-photos, android-player. "
    "Respond with strict JSON: {\"command\": \"...\", \"explanation\": \"one line\", \"risk\": \"safe|confirm|dangerous\"}."
)


def cmd_ask(args: list[str]) -> int:
    if not args or args[0] in ("-h", "--help", "help"):
        print(C.L(
            "minis ask — turn natural language into a shell command (and optionally run it)\n\n"
            "  minis ask \"sandbox loglarını temizle ve yeniden başlat\"\n"
            "  minis ask --run \"...\"        (execute after policy check)\n"
            "  minis ask --json \"...\"       (structured output)\n"
            "  minis ask --offline \"...\"    (no model: keyword heuristics)\n",
            "minis ask — doğal dili kabuk komutuna çevir (isteğe bağlı çalıştır)\n\n"
            "  minis ask \"sandbox loglarını temizle ve yeniden başlat\"\n"
            "  minis ask --run \"...\"        (politika kontrolünden sonra çalıştır)\n"
            "  minis ask --json \"...\"       (yapılandırılmış çıktı)\n"
            "  minis ask --offline \"...\"    (model yoksa: anahtar kelime sezgileri)\n"))
        return 0
    run = C.pop_flag(args, "--run", "-r")
    offline = C.pop_flag(args, "--offline")
    model = C.pop_opt(args, "--model", "-m")
    text = " ".join(a for a in args if not a.startswith("--")).strip()
    if not text:
        print(C.L("usage: minis ask <text>", "kullanım: minis ask <metin>"))
        return 2
    suggestion = None
    if not offline:
        ok, reply = llm(f"Request: {text}", system=ASK_SYSTEM, model=model, max_tokens=400)
        if ok:
            obj = _parse_json_any(reply)
            if isinstance(obj, dict) and obj.get("command"):
                suggestion = {"command": str(obj["command"]).strip(), "explanation": str(obj.get("explanation", "")),
                              "risk": str(obj.get("risk", "confirm")), "source": "model"}
    if suggestion is None:
        suggestion = offline_ask(text)
    if C.want_json():
        C.emit(suggestion)
    else:
        print(f"{C.c('$', 'green')} {suggestion['command']}")
        if suggestion.get("explanation"):
            print(f"  {C.c(suggestion['explanation'], 'dim')}")
    if run:
        res = execute(suggestion["command"], assume_yes=False, timeout=600, source="ask")
        if not C.want_json():
            if res["stdout"]:
                sys.stdout.write(res["stdout"])
            if res["stderr"]:
                sys.stderr.write(res["stderr"])
        return int(res["exit"])
    return 0


def offline_ask(text: str) -> dict:
    t = text.lower()
    rules = [
        (r"log|günlük", "minis logs --level error --lines 50", "Show recent error logs"),
        (r"sandbox.*(yeniden başlat|restart)|restart.*sandbox", "minis status --json && echo 'restart via app Settings → Sandbox'", "Restart hint"),
        (r"geçici.*temizle|temizle.*log|log.*temizle|clean.*log", "minis logs prune --older-than 7d", "Prune logs"),
        (r"disk|yer|alan", "df -h / /var/minis && du -sh /var/minis/* 2>/dev/null | sort -h | tail -10", "Disk usage"),
        (r"pil|battery", "android-device battery", "Battery status"),
        (r"konum|location", "android-location current", "Location"),
        (r"hava|weather", "android-weather", "Weather"),
        (r"süreç|process|ps|top", "minis ps", "Processes"),
        (r"ağ|network|ip", "ip addr 2>/dev/null || cat /proc/net/route", "Network"),
        (r"oturum|session", "minis sessions list --limit 5", "Recent sessions"),
        (r"dosya|file", "ls -la /var/minis/workspace", "Workspace files"),
        (r"zamanla|schedule|cron", "minis cron list", "Cron jobs"),
        (r"sağlık|health|durum|status", "minis status", "Status"),
        (r"güncelle|update|git", "minis ci status", "CI status"),
        (r"ses|speak|oku", "android-speak status", "TTS status"),
    ]
    for pat, cmd, expl in rules:
        if re.search(pat, t):
            return {"command": cmd, "explanation": expl + C.L(" (offline heuristic)", " (çevrimdışı sezgi)"), "risk": "safe", "source": "offline"}
    return {"command": "minis status", "explanation": C.L("No model available and no heuristic matched — showing status.",
                                                            "Model yok ve sezgisel kural eşleşmedi — durum gösteriliyor."),
            "risk": "safe", "source": "offline"}


# ───────────────────────────── do (autonomous goal loop) ─────────────────────────────

DO_SYSTEM = (
    "You are the planner for a CLI agent on an Android Ubuntu (PRoot) sandbox. "
    "Given a goal, reply with STRICT JSON only: {\"steps\": [{\"cmd\": \"...\", \"why\": \"short\"}]} "
    "with 1–8 sequential shell commands. Prefer `minis ...` helpers when relevant. "
    "Each command runs through a policy layer; avoid interactive commands. "
    "If a step fails you will receive the stderr and may return {\"fix\": \"<new command for the failed step>\"}."
)


def _plan_offline(goal: str) -> list[dict]:
    t = goal.lower()
    steps = []
    if any(w in t for w in ("temizle", "clean", "temizlik")):
        steps.append({"cmd": "find /var/minis/workspace -maxdepth 2 -type f -name '*.tmp' -delete", "why": "tmp files"})
        steps.append({"cmd": "minis logs prune --older-than 7d", "why": "old logs"})
    if any(w in t for w in ("yeniden başlat", "restart", "servis")):
        steps.append({"cmd": "minis status --json", "why": "check state"})
        steps.append({"cmd": "pkill -HUP -f 'minis-sandbox' 2>/dev/null || echo 'no sandbox pid'", "why": "signal reload"})
    if any(w in t for w in ("log", "günlük")):
        steps.append({"cmd": "minis logs --level error --lines 30", "why": "inspect errors"})
    if any(w in t for w in ("disk", "yer", "alan")):
        steps.append({"cmd": "df -h / /var/minis", "why": "disk usage"})
    if not steps:
        steps.append({"cmd": "minis status", "why": "status"})
        steps.append({"cmd": "uname -a && df -h / | tail -1", "why": "system summary"})
    return steps


def cmd_do(args: list[str]) -> int:
    if not args or args[0] in ("-h", "--help", "help"):
        print(C.L(
            "minis do — autonomous goal loop (plan → execute → verify/fix)\n\n"
            "  minis do \"sandbox'ı temizle ve servisi yeniden başlat\" [--auto|--interactive]\n"
            "  minis do \"...\" --fix        (on a failed step ask the model for a fix, once per step)\n"
            "  minis do \"...\" --dry-run    (plan only)\n"
            "  minis do \"...\" --json       (plan + per-step results)\n"
            "Modes: --auto runs every step through `minis exec --yes`; --interactive (default on a TTY)\n"
            "asks y/n before each step. Without a configured model the offline planner is used.\n",
            "minis do — otonom hedef döngüsü (plan → uygula → doğrula/düzelt)\n\n"
            "  minis do \"sandbox'ı temizle ve servisi yeniden başlat\" [--auto|--interactive]\n"
            "  minis do \"...\" --fix        (başarısız adımda modelden düzeltme iste, adım başına bir kez)\n"
            "  minis do \"...\" --dry-run    (yalnızca plan)\n"
            "  minis do \"...\" --json       (plan + adım sonuçları)\n"
            "Modlar: --auto tüm adımları `minis exec --yes` ile çalıştırır; --interactive (TTY'de varsayılan)\n"
            "her adımdan önce e/h sorar. Yapılandırılmış model yoksa çevrimdışı planlayıcı kullanılır.\n"))
        return 0
    auto = C.pop_flag(args, "--auto", "-y", "--yes")
    interactive = C.pop_flag(args, "--interactive", "-i")
    fix = C.pop_flag(args, "--fix")
    dry = C.pop_flag(args, "--dry-run", "-n")
    model = C.pop_opt(args, "--model", "-m")
    goal = " ".join(a for a in args if not a.startswith("--")).strip()
    if not goal:
        print(C.L("usage: minis do \"<goal>\"", "kullanım: minis do \"<hedef>\""))
        return 2
    plan = None
    source = "offline"
    ok, reply = llm(f"Goal: {goal}", system=DO_SYSTEM, model=model, max_tokens=900)
    if ok:
        obj = _parse_json_any(reply)
        if isinstance(obj, dict) and isinstance(obj.get("steps"), list) and obj["steps"]:
            plan = [{"cmd": str(s.get("cmd") if isinstance(s, dict) else s), "why": str(s.get("why", "")) if isinstance(s, dict) else ""}
                    for s in obj["steps"]
                    if (s.get("cmd") if isinstance(s, dict) else s)]
            source = "model"
    if not plan:
        plan = _plan_offline(goal)
    is_tty = os.isatty(0)
    if interactive or not auto and is_tty:
        mode = "interactive"
    else:
        mode = "auto"
    results = []
    if not C.want_json():
        print(C.c(C.L(f"plan ({len(plan)} steps, {source})", f"plan ({len(plan)} adım, {source})"), "bold"))
        for i, s in enumerate(plan, 1):
            print(f"  {i}. {C.truncate(s['cmd'], 100)}" + (f"  {C.c('# ' + s['why'], 'dim')}" if s.get("why") else ""))
    if dry:
        if C.want_json():
            C.emit({"goal": goal, "source": source, "mode": mode, "plan": plan, "dry_run": True})
        return 0
    final = 0
    for i, s in enumerate(plan, 1):
        cmd = s["cmd"]
        if mode == "interactive" and is_tty and not C.want_json():
            try:
                ans = input(C.L(f"run step {i}? [e/H] ", f"{i}. adım çalışsın mı? [e/H] ")).strip().lower()
            except (EOFError, KeyboardInterrupt):
                ans = "h"
            if ans not in ("e", "evet", "y", "yes"):
                results.append({"n": i, "cmd": cmd, "exit": 130, "skipped": True})
                final = 130
                continue
        res = execute(cmd, assume_yes=(mode == "auto"), timeout=900, source="do")
        rec = {"n": i, "cmd": cmd, "exit": res["exit"], "duration_ms": res["duration_ms"],
               "stdout": C.truncate(res.get("stdout", ""), 2000), "stderr": C.truncate(res.get("stderr", ""), 1000)}
        if res["exit"] != 0 and fix:
            ok2, reply2 = llm(
                f"Goal: {goal}\nFailed step: {cmd}\nExit code: {res['exit']}\nstderr:\n{C.truncate(res.get('stderr', ''), 1500)}\n"
                "Reply STRICT JSON: {\"fix\": \"<new command>\"} or {\"fix\": null}.",
                system=DO_SYSTEM, model=model, max_tokens=500)
            if ok2:
                obj2 = _parse_json_any(reply2)
                fixed_cmd = obj2.get("fix") if isinstance(obj2, dict) else None
                if fixed_cmd:
                    rec["fix"] = fixed_cmd
                    res2 = execute(str(fixed_cmd), assume_yes=(mode == "auto"), timeout=900, source="do:fix")
                    rec["fix_exit"] = res2["exit"]
                    rec["fix_stderr"] = C.truncate(res2.get("stderr", ""), 800)
                    rec["fix_stdout"] = C.truncate(res2.get("stdout", ""), 1200)
                    res = res2
        results.append(rec)
        if not C.want_json():
            mark = C.c("✓", "green") if res["exit"] == 0 else C.c("✗", "red")
            print(f"{mark} [{i}/{len(plan)}] {C.truncate(cmd, 80)}  {C.c(C.human_ms(res['duration_ms']), 'dim')}"
                  + (C.c("  (fixed)", "yellow") if rec.get("fix_exit") == 0 else ""))
            if res["exit"] != 0 and res.get("stderr"):
                sys.stderr.write(C.truncate(res["stderr"], 400) + "\n")
        final = res["exit"]
        if res["exit"] != 0:
            break
    if C.want_json():
        C.emit({"goal": goal, "source": source, "mode": mode, "plan": plan, "steps": results, "exit": final})
    return int(final)


# ───────────────────────────── explain ─────────────────────────────

ERROR_RULES = [
    (r"command not found", ["komut PATH'te yok; yazımı kontrol edin",
                            "`which <komut>` · apt-get install -y <paket> · `minis-dev-setup` çalıştırın"],
     ["command is not on PATH; check the spelling", "`which <cmd>` · apt-get install -y <pkg> · run `minis-dev-setup`"]),
    (r"permission denied", ["dosya/klasör izni yok veya root gerekiyor",
                            "`ls -l <yol>` · gerekirse `android-su -c '<komut>'` ya da `chmod +x`"],
     ["permission missing or root required", "`ls -l <path>` · retry with `android-su -c '<cmd>'` or `chmod +x`"]),
    (r"no such file or directory", ["yol yanlış ya da dosya yok",
                                     "`ls -la <yol>` · workspace yolu `/var/minis/workspace`"],
     ["wrong path or missing file", "`ls -la <path>` · workspace lives at `/var/minis/workspace`"]),
    (r"no space left on device", ["disk doldu", "`df -h` · `minis logs prune` · `apt-get clean` · `du -sh /var/minis/* | sort -h`"],
     ["disk is full", "`df -h` · `minis logs prune` · `apt-get clean` · `du -sh /var/minis/* | sort -h`"]),
    (r"read-only file system", ["salt okunur dosya sistemi", "yazılabilir konuma yazın: /var/minis/workspace veya $HOME"],
     ["read-only filesystem", "write under /var/minis/workspace or $HOME"]),
    (r"killed|out of memory|cannot allocate", ["süreç bellek yüzünden öldürüldü (OOM)",
                                                "`free -m` · `minis ps` · daha az eşzamanlı iş deneyin"],
     ["process killed by OOM", "`free -m` · `minis ps` · reduce concurrent work"]),
    (r"unable to locate package|has no installation candidate", ["paket adı yanlış veya depo güncel değil",
                                                                  "`apt-get update` · `minis-mirror auto`"],
     ["package name wrong or index stale", "`apt-get update` · `minis-mirror auto`"]),
    (r"dpkg was interrupted|dpkg.*error", ["dpkg yarım kalmış", "`dpkg --configure -a`"],
     ["dpkg interrupted", "`dpkg --configure -a`"]),
    (r"address already in use", ["port kullanımda", "`minis ps` · `ss -ltnp` · farklı port seçin"],
     ["port in use", "`minis ps` · `ss -ltnp` · use another port"]),
    (r"connection refused|timed out|could not resolve|network is unreachable", ["ağ/servis erişilemedi",
                                                                                 "`curl -I https://example.com` · `minis-mirror auto` · DoH ayarlarını kontrol edin"],
     ["network/service unreachable", "`curl -I https://example.com` · `minis-mirror auto` · check DoH settings"]),
    (r"is not a git repository", ["git deposu değil", "`git init` ya da doğru dizinde çalışın: `git -C <yol>`"],
     ["not a git repository", "`git init` or run in the right directory: `git -C <path>`"]),
    (r"blocked by policy", ["minis politikası bu komutu engelledi", "`minis policy show` · `minis policy check <komut>` · gerekirse `minis policy set`"],
     ["minis policy blocked this command", "`minis policy show` · `minis policy check <cmd>` · adjust with `minis policy set`"]),
    (r"vault authentication failed", ["kasa anahtarı yanlış veya dosya bozulmuş", "MINIS_VAULT_KEY ortam değişkenini kontrol edin"],
     ["vault key wrong or file tampered", "check MINIS_VAULT_KEY"]),
]


def explain_text(command: str, exit_code: int, stderr: str, use_model: bool = True) -> dict:
    hay = f"{stderr}\n{command}".lower()
    hits = []
    for pat, tr_list, en_list in ERROR_RULES:
        if re.search(pat, hay):
            hits.append({"pattern": pat, "causes": tr_list if C._TR else en_list})
    out = {"command": command, "exit": exit_code, "causes": [h["causes"][0] for h in hits],
           "suggestions": [], "source": "rules"}
    for h in hits:
        out["suggestions"].extend(h["causes"][1:])
    if not hits and use_model:
        ok, reply = llm(
            f"A shell command failed.\ncommand: {command}\nexit: {exit_code}\nstderr:\n{C.truncate(stderr, 1500)}\n"
            "Reply as one short paragraph in English: likely cause and the exact next command to try.")
        if ok and reply.strip():
            out["model_explanation"] = reply.strip()
            out["source"] = "model"
    elif not hits and not use_model:
        out["causes"].append(C.L("no rule matched — inspect the error text and `minis debug` the command",
                                 "kural eşleşmedi — hata metnine bakın ve `minis debug` ile inceleyin"))
    return out


def cmd_explain(args: list[str]) -> int:
    if not args or args[0] in ("-h", "--help", "help"):
        print(C.L(
            "minis explain — explain a failing command and suggest fixes\n\n"
            "  minis explain <command...>          (runs it, captures stderr, explains)\n"
            "  minis explain --last                (explain the most recent failed history entry)\n"
            "  minis explain --exit N --stderr TEXT\n"
            "  minis explain <command> --no-run    (rules only, don't execute)\n",
            "minis explain — hata veren komutu açıkla ve çözüm öner\n\n"
            "  minis explain <komut...>            (çalıştırır, stderr yakalar, açıklar)\n"
            "  minis explain --last                (geçmişteki son hatalı komutu açıklar)\n"
            "  minis explain --exit N --stderr METİN\n"
            "  minis explain <komut> --no-run      (yalnız kurallar, çalıştırmaz)\n"))
        return 0
    last = C.pop_flag(args, "--last")
    no_run = C.pop_flag(args, "--no-run")
    no_model = C.pop_flag(args, "--offline", "--no-model")
    exit_code = C.safe_int(C.pop_opt(args, "--exit"), 1) or 1
    stderr = C.pop_opt(args, "--stderr", default="") or ""
    command = " ".join(a for a in args if not a.startswith("--")).strip()
    if last:
        rows = H.load_history()
        failed = [r for r in rows if int(r.get("exit", 0)) != 0]
        if not failed:
            print(C.L("no failed command in history", "geçmişte hatalı komut yok"))
            return 1
        lastrow = failed[-1]
        command = re.sub(r"^minis exec ", "", lastrow.get("cmd", ""))
        exit_code = int(lastrow.get("exit", 1))
        stderr = str(lastrow.get("stderr", ""))
    elif command and not no_run:
        res = execute(command, timeout=120, source="explain", record_history=False)
        exit_code = res["exit"]
        stderr = res.get("stderr", "")
        if not C.want_json() and res.get("stderr"):
            sys.stderr.write(C.truncate(stderr, 600) + "\n")
    if not command and not stderr:
        print(C.L("usage: minis explain <command> | --last | --exit N --stderr TEXT",
                  "kullanım: minis explain <komut> | --last | --exit N --stderr METİN"))
        return 2
    if not command:
        command = "(unknown command)"
    info = explain_text(command, exit_code, stderr, use_model=not no_model)
    if C.want_json():
        C.emit(info)
        return 0
    if exit_code == 0 and not stderr:
        print(C.L("command succeeded — nothing to explain", "komut başarılı — açıklanacak bir şey yok"))
        return 0
    print(C.c(C.L("explanation", "açıklama"), "bold"))
    for c in info["causes"]:
        print("  • " + c)
    for s in dict.fromkeys(info["suggestions"]):
        print("  → " + C.c(s, "cyan"))
    if info.get("model_explanation"):
        print(C.c(C.L("model says:", "model diyor:"), "cyan") + " " + info["model_explanation"])
    return 0


# ───────────────────────────── suggest / learn ─────────────────────────────

def suggest_payload(limit: int = 8) -> dict:
    rows = H.load_history()
    seqs = H.sequences(rows, min_count=2)
    freqs = H.frequent(rows, limit=limit)
    recipes = {r["name"] for r in []}
    return {
        "frequent": [{"cmd": c, "count": n} for c, n in freqs],
        "sequences": seqs[:limit],
        "next": _github_next(rows),
        "recipe_names": sorted(recipes),
    }


def _github_next(rows: list[dict]) -> list[dict]:
    """Son komuttan sonra en sık hangi komut geliyor? (Markov-1 önerisi)"""
    cmds = [r.get("cmd", "") for r in rows if not r.get("cmd", "").startswith("minis exec ")]
    if len(cmds) < 3:
        return []
    last = cmds[-1]
    counts: dict[str, int] = {}
    for a, b in zip(cmds, cmds[1:]):
        if a == last and b != last:
            counts[b] = counts.get(b, 0) + 1
    # son komut geçmişte yoksa en sık ikiliği öner
    if not counts:
        pairs: dict[str, int] = {}
        for a, b in zip(cmds, cmds[1:]):
            if a != b:
                pairs[b] = pairs.get(b, 0) + 1
        counts = pairs
    return [{"cmd": c, "count": n} for c, n in sorted(counts.items(), key=lambda kv: -kv[1])[:3]]


def cmd_suggest(args: list[str]) -> int:
    if args and args[0] in ("-h", "--help", "help"):
        print(C.L(
            "minis suggest — learn frequent command patterns from history and suggest next steps\n\n"
            "  minis suggest [--limit N] [--json]\n"
            "  minis suggest --from-last      (suggest what usually follows the last command)\n",
            "minis suggest — geçmişten sık komut dizilerini öğrenip sonraki adımları öner\n\n"
            "  minis suggest [--limit N] [--json]\n"
            "  minis suggest --from-last      (son komuttan sonra genelde ne geldiğini öner)\n"))
        return 0
    C.pop_flag(args, "--from-last")
    limit = C.safe_int(C.pop_opt(args, "--limit", "-n"), 8) or 8
    payload = suggest_payload(limit)
    if len(payload["sequences"]) > limit:
        payload["sequences"] = payload["sequences"][:limit]
    if C.want_json():
        C.emit(payload)
        return 0
    print(C.c(C.L("next step", "sonraki adım"), "bold"))
    for n in payload["next"]:
        print(f"  → {n['cmd']}  {C.c('(' + str(n['count']) + 'x)', 'dim')}")
    if not payload["next"]:
        print(C.L("  (not enough history yet)", "  (henüz yeterli geçmiş yok)"))
    print(C.c(C.L("frequent commands", "sık komutlar"), "bold"))
    for f in payload["frequent"]:
        print(f"  {C.c(str(f['count']) + 'x', 'dim'):>6}  {C.truncate(f['cmd'], 80)}")
    if payload["sequences"]:
        print(C.c(C.L("frequent sequences", "sık diziler"), "bold"))
        for s in payload["sequences"]:
            print("  " + " → ".join(C.truncate(x, 34) for x in s["steps"]) + f"  {C.c('(' + str(s['count']) + 'x)', 'dim')}")
    return 0


def cmd_learn(args: list[str]) -> int:
    if args and args[0] in ("-h", "--help", "help"):
        print(C.L(
            "minis learn — mine your history and turn repeated sequences into recipes\n\n"
            "  minis learn [--min N]            (list proposals, default min count 2)\n"
            "  minis learn --save               (save every proposal as a recipe)\n"
            "  minis learn --save --name X      (save the first proposal under name X)\n",
            "minis learn — geçmişi analiz et, tekrarlanan dizileri tarife dönüştürmeyi öner\n\n"
            "  minis learn [--min N]            (önerileri listeler; varsayılan en az 2 kez)\n"
            "  minis learn --save               (tüm önerileri tarif olarak kaydeder)\n"
            "  minis learn --save --name X      (ilk öneriyi X adıyla kaydeder)\n"))
        return 0
    save = C.pop_flag(args, "--save", "-y")
    name = C.pop_opt(args, "--name")
    minc = C.safe_int(C.pop_opt(args, "--min", "-m"), 2) or 2
    rows = H.load_history()
    seqs = H.sequences(rows, min_count=minc)
    from . import automation as A
    if C.want_json():
        C.emit({"proposals": seqs})
        return 0
    if not seqs:
        print(C.L("no repeated sequence yet (need at least 2 occurrences)", "henüz tekrarlanan dizi yok (en az 2 tekrar gerek)"))
        return 0
    saved = 0
    for i, s in enumerate(seqs[:10], 1):
        label = f"{i}. " + " → ".join(C.truncate(x, 40) for x in s["steps"]) + f"  ({s['count']}x)"
        print(label)
        if save:
            rname = (name if (name and i == 1) else f"learned-{i}")
            if A.recipe_path(rname).exists():
                rname = f"{rname}-{C.sha256_hex(' '.join(s['steps']).encode())[:4]}"
            A.save_recipe(rname, s["steps"], f"learned from history ({s['count']}x)", tags=["learned"])
            print(C.c(f"   saved recipe '{rname}'", "green"))
            saved += 1
    if save:
        print(C.L(f"learned {saved} recipe(s) → ~/.minis/recipes", f"{saved} tarif öğrenildi → ~/.minis/recipes"))
    else:
        print(C.c(C.L("run `minis learn --save` to store these as recipes", "tarif olarak kaydetmek için `minis learn --save`"), "dim"))
    return 0


# ───────────────────────────── synthesize ─────────────────────────────

SYNTH_SYSTEM = (
    "You write a `minis.yaml` environment descriptor for an Android Ubuntu (PRoot) sandbox. "
    "Schema: version: 1; name: <slug>; template: <optional>; vars: {K: V}; env: {K: V}; "
    "sandbox: {packages: [apt pkgs], python: [pip pkgs], node: [npm pkgs], setup: [shell cmds]}; "
    "skills: [names]; mcp: {<server_name>: {command/url}}; aliases: {<alias>: <cmd>}; "
    "permissions: {allow: [regex], confirm: [regex]}. Reply with YAML text ONLY, no fences."
)


def cmd_synthesize(args: list[str]) -> int:
    if not args or args[0] in ("-h", "--help", "help"):
        print(C.L(
            "minis synthesize — generate a minis.yaml descriptor from a goal\n\n"
            "  minis synthesize \"Python ve Node hazır, MCP bağlı geliştirme ortamı\" [--out minis.yaml]\n"
            "  minis synthesize --template devstack|python-node|web [--out minis.yaml]\n"
            "  minis synthesize \"...\" --print\n",
            "minis synthesize — hedeften minis.yaml ortam tanımı üret\n\n"
            "  minis synthesize \"Python ve Node hazır, MCP bağlı geliştirme ortamı\" [--out minis.yaml]\n"
            "  minis synthesize --template devstack|python-node|web [--out minis.yaml]\n"
            "  minis synthesize \"...\" --print\n"))
        return 0
    tpl = C.pop_opt(args, "--template", "-t")
    out = C.pop_opt(args, "--out", "-o") or "minis.yaml"
    print_only = C.pop_flag(args, "--print")
    goal = " ".join(a for a in args if not a.startswith("--")).strip()
    text = ""
    source = "template" if tpl else "model"
    if tpl:
        text = template_yaml(tpl)
        if not text:
            print(C.L(f"unknown template: {tpl} (devstack, python-node, web, data-science)",
                      f"bilinmeyen şablon: {tpl} (devstack, python-node, web, data-science)"))
            return 2
    else:
        if not goal:
            print(C.L("usage: minis synthesize \"<goal>\"", "kullanım: minis synthesize \"<hedef>\""))
            return 2
        ok, reply = llm(f"Goal: {goal}", system=SYNTH_SYSTEM, max_tokens=900)
        if ok and "version:" in reply and "name:" in reply:
            text = _strip_code_fence(reply)
        else:
            text = synthesize_offline(goal)
            source = "heuristic"
    if print_only or C.want_json():
        if C.want_json():
            C.emit({"yaml": text, "source": source})
        else:
            print(text)
        return 0
    Path(out).write_text(text if text.endswith("\n") else text + "\n", encoding="utf-8")
    print(C.L(f"wrote {out} ({source}) — preview: minis plan -f {out} · apply: minis apply -f {out}",
              f"{out} yazıldı ({source}) — önizleme: minis plan -f {out} · uygula: minis apply -f {out}"))
    return 0


def synthesize_offline(goal: str) -> str:
    t = goal.lower()
    pkgs, py, node, mcp = [], [], [], []
    if any(w in t for w in ("python", "veri", "data", "yapay zeka", "ai", "ml")):
        pkgs += ["python3", "python3-pip"]
        py += ["requests"]
    if any(w in t for w in ("node", "web", "javascript", "js", "frontend")):
        pkgs += ["nodejs", "npm"]
    if any(w in t for w in ("git", "depo")):
        pkgs += ["git"]
    if any(w in t for w in ("mcp", "araç", "tool")):
        mcp.append("minis_websearch")
        mcp.append("minis_git")
    if any(w in t for w in ("derleme", "c", "gcc", "build")):
        pkgs += ["build-essential"]
    name = re.sub(r"[^a-z0-9]+", "-", t)[:24].strip("-") or "workspace"
    lines = ["version: 1", f"name: {name}", "env:", "  MINIS_LANG: auto"]
    if pkgs or py or node:
        lines.append("sandbox:")
        if pkgs:
            lines.append("  packages: [" + ", ".join(sorted(set(pkgs))) + "]")
        if py:
            lines.append("  python: [" + ", ".join(sorted(set(py))) + "]")
        if node:
            lines.append("  node: []")
    if mcp:
        lines.append("mcp:")
        for m in sorted(set(mcp)):
            if m == "minis_websearch":
                lines.append("  minis_websearch:")
                lines.append("    builtin: true")
            elif m == "minis_git":
                lines.append("  minis_git:")
                lines.append("    builtin: true")
            else:
                lines.append(f"  {m}:")
                lines.append("    builtin: true")
    lines.append("permissions:")
    lines.append("  confirm: [" + repr(r"rm\s|android-shizuku-cli|android-su") + "]")
    return "\n".join(lines) + "\n"


def template_yaml(name: str) -> str:
    t = name.strip().lower()
    if t == "devstack":
        return ("version: 1\nname: devstack\n"
                "vars:\n  WORKDIR: /var/minis/workspace\n"
                "env:\n  MINIS_LANG: auto\n  PIP_DISABLE_PIP_VERSION_CHECK: '1'\n"
                "sandbox:\n  packages: [git, curl, jq, build-essential, python3, python3-pip, nodejs, npm]\n"
                "  python: [requests]\n"
                "  setup:\n    - git --version\n    - python3 --version\n    - node --version\n"
                "skills: [android-device-ops]\n"
                "mcp:\n  minis_websearch:\n    builtin: true\n  minis_git:\n    builtin: true\n"
                "aliases:\n  ll: ls -la\n  gs: git status --short\n"
                "permissions:\n  confirm: ['rm\\s', 'android-shizuku-cli', 'android-su']\n")
    if t == "python-node":
        return ("version: 1\nname: python-node\n"
                "sandbox:\n  packages: [python3, python3-pip, nodejs, npm]\n"
                "  setup:\n    - python3 --version\n    - node --version\n")
    if t == "web":
        return ("version: 1\nname: web\n"
                "sandbox:\n  packages: [nodejs, npm, curl]\n"
                "  setup:\n    - node --version\n    - npm --version\n")
    if t == "data-science":
        return ("version: 1\nname: data-science\n"
                "sandbox:\n  packages: [python3, python3-pip, python3-numpy, python3-pandas, python3-matplotlib]\n"
                "  setup:\n    - python3 -c 'import numpy, pandas; print(numpy.__version__, pandas.__version__)'\n")
    return ""
