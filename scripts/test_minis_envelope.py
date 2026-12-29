#!/usr/bin/env python3
"""[T-cli-envelope] zarf (ok/command/data/error) + çıkış kodu sözlüğü + --output testi."""
from __future__ import annotations
import os, subprocess, sys, tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LIB = ROOT / "src/android/app/src/main/assets/default_mount/usr/local/lib"


def run(args, env):
    return subprocess.run([sys.executable, "-m", "minis_cli.main"] + args,
                          capture_output=True, text=True, env=env, timeout=60)


def main() -> int:
    env = dict(os.environ)
    env["PYTHONPATH"] = str(LIB)
    env["MINIS_HOME"] = tempfile.mkdtemp(prefix="minis-env-")
    env["MINIS_NO_AUDIT"] = "1"
    env["MINIS_LANG"] = "en"

    # zarf: doctor --json hâlâ çalışıyor (mevcut komutlar bozulmadı)
    r = run(["--json", "doctor"], env)
    assert r.returncode == 0 and '"checks"' in r.stdout, r.stdout + r.stderr

    # çıkış kodu sözlüğü
    r = run(["help", "exit-codes"], env)
    assert r.returncode == 0 and "policy denied" in r.stdout.lower(), r.stdout
    r = run(["--json", "help", "exit-codes"], env)
    assert '"exit_codes"' in r.stdout and '"code": 6' in r.stdout.replace(":6", ": 6"), r.stdout

    # --output json == --json
    a = run(["--json", "version"], env)
    b = run(["--output", "json", "version"], env)
    assert a.stdout == b.stdout, (a.stdout[:200], b.stdout[:200])

    # geçersiz --output kullanım hatası (kod 2)
    r = run(["--output", "xml", "version"], env)
    assert r.returncode == 2, r.returncode

    # emit_envelope şekli
    sys.path.insert(0, str(LIB))
    from minis_cli import core as C
    import io, contextlib
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        C.emit_envelope("demo", {"a": 1})
    import json
    ok_blob = json.loads(buf.getvalue())
    assert ok_blob == {"ok": True, "command": "demo", "data": {"a": 1}, "error": None}, ok_blob
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        C.emit_envelope("demo", None, {"code": "E_X", "message": "m", "hint": "h"})
    err_blob = json.loads(buf.getvalue())
    assert err_blob["ok"] is False and err_blob["error"]["code"] == "E_X", err_blob
    assert C.Exit.OK == 0 and C.Exit.INTERNAL == 6
    print("ok")
    return 0


if __name__ == "__main__":
    sys.exit(main())
