#!/usr/bin/env python3
"""[T-cli-doctor/search] doctor + support + help --search davranış testi."""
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
    env["MINIS_HOME"] = tempfile.mkdtemp(prefix="minis-doctor-")
    env["MINIS_NO_AUDIT"] = "1"
    env["MINIS_LANG"] = "en"

    r = run(["doctor"], env)
    assert r.returncode == 0, r.stdout + r.stderr
    assert "MINIS_HOME" in r.stdout, r.stdout
    r = run(["--json", "doctor"], env)
    assert '"checks"' in r.stdout, r.stdout

    r = run(["support"], env)
    assert r.returncode == 0 and "support-" in r.stdout, r.stdout + r.stderr
    zips = list(Path(env["MINIS_HOME"]).rglob("support-*.zip"))
    assert zips, "zip olusmadi"
    import zipfile
    with zipfile.ZipFile(zips[0]) as z:
        blob = "".join(z.read(n).decode("utf-8", "ignore") for n in z.namelist())
    assert "sk-" not in blob, blob[:200]

    r = run(["help", "--search", "policy"], env)
    assert r.returncode == 0 and "policy" in r.stdout, r.stdout
    r = run(["help", "--search", "zzzz-yok"], env)
    assert r.returncode == 1, r.stdout
    print("ok")
    return 0


if __name__ == "__main__":
    sys.exit(main())
