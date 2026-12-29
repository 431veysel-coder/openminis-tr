#!/usr/bin/env python3
"""Acik PR'larin dal/CI durum panosu — "hangi dal hangi hatayi verdi" tek bakista.

Kullanim:
  python3 scripts/ci/ci_status.py                 # tablo
  python3 scripts/ci/ci_status.py --json
  python3 scripts/ci/ci_status.py --failures 33   # PR 33 kirmiziysa hatalari toplu cikar
  python3 scripts/ci/ci_status.py --repo owner/repo --token-env GH_TOKEN

gh CLI ve kimlik dogrulamasi gerekir (ortamda GH_TOKEN ya da `gh auth login`).
Aktif 3-4 dal kurali icin: her satir '# | dal | hedef | durum | sure | baslik'.
"""
from __future__ import annotations

import json
import os
import re
import subprocess
import sys


def sh(args: list, env=None):
    return subprocess.run(args, capture_output=True, text=True, env=env)


def token_env() -> dict:
    env = dict(os.environ)
    if env.get("GH_TOKEN") or env.get("GITHUB_TOKEN"):
        return env
    r = sh(["git", "remote", "get-url", "origin"])
    m = re.search(r"https://([^@]+)@", r.stdout)
    if m:
        env["GH_TOKEN"] = m.group(1).split(":")[-1]
    return env


def list_prs(env) -> list:
    r = sh(["gh", "pr", "list", "--state", "open", "--limit", "30",
            "--json", "number,headRefName,baseRefName,isDraft,title,statusCheckRollup"], env=env)
    if r.returncode != 0:
        print(r.stderr.strip(), file=sys.stderr)
        print("ipucu: gh CLI + yetki gerekli; alternatif: --repo/--token-env", file=sys.stderr)
        return []
    return json.loads(r.stdout or "[]")


def rollup_state(pr: dict) -> tuple:
    """(durum, sure_sn) — statusCheckRollup icinden."""
    checks = pr.get("statusCheckRollup") or []
    if not checks:
        return "yok", None
    states = [((c.get("conclusion") or c.get("status") or "")).upper() for c in checks]
    if any(s in ("FAILURE", "TIMED_OUT", "ACTION_REQUIRED") for s in states):
        st = "fail"
    elif any(s in ("IN_PROGRESS", "QUEUED", "PENDING", "") for s in states):
        st = "pending"
    elif all(s in ("SUCCESS", "SKIPPED", "NEUTRAL") for s in states):
        st = "pass"
    else:
        st = "?"
    secs = None
    for c in checks:
        st_t, end_t = c.get("startedAt"), c.get("completedAt")
        if st_t and end_t:
            try:
                import datetime
                a = datetime.datetime.fromisoformat(st_t.replace("Z", "+00:00"))
                b = datetime.datetime.fromisoformat(end_t.replace("Z", "+00:00"))
                d = int((b - a).total_seconds())
                if 0 <= d < 6 * 3600:  # saat kaymasi/bozuk damgayi yoksay
                    secs = d
            except Exception:
                pass
    return st, secs


def _origin_repo() -> str:
    r = sh(["git", "remote", "get-url", "origin"])
    m = re.search(r"github\.com[:/](.+?)(?:\.git)?$", r.stdout.strip())
    return m.group(1) if m else ""


def main(argv: list) -> int:
    env = token_env()
    if "--repo" not in argv and not env.get("GH_REPO"):
        rep = _origin_repo()
        if rep:
            env["GH_REPO"] = rep
    if "--repo" in argv:
        env["GH_REPO"] = argv[argv.index("--repo") + 1]
    if "--failures" in argv:
        n = argv[argv.index("--failures") + 1]
        r = sh(["gh", "pr", "view", n, "--json", "statusCheckRollup"], env=env)
        if r.returncode != 0:
            print(r.stderr.strip())
            return 1
        checks = json.loads(r.stdout or "{}").get("statusCheckRollup") or []
        bad = [c for c in checks if str(c.get("conclusion") or c.get("state") or "").upper() in ("FAILURE", "ERROR", "TIMED_OUT")]
        if not bad:
            print(f"PR {n}: kirmizi check yok ({len(checks)} check)")
            return 0
        for c in bad:
            print(f"PR {n} FAIL: {c.get('name','?')} → {c.get('detailsUrl') or c.get('targetUrl') or ''}")
        print("\nLogu indirmek icin: gh run view --job <id> --log | python3 scripts/ci/collect_failures.py /dev/stdin")
        return 1
    prs = list_prs(env)
    if "--json" in argv:
        out = []
        for p in prs:
            st, secs = rollup_state(p)
            out.append({"number": p["number"], "head": p["headRefName"], "base": p["baseRefName"],
                        "draft": p["isDraft"], "state": st, "seconds": secs, "title": p["title"]})
        print(json.dumps(out, ensure_ascii=False, indent=1))
        return 0
    print(f"{'#':>4} {'durum':8} {'sure':>6}  {'dal → hedef':48}  baslik")
    for p in sorted(prs, key=lambda x: x["number"]):
        st, secs = rollup_state(p)
        dur = f"{secs//60}m{secs%60:02d}" if secs else "-"
        ref = f"{p['headRefName']} → {p['baseRefName']}"[:48]
        draft = "(T)" if p["isDraft"] else ""
        print(f"{p['number']:>4} {st:8} {dur:>6}  {ref:48}  {draft}{p['title'][:50]}")
    if not prs:
        print("(acik PR yok)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
