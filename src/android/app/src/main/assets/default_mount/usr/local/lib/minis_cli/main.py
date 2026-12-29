"""minis CLI giriş noktası: global bayraklar, komut yönlendirme, alias/eklenti, politika+denetim."""
from __future__ import annotations

import os
import sys
import time
from pathlib import Path

from . import core as C
from . import audit as A
from . import history as H
from . import policy as P
from .commands import GROUPS, SPEC, cmd_help, print_overview


def cmd_status(args: list[str]) -> int:
    from . import metrics as M
    info: dict = {"cli": C.CLI_VERSION, "lang": C.detect_lang(), "home": str(C.home())}
    host_status = C.read_json(Path("/run/minis-host-status.json"), None)
    if isinstance(host_status, dict):
        info["host"] = {"handlers": len(host_status.get("offload_handlers", [])),
                        "foreground": host_status.get("app_foreground"),
                        "wakelock": host_status.get("wakelock_held")}
    info["bridges"] = {b: bool(C.bridge(b)) for b in
                       ("minis-sessions-cli", "minis-model-use", "minis-scheduled", "android-device", "minis-ps", "minis-config")}
    runs = M.summarize()
    info["metrics"] = {"total": runs["total"], "success_rate": runs["success_rate"], "avg_ms": runs["avg_ms"]}
    ok, n, err = A.verify()
    info["audit"] = {"ok": ok, "entries": n, "error": err}
    u, role = P.current_user()
    info["user"] = {"name": u, "role": role}
    info["sandbox"] = {"ubuntu": Path("/etc/os-release").exists(),
                       "python3": bool(C.which("python3")), "apt": bool(C.which("apt-get"))}
    if C.want_json():
        C.emit(info)
        return 0
    print(C.c("minis status", "bold"))
    print(f"  cli        : {info['cli']}  ·  home {info['home']}  ·  lang {info['lang']}")
    if info.get("host"):
        h = info["host"]
        print(f"  host bridge: {h['handlers']} handler(s) · foreground={h['foreground']} · wakelock={h['wakelock']}")
    print("  bridges    : " + "  ".join(f"{k}={'✓' if v else '✗'}" for k, v in info["bridges"].items()))
    print(f"  user       : {u} ({role})")
    print(f"  audit      : {'✓ chain OK' if ok else '✗ TAMPERED'} · {n} entries" + (f" · {err}" if err else ""))
    print(f"  metrics    : {runs['total']} run(s) · {runs['success_rate'] * 100:.0f}% ok · avg {C.human_ms(runs['avg_ms'])}")
    sb = info["sandbox"]
    print(f"  sandbox    : ubuntu={'✓' if sb['ubuntu'] else '✗'} python3={'✓' if sb['python3'] else '✗'} apt={'✓' if sb['apt'] else '✗'}")
    return 0


SPEC["status"] = {
    "fn": cmd_status,
    "en": "one-screen status: bridges, policy user, audit chain, metrics, sandbox tools",
    "tr": "tek ekran durum: köprüler, politika kullanıcısı, denetim zinciri, metrikler, sandbox araçları",
    "examples": ["minis status", "minis status --json"],
    "mistakes": ["Bridges are only listed when their wrapper exists on PATH"],
    "group": "core",
}


def _apply_default_lang() -> None:
    if os.environ.get("MINIS_LANG"):
        C.set_lang(os.environ.get("MINIS_LANG"))
        return
    cfg = C.read_json(C.home() / "config.json", {}) or {}
    if cfg.get("lang"):
        C.set_lang(str(cfg["lang"]))
    else:
        C.set_lang(os.environ.get("LANG", "en"))


def _expand_alias_invocation(name: str) -> str | None:
    from . import aliases as AL
    return AL.expand_alias(name)


def _run_plugin(name: str, args: list[str]) -> int | None:
    """PATH üzerindeki minis-<name> eklentisini çalıştırır; yoksa None."""
    exe = name if name.startswith("minis-") else f"minis-{name}"
    import shutil
    path = shutil.which(exe, path=C.plugin_path_prefix() + os.pathsep + os.environ.get("PATH", ""))
    if not path:
        return None
    from .executor import execute
    res = execute(exe + (" " + C.shell_join(args) if args else ""), source="plugin", record_history=False,
                  timeout=900, skip_policy=True)
    if not C.want_json():
        if res.get("stdout"):
            sys.stdout.write(res["stdout"])
        if res.get("stderr"):
            sys.stderr.write(res["stderr"])
    else:
        C.emit({"plugin": exe, "exit": res["exit"], "stdout": res.get("stdout", ""), "stderr": res.get("stderr", "")})
    return int(res["exit"])


def main(argv: list[str] | None = None) -> int:
    argv = list(sys.argv[1:] if argv is None else argv)
    _apply_default_lang()
    t0 = time.time()

    # ── global flags (before the command) ──
    while argv:
        a = argv[0]
        if a in ("--lang", "-l") and len(argv) > 1:
            C.set_lang(argv[1])
            argv = argv[2:]
        elif a.startswith("--lang="):
            C.set_lang(a.split("=", 1)[1])
            argv = argv[1:]
        elif a in ("--json", "-j"):
            C.set_json(True)
            argv = argv[1:]
        elif a == "--output" and len(argv) > 1:
            # [T-cli-envelope] --output json|table|text (json == --json)
            mode = argv[1].strip().lower()
            if mode == "json":
                C.set_json(True)
            elif mode not in ("table", "text"):
                sys.stderr.write("usage: --output json|table|text\n")
                return C.Exit.USAGE
            argv = argv[2:]
        elif a.startswith("--output="):
            mode = a.split("=", 1)[1].strip().lower()
            if mode == "json":
                C.set_json(True)
            elif mode not in ("table", "text"):
                sys.stderr.write("usage: --output json|table|text\n")
                return C.Exit.USAGE
            argv = argv[1:]
        elif a in ("-q", "--quiet"):
            os.environ["MINIS_QUIET"] = "1"
            argv = argv[1:]
        elif a in ("--version", "-V"):
            return SPEC["version"]["fn"]([])
        elif a in ("--help", "-h"):
            return print_overview()
        elif a == "--no-audit":
            os.environ["MINIS_NO_AUDIT"] = "1"
            argv = argv[1:]
        else:
            break

    if not argv:
        return print_overview()

    cmd, rest = argv[0], argv[1:]

    # ── @alias ──
    if cmd.startswith("@") and len(cmd) > 1:
        exp = _expand_alias_invocation(cmd[1:])
        if exp is None:
            sys.stderr.write(C.L(f"minis: unknown alias {cmd}. `minis alias list`",
                                 f"minis: bilinmeyen alias {cmd}. `minis alias list`") + "\n")
            return 1
        full = exp + (" " + C.shell_join(rest) if rest else "")
        from .executor import execute
        res = execute(full, timeout=900, source="alias")
        if res.get("stdout"):
            sys.stdout.write(res["stdout"])
        if res.get("stderr"):
            sys.stderr.write(res["stderr"])
        return int(res["exit"])

    # ── known command ──
    if cmd in SPEC:
        # per-command --json (e.g. `minis mcp list --json`)
        if any(a in ("--json", "-j") for a in rest):
            C.set_json(True)
            rest = [a for a in rest if a not in ("--json", "-j")]
        # `minis <cmd> --help` → kendi help'i varsa ona bırak
        try:
            rc = int(SPEC[cmd]["fn"](rest) or 0)
        except BrokenPipeError:
            return 0
        except KeyboardInterrupt:
            return 130
        except Exception as e:  # noqa: BLE001 — CLI son kullanıcıya düzgün hata basmalı
            import traceback
            if os.environ.get("MINIS_DEBUG"):
                traceback.print_exc()
            sys.stderr.write(C.L(f"minis {cmd}: internal error: {type(e).__name__}: {e}",
                                 f"minis {cmd}: iç hata: {type(e).__name__}: {e}") + "\n")
            rc = 1
        if os.environ.get("MINIS_NO_AUDIT") != "1":
            try:
                A.record("minis " + " ".join([cmd] + rest), rc, (time.time() - t0) * 1000.0, source="cli")
            except Exception:
                pass
        if cmd not in ("exec", "run", "history", "help", "version", "completion"):
            try:
                H.record("minis " + " ".join([cmd] + rest), rc, (time.time() - t0) * 1000.0)
            except Exception:
                pass
        return rc

    # ── plugin: minis-<name> on PATH ──
    plugin_rc = _run_plugin(cmd, rest)
    if plugin_rc is not None:
        if os.environ.get("MINIS_NO_AUDIT") != "1":
            try:
                A.record("minis " + " ".join([cmd] + rest), plugin_rc, (time.time() - t0) * 1000.0, source="plugin")
            except Exception:
                pass
        return plugin_rc

    # ── bare command → policy/audit-armed shell exec ──
    full = " ".join([cmd] + [a if a == "--" or not any(ch in a for ch in " \t'\"|&;<>()$`\\*?[]{}") else "'" + a.replace("'", "'\"'\"'") + "'" for a in rest])
    from .executor import execute
    res = execute(full, timeout=1800, source="bare", record_history=False)
    if C.want_json():
        C.emit({"command": full, "exit": res["exit"], "stdout": res.get("stdout", ""), "stderr": res.get("stderr", ""),
                "duration_ms": res.get("duration_ms", 0), "decision": res.get("decision")})
    else:
        if res.get("stdout"):
            sys.stdout.write(res["stdout"])
        if res.get("stderr"):
            sys.stderr.write(res["stderr"])
    try:
        A.record("minis " + full, int(res["exit"]), float(res.get("duration_ms", 0)), source="bare")
        H.record(full, int(res["exit"]), float(res.get("duration_ms", 0)))
    except Exception:
        pass
    return int(res["exit"])


if __name__ == "__main__":
    sys.exit(main())
