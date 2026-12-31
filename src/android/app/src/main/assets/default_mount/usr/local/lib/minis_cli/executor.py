"""minis exec — politika + denetim + dry-run + onay + metrik + kayıt kancalı yürütücü."""
from __future__ import annotations

import os
import re
import sys
import time

from . import core as C
from . import audit as A
from . import policy as P
from . import vault as V

SHELL_META = re.compile(r"[|&;<>()`$]")

# [cli-01-sozlesme] `--cwd` izinli kökler (sözleşme §5: "çalışma klasörü (izinli kök)").
# MINIS_CWD_ROOTS verilmişse o liste kullanılır (os.pathsep ile ayrık).
def cwd_roots() -> list[str]:
    env = (os.environ.get("MINIS_CWD_ROOTS") or "").strip()
    raw = env.split(os.pathsep) if env else ["/var/minis", "/sdcard", "/storage/emulated/0", "/tmp", str(C.home())]
    out: list[str] = []
    for p in raw:
        p = (p or "").strip()
        if p:
            out.append(os.path.realpath(os.path.expanduser(p)))
    cwd_now = os.path.realpath(os.getcwd())
    if cwd_now not in out:
        out.append(cwd_now)
    return out


def cwd_allowed(cwd: str) -> bool:
    """realpath `cwd` izinli köklerden birinin altında mı?"""
    real = os.path.realpath(os.path.expanduser(cwd))
    for root in cwd_roots():
        if real == root or real.startswith(root.rstrip(os.sep) + os.sep):
            return True
    return False

HELP = """minis exec — run a shell command through the policy, audit and metrics layer

Usage:
  minis exec [--dry-run] [--yes] [--timeout SEC] [--no-audit] [--cwd DIR] -- <command...>
  minis exec ls -la /var/minis/workspace

Flags:
  --dry-run      policy/simulation only: print verdict and what would run, execute nothing
  --yes          answer 'yes' to the confirmation prompt (non-interactive)
  --timeout SEC  kill after SEC seconds (default 300)
  --json         wrap result as JSON {exit, stdout, stderr, duration_ms, decision}
  --no-audit     skip the audit trail entry (policy check still runs)

Dangerous commands (rm, shizuku/su, package installs, kill, fleet/raw mutations)
raise a confirmation prompt unless --yes is given; `minis policy` deny rules
block them outright.
"""


def _confirm(prompt: str) -> bool:
    if not os.isatty(0):
        return False
    try:
        ans = input(prompt + " [e/H] ").strip().lower()
    except (EOFError, KeyboardInterrupt):
        return False
    return ans in ("e", "evet", "y", "yes")


def execute(command: str, *, argv: list[str] | None = None, dry_run: bool = False,
            assume_yes: bool = False, timeout: float = 300.0, audit: bool = True,
            cwd: str | None = None, quiet: bool = False, skip_policy: bool = False,
            source: str = "exec", record_history: bool = True) -> dict:
    """Bir komutu (string ya da argv) politika/denetim katmanından geçirip çalıştırır."""
    display = command if command is not None else C.shell_join(argv or [])
    audit_cmd = V.erase_secret_value(display)

    verdict = {"allowed": True, "decision": "allow", "reason": None, "risk": "safe"}
    if not skip_policy:
        verdict = P.evaluate(display)
    if not verdict["allowed"]:
        P.log_violation(display, verdict, source)
        if audit:
            A.record(audit_cmd, 126, 0.0, decision="deny", reason=verdict.get("reason"), source=source)
        msg = C.L(f"blocked by policy: {verdict.get('reason')}", f"politika engelledi: {verdict.get('reason')}")
        return {"exit": 3, "stdout": "", "stderr": msg + "\n", "duration_ms": 0.0,
                "decision": "deny", "reason": verdict.get("reason"), "dry_run": dry_run}

    if dry_run:
        plan = C.L(f"[dry-run] would run: {display}", f"[dry-run] çalıştırılacaktı: {display}")
        if verdict["decision"] == "confirm":
            plan += "\n" + C.L(f"[dry-run] confirmation would be required: {verdict.get('reason')}",
                               f"[dry-run] onay istenecekti: {verdict.get('reason')}")
        if audit:
            A.record(audit_cmd, 0, 0.0, decision="dry-run", dry_run=True, reason=verdict.get("reason"), source=source)
        return {"exit": 0, "stdout": plan + "\n", "stderr": "", "duration_ms": 0.0,
                "decision": "dry-run", "reason": verdict.get("reason"), "dry_run": True}

    # [T-cli-00-guvenlik] --yes yalnız TTY oturumunda ya da MINIS_ALLOW_YES=1
    # ile etkili; aksi halde onay sınıfı komut APPROVAL_REQUIRED (4) ile durur.
    approved_by = None
    yes_allowed = bool(assume_yes) and (os.isatty(0) or os.environ.get("MINIS_ALLOW_YES") == "1")
    if verdict["decision"] == "confirm" and yes_allowed:
        approved_by = "flag"
    if verdict["decision"] == "confirm" and (not assume_yes or not yes_allowed):
        if not C.want_json() and not quiet:
            sys.stderr.write(C.c(C.L("confirmation required", "onay gerekli"), "yellow")
                             + f": {verdict.get('reason')}\n")
        if not os.isatty(0):
            msg = C.L(
                f"approval required (non-interactive; use MINIS_ALLOW_YES=1 or a terminal): {verdict.get('reason')}",
                f"onay gerekli (etkileşimsiz; MINIS_ALLOW_YES=1 veya terminal kullanın): {verdict.get('reason')}")
            if audit:
                A.record(audit_cmd, 4, 0.0, decision="approval_required", reason=verdict.get("reason"), source=source)
            return {"exit": 4, "stdout": "", "stderr": msg + "\n", "duration_ms": 0.0,
                    "decision": "approval_required", "reason": verdict.get("reason"), "dry_run": False}
        if not _confirm(C.L(f"Run `{C.truncate(display, 120)}`?", f"`{C.truncate(display, 120)}` çalıştırılsın mı?")):
            P.log_violation(display, {**verdict, "decision": "cancelled"}, source)
            if audit:
                A.record(audit_cmd, 130, 0.0, decision="cancelled", reason=verdict.get("reason"), source=source)
            return {"exit": 130, "stdout": "", "stderr": C.L("cancelled\n", "iptal edildi\n"),
                    "duration_ms": 0.0, "decision": "cancelled", "reason": verdict.get("reason"), "dry_run": False}

    env = C.child_env()
    t0 = time.time()
    rc, out, err = C.run_capture(argv if argv is not None else display, timeout=timeout, env=env, cwd=cwd)
    dur_ms = (time.time() - t0) * 1000.0

    if audit:
        A.record(audit_cmd, rc, dur_ms, decision=verdict["decision"], reason=verdict.get("reason"),
                 source=source, timeout=timeout if timeout and timeout != 300.0 else None,
                 approved_by=approved_by)
    try:
        from . import metrics as M
        M.record_run("exec", display, rc, dur_ms)
    except Exception:
        pass
    if record_history:
        try:
            from . import history as H
            H.record("minis exec " + display, rc, dur_ms, source=source)
        except Exception:
            pass
    return {"exit": rc, "stdout": out, "stderr": err, "duration_ms": round(dur_ms, 1),
            "decision": verdict["decision"], "reason": verdict.get("reason"), "dry_run": False}


def cmd_exec(args: list[str]) -> int:
    if not args or args[0] in ("-h", "--help", "help"):
        print(HELP)
        return 0
    dry = C.pop_flag(args, "--dry-run", "-n")
    yes = C.pop_flag(args, "--yes", "-y")
    no_audit = C.pop_flag(args, "--no-audit")
    # [T-cli-00-guvenlik] --no-audit varsayılan olarak kapalı; yalnız
    # MINIS_AUDIT_STRICT=0 iken serbest (o zaman bile olay kaydı düşülür).
    if no_audit and os.environ.get("MINIS_AUDIT_STRICT", "1") != "0":
        sys.stderr.write(C.L("error: --no-audit is locked (MINIS_AUDIT_STRICT=0 to allow)\n",
                             "hata: --no-audit kilitli (MINIS_AUDIT_STRICT=0 ile açılır)\n"))
        return 3
    if no_audit:
        try:
            A.record(command if 'command' in dir() else " ".join(args), 0, 0.0, decision="no-audit", source="exec")
        except Exception:
            pass
    timeout = float(C.pop_opt(args, "--timeout", "-t", default="300") or 300)
    cwd = C.pop_opt(args, "--cwd")
    if cwd:
        # [cli-01-sozlesme] izinli kök denetimi: dışındaki klasör DENIED.
        if not os.path.isdir(os.path.expanduser(cwd)):
            from . import envelope as E2
            return E2.fail("NOT_FOUND", f"--cwd not a directory: {cwd}")
        if not cwd_allowed(cwd):
            from . import envelope as E2
            return E2.fail("DENIED", f"--cwd outside allowed roots: {cwd}",
                           human=C.L(f"hata: --cwd izinli köklerin dışında: {cwd}\nizinli: {', '.join(cwd_roots())}",
                                     f"hata: {cwd} izinli köklerin dışında\nizinli: {', '.join(cwd_roots())}"))
    json_out = C.want_json()
    cmd_args = args[1:] if args and args[0] == "exec" else args
    if cmd_args and cmd_args[0] == "--":
        cmd_args = cmd_args[1:]
    if not cmd_args:
        print(HELP)
        return 2
    if len(cmd_args) == 1:
        command = cmd_args[0]
    else:
        command = C.shell_join(cmd_args)
    res = execute(command, dry_run=dry, assume_yes=yes, timeout=timeout, audit=not no_audit, cwd=cwd)
    if json_out:
        C.emit(res)
    else:
        if res["stdout"]:
            sys.stdout.write(res["stdout"])
        if res["stderr"]:
            sys.stderr.write(res["stderr"])
        if res["decision"] == "deny":
            sys.stderr.write(res["stderr"])
    return int(res["exit"])
