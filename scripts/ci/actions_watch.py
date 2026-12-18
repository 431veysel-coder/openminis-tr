#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""GitHub Actions derleme bekçisi.

En son iş akışı çalıştırmasını izler; başarısız olan işlerin günlüğünü indirir,
hataları (derleyici 'e: file', başarısız testler, 'error:') ayıklar ve kısa bir
rapor yazar. Ajan (veya kullanıcı) bu raporu görüp müdahale eder.

Kullanım:
  python3 scripts/ci/actions_watch.py --repo 431veysel-coder/openminis-tr
  python3 scripts/ci/actions_watch.py --watch --interval 30
  python3 scripts/ci/actions_watch.py --once --json

Çıkış kodu: 0 = tüm işler başarılı / devam ediyor, 1 = başarısız iş var, 2 = kullanım/API hatası.
GITHUB_TOKEN ortam değişkeni gerekir (repo okuma izni yeterli).
"""
import argparse
import json
import os
import re
import sys
import time
import urllib.request

DEFAULT_REPO = os.environ.get("MINIS_WATCH_REPO", "431veysel-coder/openminis-tr")
DEFAULT_STATE = os.environ.get("MINIS_WATCH_STATE", "/var/minis/shared/ci-bekci")
TOKEN = os.environ.get("GITHUB_TOKEN", "")

ERROR_PATTERNS = [
    re.compile(r"^e: file://.*$"),
    re.compile(r"^.*\bFAILED$"),
    re.compile(r"^.*AssertionError.*$"),
    re.compile(r"^.*error:.*$", re.IGNORECASE),
    re.compile(r"^##\[error\].*$"),
    re.compile(r"^\s*FAILURE: Build failed.*$"),
    re.compile(r"^\s*Execution failed for task.*$"),
]


def api(path, raw=False):
    if not TOKEN:
        raise SystemExit("GITHUB_TOKEN yok — GitHub API'ye erişilemez")
    req = urllib.request.Request(
        "https://api.github.com" + path,
        headers={
            "Authorization": "Bearer " + TOKEN,
            "Accept": "application/vnd.github+json",
            "User-Agent": "minis-actions-watch/1.0",
        },
    )
    with urllib.request.urlopen(req, timeout=30) as r:
        data = r.read()
        return data if raw else json.loads(data or b"{}")


def strip_ts(line):
    # GitHub log satırı: 2026-12-18T03:57:45.1234567Z ...
    m = re.match(r"^\d{4}-\d{2}-\d{2}T[\d:.]+Z ?(.*)$", line)
    return m.group(1) if m else line


def extract_errors(log_text, max_lines=40):
    out, seen = [], set()
    for raw in log_text.splitlines():
        line = strip_ts(raw)
        if line.startswith("w: "):
            continue  # derleyici uyarısı, hata değil
        if any(p.search(line) for p in ERROR_PATTERNS):
            key = line.strip()[:220]
            if key and key not in seen:
                seen.add(key)
                out.append(key)
    return out[:max_lines]


def latest_runs(repo, limit=3):
    d = api("/repos/%s/actions/runs?per_page=%d" % (repo, limit))
    return d.get("workflow_runs") or []


class _NoAuthOnRedirect(urllib.request.HTTPRedirectHandler):
    """GitHub log indirme ön-imzalı URL'e yönlendirir; orada Authorization
    başlığı gönderilirse blob deposu 401 döner. Yönlendirmede başlığı düşür."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        r = super().redirect_request(req, fp, code, msg, headers, newurl)
        if r is not None:
            r.remove_header("Authorization")
            r.remove_header("authorization")
        return r


def job_log(job_id):
    url = "https://api.github.com/repos/%s/actions/jobs/%s/logs" % (REPO, job_id)
    req = urllib.request.Request(url, headers={
        "Authorization": "Bearer " + TOKEN,
        "Accept": "application/vnd.github+json",
        "User-Agent": "minis-actions-watch/1.0",
    })
    opener = urllib.request.build_opener(_NoAuthOnRedirect)
    with opener.open(req, timeout=60) as r:
        return r.read().decode("utf-8", "replace")


def inspect_run(repo, run):
    """Çalıştırmayı incele; failed job'lar için hata satırlarını topla."""
    jobs = api("/repos/%s/actions/runs/%s/jobs?per_page=50" % (repo, run["id"])).get("jobs") or []
    failed_jobs = []
    for j in jobs:
        if j.get("conclusion") in ("failure", "timed_out", "cancelled"):
            failed_steps = [s["name"] for s in (j.get("steps") or [])
                            if s.get("conclusion") in ("failure", "timed_out", "cancelled")]
            errors = []
            try:
                log = job_log(j["id"])
                errors = extract_errors(log)
            except Exception as e:  # günlük indirilemedi
                errors = ["(günlük indirilemedi: %s)" % str(e)[:80]]
            failed_jobs.append({
                "id": j["id"], "name": j["name"], "conclusion": j.get("conclusion"),
                "failed_steps": failed_steps, "errors": errors,
                "html_url": j.get("html_url"),
            })
    return failed_jobs


def report_text(repo, run, failed_jobs):
    lines = []
    lines.append("# GitHub Actions bekçi raporu")
    lines.append("")
    lines.append("- Depo: `%s`" % repo)
    lines.append("- Çalıştırma: [%s](%s) — `%s` @ `%s`" % (
        run["name"], run.get("html_url", ""), run["status"], run["head_sha"][:8]))
    lines.append("- Sonuç: **%s**" % (run.get("conclusion") or run["status"]))
    lines.append("- Zaman: %s" % run.get("created_at", ""))
    lines.append("")
    if not failed_jobs:
        lines.append("Başarısız iş yok. ✔")
        return "\n".join(lines)
    for fj in failed_jobs:
        lines.append("## Başarısız iş: %s" % fj["name"])
        lines.append("- Adımlar: %s" % (", ".join(fj["failed_steps"]) or "—"))
        lines.append("- Ayrıntı: %s" % fj.get("html_url", ""))
        if fj["errors"]:
            lines.append("```")
            lines.extend(fj["errors"][:25])
            lines.append("```")
        lines.append("")
    return "\n".join(lines)


def state_path():
    return os.path.join(DEFAULT_STATE, "son-durum.json")


def write_state(repo, run, failed_jobs, report):
    try:
        os.makedirs(DEFAULT_STATE, exist_ok=True)
        st = {
            "repo": repo, "run_id": run["id"], "head_sha": run["head_sha"],
            "status": run["status"], "conclusion": run.get("conclusion"),
            "failed_jobs": [{"name": f["name"], "failed_steps": f["failed_steps"],
                             "errors": f["errors"][:10]} for f in failed_jobs],
            "checked_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
            "report": report,
        }
        with open(state_path(), "w", encoding="utf-8") as f:
            json.dump(st, f, ensure_ascii=False, indent=2)
        with open(os.path.join(DEFAULT_STATE, "son-rapor.md"), "w", encoding="utf-8") as f:
            f.write(report)
    except Exception as e:
        print("uyarı: durum yazılamadı: %s" % e, file=sys.stderr)


def check_once(repo, as_json=False):
    runs = latest_runs(repo)
    if not runs:
        print("çalıştırma bulunamadı")
        return 2
    run = runs[0]
    failed = inspect_run(repo, run) if run["status"] == "completed" else []
    rep = report_text(repo, run, failed)
    write_state(repo, run, failed, rep)
    if as_json:
        print(json.dumps({
            "run_id": run["id"], "status": run["status"], "conclusion": run.get("conclusion"),
            "head_sha": run["head_sha"], "failed_jobs": failed,
        }, ensure_ascii=False, indent=2))
    else:
        print(rep)
    if run["status"] != "completed":
        return 0
    return 1 if failed or run.get("conclusion") in ("failure", "timed_out", "cancelled") else 0


def watch(repo, interval):
    last = None
    print("bekçi başladı: %s her %ds" % (repo, interval))
    while True:
        try:
            runs = latest_runs(repo)
            if runs:
                run = runs[0]
                key = (run["id"], run["status"], run.get("conclusion"))
                if key != last:
                    last = key
                    rc = check_once(repo)
                    print("== %s %s %s %s" % (run["id"], run["status"], run.get("conclusion"), run["head_sha"][:8]))
                    if rc == 1:
                        print("BAŞARISIZ — rapor: %s/son-rapor.md" % DEFAULT_STATE)
        except Exception as e:
            print("bekçi hatası: %s" % str(e)[:120], file=sys.stderr)
        time.sleep(interval)


def main():
    global REPO
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--repo", default=DEFAULT_REPO)
    ap.add_argument("--once", action="store_true", help="tek kontrol (varsayılan)")
    ap.add_argument("--watch", action="store_true", help="döngüde izle")
    ap.add_argument("--interval", type=int, default=30, help="izleme aralığı saniye")
    ap.add_argument("--json", action="store_true")
    a = ap.parse_args()
    REPO = a.repo
    if a.watch:
        watch(a.repo, a.interval)
    else:
        sys.exit(check_once(a.repo, a.json))


REPO = DEFAULT_REPO

if __name__ == "__main__":
    main()
