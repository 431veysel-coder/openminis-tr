#!/usr/bin/env python3
"""[T-cli-policy-explain] `minis policy explain` davranış testi.

explain() ile evaluate() aynı kararı vermeli; explain ayrıca eşleşen kuralı
(kind + match + reason) döndürmeli. Çıkış kodu 0 = tüm assert'ler geçti.
"""
from __future__ import annotations

import os
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LIB = ROOT / "src/android/app/src/main/assets/default_mount/usr/local/lib"


def run(args: list[str], env: dict) -> subprocess.CompletedProcess:
    return subprocess.run([sys.executable, "-m", "minis_cli.main"] + args,
                          capture_output=True, text=True, env=env, timeout=60)


def main() -> int:
    env = dict(os.environ)
    env["PYTHONPATH"] = str(LIB)
    env["MINIS_HOME"] = tempfile.mkdtemp(prefix="minis-explain-")
    env["MINIS_NO_AUDIT"] = "1"
    env["MINIS_LANG"] = "en"

    r = run(["policy", "explain", "rm -rf /"], env)
    assert r.returncode == 1, r.stdout + r.stderr
    assert "matched rule" in r.stdout and "[deny]" in r.stdout, r.stdout

    r = run(["policy", "explain", "ls -la"], env)
    assert r.returncode == 0, r.stdout + r.stderr
    assert "no rule matched" in r.stdout, r.stdout

    r = run(["--json", "policy", "explain", "rm -rf /"], env)
    assert '"decision": "deny"' in r.stdout, r.stdout
    assert '"kind": "deny"' in r.stdout, r.stdout

    # check ile aynı karar
    for cmd in ("rm -rf /", "ls -la", "git status"):
        a = run(["--json", "policy", "check", cmd], env)
        b = run(["--json", "policy", "explain", cmd], env)
        assert ('"decision": "' in a.stdout) and ('"decision": "' in b.stdout), (a.stdout, b.stdout)
        da = a.stdout.split('"decision": "', 1)[1].split('"', 1)[0]
        db = b.stdout.split('"decision": "', 1)[1].split('"', 1)[0]
        assert da == db, f"{cmd}: check={da} explain={db}"

    # [T-policy-local] yerel katman: ekle -> deny, rm -> allow
    r = run(["policy", "local", "add", "--deny", "^ls ", "--reason", "yerel test"], env)
    assert r.returncode == 0, r.stdout + r.stderr
    r = run(["policy", "check", "ls -la"], env)
    assert r.returncode == 1, r.stdout + r.stderr
    r = run(["--json", "policy", "explain", "ls -la"], env)
    assert '"kind": "deny"' in r.stdout, r.stdout
    r = run(["policy", "local", "rm", "^ls "], env)
    assert r.returncode == 0, r.stdout + r.stderr
    r = run(["policy", "check", "ls -la"], env)
    assert r.returncode == 0, r.stdout + r.stderr

    print("ok")
    return 0


if __name__ == "__main__":
    sys.exit(main())
