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
        return {"exit": 126, "stdout": "", "stderr": msg + "\n", "duration_ms": 0.0,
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

    if verdict["decision"] == "confirm" and not assume_yes:
        if not C.want_json() and not quiet:
            sys.stderr.write(C.c(C.L("confirmation required", "onay gerekli"), "yellow")
                             + f": {verdict.get('reason')}\n")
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
                 source=source, timeout=timeout if timeout and timeout != 300.0 else None)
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
    timeout = float(C.pop_opt(args, "--timeout", "-t", default="300") or 300)
    cwd = C.pop_opt(args, "--cwd")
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
