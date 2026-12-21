#!/usr/bin/env python3
"""Davranış testi: minis-tools güvenlik/privilege modülleri (metin taraması değil).

minis_tools'u geçici bir MINIS_DATA_DIR altında gerçekten çalıştırır:
  * minis-privilege status / toggle / owner (onaysız) / grant --dry-run
  * policy sınıflandırmasının temel davranışları (deny / allow)
Çıkış kodu 0 = tüm assert'ler geçti.
"""
from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TOOLS_LIB = ROOT / "src/android/app/src/main/assets/default_mount/usr/local/lib"
CLI_LIB = ROOT / "src/android/app/src/main/assets/default_mount/usr/local/lib"


def run_tool(tool: str, args: list[str], env: dict) -> subprocess.CompletedProcess:
    return subprocess.run(
        [sys.executable, "-m", "minis_tools.cli", tool] + args,
        capture_output=True, text=True, env=env, timeout=60,
    )


def main() -> int:
    tmp = tempfile.mkdtemp(prefix="minis-tools-test-")
    env = dict(os.environ)
    env["PYTHONPATH"] = str(TOOLS_LIB) + os.pathsep + env.get("PYTHONPATH", "")
    env["MINIS_DATA_DIR"] = tmp
    env["MINIS_TOOLS_ROOT"] = tmp
    env["MINIS_HOME"] = tmp + "/home"
    env["NO_COLOR"] = "1"
    env["MINIS_LANG"] = "en"
    failures: list[str] = []

    def check(name: str, cond: bool, detail: str = "") -> None:
        if cond:
            print(f"  ok  {name}")
        else:
            print(f"  FAIL {name}: {detail}")
            failures.append(name)

    try:
        # 1. --help her zaman çalışır ve sıfır döner
        r = run_tool("privilege", ["--help"], env)
        check("privilege --help exit 0", r.returncode == 0, r.stdout[-200:])
        check("privilege --help mentions owner --confirm", "--confirm" in r.stdout, r.stdout[:200])

        # 2. status JSON üretir ve automation anahtarını içerir
        r = run_tool("privilege", ["--json", "status"], env)
        try:
            data = json.loads(r.stdout[r.stdout.find("{"): r.stdout.rfind("}") + 1])
        except Exception:
            data = {}
        check("privilege status json", r.returncode == 0 and "state" in data, r.stdout[-200:])

        # 3. toggle off -> grant reddi (otomasyon kapalıyken izin vermez)
        r = run_tool("privilege", ["toggle", "off"], env)
        check("toggle off", r.returncode == 0, r.stdout[-200:])
        r = run_tool("privilege", ["--json", "grant"], env)
        check("grant skipped when automation off",
              "automation_disabled" in r.stdout, r.stdout[-200:])
        run_tool("privilege", ["toggle", "on"], env)

        # 3b. boot: otomasyon kapalıyken hiçbir şey yapmaz (skipped) ve çıkış 0
        run_tool("privilege", ["toggle", "off"], env)
        r = run_tool("privilege", ["--json", "boot"], env)
        check("boot skipped when automation off", "automation_disabled" in r.stdout and r.returncode == 0, r.stdout[-160:])
        run_tool("privilege", ["toggle", "on"], env)

        # 4. owner --confirm OLMADAN hiçbir şey çalıştırmaz ve uyarıyı yazar
        r = run_tool("privilege", ["owner"], env)
        check("owner without confirm is a no-op", r.returncode == 0 and "not confirmed" in r.stdout.lower(),
              r.stdout[-200:])
        check("owner warning says data is not wiped", "not wipe" in r.stdout.lower() or "wipe or delete" in r.stdout.lower(),
              r.stdout[:200])

        # 5. prefer backend doğrulaması
        r = run_tool("privilege", ["prefer", "termux_api"], env)
        check("prefer termux_api", r.returncode == 0, r.stdout[-200:])
        r = run_tool("privilege", ["prefer", "nonsense"], env)
        check("prefer rejects unknown", r.returncode == 2, r.stdout[-200:])

        # 6. policy: tehlikeli komut DENY, zararsız komut ALLOW (davranış)
        env2 = dict(env)
        env2["PYTHONPATH"] = str(CLI_LIB) + os.pathsep + env2.get("PYTHONPATH", "")
        for cmd, expect in (("rm -rf /", "DENY"), ("ls -la", "ALLOW")):
            p = subprocess.run([sys.executable, "-m", "minis_cli.main", "policy", "check", cmd],
                               capture_output=True, text=True, env=env2, timeout=60)
            out = (p.stdout or "") + (p.stderr or "")
            check(f"policy check '{cmd}' -> {expect}", expect in out, out[-200:])
    finally:
        shutil.rmtree(tmp, ignore_errors=True)

    print(f"\n{'FAILED: ' + str(len(failures)) if failures else 'failed: 0'}")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
