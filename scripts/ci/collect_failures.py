#!/usr/bin/env python3
"""CI gunlugunden TOPLU hata cikarici.

Kullanim:
  python3 scripts/ci/collect_failures.py /tmp/job.log          # dosyadan
  python3 scripts/ci/collect_failures.py --run 52586201043     # gh api ile indir (gh + token gerekir)
  ... --json                                                   # makine okunur

Cikarilan siniflar:
  e: file:///.../X.kt:12:3 mesaj        → derleme hatasi (dosya+satir)
  FooTest > bar FAILED                   → test (sinif+ad)
    java.lang.AssertionError: ...        → iddia mesaji (bir sonraki 3 satirdan)
  architecture policy: N violation(s)    → kapı ihlali + satir(lar)
  > Task :x FAILED                       → gorev hatasi
"""
from __future__ import annotations

import json
import re
import subprocess
import sys
from pathlib import Path

ANSI = re.compile(r"\x1b\[[0-9;]*m")
TS = re.compile(r"^\d{4}-\d{2}-\d{2}T[\d:.]+Z\s?")
E_FILE = re.compile(r"e: file:///\S+/([^/]+\.kt):(\d+):(\d+)\s+(.*)")
TEST_FAILED = re.compile(r"^([\w.$]+Test) > (.+?) FAILED$")
VIOLATION = re.compile(r"^\s*-\s+(.+)$")
TASK_FAILED = re.compile(r"^> Task (:\S+) FAILED$")
TESTS_COMPLETED = re.compile(r"(\d+) tests completed, (\d+) failed")


def clean(line: str) -> str:
    line = ANSI.sub("", line).rstrip("\n")
    return TS.sub("", line)


def collect(text: str) -> dict:
    compiles, tests, gates, tasks = [], [], [], []
    lines = [clean(l) for l in text.splitlines()]
    i = 0
    while i < len(lines):
        l = lines[i]
        m = E_FILE.search(l)
        if m:
            compiles.append({"file": m.group(1), "line": int(m.group(2)), "col": int(m.group(3)), "message": m.group(4)[:300],
                             "path": l.split("file:///")[-1].split(":")[0]})
        m = TEST_FAILED.match(l.strip())
        if m:
            detail = []
            j = i + 1
            while j < len(lines) and j < i + 8 and not TEST_FAILED.match(lines[j].strip()):
                t = lines[j].strip()
                if t.startswith("at ") or t.startswith("java.lang.AssertionError") or t.startswith("expected") or t.startswith("org."):
                    detail.append(t[:240])
                if len(detail) >= 3:
                    break
                j += 1
            tests.append({"test": f"{m.group(1)} > {m.group(2)}", "detail": detail})
        if "architecture policy:" in l and "violation" in l:
            j = i + 1
            while j < len(lines) and lines[j].strip().startswith("-"):
                gates.append(lines[j].strip()[:300])
                j += 1
        m = TASK_FAILED.match(l.strip())
        if m:
            tasks.append(m.group(1))
        i += 1
    summary = ""
    for l in lines:
        m = TESTS_COMPLETED.search(l)
        if m:
            summary = f"{m.group(1)} test, {m.group(2)} basarisiz"
    # dosyaya gore grupla
    by_file: dict = {}
    for c in compiles:
        by_file.setdefault(c["file"], []).append(c)
    return {
        "summary": summary,
        "compile_errors": compiles,
        "compile_by_file": {k: len(v) for k, v in sorted(by_file.items(), key=lambda kv: -len(kv[1]))},
        "test_failures": tests,
        "gate_violations": gates,
        "failed_tasks": tasks,
        "total": len(compiles) + len(tests) + len(gates),
    }


def fetch_run(run_id: str) -> str:
    """gh api ile is gunlugunu indirir (token'i ortamdan/gh auth'tan alir)."""
    r = subprocess.run(["gh", "api", f"repos/{repo()}/actions/runs/{run_id}/jobs", "--jq", ".jobs[].id"],
                       capture_output=True, text=True)
    if r.returncode != 0:
        raise SystemExit(r.stderr.strip())
    out = []
    for jid in r.stdout.split():
        b = subprocess.run(["gh", "api", f"repos/{repo()}/actions/jobs/{jid}/logs"],
                           capture_output=True, text=True)
        out.append(b.stdout)
    return "\n".join(out)


def repo() -> str:
    r = subprocess.run(["git", "remote", "get-url", "origin"], capture_output=True, text=True)
    url = r.stdout.strip()
    m = re.search(r"github\.com[:/](.+?)(?:\.git)?$", url)
    return m.group(1) if m else "431veysel-coder/openminis-tr"


def main(argv: list) -> int:
    as_json = "--json" in argv
    src = None
    if "--run" in argv:
        src = fetch_run(argv[argv.index("--run") + 1])
    else:
        args = [a for a in argv if not a.startswith("--")]
        if not args:
            print(__doc__)
            return 2
        src = Path(args[0]).read_text(encoding="utf-8", errors="ignore")
    rep = collect(src)
    if as_json:
        print(json.dumps(rep, ensure_ascii=False, indent=1))
        return 0 if rep["total"] == 0 else 1
    print(f"== TOPLU HATA: {rep['total']} ({rep['summary'] or 'ozet yok'})")
    if rep["compile_errors"]:
        print(f"\n[derleme] {len(rep['compile_errors'])} hata, {len(rep['compile_by_file'])} dosya")
        for f, n in rep["compile_by_file"].items():
            print(f"  {f}: {n}")
            for c in rep["compile_errors"]:
                if c["file"] == f:
                    print(f"      {c['line']}:{c['col']} {c['message'][:170]}")
    if rep["test_failures"]:
        print(f"\n[test] {len(rep['test_failures'])} basarisiz")
        for t in rep["test_failures"]:
            print(f"  {t['test']}")
            for d in t["detail"]:
                print(f"      {d[:170]}")
    if rep["gate_violations"]:
        print(f"\n[kapi] {len(rep['gate_violations'])} ihlal")
        for g in rep["gate_violations"]:
            print(f"  {g}")
    if rep["failed_tasks"]:
        print(f"\n[gorev] {', '.join(rep['failed_tasks'])}")
    return 0 if rep["total"] == 0 else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
