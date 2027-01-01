"""minis CLI — çıktı zarfı v2 (`--json`), çıkış kodları, hata kodları.

[cli-01-sozlesme] Sözleşme: cli-araci-atolye/02-sozlesme/02-cikti-sozlesmesi.md

    { "ok": true, "data": {...}, "error": null, "code": null,
      "meta": {"cmd": "policy check", "ms": 12, "version": "1.0.0", "lang": "tr", "schema": 2} }

Geriye uyum: `--json-legacy` ya da MINIS_JSON_LEGACY=1 → düz JSON (data altına sarılmaz).
"""
from __future__ import annotations

import json
import os
import sys
import time

SCHEMA = 2

# Çıkış kodu tablosu (sözleşme §3).
EXIT: dict[str, int] = {
    "OK": 0,
    "FAIL": 1,
    "USAGE": 2,
    "DENIED": 3,
    "APPROVAL": 4,
    "NOT_FOUND": 5,
    "TIMEOUT": 6,
    "RBAC": 7,
    "ENV": 8,
}

# Hata kodu → çıkış kodu (sözleşme §2).
ERROR_EXIT: dict[str, int] = {
    "INVALID_ARGS": EXIT["USAGE"],
    "DENIED": EXIT["DENIED"],
    "APPROVAL_REQUIRED": EXIT["APPROVAL"],
    "NOT_TTY": EXIT["APPROVAL"],
    "NOT_FOUND": EXIT["NOT_FOUND"],
    "TIMEOUT": EXIT["TIMEOUT"],
    "RBAC": EXIT["RBAC"],
    "ENV_MISSING": EXIT["ENV"],
    "VAULT_LOCKED": EXIT["FAIL"],
    "AUDIT_BROKEN": EXIT["FAIL"],
    "INTERNAL": EXIT["FAIL"],
}

ERROR_CODES: tuple[str, ...] = tuple(ERROR_EXIT)

_LEGACY_ENV = ("1", "true", "yes", "on")


def legacy_enabled() -> bool:
    """`--json-legacy` / MINIS_JSON_LEGACY=1 → eski düz JSON."""
    return (os.environ.get("MINIS_JSON_LEGACY") or "").strip().lower() in _LEGACY_ENV


def meta(cmd: str | None = None, ms: float | None = None) -> dict:
    from . import core as C
    return {
        "cmd": cmd if cmd is not None else getattr(C, "_CMD", "") or "",
        "ms": int(ms if ms is not None else C.elapsed_ms()),
        "version": C.CLI_VERSION,
        "lang": C.detect_lang(),
        "schema": SCHEMA,
    }


def wrap(data, cmd: str | None = None, ms: float | None = None) -> dict:
    return {"ok": True, "data": data, "error": None, "code": None, "meta": meta(cmd, ms)}


def error_envelope(code: str, message: str, cmd: str | None = None, ms: float | None = None) -> dict:
    return {
        "ok": False, "data": None, "error": message,
        "code": code if code in ERROR_EXIT else "INTERNAL",
        "meta": meta(cmd, ms),
    }


def exit_for(code: str) -> int:
    return ERROR_EXIT.get(code, EXIT["FAIL"])


def fail(code: str, message: str, *, cmd: str | None = None, human: str | None = None) -> int:
    """Hata basar ve çıkış kodunu döndürür — komutlar `return C.fail(...)` yapar."""
    from . import core as C
    rc = exit_for(code)
    if C.want_json():
        sys.stdout.write(json.dumps(error_envelope(code, message, cmd), ensure_ascii=False, indent=2) + "\n")
    else:
        sys.stderr.write((human or f"hata: {message}") + "\n")
    return rc


def dumps(obj) -> str:
    return json.dumps(obj, ensure_ascii=False, indent=2, default=str)


def help_payload(name: str, spec: dict) -> dict:
    """`minis help <cmd> --json` — sözleşme §2: flags / mutating / jsonSchema."""
    from . import specv2 as S
    return {
        "name": name,
        "group": spec.get("group") or "core",
        "en": spec.get("en") or "",
        "tr": spec.get("tr") or "",
        "examples": list(spec.get("examples") or []),
        "mistakes": list(spec.get("mistakes") or []),
        "flags": list(spec.get("flags") or S.default_flags(name)),
        "mutating": bool(spec.get("mutating", S.is_mutating(name))),
        "jsonSchema": spec.get("jsonSchema") or S.json_schema(name),
    }


def bench_ms(ms: float) -> float:
    return round(float(ms), 1)


def now() -> float:
    return time.time()
