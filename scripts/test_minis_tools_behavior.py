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

        # 7. teamwork: playbook / model kademesi / handoff / konsey / bellek / iz / rbac / sentez
        env3 = dict(env)
        env3["MINIS_ROLES_CATALOG"] = str(
            ROOT / "src/android/app/src/main/assets/default_mount/usr/local/share/minis/roles-catalog.json")
        env3["MINIS_CHAT_SESSION_ID"] = "behaviour-test"

        def j(tool, args):
            p = run_tool(tool, ["--json"] + args, env3)
            try:
                data = json.loads(p.stdout[p.stdout.find("{"): p.stdout.rfind("}") + 1])
            except Exception:
                data = {}
            return p, data

        p, d = j("team", ["playbook", "mobil uygulamaya bildirim ekranı ekle"])
        roles = [m["role"] for m in d.get("members", [])]
        check("playbook mobile-feature picks mobile team", p.returncode == 0 and d.get("playbook") == "mobile-feature", p.stdout[-200:])
        check("playbook includes PM/designer/Android/QA",
              any("Ürün Yöneticisi" in r for r in roles) and any("Android Mühendisi" in r for r in roles)
              and any("Arayüz Tasarımcısı" in r for r in roles) and any("Test Mühendisi" in r for r in roles), str(roles))

        p, d = j("team", ["assign", "basit bir string çevirisi yap"])
        check("routine task → light tier", d.get("difficulty", {}).get("tier") == "light"
              and all(a["tier"] == "light" for a in d.get("assignments", [])), p.stdout[-200:])
        p, d = j("team", ["assign", "kritik güvenlik denetimi ve mimari refactor, tüm repo"])
        check("complex task → strong tier", d.get("difficulty", {}).get("tier") == "strong", p.stdout[-200:])

        p, d = j("team", ["triage", "konsey kararı: yatırım stratejisi değerlendirmesi"])
        check("triage route to council playbook", d.get("intent", {}).get("playbook") == "council-decision"
              and d.get("needs_council") is True and d.get("needs_synthesis") is True, p.stdout[-200:])

        p, d = j("collab", ["handoff", "new", "--from", "Ürün Yöneticisi", "--to", "Android Mühendisi",
                            "--task", "Bildirim ekranı", "--context", "akış onaylandı",
                            "--expected", "ekran + test", "--accept", "açılıyor"])
        hid = d.get("id", "")
        check("handoff new records protocol fields", p.returncode == 0 and bool(hid) and
              bool(d.get("protocol_version")) and d.get("context") == "akış onaylandı" and not d.get("incomplete_fields"),
              p.stdout[-200:])
        p, d = j("collab", ["handoff", "accept", hid])
        check("handoff accept → accepted", d.get("status") == "accepted", p.stdout[-200:])
        p, d = j("collab", ["handoff", "done", hid, "--result", "tamam"])
        check("handoff done → done", d.get("status") == "done", p.stdout[-200:])

        p, d = j("collab", ["council", "open", "--topic", "karar", "--members", "A,B,C", "--rule", "majority"])
        cid = d.get("id", "")
        for role, vote in (("A", "yes"), ("B", "yes"), ("C", "no")):
            run_tool("collab", ["--json", "council", "vote", cid, "--role", role, "--vote", vote,
                                "--rationale", "gerekçe", "--confidence", "4"], env3)
        p, d = j("collab", ["council", "close", cid])
        check("council majority decision accepted", d.get("decision") == "accepted" and
              d.get("tally", {}).get("counts", {}).get("yes") == 2, p.stdout[-200:])
        check("council keeps dissenting rationale", len(d.get("tally", {}).get("objections", [])) == 1, str(d.get("tally")))

        p, d = j("collab", ["memory", "set", "pref:lang", "Türkçe", "--kind", "preference"])
        check("memory set/get", p.returncode == 0 and j("collab", ["memory", "get", "pref:lang"])[1].get("value") == "Türkçe", p.stdout[-200:])
        p = run_tool("collab", ["memory", "set", "leak", "api_key=sk-abcdefghijklmnopqrstuvwx"], env3)
        check("memory refuses secret values", p.returncode == 3, p.stdout[-200:])
        p, d = j("collab", ["memory", "set", "key:OPENAI", "invalid", "--kind", "credential-status"])
        check("credential-status stores status only", p.returncode == 0 and d.get("kind") == "credential-status", p.stdout[-200:])

        run_tool("team", ["trace", "record", "--type", "tool_call", "--actor", "Android Mühendisi",
                          "--tool", "shell_execute", "--status", "error", "--duration", "500"], env3)
        run_tool("team", ["trace", "record", "--type", "state_change", "--actor", "Android Mühendisi",
                          "--to", "done"], env3)
        p, d = j("team", ["trace", "replay"])
        check("trace replay returns ordered events", p.returncode == 0 and len(d.get("events", [])) >= 2
              and [e["seq"] for e in d["events"]] == sorted(e["seq"] for e in d["events"]), p.stdout[-200:])
        p, d = j("team", ["health"])
        tool_row = next((t for t in d.get("tools", []) if t["tool"] == "shell_execute"), {})
        check("health counts tool errors", tool_row.get("errors") == 1 and tool_row.get("error_rate") == 1.0, str(tool_row))

        p, d = j("team", ["rbac", "check", "Sekreter Asistan", "shell_execute"])
        check("rbac denies shell for T_WRITER role", d.get("verdict") == "deny" and p.returncode == 3, p.stdout[-200:])
        p, d = j("team", ["rbac", "check", "Android Mühendisi", "shell_execute"])
        check("rbac allows shell for T_BUILDER role", d.get("verdict") == "allow" and p.returncode == 0, p.stdout[-200:])

        res = Path(tmp) / "results.json"
        res.write_text(json.dumps([
            {"role": "Stratejist", "status": "ok", "output": "Plan A"},
            {"role": "Risk", "status": "failed", "reason": "veri yok"},
        ]), encoding="utf-8")
        out_md = Path(tmp) / "synth.md"
        p, d = j("team", ["synthesize", str(res), "--out", str(out_md)])
        check("synthesize merges results and lists open items", p.returncode == 0 and out_md.is_file()
              and "Risk" in out_md.read_text(encoding="utf-8") and len(d.get("open_items", [])) == 1, p.stdout[-200:])

        # 8. canvas manifest + audit team
        env4 = dict(env3)
        env4["MINIS_TEAM_WORKSPACE"] = str(Path(tmp) / "ws")

        def j4(tool, args):
            pr = run_tool(tool, ["--json"] + args, env4)
            try:
                data = json.loads(pr.stdout[pr.stdout.find("{"): pr.stdout.rfind("}") + 1])
            except Exception:
                data = {}
            return pr, data

        p, d = j4("team", ["canvas", "open", "--task", "mobil tasarım"])
        check("canvas open builds manifest from playbook", p.returncode == 0 and len(d.get("tasks", [])) >= 3
              and (Path(tmp) / "ws" / ".canvas" / "team.json").is_file(), p.stdout[-200:])
        p, d = j4("team", ["canvas", "update", "T1", "--status", "active", "--output", "taslak"])
        check("canvas update moves task", p.returncode == 0 and d.get("status") == "active", p.stdout[-200:])
        p, d = j4("team", ["canvas", "sketch", "--role", "Arayüz Tasarımcısı", "--note", "kart düzeni"])
        check("canvas sketch appends note", p.returncode == 0 and "kart" in json.dumps(d, ensure_ascii=False), p.stdout[-200:])
        handoff_task = d.get("handoff_task") or {}
        check("canvas sketch hands a developer HTML task", handoff_task.get("stage") == "developer"
              and handoff_task.get("status") == "active" and handoff_task.get("role") == "Android Mühendisi",
              json.dumps(handoff_task, ensure_ascii=False))
        mirror = Path(tmp) / "ws" / ".team" / "journal.jsonl"
        check("team journal mirror written to workspace", mirror.is_file() and "handoff" in mirror.read_text(encoding="utf-8"),
              p.stdout[-200:])
        p, d = j4("audit", ["team", "--session", "behaviour-test", "--replay"])
        check("audit team replay returns session timeline", p.returncode == 0 and d.get("trace_events", 0) >= 2
              and all(e.get("actor") for e in d.get("timeline", []) if e.get("source") == "trace"), p.stdout[-200:])
    finally:
        shutil.rmtree(tmp, ignore_errors=True)

    print(f"\n{'FAILED: ' + str(len(failures)) if failures else 'failed: 0'}")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
