"""[T-cli-doctor] `minis doctor` — ortam teşhisi (✓/✗ + düzeltme ipucu) ve `minis support` (maskeli destek paketi)."""
from __future__ import annotations

import re
import zipfile
from pathlib import Path

from . import core as C
from . import policy as P

_SECRET_RULES = (
    (re.compile(r"(?i)(password|passwd|pwd|token|secret|apikey|api_key)=([^\s\"']+)"), r"\1=***"),
    (re.compile(r"(?i)bearer\s+[A-Za-z0-9._-]{8,}"), "Bearer ***"),
    (re.compile(r"\b(sk|pk|rk)-[A-Za-z0-9]{8,}"), "***"),
    (re.compile(r"\bgh[pousr]_[A-Za-z0-9]{8,}"), "***"),
    (re.compile(r"\b[0-9a-fA-F]{32,}\b"), "***"),
    (re.compile(r"://[^/@\s]+@"), "://***@"),
)


def redact(text: str) -> str:
    """Sırları maskele: password=, Bearer, sk-…, ghp_…, uzun hex, URL kimlik bilgisi."""
    out = text or ""
    for pat, repl in _SECRET_RULES:
        out = pat.sub(repl, out)
    return out


def checks() -> list[dict]:
    home = C.subdir("policy").parent
    out: list[dict] = []
    try:
        home.mkdir(parents=True, exist_ok=True)
        probe = home / ".doctor_write_test"
        probe.write_text("ok", encoding="utf-8")
        probe.unlink(missing_ok=True)
        out.append({"name": "MINIS_HOME", "ok": True, "detail": str(home), "hint": ""})
    except Exception as e:  # noqa: BLE001
        out.append({"name": "MINIS_HOME", "ok": False, "detail": str(e), "hint": "MINIS_HOME yazılabilir bir dizin olmalı"})
    local = P.load_local_policy()
    out.append({"name": "policy.local", "ok": True,
                "detail": f"{len(local['deny'])} deny / {len(local['require_approval'])} confirm", "hint": ""})
    out.append({"name": "python", "ok": True, "detail": C.L("ok", "tamam"), "hint": ""})
    out.append({"name": "version", "ok": True, "detail": "minis 1.0.0", "hint": ""})
    return out


def cmd_doctor(args: list[str]) -> int:
    rows = checks()
    if C.want_json():
        C.emit({"checks": rows, "ok": all(r["ok"] for r in rows)})
    else:
        for r in rows:
            mark = "✓" if r["ok"] else "✗"
            print(f"{mark} {r['name']}: {r['detail']}")
            if not r["ok"] and r["hint"]:
                print(f"    → {r['hint']}")
    return 0 if all(r["ok"] for r in rows) else 1


def cmd_support(args: list[str]) -> int:
    out = C.subdir("policy").parent / f"support-{C.now_ms()}.zip"
    out.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("doctor.txt", redact("\n".join(f"{r['name']}: {r['detail']}" for r in checks())))
        try:
            z.writestr("policy.json", redact(__import__("json").dumps(P.load_policy(), ensure_ascii=False)[:20000]))
        except Exception:  # noqa: BLE001
            pass
    print(C.L(f"support package: {out}", f"destek paketi: {out}"))
    if C.want_json():
        C.emit({"path": str(out), "bytes": out.stat().st_size if out.exists() else 0})
    return 0
